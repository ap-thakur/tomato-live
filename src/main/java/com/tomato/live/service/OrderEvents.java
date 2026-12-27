package com.tomato.live.service;
import org.springframework.stereotype.Component;import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;import java.util.*;import java.util.concurrent.*;
@Component public class OrderEvents {private final Map<String,CopyOnWriteArrayList<SseEmitter>> clients=new ConcurrentHashMap<>();
 public SseEmitter subscribe(String order){SseEmitter e=new SseEmitter(0L);clients.computeIfAbsent(order,k->new CopyOnWriteArrayList<>()).add(e);e.onCompletion(()->clients.getOrDefault(order,new CopyOnWriteArrayList<>()).remove(e));e.onTimeout(()->clients.getOrDefault(order,new CopyOnWriteArrayList<>()).remove(e));return e;}
 public void publish(String order,Object data){for(var e:clients.getOrDefault(order,new CopyOnWriteArrayList<>()))try{e.send(SseEmitter.event().name("order-update").data(data));}catch(Exception ex){e.complete();}}
}
