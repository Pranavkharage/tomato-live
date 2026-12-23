package com.tomato.live.rider;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Latest known position of every rider, kept in memory.
 *
 * Why: riders ping every 5 seconds, so 100 riders means ~20 writes per second that nobody needs
 * to read back as history. One ConcurrentHashMap.put per ping (no database, no lock) is the cheapest
 * possible write, and "nearest riders" is a scan of a few hundred entries (microseconds).
 * Trade-off: a restart forgets positions until the next ping (at most 5 seconds), and it only
 * works with a single app instance (a second instance would need Redis GEO or similar).
 *
 * A rider whose last ping is older than the offline threshold (60 s by default) is treated as offline.
 */
@Component
public class RiderLocationStore {

    public record Location(double lat, double lng, long updatedAtMillis) {
    }

    public record Candidate(UUID riderId, double distanceKm) {
    }

    private static final long EVICT_AFTER_MILLIS = 15 * 60 * 1000L;

    private final ConcurrentHashMap<UUID, Location> latest = new ConcurrentHashMap<>();
    private final long offlineAfterMillis;
    private final LongSupplier clock;

    @Autowired
    public RiderLocationStore(@Value("${app.rider.offline-after-seconds:60}") long offlineAfterSeconds) {
        this(offlineAfterSeconds, System::currentTimeMillis);
    }

    RiderLocationStore(long offlineAfterSeconds, LongSupplier clock) {
        this.offlineAfterMillis = offlineAfterSeconds * 1000L;
        this.clock = clock;
    }

    public void update(UUID riderId, double lat, double lng) {
        latest.put(riderId, new Location(lat, lng, clock.getAsLong()));
    }

    public Optional<Location> get(UUID riderId) {
        return Optional.ofNullable(latest.get(riderId));
    }

    public boolean isOnline(Location location) {
        return clock.getAsLong() - location.updatedAtMillis() <= offlineAfterMillis;
    }

    public Set<UUID> onlineRiderIds() {
        long now = clock.getAsLong();
        Set<UUID> ids = ConcurrentHashMap.newKeySet();
        for (Map.Entry<UUID, Location> e : latest.entrySet()) {
            if (now - e.getValue().updatedAtMillis() <= offlineAfterMillis) {
                ids.add(e.getKey());
            }
        }
        return ids;
    }

    /** Online riders within radiusKm of the point, nearest first, at most `limit`. */
    public List<Candidate> nearest(double lat, double lng, double radiusKm, int limit) {
        long now = clock.getAsLong();
        List<Candidate> found = new ArrayList<>();
        for (Map.Entry<UUID, Location> e : latest.entrySet()) {
            Location l = e.getValue();
            if (now - l.updatedAtMillis() > offlineAfterMillis) {
                continue; // offline
            }
            double d = distanceKm(lat, lng, l.lat(), l.lng());
            if (d <= radiusKm) {
                found.add(new Candidate(e.getKey(), d));
            }
        }
        found.sort(Comparator.comparingDouble(Candidate::distanceKm));
        return found.size() > limit ? new ArrayList<>(found.subList(0, limit)) : found;
    }

    /** Housekeeping so memory cannot grow forever. */
    @Scheduled(fixedDelay = 60_000)
    public void evictStale() {
        long now = clock.getAsLong();
        latest.entrySet().removeIf(e -> now - e.getValue().updatedAtMillis() > EVICT_AFTER_MILLIS);
    }

    /** Great-circle (haversine) distance in kilometres. */
    public static double distanceKm(double lat1, double lng1, double lat2, double lng2) {
        double r = 6371.0088;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * r * Math.asin(Math.min(1.0, Math.sqrt(a)));
    }
}
