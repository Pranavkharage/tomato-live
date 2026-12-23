package com.tomato.live.order;

import java.util.UUID;

/** "Something happened that dispatch should look at now" (order became READY, offer declined, slot freed). */
public record OrderReadyEvent(UUID orderId) {
}
