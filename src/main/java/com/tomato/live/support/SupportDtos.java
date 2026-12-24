package com.tomato.live.support;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.order.PaymentStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class SupportDtos {

    private SupportDtos() {
    }

    public record AskRequest(
            @JsonProperty("order_id") @JsonAlias("orderId")
            @Schema(description = "Optional for customers: defaults to your most recent order") UUID orderId,
            @NotBlank @Size(max = 500) @JsonAlias({"message", "q"})
            @Schema(example = "Where is my order?") String question) {
    }

    /**
     * status, payment_status, eta_seconds, is_late and delay_reason come from the database and are always exact.
     * Only "answer" is phrased by the AI (source = "llm") or by a template (source = "fallback", with fallback_reason
     * NOT_CONFIGURED, AI_BUSY or AI_UNAVAILABLE).
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record AskResponse(
            String answer,
            @JsonProperty("order_id") String orderId,
            OrderStatus status,
            @JsonProperty("payment_status") PaymentStatus paymentStatus,
            @JsonProperty("eta_seconds") Long etaSeconds,
            @JsonProperty("is_late") boolean late,
            @JsonProperty("delay_reason") String delayReason,
            @JsonProperty("delay_explanation") String delayExplanation,
            @JsonProperty("tools_used") List<String> toolsUsed,
            String source,
            @JsonProperty("fallback_reason") String fallbackReason) {
    }

    public record LateOrder(
            @JsonProperty("order_id") String orderId,
            OrderStatus status,
            String reason,
            String explanation,
            @JsonProperty("minutes_in_status") long minutesInStatus) {
    }

    public record DelaysResponse(
            @JsonProperty("active_orders") int activeOrders,
            @JsonProperty("late_orders") List<LateOrder> lateOrders,
            @JsonProperty("counts_by_reason") Map<String, Long> countsByReason) {
    }
}
