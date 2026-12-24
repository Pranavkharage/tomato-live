package com.tomato.live.support;

import com.tomato.live.order.OrderStatus;
import com.tomato.live.order.PaymentStatus;
import com.tomato.live.rider.RiderLocationStore;
import com.tomato.live.tracking.EtaCalculator;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Reads real order data for support and turns it into the answers the AI's tools return. */
@Service
public class SupportDataService {

    public record RiderState(boolean assigned, boolean online, Double lat, Double lng,
                             Long secondsSincePing, Long etaSeconds) {
    }

    private static final String SELECT = "SELECT o.id, o.customer_id, o.restaurant_id, o.rider_id, o.status, "
            + "o.payment_status, o.total, o.cancel_reason, o.created_at, o.updated_at, o.delivery_lat, o.delivery_lng, "
            + "r.lat AS plat, r.lng AS plng FROM orders o JOIN restaurant_profiles r ON r.user_id = o.restaurant_id ";

    private final JdbcTemplate jdbc;
    private final RiderLocationStore locations;
    private final double speedKmh;

    public SupportDataService(JdbcTemplate jdbc, RiderLocationStore locations,
                              @Value("${app.tracking.speed-kmh:20}") double speedKmh) {
        this.jdbc = jdbc;
        this.locations = locations;
        this.speedKmh = speedKmh;
    }

    public Optional<OrderFacts> load(UUID orderId) {
        return jdbc.query(SELECT + "WHERE o.id = ?", (rs, i) -> map(rs), orderId).stream().findFirst();
    }

    /** Orders that are not finished yet, oldest activity first (for the ops view). */
    public List<OrderFacts> loadActive(int limit) {
        return jdbc.query(SELECT + "WHERE o.status NOT IN ('DELIVERED', 'CANCELLED') ORDER BY o.updated_at ASC LIMIT ?",
                (rs, i) -> map(rs), limit);
    }

    /** The customer's most recent unfinished order, or their most recent order if all are finished. */
    public Optional<UUID> latestOrderOf(UUID customerId) {
        return jdbc.query("SELECT id FROM orders WHERE customer_id = ? "
                        + "ORDER BY (status NOT IN ('DELIVERED', 'CANCELLED')) DESC, created_at DESC LIMIT 1",
                (rs, i) -> rs.getObject("id", UUID.class), customerId).stream().findFirst();
    }

    public RiderState riderState(OrderFacts f) {
        if (f.riderId() == null) {
            return new RiderState(false, false, null, null, null, null);
        }
        Optional<RiderLocationStore.Location> loc = locations.get(f.riderId());
        if (loc.isEmpty()) {
            return new RiderState(true, false, null, null, null, null);
        }
        RiderLocationStore.Location l = loc.get();
        boolean online = locations.isOnline(l);
        long secondsAgo = Math.max(0, (System.currentTimeMillis() - l.updatedAtMillis()) / 1000);
        Long eta = EtaCalculator.etaSeconds(f.status(), l.lat(), l.lng(), f.pickupLat(), f.pickupLng(),
                f.deliveryLat(), f.deliveryLng(), speedKmh);
        return new RiderState(true, online, l.lat(), l.lng(), secondsAgo, eta);
    }

    public DelayAnalyzer.Analysis analyze(OrderFacts f, RiderState rider) {
        return DelayAnalyzer.analyze(f.status(), f.paymentStatus(), rider.assigned(), rider.online(),
                f.minutesInStage(Instant.now()), rider.etaSeconds());
    }

    // ------------------------------------------------------------------ what the AI's tools return

    public Map<String, Object> orderStatusTool(OrderFacts f, RiderState rider) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("order_id", f.orderId().toString());
        m.put("status", f.status().name());
        m.put("payment_status", f.paymentStatus().name());
        m.put("total", f.total());
        m.put("minutes_since_placed", f.minutesSincePlaced(Instant.now()));
        m.put("minutes_in_current_status", f.minutesInStage(Instant.now()));
        m.put("rider_assigned", rider.assigned());
        if (f.cancelReason() != null) {
            m.put("cancel_reason", f.cancelReason());
        }
        return m;
    }

    public Map<String, Object> riderLocationTool(OrderFacts f, RiderState rider) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("rider_assigned", rider.assigned());
        if (!rider.assigned()) {
            m.put("note", "No rider has been assigned to this order yet.");
            return m;
        }
        m.put("rider_online", rider.online());
        if (rider.lat() != null) {
            m.put("latitude", rider.lat());
            m.put("longitude", rider.lng());
            m.put("seconds_since_last_location_update", rider.secondsSincePing());
        } else {
            m.put("note", "The rider has not shared a location.");
        }
        if (rider.etaSeconds() != null && !f.terminal()) {
            m.put("eta_seconds", rider.etaSeconds());
            m.put("eta_minutes", Math.max(1, (rider.etaSeconds() + 59) / 60));
        }
        return m;
    }

    public Map<String, Object> delayTool(DelayAnalyzer.Analysis a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("is_late", a.late());
        m.put("reason_code", a.reason().name());
        m.put("explanation", a.explanation());
        return m;
    }

    private static OrderFacts map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new OrderFacts(
                rs.getObject("id", UUID.class), rs.getObject("customer_id", UUID.class),
                rs.getObject("restaurant_id", UUID.class), rs.getObject("rider_id", UUID.class),
                OrderStatus.valueOf(rs.getString("status")), PaymentStatus.valueOf(rs.getString("payment_status")),
                rs.getBigDecimal("total"), rs.getString("cancel_reason"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
                rs.getObject("delivery_lat", Double.class), rs.getObject("delivery_lng", Double.class),
                rs.getDouble("plat"), rs.getDouble("plng"));
    }
}
