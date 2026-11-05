package com.gopitch.GoPitch.service;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import com.gopitch.GoPitch.config.PayOSProperties;
import com.gopitch.GoPitch.util.error.BadRequestException;
import com.gopitch.GoPitch.util.error.DuplicateResourceException;

@Service
public class PaymentService {

    private final PayOSProperties payOSProperties;
    private final BookingService booking;
    private final com.gopitch.GoPitch.repository.PaymentOrderRepository orders;
    private final RestTemplate restTemplate;
    private final com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();

    public PaymentService(PayOSProperties properties, BookingService booking, com.gopitch.GoPitch.repository.PaymentOrderRepository orders) {
        this.payOSProperties=properties;this.booking=booking;this.orders=orders;
        var factory=new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);factory.setReadTimeout(10000);restTemplate=new RestTemplate(factory);
    }

    @org.springframework.transaction.annotation.Transactional
    public Map<String, Object> createPaymentLink(long clubId, List<Long> calendarIds, String key) {
        validatePayOSConfig();

        var order=booking.prepare(clubId, calendarIds, key);
        order=orders.lockById(order.getId()).orElseThrow();
        if(order.getCheckoutUrl()!=null || !order.getState().equals("PENDING")) return booking.result(order);
        if(order.getExpiresAt().isBefore(java.time.Instant.now())) throw new BadRequestException("Đơn đã hết hạn, hãy tạo yêu cầu mới");
        long orderCode=order.getId();
        int amount=Math.toIntExact(order.getAmount());
        String description = "GO-PITCH " + orderCode;
        String returnUrl = payOSProperties.getReturnUrl();
        String cancelUrl = payOSProperties.getCancelUrl();

        String signatureData = "amount=" + amount + "&cancelUrl=" + cancelUrl + "&description=" + description
                + "&orderCode=" + orderCode + "&returnUrl=" + returnUrl;
        String signature = hmacSha256(payOSProperties.getChecksumKey(), signatureData);

        Map<String, Object> requestBody = new HashMap<>();
        requestBody.put("orderCode", orderCode);
        requestBody.put("amount", amount);
        requestBody.put("description", description);
        requestBody.put("cancelUrl", cancelUrl);
        requestBody.put("returnUrl", returnUrl);
        requestBody.put("signature", signature);
        requestBody.put("expiredAt", order.getExpiresAt().getEpochSecond());

        HttpEntity<Map<String, Object>> entity = new HttpEntity<>(requestBody, payOSHeaders());
        ResponseEntity<Map> response = restTemplate.postForEntity(
                "https://api-merchant.payos.vn/v2/payment-requests", entity, Map.class);

        Object data = response.getBody() != null ? response.getBody().get("data") : null;
        if (data instanceof Map<?, ?> dataMap) {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = new HashMap<>((Map<String, Object>) dataMap);
            result.put("orderCode", orderCode);
            order.setCheckoutUrl(String.valueOf(result.get("checkoutUrl")));
            orders.save(order);
            return booking.result(order);
        }
        throw new BadRequestException("Không thể tạo link thanh toán PayOS.");
    }

    @org.springframework.transaction.annotation.Transactional
    public Map<String,Object> confirmPayment(long orderCode) {
        var order=booking.owned(orderCode);
        order=orders.lockById(orderCode).orElseThrow();
        if(!List.of("PENDING", "PROCESSING").contains(order.getState())) return booking.result(order);
        validatePayOSConfig();
        ResponseEntity<Map> response=restTemplate.exchange("https://api-merchant.payos.vn/v2/payment-requests/"+orderCode,
            HttpMethod.GET,new HttpEntity<>(payOSHeaders()),Map.class);
        if(response.getBody()==null || !(response.getBody().get("data") instanceof Map<?,?> data)) throw new BadRequestException("Không lấy được trạng thái thanh toán");
        if(!String.valueOf(orderCode).equals(String.valueOf(data.get("orderCode")))) throw new BadRequestException("Sai mã đơn hàng");
        if(!"PAID".equals(data.get("status"))) {
            if (!(data.get("status") instanceof String status) || status.isBlank())
                throw new BadRequestException("Không lấy được trạng thái thanh toán");
            order.setState(status);
            orders.save(order);
            return booking.result(order);
        }
        return booking.settle(orderCode,Long.parseLong(data.get("amountPaid").toString()));
    }

    public void handleWebhook(Map<String,Object> payload) {
        validatePayOSConfig();
        vn.payos.type.WebhookData verified;
        try {
            if(!(payload.get("data") instanceof Map<?,?> data)) throw new IllegalArgumentException();
            // SDK 1.0.1 has builder-only DTOs; use its builder, never a home-grown verifier.
            var builder=vn.payos.type.WebhookData.builder();
            for(var method:builder.getClass().getMethods()) {
                if(method.getParameterCount()!=1 || !data.containsKey(method.getName())) continue;
                Object raw=data.get(method.getName());
                if(raw!=null) method.invoke(builder,mapper.convertValue(raw,method.getParameterTypes()[0]));
            }
            var webhook=vn.payos.type.Webhook.builder().code(String.valueOf(payload.get("code")))
                .desc(String.valueOf(payload.get("desc"))).success(Boolean.TRUE.equals(payload.get("success")))
                .signature(String.valueOf(payload.get("signature"))).data(builder.build()).build();
            verified=new vn.payos.PayOS(payOSProperties.getClientId(),payOSProperties.getApiKey(),payOSProperties.getChecksumKey()).verifyPaymentWebhookData(webhook);
        } catch(Exception e) {throw new BadRequestException("Chữ ký webhook không hợp lệ");}
        if(!Boolean.TRUE.equals(payload.get("success")) || !"00".equals(verified.getCode()) || !"VND".equals(verified.getCurrency())) return;
        // Provider verification probes may reference no local order. Never create one from webhook data.
        if(!orders.existsById(verified.getOrderCode())) return;
        booking.settle(verified.getOrderCode(),verified.getAmount());
    }

    private HttpHeaders payOSHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("x-client-id", payOSProperties.getClientId());
        headers.set("x-api-key", payOSProperties.getApiKey());
        return headers;
    }

    private void validatePayOSConfig() {
        if (payOSProperties.getClientId().isBlank()
                || payOSProperties.getApiKey().isBlank()
                || payOSProperties.getChecksumKey().isBlank()) {
            throw new BadRequestException("PayOS chưa được cấu hình. Vui lòng thiết lập biến môi trường PayOS.");
        }
    }

    private String hmacSha256(String key, String data) {
        try {
            Mac sha256Hmac = Mac.getInstance("HmacSHA256");
            SecretKeySpec secretKey = new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
            sha256Hmac.init(secretKey);
            byte[] hash = sha256Hmac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) {
                    hexString.append('0');
                }
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new BadRequestException("Không thể tạo chữ ký thanh toán.");
        }
    }
}
