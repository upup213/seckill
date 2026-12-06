package com.seckilllab.common.time;

import com.seckilllab.common.config.SeckillProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

/**
 * 时钟配置：时区显式来自 seckill.time-zone，避免依赖 JVM/容器的默认时区。
 */
@Configuration
public class ClockConfig {

    @Bean
    @ConditionalOnMissingBean
    public ZoneId appZone(SeckillProperties properties) {
        return ZoneId.of(properties.getTimeZone());
    }

    @Bean
    @ConditionalOnMissingBean
    public Clock clock(ZoneId appZone) {
        return Clock.system(appZone);
    }
}
