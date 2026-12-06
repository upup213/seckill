package com.seckilllab.common.config;

import com.seckilllab.common.experiment.SeckillMode;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * 秒杀系统配置。
 */
@Data
@ConfigurationProperties(prefix = "seckill")
public class SeckillProperties {

    private int workerId;
    private String timeZone = "Asia/Shanghai";
    private SeckillMode mode;
    private Precheck precheck = new Precheck();
    private Duration closeDelay;
    private Request request = new Request();
    private Order order = new Order();
    private Confirm confirm = new Confirm();
    private Consume consume = new Consume();
    private Admin admin = new Admin();

    @Data
    public static class Precheck {
        private boolean enabled;
    }

    @Data
    public static class Request {
        private Duration requestTtl;
        private int staleSeconds;
    }

    @Data
    public static class Order {
        private Duration closeDelay;
        private Duration closeDelayTest;
    }

    @Data
    public static class Confirm {
        private Duration confirmTimeout;
        private int retryTimes;
        private Duration retryBudget;
    }

    @Data
    public static class Consume {
        private int maxRetry = 3;
    }

    @Data
    public static class Admin {
        private String token;
        private boolean enabled;
    }
}
