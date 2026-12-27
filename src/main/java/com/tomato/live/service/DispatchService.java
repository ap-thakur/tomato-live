package com.tomato.live.service;
import org.springframework.jdbc.core.JdbcTemplate;import org.springframework.stereotype.Service;import org.springframework.transaction.annotation.Transactional;import org.springframework.amqp.rabbit.core.RabbitTemplate;import org.springframework.scheduling.annotation.Scheduled;import java.time.*;import java.util.*;import java.sql.Timestamp;
@Service public class DispatchService {
 private final JdbcTemplate db;private final RabbitTemplate rabbit;private final OrderEvents events;
 public DispatchService(JdbcTemplate db,RabbitTemplate rabbit,OrderEvents events){this.db=db;this.rabbit=rabbit;this.events=events;}
 public void enqueue(String order){rabbit.convertAndSend("tomato.exchange","dispatch",order);}
 @Transactional public void dispatch(String orderId){var rows=db.queryForList("SELECT * FROM orders WHERE id=? FOR UPDATE",orderId);if(rows.isEmpty())return;var o=rows.get(0);if(!"READY".equals(o.get("status"))||o.get("rider_id")!=null)return;
  Integer pending=db.queryForObject("SELECT count(*) FROM offers WHERE order_id=? AND status='PENDING' AND expires_at>now()",Integer.class,orderId);if(pending!=null&&pending>0)return;
  Double lat=((Number)o.get("lat")).doubleValue(),lng=((Number)o.get("lng")).doubleValue();
  List<Map<String,Object>> riders=db.queryForList("SELECT a.* FROM actors a WHERE a.role='rider' AND a.online=true AND a.last_seen> now()- interval '60 seconds' AND ((SELECT count(*) FROM orders x WHERE x.rider_id=a.id AND x.status IN ('ACCEPTED','READY','PICKED_UP')) + (SELECT count(*) FROM offers z WHERE z.rider_id=a.id AND z.status='PENDING' AND z.expires_at>now())) < a.capacity AND NOT EXISTS(SELECT 1 FROM offers f WHERE f.order_id=? AND f.rider_id=a.id) ORDER BY ((a.lat-?)*(a.lat-?)+(a.lng-?)*(a.lng-?)) ASC FOR UPDATE OF a SKIP LOCKED",orderId,lat,lat,lng,lng);
  for(var r:riders){double d=Math.sqrt(Math.pow(((Number)r.get("lat")).doubleValue()-lat,2)+Math.pow(((Number)r.get("lng")).doubleValue()-lng,2))*111;if(d>5)continue;String offer=UUID.randomUUID().toString();db.update("INSERT INTO offers(id,order_id,rider_id,status,expires_at) VALUES(?,?,?,'PENDING',?)",offer,orderId,r.get("id"),Timestamp.from(Instant.now().plusSeconds(30)));events.publish(orderId,Map.of("type","offer_created"));return;}
 }
 @Scheduled(fixedDelay=10000) public void markSilentRidersOffline(){db.update("UPDATE actors SET online=false WHERE role='rider' AND online=true AND last_seen < now()- interval '60 seconds'");}
 @Scheduled(fixedDelay=3000) public void retryExpired(){db.query("WITH expired AS (UPDATE offers SET status='EXPIRED' WHERE status='PENDING' AND expires_at < now() RETURNING order_id) SELECT DISTINCT e.order_id FROM expired e JOIN orders o ON o.id=e.order_id WHERE o.status='READY' AND o.rider_id IS NULL",rs->{enqueue(rs.getString(1));});}
}
