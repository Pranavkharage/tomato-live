# Architecture

> Day 1 draft. Sections marked TODO are filled in as each module is built.

## Overview
One deployable Spring Boot app with clear modules:

```
com.tomato.live
├── config/      security, OpenAPI, admin seeding
├── common/      single error format (ApiError), global exception handler
├── auth/        users, roles, JWT
├── eval/        test hook (feature-flagged)
├── rider/       rider profile (capacity); location + offers (TODO)
├── restaurant/  restaurant profile
├── order/       TODO: state machine, idempotency
├── dispatch/    TODO: async worker, atomic claims
├── tracking/    TODO: SSE + ETA
├── payment/     TODO: signed webhook
└── support/     TODO: AI support with tool calls
```

## Data model (so far)
- `users(id, email, password_hash, name, role, created_at)`
- `rider_profiles(user_id, capacity)`
- `restaurant_profiles(user_id, name, lat, lng)`

## Decisions and trade-offs
- **PostgreSQL**: strong atomic updates, unique constraints and row locks, which the no-double-assignment guarantee relies on.
- **Stateless JWT auth**: roles live in the token, so authorization needs no DB lookup.
- **One error shape** for every failure, including 401/403 produced by Spring Security filters.
- **Plain `schema.sql`** instead of a migration tool: fewer moving parts for a 5-day build (trade-off: no versioned migrations).
- **Eval hook behind a flag**: the route does not exist unless `EVAL_ENABLED=true`.

## TODO
Dispatch concurrency, location scaling, realtime tracking and payment verification are documented here once built.
