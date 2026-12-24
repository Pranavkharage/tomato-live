package com.tomato.live.dispatch;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Remembers which riders are KNOWN to have no live offers, so "any offers for me?" polls (the most frequent
 * request in the system) can be answered from memory instead of the database.
 *
 * Correctness rule: the only way a rider gains an offer is the dispatcher inserting one. The dispatcher calls
 * invalidate(rider) AFTER that insert has committed. A poll may only mark a rider "empty" if no invalidation
 * happened between the moment it started and the moment it finished (version check), so a freshly created offer
 * can never be hidden. As a safety net an "empty" mark also expires on its own after 10 seconds.
 * Offers disappearing (accepted, expired, cancelled) never needs invalidation: empty stays empty.
 */
@Component
public class OfferPollCache {

    private static final long EMPTY_TTL_MS = 10_000;

    /** version changes on every invalidation; emptySince == 0 means "not known to be empty". */
    private record State(long version, long emptySince) {
    }

    private final ConcurrentHashMap<UUID, State> states = new ConcurrentHashMap<>();
    private final LongSupplier clock;

    @Autowired
    public OfferPollCache() {
        this(System::currentTimeMillis);
    }

    OfferPollCache(LongSupplier clock) {
        this.clock = clock;
    }

    public boolean knownEmpty(UUID riderId) {
        State s = states.get(riderId);
        return s != null && s.emptySince() > 0 && clock.getAsLong() - s.emptySince() < EMPTY_TTL_MS;
    }

    /** Read this BEFORE querying the database and pass it to markEmpty afterwards. */
    public long version(UUID riderId) {
        State s = states.get(riderId);
        return s == null ? 0 : s.version();
    }

    public void markEmpty(UUID riderId, long versionSeenBeforeQuery) {
        states.compute(riderId, (k, current) -> {
            long v = current == null ? 0 : current.version();
            return v == versionSeenBeforeQuery ? new State(v, clock.getAsLong()) : current;
        });
    }

    public void invalidate(UUID riderId) {
        states.compute(riderId, (k, current) -> new State(current == null ? 1 : current.version() + 1, 0));
    }
}
