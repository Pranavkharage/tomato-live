# Tomato Live

Order dispatch and live tracking backend (Spring Boot + PostgreSQL). Built solo for Round 2.

> **Status: Day 2.** Auth/roles, orders with idempotent creation, the order state machine and the
> signed payment webhook work. Rider locations, dispatch, live tracking and AI support are in progress.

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
| `POST /api/payments/webhook` | payment provider | Signed webhook (see below) |
| `POST /api/eval/actors` | test hook | Create riders/restaurants/customers with tokens |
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

## Feature status
| Requirement | Status |
|---|---|
| M1 Auth, roles, validation, one error format | Done |
| Test hook `POST /api/eval/actors` | Done |
| OpenAPI docs at `/docs` | Done |
| M2 Order state machine, idempotent creation | Done (Day 2) |
| M6 Payments webhook (signature, replay, idempotency) | Done (Day 2) |
| M3 Rider location store | Not started |
| M4 Dispatch | Not started |
| M5 Live tracking + ETA | Not started |
| M7 AI support | Not started |

## Test logins
- Admin: `ADMIN_EMAIL` / `ADMIN_PASSWORD` (defaults in `.env.example`)
- Other roles: register via `POST /api/auth/register` (`CUSTOMER`, `RESTAURANT` with `lat`/`lng`, `RIDER`) or use `POST /api/eval/actors`

## AI usage log
- Day 1: used Claude to plan the architecture and scaffold the project (auth, error format, eval hook). I reviewed the code and can explain it.
- Day 2: used Claude to design and draft orders, idempotency, the state machine and the webhook verifier. I reviewed and tested them.
