package com.gopitch.GoPitch.domain;

import java.time.Instant;
import java.time.LocalTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;
import lombok.Getter;
import lombok.Setter;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.CascadeType;

@Entity
@Table(name = "clubs")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class Club {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private long id;

    @NotBlank(message = "Role name cannot be blank")
    @Size(max = 100, message = "Role name cannot exceed 100 characters")
    private String name;

    @Size(max = 255, message = "Description cannot exceed 255 characters")
    private String description;

    @NotBlank(message = "Address cannot be blank")
    @Size(max = 255, message = "Address cannot exceed 255 characters")
    private String address;

    @Size(max = 20, message = "Phone number cannot exceed 20 characters")
    private String phoneNumber;
    private boolean active = true;

    @Column(name = "seed_key", unique = true, length = 100)
    private String seedKey;

    @Column(length = 60)
    private String sport;

    @Column(length = 80)
    private String city;

    @Column(length = 100)
    private String area;

    @Column(name = "source_url", length = 500)
    private String sourceUrl;

    @Column(name = "second_source_url", length = 500)
    private String secondSourceUrl;

    @Column(name = "checked_on", length = 30)
    private String checkedOn;

    @Column(length = 500)
    private String notes;

    @Column(name = "public_hours_reference", length = 200)
    private String publicHoursReference;

    @Column(name = "public_hours_status", length = 40)
    private String publicHoursStatus;

    @Column(name = "hours_source_url", length = 500)
    private String hoursSourceUrl;

    @Column(name = "gallery_reference_url", length = 500)
    private String galleryReferenceUrl;

    @Column(name = "candidate_photo_url", length = 500)
    private String candidatePhotoUrl;

    @Column(name = "photo_publication_status", length = 50)
    private String photoPublicationStatus;

    @Column(name = "venue_details_reference", length = 600)
    private String venueDetailsReference;

    @Column(name = "booking_setup_status", length = 60)
    private String bookingSetupStatus;

    /** BOOKABLE (đặt trực tuyến) hoặc DIRECTORY (hồ sơ tham khảo danh bạ). */
    @Column(name = "listing_type", nullable = false, length = 30)
    private String listingType = "BOOKABLE";

    /** Nhãn "Dữ liệu minh họa" cho fixture demo tách riêng. */
    @Column(name = "demo_data", nullable = false)
    private boolean demoData = false;

    /** Chỉ bật đặt trực tuyến khi chủ sân đã được xác thực. */
    @Column(name = "owner_verified", nullable = false)
    private boolean ownerVerified = true;

    /** Đánh dấu chủ sân đã chỉnh sửa để import CSV không bao giờ ghi đè. */
    @Column(name = "owner_edited", nullable = false)
    private boolean ownerEdited = false;

    /** Luồng duyệt: DRAFT -> PENDING_REVIEW -> APPROVED / REJECTED. */
    @Column(name = "approval_status", nullable = false, length = 30)
    private String approvalStatus = "APPROVED";

    @Column(name = "published_version", nullable = false)
    private int publishedVersion = 1;

    @Column(name = "pending_revision_json", columnDefinition = "TEXT")
    private String pendingRevisionJson;

    @Column(name = "pending_revision_status", length = 30)
    private String pendingRevisionStatus;

    @Column(name = "approved_by", length = 120)
    private String approvedBy;

    @Column(name = "approved_at")
    private Instant approvedAt;

    @Column(name = "rejection_reason", length = 500)
    private String rejectionReason;

    @Column(name = "created_at")
    @JsonFormat(pattern = "dd-MM-yyyy HH:mm:ss a", timezone = "GMT+7")
    private Instant createdAt;

    @Column(name = "updated_at")
    @JsonFormat(pattern = "dd-MM-yyyy HH:mm:ss a", timezone = "GMT+7")
    private Instant updatedAt;

    @Column(name = "created_by")
    private String createdBy;

    @Column(name = "image_avatar")
    private String imageAvatar;

    @Column(name = "timeStart")
    private LocalTime timeStart;

    @Column(name = "timeEnd")
    private LocalTime timeEnd;

    // many club to one user

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = true)
    @JsonIgnoreProperties({ "hibernateLazyInitializer", "handler" })
    private User user;

    @OneToMany(mappedBy = "club", fetch = FetchType.LAZY, cascade = CascadeType.ALL)
    private List<Bill> bills;

    @OneToMany(mappedBy = "club", fetch = FetchType.LAZY, cascade = CascadeType.ALL)
    @JsonIgnoreProperties("club")
    private List<Comment> comments;

    private Double latitude;
    private Double longitude;

    // 1. Đối với Pitches
    @OneToMany(mappedBy = "club", fetch = FetchType.EAGER, cascade = CascadeType.ALL, orphanRemoval = true)
    @JsonIgnoreProperties("club")
    private List<Pitch> pitches;

    // 2. Đối với PitchPrices
    @OneToMany(mappedBy = "club", fetch = FetchType.LAZY, cascade = CascadeType.ALL, orphanRemoval = true)
    private List<PitchPrice> pitchPrices;

    // 3. Đối với ImageClubs
    @OneToMany(mappedBy = "club", fetch = FetchType.LAZY, cascade = CascadeType.ALL, orphanRemoval = true)
    private List<ImageClub> imageClubs;

    // 4. Đối với ExtraServices
    @OneToMany(mappedBy = "club", fetch = FetchType.LAZY, cascade = CascadeType.ALL, orphanRemoval = true)
    @JsonIgnoreProperties("club")
    private List<ExtraService> extraServices;

}
