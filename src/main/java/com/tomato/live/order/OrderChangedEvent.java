package com.tomato.live.order;

import java.util.UUID;

/** Published after anything about an order changed that a customer watching live should see. */
public record OrderChangedEvent(UUID orderId) {
}
