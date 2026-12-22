# Architecture

> Day 2 draft. Sections marked TODO are filled in as each module is built.

## Overview
One deployable Spring Boot app with clear modules:

```
com.tomato.live
├── config/      security, OpenAPI, admin seeding
├── common/      single error format (ApiError), global exception handler
├── auth/        users, roles, JWT
├── eval/        test hook (feature-flagged)
├── order/       orders, state machine, idempotency
├── payment/     signed webhook verification + processing
├── rider/       rider profile (capacity); location + offers (TODO)
├── restaurant/  restaurant profile
├── dispatch/    TODO: async worker, atomic claims
├── tracking/    TODO: SSE + ETA
└── support/     TODO: AI support with tool calls
```

## Data model
- `users(id, email, password_hash, name, role, created_at)`
- `rider_profiles(user_id, capacity)`, `restaurant_profiles(user_id, name, lat, lng)`
- `orders(id, customer_id, restaurant_id, rider_id, status, payment_status, total, delivery_lat, delivery_lng, ...)`
- `order_items(id, order_id, name, quantity, unit_price)`
- `idempotency_keys(customer_id, idem_key, request_hash, order_id)` PK (customer_id, idem_key)
- `payment_events(event_id PK, order_id, type, received_at)`

## Idempotent order creation
`POST /api/orders` first runs `INSERT ... ON CONFLICT (customer_id, idem_key) DO NOTHING` in the same
transaction that creates the order.
- Inserted 1 row: this request owns the key, so it creates the order and stores its id on the key row.
- Inserted 0 rows: the key was already used. Postgres makes a concurrent duplicate WAIT for the first
  transaction to finish, so it then reads the finished row. Same request hash returns the same order;
  a different body returns 422.
- If the first request fails and rolls back, the key row disappears and a retry can succeed.
This is race-safe without application locks: the primary key is the lock.

## State machine
Legal moves live in one class (`OrderStateMachine`). A change is applied with a single
compare-and-set statement: `UPDATE orders SET status = :to WHERE id = :id AND status = :from`.
If another request already moved the order, 0 rows change and the caller gets 409. Checks run in this
order so errors are predictable: order exists, caller belongs to the order (403), the move is legal (409),
the caller's role may make that move (403), business rules such as payment and rider assigned (409).

## Payments
- Signature: HMAC-SHA256 over `"<t>.<raw body bytes>"`, compared in constant time. The raw bytes are
  used because re-serialising JSON would change the signature. Verification happens before parsing.
- Replay: timestamps more than 5 minutes old are rejected, and each event id is stored once
  (`payment_events` primary key), so a re-delivered event is acknowledged (200 `duplicate`) but never applied twice.
- Success applies `PENDING -> PAID` and `PLACED -> ACCEPTED` in one conditional update.
- The paid `amount` must equal the order total (422 otherwise).

## Decisions and trade-offs
- **PostgreSQL**: atomic updates, unique constraints and row locks are what the no-double-assignment guarantee relies on.
- **Stateless JWT auth**: roles live in the token, so authorization needs no DB lookup.
- **One error shape** for every failure, including 401/403 from Spring Security filters.
- **Plain `schema.sql`** instead of a migration tool: fewer moving parts for a 5-day build (no versioned migrations).
- **Payment auto-accepts the order**: the brief says an order is accepted only after payment succeeds, so success moves
  PLACED to ACCEPTED itself. Trade-off: the restaurant cannot decline before accepting except by cancelling.
- **Duplicate webhook returns 200**: providers retry deliveries, so acknowledging a known event id is safer than an error.
- **Cancelling a paid order** does not refund (no refund flow in scope).

## TODO
Dispatch concurrency, location scaling and realtime tracking are documented here once built.
