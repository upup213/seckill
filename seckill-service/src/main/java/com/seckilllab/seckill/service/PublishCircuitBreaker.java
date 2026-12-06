package com.seckilllab.seckill.service;

import org.springframework.stereotype.Component;

/**
 * MQ 投递熔断：连续失败或短窗口失败率过高时跳过重试，避免故障时拖满请求线程。
 */
@Component
public class PublishCircuitBreaker {

    private static final int CONSECUTIVE_THRESHOLD = 20;
    private static final int WINDOW_MIN_ATTEMPTS = 20;
    private static final long WINDOW_MILLIS = 10_000L;
    private static final long OPEN_MILLIS = 10_000L;
    private static final double FAILURE_RATE_THRESHOLD = 0.9D;

    private final Object lock = new Object();

    private int consecutiveFailures;
    private int windowAttempts;
    private int windowFailures;
    private long windowStart = System.currentTimeMillis();
    private long openUntil;

    /**
     * 熔断期间返回 false；冷却结束后自动恢复为半开，允许一次探测。
     */
    public boolean allowAttempt() {
        synchronized (lock) {
            long now = System.currentTimeMillis();
            if (openUntil != 0L) {
                if (now < openUntil) {
                    return false;
                }
                openUntil = 0L;
                resetWindow(now);
            }
            return true;
        }
    }

    public void onSuccess() {
        synchronized (lock) {
            long now = System.currentTimeMillis();
            consecutiveFailures = 0;
            countAttempt(now, false);
        }
    }

    public void onFailure() {
        synchronized (lock) {
            long now = System.currentTimeMillis();
            consecutiveFailures++;
            countAttempt(now, true);
        }
    }

    private void countAttempt(long now, boolean failure) {
        if (now - windowStart >= WINDOW_MILLIS) {
            resetWindow(now);
        }
        windowAttempts++;
        if (failure) {
            windowFailures++;
        }
        if (consecutiveFailures >= CONSECUTIVE_THRESHOLD) {
            trip(now);
            return;
        }
        if (windowAttempts >= WINDOW_MIN_ATTEMPTS
                && (double) windowFailures / windowAttempts > FAILURE_RATE_THRESHOLD) {
            trip(now);
        }
    }

    private void trip(long now) {
        openUntil = now + OPEN_MILLIS;
        consecutiveFailures = 0;
        windowAttempts = 0;
        windowFailures = 0;
    }

    private void resetWindow(long now) {
        windowStart = now;
        windowAttempts = 0;
        windowFailures = 0;
    }
}
