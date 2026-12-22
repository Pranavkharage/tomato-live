package com.tomato.live.payment;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.util.UUID;

public final class PaymentDtos {

    private PaymentDtos() {
    }

    public record WebhookData(@JsonProperty("order_id") UUID orderId, BigDecimal amount) {
    }

    public record WebhookEvent(String id, String type, WebhookData data) {
    }

    /** result: processed | duplicate | already_paid | ignored */
    public record WebhookResult(boolean received, String result) {
    }
}
