package com.seckilllab.seckill.service;

import com.rabbitmq.client.Channel;
import com.seckilllab.common.config.RabbitConfig;
import com.seckilllab.common.config.SeckillProperties;
import com.seckilllab.common.exception.BizException;
import com.seckilllab.common.fault.FaultInjector;
import com.seckilllab.common.metrics.SeckillMetrics;
import com.seckilllab.seckill.entity.SeckillRequest;
import com.seckilllab.seckill.mapper.SeckillRequestMapper;
import io.micrometer.core.instrument.Timer;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 异步建单消费者：事务内认领并建单；业务失败 ACK 并回补，基础设施失败按次数重投，超限进死信。
 */
@Slf4j
@Component
public class OrderCreateConsumer {

    private static final int DEADLOCK_RETRIES = 3;
    private static final String RETRY_HEADER = "x-retry-count";
    private static final long SLOW_MILLIS = 200L;

    private final AsyncOrderCreateTxService orderCreateTxService;
    private final SeckillRequestStateService requestStateService;
    private final SeckillRequestMapper seckillRequestMapper;
    private final SeckillRedisService seckillRedisService;
    private final SeckillMetrics seckillMetrics;
    private final FaultInjector faultInjector;
    private final SeckillProperties seckillProperties;
    private final RabbitTemplate rabbitTemplate;

    public OrderCreateConsumer(AsyncOrderCreateTxService orderCreateTxService,
                               SeckillRequestStateService requestStateService,
                               SeckillRequestMapper seckillRequestMapper,
                               SeckillRedisService seckillRedisService,
                               SeckillMetrics seckillMetrics,
                               FaultInjector faultInjector,
                               SeckillProperties seckillProperties,
                               RabbitTemplate rabbitTemplate) {
        this.orderCreateTxService = orderCreateTxService;
        this.requestStateService = requestStateService;
        this.seckillRequestMapper = seckillRequestMapper;
        this.seckillRedisService = seckillRedisService;
        this.seckillMetrics = seckillMetrics;
        this.faultInjector = faultInjector;
        this.seckillProperties = seckillProperties;
        this.rabbitTemplate = rabbitTemplate;
    }

    @RabbitListener(queues = RabbitConfig.ORDER_CREATE_QUEUE)
    public void onMessage(String requestId, Message message, Channel channel,
                          @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag) throws IOException {
        String traceId = headerAsString(message, RabbitConfig.TRACE_ID_HEADER);
        String previousTraceId = MDC.get(RabbitConfig.TRACE_ID_HEADER);
        if (traceId != null) {
            MDC.put(RabbitConfig.TRACE_ID_HEADER, traceId);
        }
        Timer.Sample sample = seckillMetrics.start();
        try {
            injectConsumeFaults();
            createOrderWithDeadlockRetry(requestId);
            seckillMetrics.stopConsumerCreate(sample);
            channel.basicAck(deliveryTag, false);
        } catch (BizException e) {
            seckillMetrics.stopConsumerCreate(sample);
            handleBusinessFailure(requestId, e);
            channel.basicAck(deliveryTag, false);
        } catch (Exception e) {
            seckillMetrics.stopConsumerCreate(sample);
            handleInfrastructureFailure(requestId, message, channel, deliveryTag, e);
        } finally {
            if (previousTraceId != null) {
                MDC.put(RabbitConfig.TRACE_ID_HEADER, previousTraceId);
            } else {
                MDC.remove(RabbitConfig.TRACE_ID_HEADER);
            }
        }
    }

    private boolean createOrderWithDeadlockRetry(String requestId) {
        for (int attempt = 0; ; attempt++) {
            try {
                return orderCreateTxService.createOrder(requestId);
            } catch (DeadlockLoserDataAccessException e) {
                if (attempt >= DEADLOCK_RETRIES - 1) {
                    throw e;
                }
                sleepBackoff(attempt);
            }
        }
    }

    private void sleepBackoff(int attempt) {
        try {
            Thread.sleep(5L * (attempt + 1));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("死锁重试被中断", e);
        }
    }

    private void injectConsumeFaults() throws InterruptedException {
        if (faultInjector.enabled("mq.consume.error")) {
            throw new IllegalStateException("fault injected: mq.consume.error");
        }
        if (faultInjector.enabled("order.create.fail")) {
            throw new IllegalStateException("fault injected: order.create.fail");
        }
        if (faultInjector.enabled("order.create.slow")) {
            Thread.sleep(SLOW_MILLIS);
        }
    }

    /**
     * 业务失败：独立事务置失败，再回补 Redis（占位不存在时自动跳过）。
     */
    private void handleBusinessFailure(String requestId, BizException e) {
        SeckillRequest request = seckillRequestMapper.selectById(requestId);
        if (request == null) {
            log.warn("业务失败但请求不存在 requestId={}", requestId);
            return;
        }
        boolean marked = requestStateService.markFailed(requestId, e.getErrorCode().name(), e.getMessage());
        if (marked) {
            seckillRedisService.compensateDeduct(request.getUserId(), request.getActivityId(),
                    request.getQuantity(), requestId);
        }
        log.info("建单业务失败 requestId={} code={} msg={}", requestId,
                e.getErrorCode().name(), e.getMessage());
    }

    /**
     * 基础设施失败：请求事务已回滚回排队中，按重试次数重投；超限 NACK 进死信，由补偿任务兜底。
     */
    private void handleInfrastructureFailure(String requestId, Message message, Channel channel,
                                             long deliveryTag, Exception cause) throws IOException {
        int retry = retryCount(message);
        int maxRetry = seckillProperties.getConsume().getMaxRetry();
        if (retry >= maxRetry) {
            log.error("建单消费重试超限，转入死信 requestId={} retry={}", requestId, retry, cause);
            channel.basicNack(deliveryTag, false, false);
            return;
        }
        int nextRetry = retry + 1;
        String traceId = headerAsString(message, RabbitConfig.TRACE_ID_HEADER);
        try {
            rabbitTemplate.convertAndSend(RabbitConfig.ORDER_CREATE_EXCHANGE,
                    RabbitConfig.ORDER_CREATE_ROUTING_KEY, requestId,
                    outbound -> {
                        outbound.getMessageProperties().setHeader(RETRY_HEADER, nextRetry);
                        if (traceId != null) {
                            outbound.getMessageProperties()
                                    .setHeader(RabbitConfig.TRACE_ID_HEADER, traceId);
                        }
                        return outbound;
                    });
            channel.basicAck(deliveryTag, false);
            log.warn("建单消费失败，第 {} 次重投 requestId={}", nextRetry, requestId, cause);
        } catch (Exception e) {
            log.error("建单消息重投失败，转入死信 requestId={}", requestId, e);
            channel.basicNack(deliveryTag, false, false);
        }
    }

    private int retryCount(Message message) {
        Object header = message.getMessageProperties().getHeader(RETRY_HEADER);
        return header instanceof Number number ? number.intValue() : 0;
    }

    private String headerAsString(Message message, String name) {
        Object value = message.getMessageProperties().getHeader(name);
        return value == null ? null : String.valueOf(value);
    }
}
