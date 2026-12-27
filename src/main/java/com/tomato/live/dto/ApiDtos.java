package com.tomato.live.dto;
import jakarta.validation.constraints.*;import java.math.BigDecimal;
public class ApiDtos {
 public record CreateOrder(@NotBlank String restaurant_id,@NotNull @DecimalMin("0.01") BigDecimal total,@NotNull Double lat,@NotNull Double lng){}
 public record StatusRequest(@NotBlank String status){}
 public record LocationRequest(@NotNull Double lat,@NotNull Double lng){}
 public record ActorRequest(@Min(0) int riders,@Min(0) int restaurants,@Min(0) int customers,Near near,@Min(1) int rider_capacity){public record Near(@NotNull Double lat,@NotNull Double lng){}}
 public record PaymentEvent(@NotBlank String id,@NotBlank String type,PaymentData data){public record PaymentData(@NotBlank String order_id,@NotNull BigDecimal amount){}}
 public record SupportQuestion(@NotBlank String question,@NotBlank String order_id){}
}
