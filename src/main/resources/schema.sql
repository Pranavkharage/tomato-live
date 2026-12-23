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

-- ---------- Day 3: dispatch ----------
-- How many orders a rider is carrying right now. The CHECK is a second line of defence:
-- even a bug in the code could not push a rider above capacity.
ALTER TABLE rider_profiles
    ADD COLUMN IF NOT EXISTS active_orders INT NOT NULL DEFAULT 0
    CHECK (active_orders >= 0 AND active_orders <= capacity);

CREATE TABLE IF NOT EXISTS offers (
    id           UUID PRIMARY KEY,
    order_id     UUID        NOT NULL REFERENCES orders (id),
    rider_id     UUID        NOT NULL REFERENCES users (id),
    status       VARCHAR(20) NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL,
    expires_at   TIMESTAMPTZ NOT NULL,
    responded_at TIMESTAMPTZ
);
-- At most ONE live offer per order, and a rider is never offered the same order twice.
CREATE UNIQUE INDEX IF NOT EXISTS uq_offers_one_pending_per_order ON offers (order_id) WHERE status = 'PENDING';
CREATE UNIQUE INDEX IF NOT EXISTS uq_offers_order_rider ON offers (order_id, rider_id);
CREATE INDEX IF NOT EXISTS idx_offers_rider_pending ON offers (rider_id) WHERE status = 'PENDING';
CREATE INDEX IF NOT EXISTS idx_offers_pending_expiry ON offers (expires_at) WHERE status = 'PENDING';
CREATE INDEX IF NOT EXISTS idx_orders_dispatch ON orders (updated_at) WHERE status = 'READY' AND rider_id IS NULL;
