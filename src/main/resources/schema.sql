-- Idempotent: safe to run on every start.
CREATE TABLE IF NOT EXISTS users (
    id            UUID PRIMARY KEY,
    email         VARCHAR(255) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    name          VARCHAR(120) NOT NULL,
    role          VARCHAR(20)  NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL
);

CREATE TABLE IF NOT EXISTS rider_profiles (
    user_id  UUID PRIMARY KEY REFERENCES users (id),
    capacity INT NOT NULL CHECK (capacity > 0)
);

CREATE TABLE IF NOT EXISTS restaurant_profiles (
    user_id UUID PRIMARY KEY REFERENCES users (id),
    name    VARCHAR(120)     NOT NULL,
    lat     DOUBLE PRECISION NOT NULL,
    lng     DOUBLE PRECISION NOT NULL
);

-- ---------- Day 2: orders, idempotency, payments ----------
CREATE TABLE IF NOT EXISTS orders (
    id             UUID PRIMARY KEY,
    customer_id    UUID           NOT NULL REFERENCES users (id),
    restaurant_id  UUID           NOT NULL REFERENCES users (id),
    rider_id       UUID           REFERENCES users (id),
    status         VARCHAR(20)    NOT NULL,
    payment_status VARCHAR(20)    NOT NULL,
    total          NUMERIC(12, 2) NOT NULL,
    delivery_lat   DOUBLE PRECISION,
    delivery_lng   DOUBLE PRECISION,
    cancel_reason  VARCHAR(200),
    created_at     TIMESTAMPTZ    NOT NULL,
    updated_at     TIMESTAMPTZ    NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_orders_customer   ON orders (customer_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_orders_restaurant ON orders (restaurant_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_orders_rider      ON orders (rider_id);
CREATE INDEX IF NOT EXISTS idx_orders_status     ON orders (status);

CREATE TABLE IF NOT EXISTS order_items (
    id         UUID PRIMARY KEY,
    order_id   UUID           NOT NULL REFERENCES orders (id),
    name       VARCHAR(120)   NOT NULL,
    quantity   INT            NOT NULL CHECK (quantity > 0),
    unit_price NUMERIC(10, 2) NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_order_items_order ON order_items (order_id);

CREATE TABLE IF NOT EXISTS idempotency_keys (
    customer_id  UUID         NOT NULL REFERENCES users (id),
    idem_key     VARCHAR(100) NOT NULL,
    request_hash VARCHAR(64)  NOT NULL,
    order_id     UUID         REFERENCES orders (id),
    created_at   TIMESTAMPTZ  NOT NULL,
    PRIMARY KEY (customer_id, idem_key)
);

CREATE TABLE IF NOT EXISTS payment_events (
    event_id    VARCHAR(100) PRIMARY KEY,
    order_id    UUID         NOT NULL,
    type        VARCHAR(60)  NOT NULL,
    received_at TIMESTAMPTZ  NOT NULL
);
