
package com.tomato.live.controller;

import com.tomato.live.dto.ApiDtos.*;
import com.tomato.live.security.JwtService;
import com.tomato.live.service.*;

import jakarta.validation.Valid;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.*;
import java.math.BigDecimal;
import java.time.*;
import java.sql.Timestamp;
import java.nio.charset.StandardCharsets;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

@RestController
@RequestMapping("/api")
public class ApiController {

    private final JdbcTemplate db;
    private final JwtService jwt;
    private final DispatchService dispatch;
    private final OrderEvents events;
    private final StringRedisTemplate redis;
    private final boolean eval;
    private final String webhookSecret;

    public ApiController(
            JdbcTemplate db,
            JwtService jwt,
            DispatchService dispatch,
            OrderEvents events,
            StringRedisTemplate redis,
            @Value("${app.eval-enabled}") boolean eval,
            @Value("${app.webhook-secret}") String secret) {

        this.db = db;
        this.jwt = jwt;
        this.dispatch = dispatch;
        this.events = events;
        this.redis = redis;
        this.eval = eval;
        this.webhookSecret = secret;
    }

    private Map<String, Object> actor(String id) {
        var x = db.queryForList(
                "SELECT * FROM actors WHERE id=?", id);

        if (x.isEmpty())
            throw new RuntimeException("Actor not found");

        return x.get(0);
    }

    @PostMapping("/eval/actors")
    public Map<String, Object> actors(
            @Valid @RequestBody ActorRequest a) {

        if (!eval)
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.NOT_FOUND);

        List<Map<String, Object>> rs = new ArrayList<>();
        List<Map<String, Object>> ss = new ArrayList<>();
        List<Map<String, Object>> cs = new ArrayList<>();

        for (int i = 0; i < a.riders(); i++)
            rs.add(makeActor("rider", a.rider_capacity(),
                    a.near().lat(), a.near().lng()));

        for (int i = 0; i < a.restaurants(); i++)
            ss.add(makeActor("restaurant", 1,
                    a.near().lat(), a.near().lng()));

        for (int i = 0; i < a.customers(); i++)
            cs.add(makeActor("customer", 1,
                    a.near().lat(), a.near().lng()));

        return Map.of(
                "riders", rs,
                "restaurants", ss,
                "customers", cs
        );
    }

    private Map<String, Object> makeActor(
            String role, int cap, double lat, double lng) {

        String id = role + "_" + UUID.randomUUID();
        String token = jwt.issue(id, role);

        db.update(
                "INSERT INTO actors(id,role,token,capacity,lat,lng,last_seen,online) VALUES(?,?,?,?,?,?,?,?)",
                id, role, token, cap, lat, lng,
                Timestamp.from(Instant.now()),
                role.equals("rider")
        );

        return role.equals("rider")
                ? Map.of("id", id, "token", token, "capacity", cap)
                : Map.of("id", id, "token", token);
    }

    @PostMapping("/orders")
    public Map<String, Object> create(
            @RequestHeader("Idempotency-Key") String key,
            @Valid @RequestBody CreateOrder r,
            org.springframework.security.core.Authentication auth) {

        String customer = auth.getName();

        var old = db.queryForList(
                "SELECT * FROM orders WHERE idempotency_key=?", key);

        if (!old.isEmpty()) {
            if (!Objects.equals(old.get(0).get("customer_id"), customer))
                throw new org.springframework.web.server.ResponseStatusException(
                        HttpStatus.CONFLICT, "Idempotency key already used");

            return order(old.get(0));
        }

        if (!"customer".equals(actor(customer).get("role")))
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.FORBIDDEN);

        if (!"restaurant".equals(actor(r.restaurant_id()).get("role")))
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Invalid restaurant");

        String id = UUID.randomUUID().toString();

        db.update(
                "INSERT INTO orders(id,customer_id,restaurant_id,status,total,lat,lng,idempotency_key,paid) VALUES(?,?,?,'PLACED',?,?,?,?,false) ON CONFLICT(idempotency_key) DO NOTHING",
                id, customer, r.restaurant_id(),
                r.total(), r.lat(), r.lng(), key
        );

        var created = db.queryForList(
                "SELECT * FROM orders WHERE idempotency_key=?", key);

        if (created.isEmpty())
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.CONFLICT, "Could not create order");

        if (!Objects.equals(created.get(0).get("customer_id"), customer))
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.CONFLICT, "Idempotency key already used");

        return order(created.get(0));
    }

    @org.springframework.transaction.annotation.Transactional
    @PostMapping("/orders/{id}/status")
    public Map<String, Object> status(
            @PathVariable String id,
            @Valid @RequestBody StatusRequest req,
            org.springframework.security.core.Authentication auth) {

        var o = locked(id);

        String old = (String) o.get("status");
        String next = req.status().toUpperCase();
        String role = (String) actor(auth.getName()).get("role");

        if (role.equals("restaurant")
                && !Objects.equals(o.get("restaurant_id"), auth.getName()))
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.FORBIDDEN);

        if (role.equals("customer")
                && !Objects.equals(o.get("customer_id"), auth.getName()))
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.FORBIDDEN);

        if (role.equals("rider")
                && !Objects.equals(o.get("rider_id"), auth.getName()))
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.FORBIDDEN);

        boolean ok = switch (old) {
            case "PLACED" ->
                    next.equals("ACCEPTED") && role.equals("restaurant")
                            && Boolean.TRUE.equals(o.get("paid"))
                            || next.equals("CANCELLED") && role.equals("customer");

            case "ACCEPTED" ->
                    next.equals("READY") && role.equals("restaurant")
                            || next.equals("CANCELLED") && role.equals("restaurant");

            case "READY" ->
                    next.equals("PICKED_UP") && role.equals("rider");

            case "PICKED_UP" ->
                    next.equals("DELIVERED") && role.equals("rider");

            default -> false;
        };

        if (!ok)
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.CONFLICT, "Illegal order transition");

        db.update(
                "UPDATE orders SET status=?,updated_at=now() WHERE id=?",
                next, id);

        if (next.equals("READY")) {
            org.springframework.transaction.support.TransactionSynchronizationManager
                    .registerSynchronization(
                            new org.springframework.transaction.support.TransactionSynchronization() {
                                public void afterCommit() {
                                    dispatch.enqueue(id);
                                }
                            });
        }

        Map<String, Object> updated = getOrder(id);
        events.publish(id, updated);

        return updated;
    }

    private Map<String, Object> locked(String id) {
        var l = db.queryForList(
                "SELECT * FROM orders WHERE id=? FOR UPDATE", id);

        if (l.isEmpty())
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.NOT_FOUND, "Order not found");

        return l.get(0);
    }

    @GetMapping("/orders/{id}")
    public Map<String, Object> getOrder(@PathVariable String id) {
        var x = db.queryForList(
                "SELECT * FROM orders WHERE id=?", id);

        if (x.isEmpty())
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.NOT_FOUND, "Order not found");

        return order(x.get(0));
    }

    private Map<String, Object> order(Map<String, Object> x) {
        Map<String, Object> m = new LinkedHashMap<>();

        for (String k : List.of(
                "id", "status", "total",
                "customer_id", "restaurant_id",
                "rider_id", "paid")) {

            if (x.containsKey(k))
                m.put(k, x.get(k));
        }

        return m;
    }

    @PostMapping("/riders/{id}/location")
    public Map<String, Object> location(
            @PathVariable String id,
            @Valid @RequestBody LocationRequest r,
            org.springframework.security.core.Authentication auth) {

        if (!id.equals(auth.getName()))
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.FORBIDDEN);

        db.update(
                "UPDATE actors SET lat=?,lng=?,last_seen=now(),online=true WHERE id=? AND role='rider'",
                r.lat(), r.lng(), id
        );

        // FIXED: Correct Redis GeoLocation class
        redis.opsForGeo().add(
                "rider:locations",
                new org.springframework.data.redis.connection.RedisGeoCommands.GeoLocation<>(
                        id,
                        new org.springframework.data.geo.Point(r.lng(), r.lat())
                )
        );

        db.query(
                "SELECT id,lat,lng FROM orders WHERE rider_id=? AND status='PICKED_UP'",
                rs -> {
                    double dlat = rs.getDouble("lat") - r.lat();
                    double dlng = rs.getDouble("lng") - r.lng();

                    double km = Math.sqrt(
                            dlat * dlat + dlng * dlng) * 111;

                    long eta = Math.max(
                            1, Math.round(km / 25.0 * 60));

                    events.publish(
                            rs.getString("id"),
                            Map.of(
                                    "type", "location",
                                    "rider_id", id,
                                    "lat", r.lat(),
                                    "lng", r.lng(),
                                    "eta_minutes", eta
                            )
                    );
                });

        return Map.of("ok", true);
    }

    @GetMapping("/riders/{id}/offers")
    public Map<String, Object> offers(
            @PathVariable String id,
            org.springframework.security.core.Authentication auth) {

        if (!id.equals(auth.getName()))
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.FORBIDDEN);

        return Map.of(
                "offers",
                db.queryForList(
                        "SELECT id offer_id,order_id FROM offers WHERE rider_id=? AND status='PENDING' AND expires_at>now()",
                        id)
        );
    }

    @org.springframework.transaction.annotation.Transactional
    @PostMapping("/riders/{id}/offers/{offerId}/accept")
    public Map<String, Object> accept(
            @PathVariable String id,
            @PathVariable String offerId,
            org.springframework.security.core.Authentication auth) {

        if (!id.equals(auth.getName()))
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.FORBIDDEN);

        var f = db.queryForList(
                "SELECT * FROM offers WHERE id=? AND rider_id=? AND status='PENDING' AND expires_at>now() FOR UPDATE",
                offerId, id);

        if (f.isEmpty())
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.CONFLICT, "Offer expired or unavailable");

        String oid = (String) f.get(0).get("order_id");

        int n = db.update(
                "UPDATE orders SET rider_id=?,updated_at=now() WHERE id=? AND status='READY' AND rider_id IS NULL",
                id, oid);

        if (n != 1)
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.CONFLICT, "Order already assigned");

        db.update(
                "UPDATE offers SET status=CASE WHEN id=? THEN 'ACCEPTED' ELSE 'CANCELLED' END WHERE order_id=?",
                offerId, oid);

        var out = getOrder(oid);
        events.publish(oid, out);

        return out;
    }

    @GetMapping(value = "/orders/{id}/track",
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter track(
            @PathVariable String id,
            org.springframework.security.core.Authentication auth) {

        var o = getOrder(id);

        if (!Objects.equals(o.get("customer_id"), auth.getName())
                && !Objects.equals(o.get("rider_id"), auth.getName()))
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.FORBIDDEN);

        SseEmitter e = events.subscribe(id);
        e.onTimeout(e::complete);

        return e;
    }

    @org.springframework.transaction.annotation.Transactional
    @PostMapping("/payments/webhook")
    public Map<String, Object> payment(
            @RequestHeader("X-Signature") String sig,
            @RequestBody byte[] raw) {

        try {
            String[] p = sig.split(",");
            long t = Long.parseLong(p[0].substring(2));
            String v = p[1].substring(3);

            if (Math.abs(Instant.now().getEpochSecond() - t) > 300)
                throw new Exception();

            Mac mac = Mac.getInstance("HmacSHA256");

            mac.init(new SecretKeySpec(
                    webhookSecret.getBytes(StandardCharsets.UTF_8),
                    "HmacSHA256"));

            String expected = HexFormat.of().formatHex(
                    mac.doFinal(
                            (t + "." + new String(raw, StandardCharsets.UTF_8))
                                    .getBytes(StandardCharsets.UTF_8)));

            if (!java.security.MessageDigest.isEqual(
                    expected.getBytes(), v.getBytes()))
                throw new Exception();

        } catch (Exception e) {
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "Invalid webhook signature");
        }

        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();

        try {
            var n = mapper.readTree(raw);

            if (!"payment.succeeded".equals(n.path("type").asText()))
                return Map.of("ignored", true);

            String pid = n.path("id").asText();
            String oid = n.path("data").path("order_id").asText();

            BigDecimal amount =
                    n.path("data").path("amount").decimalValue();

            if (db.queryForList(
                    "SELECT id FROM payments WHERE id=?", pid).isEmpty()) {

                int changed = db.update(
                        "UPDATE orders SET paid=true,updated_at=now() WHERE id=? AND total=?",
                        oid, amount);

                if (changed == 0)
                    throw new org.springframework.web.server.ResponseStatusException(
                            HttpStatus.CONFLICT, "Order or amount mismatch");

                db.update(
                        "INSERT INTO payments(id,order_id,amount) VALUES(?,?,?)",
                        pid, oid, amount);
            }

            return Map.of("received", true);

        } catch (org.springframework.web.server.ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Invalid webhook body");
        }
    }

    @PostMapping("/support/ask")
    public Map<String, Object> support(
            @Valid @RequestBody SupportQuestion q,
            org.springframework.security.core.Authentication auth) {

        var o = getOrder(q.order_id());

        if (!Objects.equals(o.get("customer_id"), auth.getName()))
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.FORBIDDEN);

        String s = String.valueOf(o.get("status"));

        String answer = q.question().toLowerCase().contains("late")
                ? "Your order is currently " + s
                + ". The system has no verified delay reason yet; operations should inspect restaurant readiness and rider availability."
                : "Your order status is " + s + ".";

        return Map.of(
                "answer", answer,
                "order", o,
                "delay_reason",
                s.equals("READY")
                        ? "dispatch_or_rider_availability"
                        : "not_determined"
        );
    }
}
