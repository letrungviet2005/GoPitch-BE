package com.gopitch.GoPitch.domain;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Metadata và phiên bản mô hình 3D (.glb) gắn với từng sân vật lý (Pitch) hoặc cụm sân (Club).
 */
@Entity
@Table(name = "pitch_model_assets", indexes = {
        @Index(name = "idx_model_assets_club", columnList = "club_id"),
        @Index(name = "idx_model_assets_pitch", columnList = "pitch_id"),
        @Index(name = "idx_model_assets_status", columnList = "status")
})
@Getter
@Setter
@NoArgsConstructor
public class PitchModelAsset {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "club_id", nullable = false)
    private Club club;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "pitch_id", nullable = true)
    private Pitch pitch;

    @Column(name = "version_number", nullable = false)
    private int versionNumber = 1;

    /** DRAFT | PENDING_REVIEW | APPROVED | REJECTED | ARCHIVED */
    @Column(nullable = false, length = 30)
    private String status = "DRAFT";

    @Column(name = "storage_path", nullable = false, length = 500)
    private String storagePath;

    @Column(name = "original_file_name", nullable = false, length = 255)
    private String originalFileName;

    @Column(name = "content_type", nullable = false, length = 100)
    private String contentType = "model/gltf-binary";

    @Column(name = "file_size_bytes", nullable = false)
    private long fileSizeBytes;

    @Column(nullable = false, length = 64)
    private String sha256;

    @Column(name = "uploaded_by", length = 120)
    private String uploadedBy;

    @Column(name = "uploaded_at", nullable = false)
    private Instant uploadedAt = Instant.now();

    @Column(name = "reviewed_by", length = 120)
    private String reviewedBy;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Column(name = "rejection_reason", length = 500)
    private String rejectionReason;
}
