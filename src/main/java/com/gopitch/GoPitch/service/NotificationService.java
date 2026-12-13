package com.gopitch.GoPitch.service;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Dịch vụ thông báo (Email xác nhận đặt sân, đặt lại mật khẩu).
 * Hiện chạy ở chế độ stub ghi log an toàn khi chưa cấu hình SMTP/Email provider thực tế.
 */
@Service
public class NotificationService {
    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    public record SentNotification(String type, String recipient, String subject, String payload) {}

    private final List<SentNotification> sentLog = new CopyOnWriteArrayList<>();

    public void sendPasswordReset(String email, String resetToken) {
        log.info("[NOTIFICATION-STUB] Password reset issued for {}", email);
        sentLog.add(new SentNotification("PASSWORD_RESET", email, "Đặt lại mật khẩu GoPitch", resetToken));
    }

    public void sendBookingConfirmation(String email, long billId, long orderCode, long amount) {
        log.info("[NOTIFICATION-STUB] Booking confirmation for {} billId={} orderCode={} amount={}",
                email, billId, orderCode, amount);
        sentLog.add(new SentNotification("BOOKING_CONFIRMED", email,
                "Xác nhận đặt sân #" + orderCode,
                "billId=" + billId + ",amount=" + amount));
    }

    public List<SentNotification> getSentLog() {
        return List.copyOf(sentLog);
    }

    public void clearSentLog() {
        sentLog.clear();
    }
}
