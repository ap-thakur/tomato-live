package com.tomato.live.service;
import org.springframework.amqp.rabbit.annotation.RabbitListener;import org.springframework.stereotype.Component;
@Component public class DispatchListener {private final DispatchService dispatch;public DispatchListener(DispatchService d){dispatch=d;}@RabbitListener(queues="tomato.dispatch") public void receive(String id){dispatch.dispatch(id);}}
