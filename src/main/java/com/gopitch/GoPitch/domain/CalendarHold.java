package com.gopitch.GoPitch.domain;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Giữ chỗ tạm thời cho từng calendar slot trong thời gian chờ thanh toán PayOS (15 phút).
 * Unique constraint trên calendar_id đảm bảo tại một thời điểm chỉ một đơn giữ được slot.
 */
@Entity
@Table(name = "calendar_holds", uniqueConstraints = @UniqueConstraint(name = "uk_calendar_holds_calendar", columnNames = "calendar_id"))
@Getter
@Setter
@NoArgsConstructor
public class CalendarHold {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "calendar_id", nullable = false, unique = true)
    private Long calendarId;

    @Column(name = "order_id", nullable = false)
    private Long orderId;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;
}
