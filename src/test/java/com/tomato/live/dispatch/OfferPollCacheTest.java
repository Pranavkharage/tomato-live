package com.tomato.live.dispatch;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class OfferPollCacheTest {

    private final AtomicLong now = new AtomicLong(1_000_000L);
    private final OfferPollCache cache = new OfferPollCache(now::get);

    @Test
    void unknownRiderIsNotCachedSoTheDatabaseIsAsked() {
        assertFalse(cache.knownEmpty(UUID.randomUUID()));
    }

    @Test
    void emptyResultIsRememberedUntilAnOfferIsCreated() {
        UUID rider = UUID.randomUUID();
        cache.markEmpty(rider, cache.version(rider));
        assertTrue(cache.knownEmpty(rider));

        cache.invalidate(rider); // dispatcher committed an offer for this rider
        assertFalse(cache.knownEmpty(rider));
    }

    @Test
    void anOfferCreatedWhileAPollWasRunningIsNeverHidden() {
        UUID rider = UUID.randomUUID();
        long seen = cache.version(rider);   // the poll starts and reads the version
        cache.invalidate(rider);            // meanwhile the dispatcher commits an offer and invalidates
        cache.markEmpty(rider, seen);       // the poll finishes with its (now stale) "empty" answer

        assertFalse(cache.knownEmpty(rider), "stale empty result must not hide the new offer");
    }

    @Test
    void theEmptyMarkExpiresByItself() {
        UUID rider = UUID.randomUUID();
        cache.markEmpty(rider, cache.version(rider));
        now.addAndGet(10_001);
        assertFalse(cache.knownEmpty(rider));
    }
}
