package com.tomato.live.common;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The app's rate limits. They are deliberately placed only where abuse is cheap and normal use is rare:
 *  - order creation per customer (default 120 per minute, far above any real customer),
 *  - FAILED logins per email (10 in 10 minutes), which stops password guessing and saves BCrypt CPU.
 * Rider endpoints (location pings, offer polling, accept) are NOT limited: they are high-frequency by design.
 */
@Component
public class RateLimiters {

    public final SlidingWindowLimiter orderCreate;
    public final SlidingWindowLimiter loginFailures;

    public RateLimiters(@Value("${app.ratelimit.orders-per-minute:120}") int ordersPerMinute,
                        @Value("${app.ratelimit.login-failures:10}") int loginFailures,
                        @Value("${app.ratelimit.login-window-minutes:10}") int loginWindowMinutes) {
        this.orderCreate = new SlidingWindowLimiter(ordersPerMinute, 60_000L);
        this.loginFailures = new SlidingWindowLimiter(loginFailures, loginWindowMinutes * 60_000L);
    }

    @Scheduled(fixedDelay = 300_000)
    public void cleanup() {
        orderCreate.evictIdle();
        loginFailures.evictIdle();
    }
}
