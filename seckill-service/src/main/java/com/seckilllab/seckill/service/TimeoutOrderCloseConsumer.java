package com.seckilllab.seckill.service;

import com.rabbitmq.client.Channel;
import com.seckilllab.common.config.RabbitConfig;
import com.seckilllab.order.api.OrderService;
import com.seckilllab.order.api.dto.OrderView;
import com.seckilllab.order.service.OrderCloseMessagePublisher;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 超时关单消费者：延迟队列死信到达后执行关单，失败转入死信队列。
 *
 * <p>消息可能因为 TTL 与 pay_deadline 的微小偏差而提前到达，此时条件更新会返回 0 行。
 * 这类"还没到期"的消息不直接丢弃，而是按剩余时间重新投递，避免订单永远停在待支付。
 */
@Slf4j
@Component
public class TimeoutOrderCloseConsumer {

    /** 早到重投上限，防止时钟异常时无限循环 */
    private static final int MAX_EARLY_RETRY = 3;

    private final TimeoutOrderCloseService timeoutOrderCloseService;
    private final OrderService orderService;
    private final OrderCloseMessagePublisher messagePublisher;

    public TimeoutOrderCloseConsumer(TimeoutOrderCloseService timeoutOrderCloseService,
                                     OrderService orderService,
                                     OrderCloseMessagePublisher messagePublisher) {
        this.timeoutOrderCloseService = timeoutOrderCloseService;
        this.orderService = orderService;
        this.messagePublisher = messagePublisher;
    }

    @RabbitListener(queues = RabbitConfig.ORDER_CLOSE_QUEUE)
    public void onMessage(String orderNo, Channel channel,
                          @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag,
                          @Header(name = OrderCloseMessagePublisher.HEADER_RETRY, required = false) Integer retry)
            throws IOException {
        int attempts = retry == null ? 0 : retry;
        try {
            boolean closed = timeoutOrderCloseService.closeTimeoutOrder(orderNo);
            if (!closed && rescheduleIfNotDue(orderNo, attempts)) {
                channel.basicAck(deliveryTag, false);
                return;
            }
            channel.basicAck(deliveryTag, false);
            log.info("超时关单消费完成 orderNo={} closed={} retry={}", orderNo, closed, attempts);
        } catch (Exception e) {
            log.error("超时关单消费失败，转入死信 orderNo={}", orderNo, e);
            channel.basicNack(deliveryTag, false, false);
        }
    }

    /**
     * 关单未命中且订单仍在待支付状态时，说明消息早于 pay_deadline 到达，按剩余时间重投。
     *
     * @return true 表示已重投
     */
    private boolean rescheduleIfNotDue(String orderNo, int attempts) {
        if (attempts >= MAX_EARLY_RETRY) {
            log.error("超时关单消息连续早到，放弃重投 orderNo={} attempts={}", orderNo, attempts);
            return false;
        }
        OrderView order = orderService.findOrderByNo(orderNo);
        if (order == null || order.getStatus() == null || order.getStatus() != 0) {
            return false;
        }
        log.warn("超时关单消息早于截止时间到达，重新投递 orderNo={} payDeadline={} retry={}",
                orderNo, order.getPayDeadline(), attempts + 1);
        messagePublisher.reschedule(orderNo, order.getPayDeadline(), attempts + 1);
        return true;
    }
}
