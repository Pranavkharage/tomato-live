package com.tomato.live.dispatch;

import com.tomato.live.rider.RiderDtos.OfferView;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * All the SQL for offers and rider slots. Every state change is ONE conditional statement
 * (UPDATE ... WHERE <expected state>), so concurrent requests cannot both succeed.
 * Times use the database clock (now()) everywhere, so app/database clock drift cannot matter.
 */
@Repository
public class OfferStore {

    public record PendingOrder(UUID orderId, double pickupLat, double pickupLng, long waitedSeconds) {
    }

    public record OfferRow(UUID id, UUID orderId, UUID riderId, String status) {
    }

    /** Mutable on purpose: the dispatcher updates `pending` locally while it hands out offers in one pass. */
    public static final class RiderSlots {
        final int capacity;
        final int active;
        int pending;

        RiderSlots(int capacity, int active, int pending) {
            this.capacity = capacity;
            this.active = active;
            this.pending = pending;
        }

        boolean hasFreeSlot() {
            return active + pending < capacity;
        }
    }

    private final JdbcTemplate jdbc;

    public OfferStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------ dispatch side

    /** Offers whose 30 seconds are over become EXPIRED (so the order can go to the next rider). */
    public int expireDue() {
        return jdbc.update("UPDATE offers SET status = 'EXPIRED', responded_at = now() "
                + "WHERE status = 'PENDING' AND expires_at <= now()");
    }

    /**
     * READY orders without a rider and without a live offer, oldest first.
     * FOR UPDATE SKIP LOCKED: if two dispatchers run at once, each gets different orders, never the same one.
     */
    public List<PendingOrder> lockOrdersNeedingOffer(int limit, int maxAgeMinutes) {
        return jdbc.query("SELECT o.id AS order_id, r.lat, r.lng, "
                + "CAST(EXTRACT(EPOCH FROM (now() - o.updated_at)) AS bigint) AS waited "
                + "FROM orders o JOIN restaurant_profiles r ON r.user_id = o.restaurant_id "
                + "WHERE o.status = 'READY' AND o.rider_id IS NULL "
                + "AND o.updated_at > now() - (CAST(? AS integer) * interval '1 minute') "
                + "AND NOT EXISTS (SELECT 1 FROM offers f WHERE f.order_id = o.id AND f.status = 'PENDING') "
                + "ORDER BY o.updated_at ASC LIMIT ? "
                + "FOR UPDATE OF o SKIP LOCKED",
                (rs, i) -> new PendingOrder(rs.getObject("order_id", UUID.class),
                        rs.getDouble("lat"), rs.getDouble("lng"), Math.max(0L, rs.getLong("waited"))),
                maxAgeMinutes, limit);
    }

    public Map<UUID, RiderSlots> loadSlots(Collection<UUID> riderIds) {
        if (riderIds.isEmpty()) {
            return new HashMap<>();
        }
        String sql = "SELECT rp.user_id, rp.capacity, rp.active_orders, "
                + "(SELECT count(*) FROM offers f WHERE f.rider_id = rp.user_id AND f.status = 'PENDING') AS pending "
                + "FROM rider_profiles rp WHERE rp.user_id IN (" + placeholders(riderIds.size()) + ")";
        return jdbc.query(sql, rs -> {
            Map<UUID, RiderSlots> map = new HashMap<>();
            while (rs.next()) {
                map.put(rs.getObject("user_id", UUID.class),
                        new RiderSlots(rs.getInt("capacity"), rs.getInt("active_orders"), rs.getInt("pending")));
            }
            return map;
        }, riderIds.toArray());
    }

    /** Which riders were already offered each order (a rider is never offered the same order twice). */
    public Map<UUID, Set<UUID>> loadOfferedRiders(Collection<UUID> orderIds) {
        if (orderIds.isEmpty()) {
            return new HashMap<>();
        }
        String sql = "SELECT order_id, rider_id FROM offers WHERE order_id IN (" + placeholders(orderIds.size()) + ")";
        return jdbc.query(sql, rs -> {
            Map<UUID, Set<UUID>> map = new HashMap<>();
            while (rs.next()) {
                map.computeIfAbsent(rs.getObject("order_id", UUID.class), k -> new HashSet<>())
                        .add(rs.getObject("rider_id", UUID.class));
            }
            return map;
        }, orderIds.toArray());
    }

    /**
     * @return true if the offer was created. The partial unique index "one PENDING offer per order" and the
     * unique (order, rider) index turn any race into a harmless no-op (ON CONFLICT DO NOTHING).
     */
    public boolean createOffer(UUID orderId, UUID riderId, int ttlSeconds) {
        return jdbc.update("INSERT INTO offers (id, order_id, rider_id, status, created_at, expires_at) "
                + "VALUES (?, ?, ?, 'PENDING', now(), now() + (CAST(? AS integer) * interval '1 second')) "
                + "ON CONFLICT DO NOTHING",
                UUID.randomUUID(), orderId, riderId, ttlSeconds) == 1;
    }

    /** READY orders still waiting for a rider (same age limit the dispatcher uses). */
    public int countWaitingOrders(int maxAgeMinutes) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM orders WHERE status = 'READY' AND rider_id IS NULL "
                + "AND updated_at > now() - (CAST(? AS integer) * interval '1 minute')", Integer.class, maxAgeMinutes);
        return n == null ? 0 : n;
    }

    public int countPendingOffers() {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM offers WHERE status = 'PENDING'", Integer.class);
        return n == null ? 0 : n;
    }

    public boolean anyPending() {
        Boolean exists = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM offers WHERE status = 'PENDING')", Boolean.class);
        return Boolean.TRUE.equals(exists);
    }

    // ------------------------------------------------------------ rider side

    public List<OfferView> pendingForRider(UUID riderId) {
        return jdbc.query("SELECT f.id, f.order_id, f.expires_at, r.lat, r.lng "
                + "FROM offers f JOIN orders o ON o.id = f.order_id "
                + "JOIN restaurant_profiles r ON r.user_id = o.restaurant_id "
                + "WHERE f.rider_id = ? AND f.status = 'PENDING' AND f.expires_at > now() "
                + "ORDER BY f.created_at",
                (rs, i) -> new OfferView(
                        rs.getObject("id", UUID.class).toString(),
                        rs.getObject("order_id", UUID.class).toString(),
                        rs.getObject("expires_at", OffsetDateTime.class).toInstant(),
                        rs.getDouble("lat"), rs.getDouble("lng")),
                riderId);
    }

    /** Step 1 of accepting: PENDING and not past its deadline -> ACCEPTED. Returns the order id. */
    public Optional<UUID> markAccepted(UUID offerId, UUID riderId) {
        List<UUID> rows = jdbc.query("UPDATE offers SET status = 'ACCEPTED', responded_at = now() "
                + "WHERE id = ? AND rider_id = ? AND status = 'PENDING' AND expires_at > now() "
                + "RETURNING order_id",
                (rs, i) -> rs.getObject("order_id", UUID.class), offerId, riderId);
        return rows.stream().findFirst();
    }

    public Optional<UUID> markDeclined(UUID offerId, UUID riderId) {
        List<UUID> rows = jdbc.query("UPDATE offers SET status = 'DECLINED', responded_at = now() "
                + "WHERE id = ? AND rider_id = ? AND status = 'PENDING' "
                + "RETURNING order_id",
                (rs, i) -> rs.getObject("order_id", UUID.class), offerId, riderId);
        return rows.stream().findFirst();
    }

    public Optional<OfferRow> find(UUID offerId) {
        List<OfferRow> rows = jdbc.query("SELECT id, order_id, rider_id, status FROM offers WHERE id = ?",
                (rs, i) -> new OfferRow(rs.getObject("id", UUID.class), rs.getObject("order_id", UUID.class),
                        rs.getObject("rider_id", UUID.class), rs.getString("status")),
                offerId);
        return rows.stream().findFirst();
    }

    /** Step 2 of accepting: give the order to this rider, only if it is still READY and nobody has it. */
    public boolean claimOrder(UUID orderId, UUID riderId) {
        return jdbc.update("UPDATE orders SET rider_id = ?, updated_at = now() "
                + "WHERE id = ? AND status = 'READY' AND rider_id IS NULL", riderId, orderId) == 1;
    }

    /** Step 3 of accepting: take one slot, only if the rider still has room (never above capacity). */
    public boolean reserveSlot(UUID riderId) {
        return jdbc.update("UPDATE rider_profiles SET active_orders = active_orders + 1 "
                + "WHERE user_id = ? AND active_orders < capacity", riderId) == 1;
    }

    public void releaseSlot(UUID riderId) {
        jdbc.update("UPDATE rider_profiles SET active_orders = active_orders - 1 "
                + "WHERE user_id = ? AND active_orders > 0", riderId);
    }

    // ------------------------------------------------------------ order side

    public int cancelPendingOffers(UUID orderId) {
        return jdbc.update("UPDATE offers SET status = 'CANCELLED', responded_at = now() "
                + "WHERE order_id = ? AND status = 'PENDING'", orderId);
    }

    public boolean hasPendingOffer(UUID orderId, UUID riderId) {
        Boolean exists = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM offers WHERE order_id = ? "
                + "AND rider_id = ? AND status = 'PENDING' AND expires_at > now())", Boolean.class, orderId, riderId);
        return Boolean.TRUE.equals(exists);
    }

    /** The rider currently assigned (read AFTER our own update of the order row, so it cannot change under us). */
    public UUID currentRider(UUID orderId) {
        List<UUID> rows = jdbc.query("SELECT rider_id FROM orders WHERE id = ?",
                (rs, i) -> rs.getObject("rider_id", UUID.class), orderId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private static String placeholders(int n) {
        return String.join(",", Collections.nCopies(n, "?"));
    }
}
