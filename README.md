# Tomato Live

Order dispatch and live tracking backend (Spring Boot + PostgreSQL). Built solo for Round 2.

> **Status: Day 1.** Auth/roles, error format, test hook, docs and deployment skeleton are done.
> Orders, dispatch, tracking, payments and AI support are in progress (see the table below).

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
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | Postgres connection (JDBC URL, e.g. `jdbc:postgresql://host/neondb?sslmode=require`) |
| `JWT_SECRET` | Signing key for JWTs, 32+ characters |
| `EVAL_ENABLED` | `true` exposes `POST /api/eval/actors` for the automated tests |
| `ADMIN_EMAIL`, `ADMIN_PASSWORD` | Admin account created on first start |
| `PORT` | Set automatically by Render |

## Deploy (Render)
New > Web Service > connect this repo > Runtime: Docker > add the env vars above > deploy.
Health check path: `/health`. A keep-alive monitor pings `/health` every 5 minutes.

## Feature status
| Requirement | Status |
|---|---|
| M1 Auth, roles, validation, one error format | Done (Day 1) |
| Test hook `POST /api/eval/actors` | Done (Day 1) |
| OpenAPI docs at `/docs` | Done (Day 1) |
| M2 Order state machine, idempotent creation | Not started |
| M3 Rider location store | Not started |
| M4 Dispatch | Not started |
| M5 Live tracking + ETA | Not started |
| M6 Payments webhook | Not started |
| M7 AI support | Not started |

## Test logins
- Admin: value of `ADMIN_EMAIL` / `ADMIN_PASSWORD` (defaults in `.env.example`)
- Other roles: register via `POST /api/auth/register` (`CUSTOMER`, `RESTAURANT`, `RIDER`) or use `POST /api/eval/actors`

## AI usage log
- Day 1: used Claude to plan the architecture and scaffold the project (auth, error format, eval hook). I reviewed the code and can explain it.
