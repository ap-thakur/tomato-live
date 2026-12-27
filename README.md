# Tomato Live — order dispatch and live tracking backend

A modular Spring Boot backend for orders, payment confirmation, rider location ingestion, asynchronous dispatch and SSE tracking.

## Run locally

Requirements: Docker + Docker Compose, Java 21 and Maven (or run the app in Docker).

```bash
docker compose up --build
```

API: `http://localhost:8080`; Swagger UI: `http://localhost:8080/docs` (OpenAPI JSON: `/v3/api-docs`).

### Test actor hook

Set `EVAL_ENABLED=true`. Then:

```bash
curl -X POST http://localhost:8080/api/eval/actors -H 'Content-Type: application/json' -d '{"riders":3,"restaurants":1,"customers":1,"near":{"lat":25.75,"lng":82.68},"rider_capacity":2}'
```

Use the returned JWT as `Authorization: Bearer <token>`. Create an order with `Idempotency-Key`, trigger a signed payment webhook, restaurant changes status to `ACCEPTED` then `READY`, rider polls `/api/riders/{id}/offers` and accepts. Customer subscribes to `/api/orders/{id}/track` using SSE.

### Payment webhook signature

Header format: `t=<unix seconds>,v1=<hex HMAC-SHA256(secret, "<t>.<raw body>")>`. Configure `WEBHOOK_SECRET`; challenge default is `whsec_aiopen_r2_test`. Timestamp tolerance is 5 minutes. Event IDs are stored to make processing idempotent.

## Architecture

- REST API validates input and enforces role-aware transitions.
- PostgreSQL is the source of truth. Order creation uses a unique idempotency key. Dispatch locks the order row and rider acceptance is a conditional update (`rider_id IS NULL`), preventing two riders from winning the same order.
- RabbitMQ decouples READY status requests from dispatch work.
- Redis GEO stores the latest rider coordinate. PostgreSQL stores last-seen time; riders older than 60 seconds are excluded from dispatch.
- SSE emits order/status/location events. ETA is a lightweight distance estimate and should be replaced with a road-routing provider for production.
- Payment webhook verifies HMAC over the exact raw body, checks timestamp freshness and records event IDs.

## Important implementation notes / next hardening steps

This is a challenge MVP, not a production food-delivery platform. Before production: add a transactional outbox for DB-to-RabbitMQ reliability; make dispatch offers use an atomic capacity reservation/assignment transaction and database-level rider capacity guard; implement restaurant/customer ownership checks on every order endpoint; use Redis GEO radius queries instead of the current SQL coordinate prefilter; add durable SSE replay via an event table; use road-network ETA; configure TLS, secret management, rate limits, migrations (Flyway), structured logs and observability. Add integration tests with concurrent acceptance and load tests before claiming race-free capacity under all workloads.
