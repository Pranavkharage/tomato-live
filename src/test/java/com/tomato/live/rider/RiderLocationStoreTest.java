package com.tomato.live.rider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class RiderLocationStoreTest {

    private final AtomicLong now = new AtomicLong(1_000_000L);
    private final RiderLocationStore store = new RiderLocationStore(60, now::get);

    @Test
    void riderIsOnlineUntilSixtySecondsOfSilence() {
        UUID rider = UUID.randomUUID();
        store.update(rider, 18.52, 73.85);

        now.addAndGet(59_000);
        assertTrue(store.isOnline(store.get(rider).orElseThrow()));
        assertTrue(store.onlineRiderIds().contains(rider));

        now.addAndGet(2_000); // 61 s since the last ping
        assertFalse(store.isOnline(store.get(rider).orElseThrow()));
        assertFalse(store.onlineRiderIds().contains(rider));
    }

    @Test
    void nearestReturnsClosestFirstAndRespectsRadius() {
        UUID near = UUID.randomUUID();
        UUID mid = UUID.randomUUID();
        UUID far = UUID.randomUUID();
        store.update(near, 18.5205, 73.8505);  // ~60 m away
        store.update(mid, 18.5500, 73.8500);   // ~3.3 km away
        store.update(far, 19.0760, 72.8777);   // Mumbai, ~120 km away

        List<RiderLocationStore.Candidate> found = store.nearest(18.52, 73.85, 10, 10);

        assertEquals(2, found.size());
        assertEquals(near, found.get(0).riderId());
        assertEquals(mid, found.get(1).riderId());
    }

    @Test
    void offlineRidersAreNeverCandidates() {
        UUID rider = UUID.randomUUID();
        store.update(rider, 18.52, 73.85);
        now.addAndGet(120_000);

        assertTrue(store.nearest(18.52, 73.85, 10, 10).isEmpty());
    }

    @Test
    void newPingReplacesOldPositionAndBringsRiderBackOnline() {
        UUID rider = UUID.randomUUID();
        store.update(rider, 18.52, 73.85);
        now.addAndGet(120_000);
        store.update(rider, 18.60, 73.90);

        assertEquals(1, store.nearest(18.60, 73.90, 1, 10).size());
    }

    @Test
    void limitCapsTheNumberOfCandidates() {
        for (int i = 0; i < 10; i++) {
            store.update(UUID.randomUUID(), 18.52 + i * 0.001, 73.85);
        }
        assertEquals(3, store.nearest(18.52, 73.85, 10, 3).size());
    }

    @Test
    void haversineDistanceIsSane() {
        // Pune to Mumbai is roughly 120 km as the crow flies
        double km = RiderLocationStore.distanceKm(18.5204, 73.8567, 19.0760, 72.8777);
        assertTrue(km > 110 && km < 130, "got " + km);
        assertEquals(0.0, RiderLocationStore.distanceKm(18.5, 73.8, 18.5, 73.8), 1e-9);
    }
}
