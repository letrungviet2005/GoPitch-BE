package com.gopitch.GoPitch.controller.client;

import java.net.URI;
import java.util.HashMap;
import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

import com.gopitch.GoPitch.config.PayOSProperties;
import com.gopitch.GoPitch.repository.PaymentOrderRepository;
import com.gopitch.GoPitch.service.BookingService;

import jakarta.servlet.http.HttpServletRequest;
import com.gopitch.GoPitch.util.error.BadRequestException;

/**
 * Trang thanh toán giả lập cho môi trường dev/local.
 *
 * Chỉ được đăng ký khi `fourstars.payos.mock=true` (PAYOS_MOCK=true).
 * Cho phép kiểm chứng trọn luồng đặt sân mà không cần credential PayOS thật:
 *   - GET  /api/v1/payment/mock/checkout?orderCode=..&amount=..&description=..
 *   - GET  /api/v1/payment/mock/complete?orderCode=..   -> thanh toán thành công
 *   - GET  /api/v1/payment/mock/cancel?orderCode=..     -> huỷ thanh toán
 *
 * TUYỆT ĐỐI không bật trên production.
 */
@RestController
@Profile({"dev", "demo"})
@RequestMapping("/api/v1/payment/mock")
@ConditionalOnProperty(name = "fourstars.payos.mock", havingValue = "true")
public class MockPayOSController {

    private final PaymentOrderRepository orders;
    private final BookingService booking;
    private final PayOSProperties properties;

    public MockPayOSController(PaymentOrderRepository orders, BookingService booking,
            PayOSProperties properties) {
        this.orders = orders;
        this.booking = booking;
        this.properties = properties;
    }

    @GetMapping(value = "/checkout", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> checkout(@RequestParam long orderCode,
            @RequestParam long amount,
            @RequestParam(required = false) String description) {        String html = """
                <!DOCTYPE html>
                <html lang="vi">
                <head>
                <meta charset="utf-8"/>
                <meta name="viewport" content="width=device-width,initial-scale=1"/>
                <title>Thanh toán (mock) — GoPitch</title>
                <style>
                body{font-family:-apple-system,Segoe UI,Roboto,sans-serif;background:#f5f7f6;margin:0;padding:24px;}
                .card{background:#fff;border-radius:16px;padding:24px;max-width:420px;margin:24px auto;box-shadow:0 8px 24px rgba(0,0,0,.08);}
                h1{font-size:20px;margin:0 0 4px;}
                .muted{color:#667;margin:0 0 20px;font-size:14px;}
                .row{display:flex;justify-content:space-between;padding:8px 0;border-bottom:1px solid #eee;font-size:14px;}
                .total{font-size:22px;font-weight:800;color:#059669;margin:16px 0 24px;}
                a.btn{display:block;text-align:center;padding:14px;border-radius:12px;text-decoration:none;font-weight:700;margin-bottom:10px;}
                .pay{background:#059669;color:#fff;}
                .cancel{background:#f1f5f4;color:#334;}
                </style>
                </head>
                <body>
                <div class="card">
                <h1>Cổng thanh toán GoPitch (MOCK)</h1>
                <p class="muted">%s</p>
                <div class="row"><span>Mã đơn</span><b>#%d</b></div>
                <div class="row"><span>Số tiền</span><b>%s đ</b></div>
                <div class="total">%s đ</div>
                <a class="btn pay" href="/api/v1/payment/mock/complete-redirect?orderCode=%d">Thanh toán thành công</a>
                <a class="btn cancel" href="/api/v1/payment/mock/cancel-redirect?orderCode=%d">Huỷ thanh toán</a>
                </div>
                </body>
                </html>
                """.formatted(
                HtmlUtils.htmlEscape(description == null ? "Thanh toán mô phỏng cho môi trường dev/local" : description),
                orderCode,
                String.format("%,d", amount),
                String.format("%,d", amount),
                orderCode,
                orderCode);
        return ResponseEntity.ok(html);
    }

    @GetMapping("/complete")
    public ResponseEntity<Map<String, Object>> complete(@RequestParam long orderCode) {
        var order = orders.findById(orderCode)
                .orElseThrow(() -> new BadRequestException("Đơn hàng không tồn tại"));
        Map<String, Object> result;
        if ("PENDING".equals(order.getState()) || "PROCESSING".equals(order.getState())) {
            result = booking.settle(orderCode, order.getAmount());
        } else {
            result = booking.result(order);
        }
        result.put("redirectUrl", properties.getReturnUrl());
        return ResponseEntity.ok(result);
    }

    @GetMapping(value = "/result", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> result(@RequestParam long orderCode,
            @RequestParam(required = false, defaultValue = "success") String status) {
        boolean ok = "success".equalsIgnoreCase(status);
        String html = """
                <!DOCTYPE html>
                <html lang="vi"><head><meta charset="utf-8"/>
                <meta name="viewport" content="width=device-width,initial-scale=1"/>
                <title>GoPitch — %s</title>
                <style>body{font-family:-apple-system,Segoe UI,Roboto,sans-serif;background:#f5f7f6;display:flex;align-items:center;justify-content:center;height:100vh;margin:0;}
                .card{background:#fff;border-radius:16px;padding:32px;text-align:center;max-width:360px;box-shadow:0 8px 24px rgba(0,0,0,.08);}
                .icon{font-size:44px;} h1{font-size:18px;margin:12px 0 6px;} p{color:#667;font-size:14px;margin:0;}</style>
                </head><body><div class="card"><div class="icon">%s</div><h1>%s</h1><p>Mã đơn #%d</p></div></body></html>
                """.formatted(
                ok ? "Thanh toán thành công" : "Đã huỷ thanh toán",
                ok ? "✅" : "🚫",
                ok ? "Thanh toán thành công" : "Đã huỷ thanh toán",
                orderCode);
        return ResponseEntity.ok(html);
    }

    /**
     * Biến thể dùng cho WebView: chuyển hướng (302) về return/cancel URL kèm
     * mã đơn để app bắt được sự kiện quay lại và gọi `/payment/confirm-payment`.
     */
    @GetMapping("/complete-redirect")
    public ResponseEntity<Void> completeRedirect(@RequestParam long orderCode,
            HttpServletRequest request) {
        var order = orders.findById(orderCode)
                .orElseThrow(() -> new BadRequestException("Đơn hàng không tồn tại"));
        if ("PENDING".equals(order.getState()) || "PROCESSING".equals(order.getState())) {
            booking.settle(orderCode, order.getAmount());
        }
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(mockResultUrl(request, orderCode, "success")))
                .build();
    }

    @GetMapping("/cancel-redirect")
    public ResponseEntity<Void> cancelRedirect(@RequestParam long orderCode,
            HttpServletRequest request) {
        var order = orders.findById(orderCode)
                .orElseThrow(() -> new BadRequestException("Đơn hàng không tồn tại"));
        if ("PENDING".equals(order.getState())) {
            order.setState("CANCELLED");
            orders.save(order);
        }
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(mockResultUrl(request, orderCode, "cancel")))
                .build();
    }

    /**
     * URL trang kết quả: dùng đúng host mà client đang gọi (VD `10.0.2.2` khi
     * app chạy trên Android emulator) để WebView mở được, thay vì `localhost`
     * vốn trỏ về chính máy ảo.
     */
    private String mockResultUrl(HttpServletRequest request, long orderCode, String status) {
        String configuredBase = properties.getMockBaseUrl();
        String base = configuredBase;
        String configuredHost = extractHost(configuredBase);
        String forwardedHost = request.getHeader("X-Forwarded-Host");
        String rawHost = forwardedHost != null && !forwardedHost.isBlank()
                ? forwardedHost.split(",")[0].trim()
                : request.getHeader("Host");
        if (rawHost != null && !rawHost.isBlank() && isAllowedDevHost(rawHost, configuredHost)) {
            String scheme = request.getHeader("X-Forwarded-Proto");
            if (scheme == null || scheme.isBlank()) {
                scheme = request.getScheme();
            }
            if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                base = scheme.toLowerCase(java.util.Locale.ROOT) + "://" + rawHost;
            }
        }
        String safeStatus = "success".equalsIgnoreCase(status) ? "success" : "cancel";
        return base + "/api/v1/payment/mock/result?orderCode=" + orderCode
                + "&status=" + safeStatus;
    }

    private static String extractHost(String url) {
        try {
            URI uri = URI.create(url);
            return uri.getHost();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static boolean isAllowedDevHost(String rawHost, String configuredHost) {
        if (rawHost.contains("/") || rawHost.contains("@") || rawHost.contains("\\") || rawHost.contains(" ")) {
            return false;
        }
        String hostOnly = rawHost;
        int colon = rawHost.indexOf(':');
        if (colon >= 0) {
            String portPart = rawHost.substring(colon + 1);
            if (!portPart.matches("\\d{1,5}")) {
                return false;
            }
            hostOnly = rawHost.substring(0, colon);
        }
        String lower = hostOnly.toLowerCase(java.util.Locale.ROOT);
        return "localhost".equals(lower)
                || "127.0.0.1".equals(lower)
                || "10.0.2.2".equals(lower)
                || (configuredHost != null && configuredHost.equalsIgnoreCase(lower));
    }

    @GetMapping("/status/{orderCode}")
    public ResponseEntity<Map<String, Object>> status(@PathVariable long orderCode) {
        var order = orders.findById(orderCode)
                .orElseThrow(() -> new BadRequestException("Đơn hàng không tồn tại"));
        return ResponseEntity.status(HttpStatus.OK).body(booking.result(order));
    }
}
