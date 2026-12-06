package com.seckilllab.seckill.service;

import com.seckilllab.common.config.RabbitConfig;
import com.seckilllab.common.config.SeckillProperties;
import com.seckilllab.common.fault.FaultInjector;
import com.seckilllab.common.metrics.SeckillMetrics;
import io.micrometer.core.instrument.Timer;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * 异步建单消息投递：持久化消息 + publisher confirm + 本地重试 + 熔断。
 */
@Slf4j
@Component
public class AsyncOrderMessagePublisher {

    private final RabbitTemplate rabbitTemplate;
    private final SeckillProperties seckillProperties;
    private final SeckillMetrics seckillMetrics;
    private final FaultInjector faultInjector;
    private final PublishCircuitBreaker circuitBreaker;

    public AsyncOrderMessagePublisher(RabbitTemplate rabbitTemplate,
                                      SeckillProperties seckillProperties,
                                      SeckillMetrics seckillMetrics,
                                      FaultInjector faultInjector,
                                      PublishCircuitBreaker circuitBreaker) {
        this.rabbitTemplate = rabbitTemplate;
        this.seckillProperties = seckillProperties;
        this.seckillMetrics = seckillMetrics;
        this.faultInjector = faultInjector;
        this.circuitBreaker = circuitBreaker;
    }

    /**
     * 返回 true 表示 broker 已确认接收；false 表示重试耗尽或熔断中。
     */
    public boolean publish(String requestId) {
        if (!circuitBreaker.allowAttempt()) {
            log.warn("MQ 投递熔断中，跳过重试 requestId={}", requestId);
            return false;
        }
        Duration retryBudget = seckillProperties.getConfirm().getRetryBudget();
        long budgetDeadline = System.currentTimeMillis() + retryBudget.toMillis();
        int retryTimes = seckillProperties.getConfirm().getRetryTimes();
        for (int attempt = 0; attempt <= retryTimes; attempt++) {
            if (attempt > 0) {
                if (!circuitBreaker.allowAttempt()) {
                    log.warn("MQ 投递触发熔断，停止重试 requestId={}", requestId);
                    break;
                }
                if (System.currentTimeMillis() >= budgetDeadline) {
                    log.warn("MQ 确认重试预算耗尽 requestId={} attempt={}", requestId, attempt);
                    break;
                }
            }
            boolean confirmed = sendAndConfirm(requestId, attempt, retryTimes);
            if (confirmed) {
                circuitBreaker.onSuccess();
                return true;
            }
            circuitBreaker.onFailure();
        }
        return false;
    }

    private boolean sendAndConfirm(String requestId, int attempt, int retryTimes) {
        Timer.Sample sample = seckillMetrics.start();
        try {
            if (faultInjector.enabled("mq.send.fail")) {
                throw new IllegalStateException("fault injected: mq.send.fail");
            }
            CorrelationData correlationData = new CorrelationData(requestId);
            rabbitTemplate.convertAndSend(RabbitConfig.ORDER_CREATE_EXCHANGE,
                    RabbitConfig.ORDER_CREATE_ROUTING_KEY, requestId,
                    message -> {
                        String traceId = MDC.get(RabbitConfig.TRACE_ID_HEADER);
                        if (traceId != null) {
                            message.getMessageProperties().setHeader(RabbitConfig.TRACE_ID_HEADER, traceId);
                        }
                        return message;
                    },
                    correlationData);
            CompletableFuture<CorrelationData.Confirm> future = correlationData.getFuture();
            if (future == null) {
                throw new IllegalStateException("publisher confirm 未启用");
            }
            Duration confirmTimeout = seckillProperties.getConfirm().getConfirmTimeout();
            CorrelationData.Confirm confirm = future.get(confirmTimeout.toMillis(), TimeUnit.MILLISECONDS);
            if (confirm != null && confirm.isAck()) {
                return true;
            }
            log.warn("建单消息未获确认 requestId={} attempt={} reason={}",
                    requestId, attempt, confirm == null ? "null" : confirm.getReason());
        } catch (Exception e) {
            log.warn("建单消息投递失败 requestId={} attempt={}/{}", requestId, attempt, retryTimes, e);
        } finally {
            seckillMetrics.stopMqPublish(sample);
        }
        return false;
    }
}
