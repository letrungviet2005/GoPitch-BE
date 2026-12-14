package com.gopitch.GoPitch.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import lombok.Getter;
import lombok.Setter;

@Component
@ConfigurationProperties(prefix = "fourstars.payos")
@Getter
@Setter
public class PayOSProperties {
    private String clientId = "";
    private String apiKey = "";
    private String checksumKey = "";
    private String returnUrl = "http://localhost:5173/payment-success";
    private String cancelUrl = "http://localhost:5173/payment-failed";
    private String webhookUrl = "";
    /**
     * Chế độ giả lập cho môi trường dev/local: không gọi PayOS thật, dùng trang
     * thanh toán nội bộ. BẬT bằng biến môi trường PAYOS_MOCK=true.
     * TUYỆT ĐỐI không bật trên production.
     */
    private boolean mock = false;

    /**
     * Cho phép tạo giao dịch PayOS thật trên sân demoData=true (mặc định false để bảo vệ;
     * chỉ bật ở môi trường local/demo khi chủ động kiểm thử quét mã VietQR PayOS thật).
     */
    private boolean allowDemoRealPayment = false;

    /**
     * Base URL cho trang thanh toán giả lập (chỉ dùng khi PAYOS_MOCK=true).
     * Mặc định trỏ về chính BE; nếu chạy mobile trên Android emulator thì
     * cần đặt PAYOS_MOCK_BASE_URL=http://10.0.2.2:8080 để WebView mở được.
     */
    private String mockBaseUrl = "http://localhost:8080";

    /** Có thể dùng PayOS thật hay không (cần đủ clientId/apiKey/checksumKey). */
    public boolean isConfigured() {
        return !clientId.isBlank() && !apiKey.isBlank() && !checksumKey.isBlank();
    }
}
