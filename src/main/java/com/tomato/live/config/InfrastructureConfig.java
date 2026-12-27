package com.tomato.live.config;
import org.springframework.amqp.core.*;import org.springframework.context.annotation.*;import org.springframework.data.redis.connection.RedisConnectionFactory;import org.springframework.data.redis.core.StringRedisTemplate;
@Configuration public class InfrastructureConfig {
 @Bean Queue dispatchQueue()
 {
     return QueueBuilder.durable("tomato.dispatch").build();}
 @Bean
 DirectExchange dispatchExchange()
 {
     return new DirectExchange("tomato.exchange");}
 @Bean
 Binding dispatchBinding(Queue dispatchQueue,DirectExchange dispatchExchange){return BindingBuilder.bind(dispatchQueue).to(dispatchExchange).with("dispatch");}
 @Bean StringRedisTemplate stringRedisTemplate(RedisConnectionFactory f){return new StringRedisTemplate(f);}
}

