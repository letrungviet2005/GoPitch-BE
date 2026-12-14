package com.gopitch.GoPitch.controller.client;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import com.gopitch.GoPitch.service.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
@RestController @RequestMapping("/api/v1/payment")
public class PaymentController {
    private final PaymentService payments; private final BookingService booking;
    public PaymentController(PaymentService p, BookingService b){payments=p;booking=b;}
    public record Create(@Positive long clubId,@NotEmpty @Size(max=12) List<@Positive Long> calendarIds){}
    public record Confirm(@Positive long orderCode){}
    public record RefundConfirm(@NotBlank String refundReference){}
    @PostMapping("/create-payment-link")
    public Map<String,Object> create(@Valid @RequestBody Create r,@RequestHeader("Idempotency-Key") String key){return payments.createPaymentLink(r.clubId(),r.calendarIds(),key);}
    @PostMapping("/confirm-payment")
    public Map<String,Object> confirm(@Valid @RequestBody Confirm r){return payments.confirmPayment(r.orderCode());}
    @GetMapping("/orders/my")
    public List<Map<String,Object>> myOrders(){return booking.myOrders();}
    @GetMapping("/orders/{orderCode}")
    public Map<String,Object> orderStatus(@PathVariable @Positive long orderCode){return booking.result(booking.owned(orderCode));}
    @PostMapping("/quote")
    public Map<String,Object> quote(@Valid @RequestBody Create r){return Map.of("amount",booking.total(booking.validate(r.calendarIds(),r.clubId(),true)),"currency","VND");}
    @PostMapping("/webhook")
    public Map<String,String> webhook(@RequestBody Map<String,Object> r){payments.handleWebhook(r);return Map.of("message","OK");}
    @PostMapping("/admin/{orderCode}/confirm-refund")
    public Map<String,Object> confirmRefund(@PathVariable @Positive long orderCode,@Valid @RequestBody RefundConfirm r){return booking.confirmRefund(orderCode,r.refundReference());}
}
