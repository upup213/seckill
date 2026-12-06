package com.seckilllab.common.metrics;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

/**
 * 秒杀关键路径计时。
 */
@Component
public class SeckillMetrics {

    private static final String LUA = "seckill.lua";
    private static final String DB_TX = "seckill.db.tx";
    private static final String MQ_PUBLISH = "seckill.mq.publish";
    private static final String ORDER_CREATE = "seckill.order.create";

    private final MeterRegistry registry;

    public SeckillMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public Timer.Sample start() {
        return Timer.start(registry);
    }

    public void stopLua(Timer.Sample sample) {
        sample.stop(registry.timer(LUA));
    }

    public void stopDbTx(Timer.Sample sample) {
        sample.stop(registry.timer(DB_TX));
    }

    public void stopMqPublish(Timer.Sample sample) {
        sample.stop(registry.timer(MQ_PUBLISH));
    }

    public void stopConsumerCreate(Timer.Sample sample) {
        sample.stop(registry.timer(ORDER_CREATE));
    }
}
