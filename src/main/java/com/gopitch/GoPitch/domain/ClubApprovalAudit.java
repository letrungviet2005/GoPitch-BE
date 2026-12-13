package com.gopitch.GoPitch.domain;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Nhật ký kiểm duyệt sân & bản sửa đổi (actor, thời gian, phiên bản, lý do).
 */
@Entity
@Table(name = "club_approval_audits", indexes = @Index(name = "idx_club_approval_audits_club", columnList = "club_id"))
@Getter
@Setter
@NoArgsConstructor
public class ClubApprovalAudit {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "club_id", nullable = false)
    private Long clubId;

    @Column(name = "version_number", nullable = false)
    private int versionNumber;

    /** SUBMIT | APPROVE | REJECT */
    @Column(nullable = false, length = 30)
    private String action;

    @Column(name = "actor_email", nullable = false, length = 120)
    private String actorEmail;

    @Column(length = 500)
    private String reason;

    @Column(name = "decided_at", nullable = false)
    private Instant decidedAt = Instant.now();
}
