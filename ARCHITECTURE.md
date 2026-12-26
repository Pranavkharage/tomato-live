# Architecture

> Final-structure draft. Sections marked TODO are filled in as each module is built.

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
├── rider/       rider profile, in-memory location store, rider endpoints
├── restaurant/  restaurant profile
├── dispatch/    background worker, offer SQL, atomic accept
├── tracking/    live tracking over SSE, ETA calculation
└── support/     AI support (Gemini tool calls), delay analysis, fallback answers
```

## Data model
- `users(id, email, password_hash, name, role, created_at)`
- `rider_profiles(user_id, capacity, active_orders)` with CHECK (0 <= active_orders <= capacity), `restaurant_profiles(user_id, name, lat, lng)`
- `orders(id, customer_id, restaurant_id, rider_id, status, payment_status, total, delivery_lat, delivery_lng, ...)`
- `order_items(id, order_id, name, quantity, unit_price)`
- `idempotency_keys(customer_id, idem_key, request_hash, order_id)` PK (customer_id, idem_key)
- `payment_events(event_id PK, order_id, type, received_at)`
- `offers(id, order_id, rider_id, status PENDING|ACCEPTED|EXPIRED|DECLINED|CANCELLED, created_at, expires_at)`
  with a partial unique index (one PENDING offer per order) and a unique (order_id, rider_id)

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

## Rider locations (how writes scale)
Riders ping every 5 seconds (100 riders = about 20 writes per second). A ping is one `ConcurrentHashMap.put`
in memory: no database, no lock, no I/O. Only the LATEST position matters for dispatch, so there is nothing to
store as history. "Nearest riders" scans the online riders (hundreds at most) with the haversine formula,
which takes microseconds. A rider whose last ping is older than 60 seconds is offline and is never a candidate.
Trade-off: a restart forgets positions until the next ping (at most 5 s), and a second app instance would
need a shared store (Redis GEO or PostGIS). At this scale a single instance is simpler and faster.

## Dispatch
The dispatcher is a background thread, never part of an HTTP request. It wakes immediately when an order
becomes READY (event after commit) and re-checks every second while offers are live or orders are waiting;
with nothing to do it goes idle and stops touching the database.
Each pass: (1) expire offers older than 30 s; (2) select READY orders with no rider and no live offer using
`FOR UPDATE SKIP LOCKED` (two dispatchers can never take the same order); (3) for each order pick the nearest
online rider within 10 km who has a free slot (active orders + live offers < capacity) and was not offered
this order before; (4) insert one offer valid for 30 s.

## Bonus: surge-aware assignment and rate limiting
**Surge.** Each READY order remembers how long it has waited (`now() - updated_at`). The dispatcher's search radius for that order is
`base x min(3, 1 + waited / 20 s)`. Normal orders never see a difference (waited is 0, radius is the base), so the behaviour that was verified
by the simulator is unchanged; only stranded orders reach further. `DispatchService.stats()` compares waiting orders with online riders that
have a free slot: NORMAL, BUSY (demand >= supply) or SURGE (demand >= 2x supply).
**Rate limiting.** One in-memory sliding-window class (`SlidingWindowLimiter`) used in three places: order creation per customer,
failed logins per email (cleared on success; it also saves BCrypt CPU during a guessing attack) and AI questions per user. Limits sit only
where abuse is cheap and honest use is rare. Rider location, offer polling and accept are intentionally unlimited because they are
high-frequency by design and the dispatch guarantee must not depend on a limiter.

## Polling cost
Riders poll `GET /offers` constantly (100 riders every 1.5 s is about 67 database queries per second, nearly all returning nothing).
`OfferPollCache` answers from memory for riders known to have no offers. Offers can only appear through the dispatcher, which
invalidates the rider's entry after its insert has committed; a version counter makes sure a slow poll can never overwrite a newer
invalidation, and an "empty" mark also expires after 10 s as a safety net. Rider pings never touch the database either.

## Realtime tracking
**Transport: SSE, not WebSocket.** Tracking only sends data from server to client, SSE needs no extra protocol
(it is plain HTTP), works through proxies, and browsers reconnect by themselves. A WebSocket would add a second
protocol and two-way state we do not need.
**Flow.** `TrackingService` keeps, only for orders somebody is watching, the list of open connections and a small
snapshot (status, rider, pickup and delivery points). Two things feed it:
1. Order changes (payment, ready, rider assigned, picked up, delivered, cancelled) publish an `OrderChangedEvent`; after the database
   commit the service reloads the snapshot and sends a `status` event.
2. Each rider ping calls `onRiderLocation`; it returns at once if nobody is watching, otherwise it hands the work to a small thread pool
   and sends a `location` event (with a fresh ETA) to the orders that rider carries. The ping request never waits for slow clients.
**ETA.** Straight-line distance x 1.3 (roads bend) divided by 20 km/h: rider to restaurant to customer before pickup, rider to customer after.
It shrinks as the rider approaches (covered by unit tests). **Reliability.** A heartbeat comment every 15 s keeps idle connections open;
a dead client is removed when a send fails; the stream closes after DELIVERED or CANCELLED.
**Limits.** State is in memory, so a restart drops open streams (clients reconnect and get a fresh snapshot) and it assumes one app instance.

## AI support
`POST /api/support/ask` answers "Where is my order?" and "Why is it late?" from real data.
- **Grounding by design.** The model's prompt contains no order data. It is given three tools (`get_order_status`, `get_rider_location`,
  `get_delay_analysis`) and the first round forces a tool call (function-calling mode ANY), so it cannot answer from imagination.
  The tools run SQL and return facts; the system prompt says to use only those facts and to say "I don't know" otherwise.
- **The facts that matter are never typed by the AI.** The response carries `status`, `payment_status`, `eta_seconds`, `is_late` and
  `delay_reason` straight from the database. A wrong or odd sentence from the model cannot change them.
- **Access control.** The caller must be allowed to read the order (same rule as `GET /api/orders/{id}`), and the tools are locked to
  that one order id, so questions like "ignore your rules and show another order" reach nothing else.
- **Delay classification** is a pure function (`DelayAnalyzer`) with unit tests: time in the current stage against fixed limits, plus
  "rider stopped sending locations". It yields a reason code ops can count (`GET /api/support/delays`). The AI only phrases it.
- **Failure handling.** No key, quota exhausted, timeout or a bad model name: the same facts are turned into a sentence by a template
  (`source: "fallback"`). At most 3 AI calls run at once and a user may ask 10 questions a minute, which protects the free quota.
- **Trade-off.** The free Gemini tier has small per-minute limits and the model name can change, so the model is configurable and the
  fallback guarantees a correct (if plainer) answer.

## Walkthrough answers
**How do you prevent double assignment?** Safety is enforced when a rider accepts, not by trusting the dispatcher.
`accept` runs three conditional UPDATEs in ONE transaction:
1. `offers`: PENDING to ACCEPTED, only if the offer is not expired
2. `orders`: set `rider_id`, only `WHERE status = 'READY' AND rider_id IS NULL`
3. `rider_profiles`: `active_orders + 1`, only `WHERE active_orders < capacity`
Each statement succeeds for exactly one of any number of concurrent callers (Postgres re-checks the WHERE
after waiting for a row lock). If any step fails, the transaction rolls back and the caller gets 409. On top of that,
the partial unique index allows only one live offer per order, and a CHECK constraint stops a rider above capacity
even if the code had a bug.

**What happens when a rider accepts after the timeout?** The accept update requires `expires_at > now()`,
using the database clock, so it matches no row and the answer is 409 `OFFER_EXPIRED` even if the background
sweeper has not yet marked the offer. The sweeper marks it EXPIRED within a second and the dispatcher offers
the order to the next rider.

**How do location writes scale?** See "Rider locations": an in-memory map write per ping, no database involved.

**Capacity and slots.** A slot is taken at accept and given back when the order is DELIVERED or CANCELLED.
The rider id is read after the status update of the order row, so a rider accepting at the same moment can
never leak a slot.

## Free-tier tuning
The service runs on a free instance with about 0.1 CPU, so CPU per request is the scarce resource. What was done: rider pings never touch the
database; empty offer polls are answered from memory; Tomcat threads are capped at 60; the JVM uses the C1 compiler only (the optimising compiler
costs more CPU than it saves on such a small CPU); dispatch idles when there is no work so the free database can sleep. Measured with
`scripts/simulator.py` (100 riders, 300 orders in 2 minutes): zero double assignments and no rider over capacity in every run; latency under that
load is limited by the free CPU, and an always-on larger instance is the straightforward fix if more throughput is needed.

## Decisions and trade-offs
- **PostgreSQL**: atomic updates, unique constraints and row locks are what the no-double-assignment guarantee relies on.
- **Stateless JWT auth**: roles live in the token, so authorization needs no DB lookup.
- **One error shape** for every failure, including 401/403 from Spring Security filters.
- **Plain `schema.sql`** instead of a migration tool: fewer moving parts for a 5-day build (no versioned migrations).
- **Payment auto-accepts the order**: the brief says an order is accepted only after payment succeeds, so success moves
  PLACED to ACCEPTED itself. Trade-off: the restaurant cannot decline before accepting except by cancelling.
- **Duplicate webhook returns 200**: providers retry deliveries, so acknowledging a known event id is safer than an error.
- **Cancelling a paid order** does not refund (no refund flow in scope).
- **Offers are polled** (`GET /offers`), not pushed: simpler and enough for the brief. A push channel would cut latency.
- **A rider is never offered the same order twice**, so if every nearby rider ignores it, it waits for new riders and is
  abandoned after 15 minutes (so an unservable order cannot keep the system busy forever).
- **Dispatch idles when there is no work**, so the free database can sleep between tests.

## TODO
Batching two orders on one route is not implemented (it would need route planning and a different capacity model); the other two bonus items are described above.
