package com.gopitch.GoPitch.domain;
import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;

@Entity @Table(name="payment_orders", uniqueConstraints=@UniqueConstraint(columnNames={"user_id","request_key"}))
@Getter @Setter @NoArgsConstructor
public class PaymentOrder {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @Column(name="request_key", nullable=false, length=80) private String requestKey;
    @ManyToOne @JoinColumn(name="user_id", nullable=false) private User user;
    @ManyToOne @JoinColumn(name="club_id", nullable=false) private Club club;
    @Column(nullable=false, length=2000) private String calendarIds;
    private long amount;
    @Column(nullable=false) private String state = "PENDING";
    @Column(length=2000) private String checkoutUrl;
    @Column(name="qr_code", length=2000) private String qrCode;
    @Column(name="account_name", length=200) private String accountName;
    @Column(name="account_number", length=64) private String accountNumber;
    @Column(name="bin", length=32) private String bin;
    @Column(name="payment_link_id", length=120) private String paymentLinkId;
    private Instant createdAt = Instant.now();
    private Instant expiresAt = Instant.now().plusSeconds(900);
    private Long billId;
    @Column(name = "refund_reference", length = 120) private String refundReference;
    @Column(name = "refunded_at") private Instant refundedAt;
}
