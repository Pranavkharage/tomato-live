package com.tomato.live.eval;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Request/response shapes for POST /api/eval/actors. Field names are fixed by
 * the contest brief.
 */
public final class EvalDtos {

    private EvalDtos() {
    }

    public record Near(
            @NotNull
            @DecimalMin("-90")
            @DecimalMax("90") Double lat,
            @NotNull
            @DecimalMin("-180")
            @DecimalMax("180") Double lng) {

    }

    public record EvalActorsRequest(
            @Min(0)
            @Max(1000) Integer riders,
            @Min(0)
            @Max(1000) Integer restaurants,
            @Min(0)
            @Max(1000) Integer customers,
            @Valid Near near,
            @JsonProperty("rider_capacity")
            @Min(1)
            @Max(10) Integer riderCapacity) {

    }

    public record RiderActor(String id, String token, int capacity) {

    }

    /**
     * lat/lng are extra fields: where the restaurant is (pickup point).
     */
    public record RestaurantActor(String id, String token, double lat, double lng) {

    }

    public record CustomerActor(String id, String token) {

    }

    public record EvalActorsResponse(List<RiderActor> riders,
            List<RestaurantActor> restaurants,
            List<CustomerActor> customers) {

    }
}
