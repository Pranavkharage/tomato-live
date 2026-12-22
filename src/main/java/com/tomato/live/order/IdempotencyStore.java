package com.tomato.live.order;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Remembers which Idempotency-Key created which order. The PRIMARY KEY (customer_id, idem_key)
 * plus INSERT ... ON CONFLICT DO NOTHING makes the "claim" atomic: of two simultaneous requests
 * with the same key exactly one inserts the row, the other waits for it and then sees a conflict.
 */
@Repository
public class IdempotencyStore {

    public record Entry(String requestHash, UUID orderId) {
    }

    private final JdbcTemplate jdbc;

    public IdempotencyStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @return true if this caller now owns the key, false if the key was already used. */
    public boolean claim(UUID customerId, String key, String requestHash) {
        return jdbc.update("INSERT INTO idempotency_keys (customer_id, idem_key, request_hash, created_at) "
                + "VALUES (?, ?, ?, now()) ON CONFLICT (customer_id, idem_key) DO NOTHING",
                customerId, key, requestHash) == 1;
    }

    public void attach(UUID customerId, String key, UUID orderId) {
        jdbc.update("UPDATE idempotency_keys SET order_id = ? WHERE customer_id = ? AND idem_key = ?",
                orderId, customerId, key);
    }

    public Optional<Entry> find(UUID customerId, String key) {
        List<Entry> rows = jdbc.query(
                "SELECT request_hash, order_id FROM idempotency_keys WHERE customer_id = ? AND idem_key = ?",
                (rs, i) -> new Entry(rs.getString("request_hash"), rs.getObject("order_id", UUID.class)),
                customerId, key);
        return rows.stream().findFirst();
    }
}
