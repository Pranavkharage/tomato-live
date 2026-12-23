package com.tomato.live.rider;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;

public final class RiderDtos {

    private RiderDtos() {
    }

    public record LocationRequest(
            @NotNull @DecimalMin("-90") @DecimalMax("90") @JsonAlias("latitude") @Schema(example = "18.5204") Double lat,
            @NotNull @DecimalMin("-180") @DecimalMax("180") @JsonAlias({"lon", "longitude"}) @Schema(example = "73.8567") Double lng) {
    }

    public record LocationView(double lat, double lng, Instant updatedAt, boolean online) {
    }

    public record OfferView(
            @JsonProperty("offer_id") String offerId,
            @JsonProperty("order_id") String orderId,
            @JsonProperty("expires_at") Instant expiresAt,
            @JsonProperty("pickup_lat") Double pickupLat,
            @JsonProperty("pickup_lng") Double pickupLng) {
    }

    public record OffersResponse(List<OfferView> offers) {
    }

    public record OfferActionResponse(
            @JsonProperty("offer_id") String offerId,
            @JsonProperty("order_id") String orderId,
            String status) {
    }
}
