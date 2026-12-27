# Architecture and concurrency notes

## Modules

`controller` handles HTTP contracts; `security` validates signed JWTs; `service` owns dispatch and realtime event behavior; PostgreSQL persists actors/orders/offers/payments; Redis GEO holds high-frequency rider coordinates; RabbitMQ transports dispatch jobs.

## Dispatch flow

1. Restaurant changes an order to `READY`.
2. API commits the state and publishes the order ID to RabbitMQ (production hardening: transactional outbox).
3. Worker selects eligible riders: online, pinged within 60 seconds, below active-order capacity, not previously offered this order, and within configured radius.
4. Worker creates a 30-second offer.
5. Rider acceptance is conditional on offer still being pending/unexpired and order still being READY/unassigned. Only one conditional update can change the order; late accepts receive HTTP 409.
6. Expired offers are marked expired and dispatch is retried.

## Invariants

- Unique `orders.idempotency_key` prevents duplicate order creation.
- Conditional assignment `UPDATE ... WHERE rider_id IS NULL AND status='READY'` prevents double assignment of one order.
- Offer uniqueness `(order_id,rider_id)` avoids duplicate offers to the same rider.
- Active-order count is checked against rider capacity during candidate selection. For strict capacity correctness under heavy parallel load, add a rider row lock plus an `active_order_count` reservation in the same transaction; this is a required production hardening item.

## Scaling location writes

Riders send one ping every five seconds. Keep only the latest coordinate in Redis GEO (`GEOADD`) and update last-seen in a compact actor row; do not insert every ping into the orders table. At 100 riders this is 20 writes/second; shard/partition telemetry only if historical breadcrumb trails become a requirement. A scheduled expiry marks stale riders offline or dispatch excludes stale rows directly.

## Tracking and ETA

SSE endpoint is `GET /api/orders/{id}/track`, with `text/event-stream`. The server emits order state and rider coordinates. ETA is currently a placeholder straight-line estimate; production should use a routing matrix and update only when the estimate changes materially.
