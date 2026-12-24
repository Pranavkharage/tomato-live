package com.tomato.live.support;

import com.tomato.live.order.OrderStatus;
import com.tomato.live.order.PaymentStatus;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** Everything support needs to know about one order, read straight from the database. */
public record OrderFacts(
        UUID orderId, UUID customerId, UUID restaurantId, UUID riderId,
        OrderStatus status, PaymentStatus paymentStatus, BigDecimal total, String cancelReason,
        Instant createdAt, Instant updatedAt,
        Double deliveryLat, Double deliveryLng, double pickupLat, double pickupLng) {

    public long minutesSincePlaced(Instant now) {
        return Math.max(0, Duration.between(createdAt, now).toMinutes());
    }

    /** updated_at changes on every status change and when a rider is assigned, so this is "time in the current stage". */
    public long minutesInStage(Instant now) {
        return Math.max(0, Duration.between(updatedAt, now).toMinutes());
    }

    public boolean terminal() {
        return status == OrderStatus.DELIVERED || status == OrderStatus.CANCELLED;
    }
}
