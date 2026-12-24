package com.tomato.live.support;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.tomato.live.common.ApiException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class AskRateLimiterTest {

    private final AtomicLong now = new AtomicLong(1_000_000L);
    private final AskRateLimiter limiter = new AskRateLimiter(3, now::get);

    @Test
    void blocksTheFourthQuestionInAMinuteAndAllowsItLater() {
        UUID user = UUID.randomUUID();
        for (int i = 0; i < 3; i++) {
            assertDoesNotThrow(() -> limiter.check(user));
        }
        ApiException ex = assertThrows(ApiException.class, () -> limiter.check(user));
        assertEquals("RATE_LIMITED", ex.getCode());

        now.addAndGet(61_000);
        assertDoesNotThrow(() -> limiter.check(user));
    }

    @Test
    void eachUserHasTheirOwnAllowance() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        for (int i = 0; i < 3; i++) {
            limiter.check(a);
        }
        assertDoesNotThrow(() -> limiter.check(b));
    }
}
