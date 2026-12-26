# Tomato Live

![CI](https://github.com/Pranavkharage/tomato-live/actions/workflows/ci.yml/badge.svg)

Order dispatch and live tracking backend (Spring Boot + PostgreSQL). Built solo for Round 2.

> **Status: all mandatory requirements (M1-M7) are built.** Auth/roles, orders (idempotent), the state machine,
> signed payments, rider locations, dispatch with 30-second offers, live tracking (SSE + ETA) and AI support.

- Live API: _add Render URL here_
- API docs (Swagger): `<live-url>/docs`
- Health: `<live-url>/health`

## Stack
Java 17 · Spring Boot 3.3 · Spring Security (JWT) · Spring Data JPA · PostgreSQL (Neon) · Docker · Render

## Run locally
1. Install Java 17+ and Maven.
2. `cp .env.example .env` and fill in the values (never commit `.env`).
3. `mvn spring-boot:run`
4. Open http://localhost:8080/docs

## Environment variables
| Name | Purpose |
|---|---|
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | Postgres connection (`jdbc:postgresql://host/neondb?sslmode=require`) |
| `JWT_SECRET` | Signing key for JWTs, 32+ characters |
| `EVAL_ENABLED` | `true` exposes `POST /api/eval/actors` for the automated tests |
| `PAYMENT_WEBHOOK_SECRET` | HMAC secret for payment webhooks (`whsec_aiopen_r2_test` for the contest) |
| `ADMIN_EMAIL`, `ADMIN_PASSWORD` | Admin account created on first start |
| `DISPATCH_RADIUS_KM`, `DISPATCH_OFFER_TTL_SECONDS`, `RIDER_OFFLINE_AFTER_SECONDS`, `TRACKING_SPEED_KMH` | Optional: 10 km, 30 s, 60 s, 20 km/h by default |
| `GEMINI_API_KEY`, `GEMINI_MODEL` | AI support. Key from Google AI Studio (never commit it). Model defaults to `gemini-flash-latest` |
| `PORT` | Set automatically by Render |

## Deploy (Render)
New > Web Service > connect this repo > Runtime: Docker > add the env vars above > deploy.
Health check path: `/health`.

## Endpoints (all errors use one JSON shape: `timestamp, status, error, code, message, path, details`)
| Method + path | Who | What |
|---|---|---|
| `POST /api/auth/register`, `POST /api/auth/login` | public | Get a JWT |
| `GET /api/me` | any role | Who am I |
| `POST /api/orders` | CUSTOMER | Place an order. **Requires `Idempotency-Key` header** |
| `GET /api/orders/{id}` | customer / its restaurant / its rider / admin | Order JSON (`id`, `status`, `total`, ...) |
| `GET /api/orders` | any role | My latest 50 orders |
| `POST /api/orders/{id}/status` | role-dependent | Move the order, body `{"status":"READY"}` |
| `GET /api/orders/{id}/track` | customer / its restaurant / its rider / admin | **Live tracking (SSE)**, see below |
| `POST /api/support/ask` | any logged-in user who may see the order | "Where is my order?" / "Why is it late?" (see below) |
| `GET /api/support/delays` | ADMIN | Late orders with a delay reason code, and counts per reason |
| `GET /api/admin/dispatch/stats` | ADMIN | Demand against supply right now: waiting orders, free riders, surge level |
| `POST /api/payments/webhook` | payment provider | Signed webhook (see below) |
| `POST /api/riders/{id}/location` | RIDER (self) | Location ping, body `{"lat":..,"lng":..}` (memory only, fast) |
| `GET /api/riders/{id}/location` | RIDER (self) | My last location and whether I count as online |
| `GET /api/riders/{id}/offers` | RIDER (self) | `{"offers":[{"offer_id","order_id",...}]}` live offers |
| `POST /api/riders/{id}/offers/{offerId}/accept` | RIDER (self) | Accept an offer (see rules below) |
| `POST /api/riders/{id}/offers/{offerId}/decline` | RIDER (self) | Decline so the next rider gets it now |
| `POST /api/eval/actors` | test hook | Create riders/restaurants/customers with tokens (restaurants also return `lat`,`lng`) |
| `GET /api/admin/users` | ADMIN | List users |

### Create an order
```
POST /api/orders          Header: Idempotency-Key: <any unique string>
{
  "restaurant_id": "<restaurant user id>",
  "items": [{"name": "Margherita Pizza", "quantity": 2, "unit_price": 199.00}],
  "delivery": {"lat": 18.5204, "lng": 73.8567}
}
```
Same key + same body again returns the same order (`Idempotent-Replayed: true`). Same key + different body returns 422.

### Order life and who may do what
```
PLACED --payment webhook--> ACCEPTED --restaurant--> READY --rider--> PICKED_UP --rider--> DELIVERED
   \__________________ CANCELLED (from PLACED, ACCEPTED or READY; never after pickup) ___________/
```
| Move | Allowed caller |
|---|---|
| ACCEPTED | Happens automatically when payment succeeds (restaurant confirming it again is a harmless no-op). Never before payment: 409 `PAYMENT_REQUIRED` |
| READY | The order's restaurant (or admin) |
| PICKED_UP, DELIVERED | The order's assigned rider (or admin). 409 `NO_RIDER_ASSIGNED` until dispatch assigns one |
| CANCELLED | Customer (PLACED/ACCEPTED only), restaurant, admin |
Illegal moves (skipping steps, going backwards, leaving DELIVERED/CANCELLED) return **409 `ILLEGAL_TRANSITION`**.

### Payment webhook
```
POST /api/payments/webhook
X-Signature: t=<unix seconds>,v1=<hex HMAC-SHA256 of "<t>.<raw body>" with the webhook secret>
{"id":"evt_1","type":"payment.succeeded","data":{"order_id":"<uuid>","amount":398.00}}
```
- Bad or missing signature: **401**. Correctly signed but older than 5 minutes: **401 `STALE_TIMESTAMP`** (replay).
- Same event `id` delivered again: **200** with `result: "duplicate"`, nothing changes.
- `amount` must equal the order total, otherwise **422**.
- Helper to generate a signed request: `python scripts/sign-webhook.py <order_id> <amount> <base_url>`

### AI support
```
POST /api/support/ask      {"order_id": "<uuid>", "question": "Why is my order late?"}     (order_id optional for customers)
-> {"answer": "...", "order_id": "...", "status": "PICKED_UP", "payment_status": "PAID", "eta_seconds": 420,
    "is_late": false, "delay_reason": "NONE", "delay_explanation": "...", "tools_used": ["get_order_status", ...], "source": "llm"}
```
- The AI (Google Gemini, function calling) gets **no order data in its prompt**. It must call three tools (`get_order_status`,
  `get_rider_location`, `get_delay_analysis`) that read the database, and it is told to use only what they return.
- The tools are locked to the order the caller is allowed to see, so a question cannot reach someone else's order.
- `status`, `payment_status`, `eta_seconds`, `is_late` and `delay_reason` are computed from the database and returned unchanged,
  so they are exact whatever the AI writes. Only `answer` is phrased by the AI.
- Delay reasons are classified by rules, not by the AI: `PAYMENT_PENDING`, `RESTAURANT_PREPARING`, `NO_RIDER_AVAILABLE`,
  `RIDER_DELAYED_PICKUP`, `RIDER_OFFLINE`, `DELIVERY_TAKING_LONGER`, `CANCELLED`, `NONE`. Ops can list them with `GET /api/support/delays`.
- If the AI key is missing or the AI is unavailable (quota, timeout), a template built from the same data answers instead (`source: "fallback"`, and `fallback_reason` says why: `NOT_CONFIGURED`, `AI_BUSY` or `AI_UNAVAILABLE`). A temporary AI error is retried once.
- Limited to 10 questions per user per minute (`429 RATE_LIMITED`).

### Live tracking (Server-Sent Events)
`GET /api/orders/{id}/track` keeps a connection open and streams events. Auth: `Authorization: Bearer <token>`,
or `?token=<jwt>` in the URL for browsers (the EventSource API cannot set headers). Same access rules as reading the order.
```
event: snapshot      (immediately: where things stand now)
event: status        (the order changed: paid, ready, rider assigned, picked up, delivered, cancelled)
event: location      (the assigned rider pinged; sent about every 5 s with a fresh ETA)
data: {"type":"location","order_id":"...","status":"PICKED_UP","rider_id":"...",
       "rider_location":{"lat":18.54,"lng":73.85,"updated_at":"..."},
       "eta_seconds":420,"eta_minutes":7,"timestamp":"..."}
```
`eta_seconds` is null until a rider with a location is assigned, then: rider to restaurant to customer before pickup,
rider to customer after pickup, 0 when delivered. Distance is straight-line x 1.3 at 20 km/h (`TRACKING_SPEED_KMH`).
A `: ping` comment is sent every 15 s to keep the connection alive. The stream closes when the order is DELIVERED or CANCELLED.

### Bonus features
- **Surge-aware assignment.** An order that has waited for a rider searches further: its radius grows by one base radius (10 km) every 20 seconds,
  up to 3x, so demand beyond the nearby supply pulls in riders from further away instead of stranding the order.
  `GET /api/admin/dispatch/stats` shows waiting orders, online riders, riders with a free slot and a level (`NORMAL`, `BUSY`, `SURGE`).
- **Rate limiting.** Order creation: 120 per customer per minute. Failed logins: 10 per email per 10 minutes (then `429 TOO_MANY_ATTEMPTS`).
  AI questions: 10 per user per minute. Every refusal is `429` with a `Retry-After` header. High-frequency rider endpoints are deliberately not limited.

### Dispatch rules
- When an order becomes READY, a background worker offers it to the **nearest online rider** within 10 km who has a free slot
  (riders silent for 60 s are offline). The rider has **30 seconds** to accept; otherwise the offer expires and the next rider is tried.
- Accept answers: **200** got it (repeating is harmless) / **409 `OFFER_EXPIRED`** too late / **409 `ORDER_NOT_AVAILABLE`** cancelled or taken /
  **409 `RIDER_AT_CAPACITY`** already carrying the maximum / **404** not your offer.
- A rider carries at most `capacity` orders; the slot is freed when the order is DELIVERED or CANCELLED.

## Test scripts (Python 3, no installs)
- `python scripts/smoke-test.py <base_url>`: checks the whole flow, prints PASS/FAIL per check (about 1.5 minutes).
- `python scripts/simulator.py <base_url> 100 300 120`: 100 riders, 300 orders in 2 minutes; verifies zero double assignment and capacity.
- `python scripts/smoke-test.py <base_url> --ai`: same plus the AI support checks (uses a few AI requests, run sparingly).
- `python scripts/seed-demo.py <base_url>`: creates demo customer / restaurant / rider accounts and prints the Test logins table.
- `python scripts/sign-webhook.py <order_id> <amount> <base_url>`: prints a correctly signed webhook.

## Feature status
| Requirement | Status |
|---|---|
| M1 Auth, roles, validation, one error format | Done |
| Test hook `POST /api/eval/actors` | Done |
| OpenAPI docs at `/docs` | Done |
| M2 Order state machine, idempotent creation | Done (Day 2) |
| M6 Payments webhook (signature, replay, idempotency) | Done (Day 2) |
| G1 Integration tests for dispatch races | Unit tests done; race check via `scripts/simulator.py` |
| G2 Simulator script | Done (Day 3) |
| M3 Rider location store (in-memory, offline after 60 s) | Done (Day 3) |
| M4 Dispatch (nearest rider, 30 s offers, no double assignment, capacity) | Done (Day 3) |
| M5 Live tracking + ETA (SSE) | Done (Day 4) |
| M7 AI support (tool calls, grounded answers, delay classification) | Done |

## Test logins
- Admin: `ADMIN_EMAIL` / `ADMIN_PASSWORD` (defaults in `.env.example`)
- Other roles: register via `POST /api/auth/register` (`CUSTOMER`, `RESTAURANT` with `lat`/`lng`, `RIDER`) or use `POST /api/eval/actors`

## AI usage log
- Day 1: used Claude to plan the architecture and scaffold the project (auth, error format, eval hook). I reviewed the code and can explain it.
- Day 2: used Claude to design and draft orders, idempotency, the state machine and the webhook verifier. I reviewed and tested them.
- Day 3: used Claude to design and draft rider locations, the dispatch worker and the offer/accept flow, and the test scripts. I reviewed and tested them.
- Day 4: used Claude to design and draft live tracking (SSE), the ETA calculation and the smoke-test additions. I reviewed and tested them.
- Day 5: used Claude to design and draft the AI support endpoint (tool calls, delay classification, fallback). The assistant inside the product is Google Gemini. I reviewed and tested it.
- Day 6: used Claude to design and draft surge-aware radius expansion, rate limiting, CI and the demo-account script, and to prepare for questions about the code. I reviewed and tested them.
