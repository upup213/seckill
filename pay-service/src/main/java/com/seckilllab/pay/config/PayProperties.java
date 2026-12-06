package com.seckilllab.pay.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 支付配置：Mock 网关密钥与回调地址。
 */
@Data
@ConfigurationProperties(prefix = "pay")
public class PayProperties {

    private Mock mock = new Mock();

    @Data
    public static class Mock {
        /**
         * Mock 网关与支付服务共享的 HMAC 密钥，不落表。
         */
        private String secret = "mock-pay-secret";
        private String gateway = "mock";
        /**
         * Mock 渠道主动回调时投递的地址。
         */
        private String callbackUrl = "http://127.0.0.1:8080/api/pay/callback";
    }
}
