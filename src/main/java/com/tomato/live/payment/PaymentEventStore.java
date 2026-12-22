package com.tomato.live.payment;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Remembers processed webhook event ids so a re-delivered event is never applied twice. */
@Repository
public class PaymentEventStore {

    private final JdbcTemplate jdbc;

    public PaymentEventStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @return true if this is the first time we see the event id (and we now own it). */
    public boolean claim(String eventId, UUID orderId, String type) {
        return jdbc.update("INSERT INTO payment_events (event_id, order_id, type, received_at) "
                + "VALUES (?, ?, ?, now()) ON CONFLICT (event_id) DO NOTHING", eventId, orderId, type) == 1;
    }
}
