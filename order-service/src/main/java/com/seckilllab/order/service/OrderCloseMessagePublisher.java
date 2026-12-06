package com.seckilllab.order.service;

import com.seckilllab.common.config.RabbitConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 超时关单延迟消息投递：建单事务提交后才发送，回滚不发。
 *
 * <p>延迟时长 = 距支付截止时间 + 宽限期。宽限期用于覆盖事务提交耗时与消息入队时间的偏差，
 * 否则消息可能早于 pay_deadline 到达，条件更新命中 0 行后消息被丢弃，订单再也关不掉。
 */
@Slf4j
@Component
public class OrderCloseMessagePublisher {

    /** 消息头：已重投次数，用于限制早到时的重投次数 */
    public static final String HEADER_RETRY = "x-close-retry";

    /** 宽限期：保证消息到达时 pay_deadline 一定已经过去 */
    static final long GRACE_MILLIS = 2000L;

    private final RabbitTemplate rabbitTemplate;
    private final Clock clock;

    public OrderCloseMessagePublisher(RabbitTemplate rabbitTemplate, Clock clock) {
        this.rabbitTemplate = rabbitTemplate;
        this.clock = clock;
    }

    public void scheduleAfterCommit(String orderNo, LocalDateTime payDeadline) {
        long delayMillis = delayMillisUntil(payDeadline);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send(orderNo, delayMillis, 0);
                }
            });
        } else {
            send(orderNo, delayMillis, 0);
        }
    }

    /**
     * 消费者发现消息早于截止时间到达时重投，retry 为已重投次数。
     */
    public void reschedule(String orderNo, LocalDateTime payDeadline, int retry) {
        send(orderNo, delayMillisUntil(payDeadline), retry);
    }

    private long delayMillisUntil(LocalDateTime payDeadline) {
        long wait = Duration.between(LocalDateTime.now(clock), payDeadline).toMillis();
        return Math.max(1L, wait + GRACE_MILLIS);
    }

    /**
     * 消息级 TTL 到期后由延迟队列死信路由到关单队列；投递失败只记日志，订单仍可被对账/补偿发现。
     */
    private void send(String orderNo, long delayMillis, int retry) {
        try {
            rabbitTemplate.convertAndSend(RabbitConfig.ORDER_CLOSE_DELAY_EXCHANGE,
                    RabbitConfig.ORDER_CLOSE_DELAY_ROUTING_KEY, orderNo,
                    message -> {
                        message.getMessageProperties().setExpiration(String.valueOf(delayMillis));
                        message.getMessageProperties().setHeader(HEADER_RETRY, retry);
                        return message;
                    });
        } catch (Exception e) {
            log.error("投递超时关单延迟消息失败 orderNo={} delayMs={} retry={}", orderNo, delayMillis, retry, e);
        }
    }
}
