package com.seckilllab.pay.channel;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seckilllab.pay.config.PayProperties;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Mock 渠道通知投递器：按指定次数/间隔投递回调，可选篡改签名或金额。
 */
@Slf4j
@Component
public class MockGatewayCallbackSimulator {

    private static final int MAX_TIMES = 10;
    private static final long MAX_INTERVAL_MILLIS = 60_000L;

    private final PayProperties payProperties;
    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate;
    private final ExecutorService executor = Executors.newFixedThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "mock-gateway-callback");
        thread.setDaemon(true);
        return thread;
    });

    public MockGatewayCallbackSimulator(PayProperties payProperties, ObjectMapper objectMapper) {
        this.payProperties = payProperties;
        this.objectMapper = objectMapper;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(3000);
        this.restTemplate = new RestTemplate(factory);
    }

    /**
     * 异步投递 N 次回调；第 i 次延迟 i * intervalMillis。
     */
    public int notify(Map<String, String> params, int times, long intervalMillis,
                      boolean tamperSign, boolean tamperAmount) {
        int count = Math.min(Math.max(times, 1), MAX_TIMES);
        long interval = Math.min(Math.max(intervalMillis, 0L), MAX_INTERVAL_MILLIS);
        for (int index = 0; index < count; index++) {
            long delay = interval * index;
            executor.execute(() -> send(params, delay, tamperSign, tamperAmount));
        }
        return count;
    }

    private void send(Map<String, String> params, long delayMillis,
                      boolean tamperSign, boolean tamperAmount) {
        try {
            if (delayMillis > 0) {
                Thread.sleep(delayMillis);
            }
            String amount = tamperAmount
                    ? new BigDecimal(params.get("amount")).add(new BigDecimal("0.01")).toPlainString()
                    : params.get("amount");
            String sign = tamperSign ? "tampered-sign" : params.get("sign");

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("payNo", params.get("payNo"));
            body.put("callbackNo", params.get("callbackNo"));
            body.put("amount", new BigDecimal(amount));
            body.put("tradeStatus", params.get("tradeStatus"));
            body.put("sign", sign);

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            String json = objectMapper.writeValueAsString(body);
            ResponseEntity<String> response = restTemplate.postForEntity(
                    payProperties.getMock().getCallbackUrl(),
                    new HttpEntity<>(json, headers), String.class);
            log.info("Mock 渠道回调完成 payNo={} tamperSign={} tamperAmount={} status={} body={}",
                    params.get("payNo"), tamperSign, tamperAmount,
                    response.getStatusCode().value(), response.getBody());
        } catch (Exception e) {
            log.warn("Mock 渠道回调失败 payNo={}", params.get("payNo"), e);
        }
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }
}
