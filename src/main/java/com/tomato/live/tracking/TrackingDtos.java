package com.tomato.live.tracking;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomato.live.order.OrderStatus;
import java.time.Instant;

public final class TrackingDtos {

    private TrackingDtos() {
    }

    public record RiderPoint(double lat, double lng, @JsonProperty("updated_at") Instant updatedAt) {
    }

    /**
     * The JSON inside every SSE event (event name: snapshot, status or location).
     * Null fields are sent as explicit nulls so clients always see the same keys.
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record TrackingEvent(
            String type,
            @JsonProperty("order_id") String orderId,
            OrderStatus status,
            @JsonProperty("rider_id") String riderId,
            @JsonProperty("rider_location") RiderPoint riderLocation,
            @JsonProperty("eta_seconds") Long etaSeconds,
            @JsonProperty("eta_minutes") Long etaMinutes,
            Instant timestamp) {
    }
}
