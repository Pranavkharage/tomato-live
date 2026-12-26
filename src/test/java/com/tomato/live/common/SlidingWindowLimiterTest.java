package com.tomato.live.common;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class SlidingWindowLimiterTest {

    private final AtomicLong now = new AtomicLong(1_000_000L);
    private final SlidingWindowLimiter limiter = new SlidingWindowLimiter(3, 60_000, now::get);

    @Test
    void allowsUpToTheLimitThenRefusesUntilTheWindowPasses() {
        assertTrue(limiter.tryAcquire("a"));
        assertTrue(limiter.tryAcquire("a"));
        assertTrue(limiter.tryAcquire("a"));
        assertFalse(limiter.tryAcquire("a"));

        now.addAndGet(60_001);
        assertTrue(limiter.tryAcquire("a"));
    }

    @Test
    void keysAreIndependent() {
        for (int i = 0; i < 3; i++) {
            limiter.tryAcquire("a");
        }
        assertTrue(limiter.tryAcquire("b"));
    }

    @Test
    void failedLoginStyleUsageBlocksAfterTheLimitAndResetsOnSuccess() {
        assertFalse(limiter.isBlocked("mail"));
        limiter.record("mail");
        limiter.record("mail");
        assertFalse(limiter.isBlocked("mail"));
        limiter.record("mail");
        assertTrue(limiter.isBlocked("mail"));

        limiter.reset("mail"); // a successful login clears the counter
        assertFalse(limiter.isBlocked("mail"));
    }

    @Test
    void evictIdleForgetsOldKeys() {
        limiter.record("old");
        now.addAndGet(120_000);
        limiter.evictIdle();
        assertFalse(limiter.isBlocked("old"));
    }
}
