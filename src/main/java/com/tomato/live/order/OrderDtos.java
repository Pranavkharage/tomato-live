package com.tomato.live.order;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class OrderDtos {

    private OrderDtos() {
    }

    // ---------- requests (snake_case is the documented form; camelCase aliases are also accepted) ----------

    public record Location(
            @NotNull @DecimalMin("-90") @DecimalMax("90") @JsonAlias("latitude") @Schema(example = "18.5204") Double lat,
            @NotNull @DecimalMin("-180") @DecimalMax("180") @JsonAlias({"lon", "longitude"}) @Schema(example = "73.8567") Double lng) {
    }

    public record ItemRequest(
            @Size(max = 120) @JsonAlias({"item", "item_name", "itemName"}) @Schema(example = "Margherita Pizza") String name,
            @Min(1) @Max(100) @JsonAlias("qty") @Schema(example = "2", description = "Defaults to 1") Integer quantity,
            @NotNull @DecimalMin("0.00") @Digits(integer = 8, fraction = 2)
            @JsonProperty("unit_price") @JsonAlias({"unitPrice", "price"}) @Schema(example = "199.00") BigDecimal unitPrice) {
    }

    public record CreateOrderRequest(
            @NotNull @JsonProperty("restaurant_id") @JsonAlias("restaurantId") UUID restaurantId,
            @NotEmpty @Size(max = 50) List<@Valid ItemRequest> items,
            @Valid @JsonAlias({"delivery_location", "deliveryLocation", "dropoff", "customer_location", "location"})
            Location delivery,
            @JsonProperty("delivery_lat") @DecimalMin("-90") @DecimalMax("90") Double deliveryLat,
            @JsonProperty("delivery_lng") @DecimalMin("-180") @DecimalMax("180") Double deliveryLng) {
    }

    public record StatusRequest(
            @NotBlank @Schema(example = "READY", description = "PLACED, ACCEPTED, READY, PICKED_UP, DELIVERED or CANCELLED") String status,
            @Size(max = 200) @Schema(description = "Optional, used when cancelling") String reason) {
    }

    // ---------- responses ----------

    public record ItemResponse(String name, int quantity, BigDecimal unitPrice) {
    }

    public record DeliveryResponse(Double lat, Double lng) {
    }

    public record OrderResponse(
            String id,
            OrderStatus status,
            PaymentStatus paymentStatus,
            BigDecimal total,
            String customerId,
            String restaurantId,
            String riderId,
            DeliveryResponse delivery,
            List<ItemResponse> items,
            String cancelReason,
            Instant createdAt,
            Instant updatedAt) {

        /** Call inside a transaction: reads the lazy items collection. */
        public static OrderResponse from(CustomerOrder o) {
            DeliveryResponse delivery = (o.getDeliveryLat() == null || o.getDeliveryLng() == null)
                    ? null : new DeliveryResponse(o.getDeliveryLat(), o.getDeliveryLng());
            return new OrderResponse(
                    o.getId().toString(),
                    o.getStatus(),
                    o.getPaymentStatus(),
                    o.getTotal(),
                    o.getCustomerId().toString(),
                    o.getRestaurantId().toString(),
                    o.getRiderId() == null ? null : o.getRiderId().toString(),
                    delivery,
                    o.getItems().stream()
                            .map(i -> new ItemResponse(i.getName(), i.getQuantity(), i.getUnitPrice())).toList(),
                    o.getCancelReason(),
                    o.getCreatedAt(),
                    o.getUpdatedAt());
        }
    }
}
