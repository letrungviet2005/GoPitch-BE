package com.gopitch.GoPitch.service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gopitch.GoPitch.domain.Club;
import com.gopitch.GoPitch.domain.ClubApprovalAudit;
import com.gopitch.GoPitch.domain.PitchModelAsset;
import com.gopitch.GoPitch.domain.User;
import com.gopitch.GoPitch.domain.request.club.ClubRequestDTO;
import com.gopitch.GoPitch.domain.response.club.ClubResponseDTO;
import com.gopitch.GoPitch.repository.ClubApprovalAuditRepository;
import com.gopitch.GoPitch.repository.ClubRepository;
import com.gopitch.GoPitch.repository.PitchModelAssetRepository;
import com.gopitch.GoPitch.repository.UserRepository;
import com.gopitch.GoPitch.util.SecurityUtil;
import com.gopitch.GoPitch.util.error.BadRequestException;
import com.gopitch.GoPitch.util.error.PermissionException;
import com.gopitch.GoPitch.util.error.ResourceNotFoundException;

/**
 * Quản lý luồng Nháp (DRAFT) -> Chờ duyệt (PENDING_REVIEW) -> Đã duyệt (APPROVED) / Từ chối (REJECTED),
 * đồng thời hỗ trợ bản sửa chờ duyệt cho sân đã công khai mà không gián đoạn booking.
 */
@Service
public class ClubApprovalService {
    private final ClubRepository clubs;
    private final ClubService clubService;
    private final PitchModelAssetRepository modelAssets;
    private final ClubApprovalAuditRepository audits;
    private final UserRepository users;
    private final ObjectMapper mapper;

    public ClubApprovalService(
            ClubRepository clubs,
            ClubService clubService,
            PitchModelAssetRepository modelAssets,
            ClubApprovalAuditRepository audits,
            UserRepository users,
            ObjectMapper mapper) {
        this.clubs = clubs;
        this.clubService = clubService;
        this.modelAssets = modelAssets;
        this.audits = audits;
        this.users = users;
        this.mapper = mapper;
    }

    @Transactional
    public ClubResponseDTO createDraftClub(ClubRequestDTO requestDTO) {
        requestDTO.setActive(true);
        ClubResponseDTO created = clubService.createClub(requestDTO);
        Club club = clubs.findById(created.getId()).orElseThrow();
        club.setActive(true);
        club.setApprovalStatus("DRAFT");
        club.setOwnerEdited(true);
        clubs.save(club);
        return clubService.getClubByIdForOwner(club.getId());
    }

    @Transactional
    public Map<String, Object> submitForReview(long clubId) {
        Club club = clubs.findById(clubId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy CLB id: " + clubId));
        User actor = requireOwnerOrAdmin(club);

        if ("APPROVED".equals(club.getApprovalStatus())) {
            if (club.getPendingRevisionJson() == null || club.getPendingRevisionJson().isBlank()) {
                throw new BadRequestException("Sân đã được duyệt và không có bản sửa mới nào để gửi");
            }
            club.setPendingRevisionStatus("PENDING_REVIEW");
        } else if ("DRAFT".equals(club.getApprovalStatus()) || "REJECTED".equals(club.getApprovalStatus())) {
            club.setApprovalStatus("PENDING_REVIEW");
            club.setRejectionReason(null);
        } else {
            throw new BadRequestException("Trạng thái hiện tại không thể gửi duyệt: " + club.getApprovalStatus());
        }

        // Chuyển các file GLB nháp hoặc từng bị từ chối của CLB sang chờ duyệt.
        for (PitchModelAsset asset : modelAssets.findByClubIdOrderByVersionNumberDesc(clubId)) {
            if ("DRAFT".equals(asset.getStatus()) || "REJECTED".equals(asset.getStatus())) {
                asset.setStatus("PENDING_REVIEW");
                modelAssets.save(asset);
            }
        }

        club.setOwnerEdited(true);
        clubs.save(club);
        recordAudit(club.getId(), club.getPublishedVersion(), "SUBMIT", actor.getEmail(), null);
        return moderationSummary(club);
    }

    @Transactional
    public Map<String, Object> submitRevisionForApprovedClub(long clubId, ClubRequestDTO revisionDto) {
        Club club = clubs.findById(clubId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy CLB id: " + clubId));
        User actor = requireOwnerOrAdmin(club);
        if (!"APPROVED".equals(club.getApprovalStatus())) {
            throw new BadRequestException("Chỉ dùng bản sửa chờ duyệt cho sân đã công khai (APPROVED)");
        }
        if (revisionDto.getName() == null || revisionDto.getName().isBlank()
                || revisionDto.getAddress() == null || revisionDto.getAddress().isBlank()) {
            throw new BadRequestException("Tên và địa chỉ sân là bắt buộc trong bản sửa");
        }
        try {
            club.setPendingRevisionJson(mapper.writeValueAsString(revisionDto));
        } catch (Exception ex) {
            throw new BadRequestException("Không thể lưu dữ liệu bản sửa: " + ex.getMessage());
        }
        club.setPendingRevisionStatus("PENDING_REVIEW");
        club.setOwnerEdited(true);
        clubs.save(club);

        for (PitchModelAsset asset : modelAssets.findByClubIdOrderByVersionNumberDesc(clubId)) {
            if ("DRAFT".equals(asset.getStatus())) {
                asset.setStatus("PENDING_REVIEW");
                modelAssets.save(asset);
            }
        }
        recordAudit(club.getId(), club.getPublishedVersion() + 1, "SUBMIT", actor.getEmail(), "Bản sửa chờ duyệt");
        return moderationSummary(club);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listModerationQueue() {
        requireAdmin();
        return clubs.findAll().stream()
                .filter(c -> "PENDING_REVIEW".equals(c.getApprovalStatus())
                        || "PENDING_REVIEW".equals(c.getPendingRevisionStatus()))
                .map(this::moderationSummary)
                .toList();
    }

    @Transactional
    public Map<String, Object> approveClub(long clubId, String note) {
        User admin = requireAdmin();
        Club club = clubs.findById(clubId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy CLB id: " + clubId));

        boolean hasPendingRevision = "APPROVED".equals(club.getApprovalStatus())
                && "PENDING_REVIEW".equals(club.getPendingRevisionStatus())
                && club.getPendingRevisionJson() != null;

        if (hasPendingRevision) {
            try {
                ClubRequestDTO rev = mapper.readValue(club.getPendingRevisionJson(), ClubRequestDTO.class);
                club.setName(rev.getName());
                club.setDescription(rev.getDescription());
                club.setAddress(rev.getAddress());
                if (rev.getPhoneNumber() != null) {
                    club.setPhoneNumber(rev.getPhoneNumber());
                }
                if (rev.getTimeStart() != null) {
                    club.setTimeStart(rev.getTimeStart());
                }
                if (rev.getTimeEnd() != null) {
                    club.setTimeEnd(rev.getTimeEnd());
                }
                if (rev.getImageAvatar() != null) {
                    club.setImageAvatar(rev.getImageAvatar());
                }
            } catch (Exception ex) {
                throw new BadRequestException("Không thể áp dụng bản sửa chờ duyệt: " + ex.getMessage());
            }
            club.setPendingRevisionJson(null);
            club.setPendingRevisionStatus(null);
            club.setPublishedVersion(club.getPublishedVersion() + 1);
        } else if ("PENDING_REVIEW".equals(club.getApprovalStatus())) {
            club.setApprovalStatus("APPROVED");
            club.setRejectionReason(null);
            club.setPublishedVersion(Math.max(1, club.getPublishedVersion()));
        } else {
            throw new BadRequestException("CLB không nằm trong hàng chờ duyệt");
        }

        // Duyệt các model 3D đang chờ duyệt và archive model cũ cùng phạm vi (pitch/club).
        List<PitchModelAsset> clubAssets = modelAssets.findByClubIdOrderByVersionNumberDesc(clubId);
        List<PitchModelAsset> pendingAssets = clubAssets.stream()
                .filter(a -> "PENDING_REVIEW".equals(a.getStatus()))
                .toList();
        if (!pendingAssets.isEmpty()) {
            for (PitchModelAsset old : clubAssets) {
                if ("APPROVED".equals(old.getStatus())) {
                    old.setStatus("ARCHIVED");
                    modelAssets.save(old);
                }
            }
            for (PitchModelAsset next : pendingAssets) {
                next.setStatus("APPROVED");
                next.setReviewedBy(admin.getEmail());
                next.setReviewedAt(Instant.now());
                next.setRejectionReason(null);
                modelAssets.save(next);
            }
        }

        club.setApprovedBy(admin.getEmail());
        club.setApprovedAt(Instant.now());
        clubs.save(club);

        recordAudit(club.getId(), club.getPublishedVersion(), "APPROVE", admin.getEmail(), note);
        return moderationSummary(club);
    }

    @Transactional
    public Map<String, Object> rejectClub(long clubId, String reason) {
        User admin = requireAdmin();
        if (reason == null || reason.isBlank()) {
            throw new BadRequestException("Lý do từ chối là bắt buộc");
        }
        Club club = clubs.findById(clubId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy CLB id: " + clubId));

        if ("APPROVED".equals(club.getApprovalStatus()) && "PENDING_REVIEW".equals(club.getPendingRevisionStatus())) {
            club.setPendingRevisionStatus("REJECTED");
            club.setRejectionReason(reason.trim());
        } else if ("PENDING_REVIEW".equals(club.getApprovalStatus())) {
            club.setApprovalStatus("REJECTED");
            club.setRejectionReason(reason.trim());
        } else {
            throw new BadRequestException("CLB không nằm trong hàng chờ duyệt");
        }

        for (PitchModelAsset asset : modelAssets.findByClubIdOrderByVersionNumberDesc(clubId)) {
            if ("PENDING_REVIEW".equals(asset.getStatus())) {
                asset.setStatus("REJECTED");
                asset.setReviewedBy(admin.getEmail());
                asset.setReviewedAt(Instant.now());
                asset.setRejectionReason(reason.trim());
                modelAssets.save(asset);
            }
        }
        clubs.save(club);
        recordAudit(club.getId(), club.getPublishedVersion(), "REJECT", admin.getEmail(), reason.trim());
        return moderationSummary(club);
    }

    private void recordAudit(long clubId, int version, String action, String actor, String reason) {
        ClubApprovalAudit audit = new ClubApprovalAudit();
        audit.setClubId(clubId);
        audit.setVersionNumber(version);
        audit.setAction(action);
        audit.setActorEmail(actor);
        audit.setReason(reason);
        audit.setDecidedAt(Instant.now());
        audits.save(audit);
    }

    private Map<String, Object> moderationSummary(Club club) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("clubId", club.getId());
        m.put("name", club.getName());
        m.put("sport", club.getSport());
        m.put("city", club.getCity());
        m.put("area", club.getArea());
        m.put("address", club.getAddress());
        m.put("listingType", club.getListingType());
        m.put("approvalStatus", club.getApprovalStatus());
        m.put("pendingRevisionStatus", club.getPendingRevisionStatus());
        m.put("publishedVersion", club.getPublishedVersion());
        m.put("approvedBy", club.getApprovedBy());
        m.put("approvedAt", club.getApprovedAt());
        m.put("rejectionReason", club.getRejectionReason());
        m.put("models", modelAssets.findByClubIdOrderByVersionNumberDesc(club.getId()).stream().map(a -> Map.of(
                "id", a.getId(),
                "pitchId", a.getPitch() == null ? 0L : a.getPitch().getId(),
                "version", a.getVersionNumber(),
                "status", a.getStatus(),
                "fileName", a.getOriginalFileName(),
                "fileUrl", "/api/v1/models/" + a.getId() + "/file"
        )).toList());
        return m;
    }

    private User requireOwnerOrAdmin(Club club) {
        String email = SecurityUtil.getCurrentUserLogin()
                .orElseThrow(() -> new PermissionException("Chưa đăng nhập"));
        User user = users.findByEmail(email)
                .orElseThrow(() -> new PermissionException("Tài khoản không tồn tại"));
        boolean isAdmin = user.getRole() != null && "ADMIN".equalsIgnoreCase(user.getRole().getName());
        if (isAdmin) {
            return user;
        }
        boolean isOwner = user.getRole() != null && "OWNER".equalsIgnoreCase(user.getRole().getName());
        if (!isOwner || club.getUser() == null || club.getUser().getId() != user.getId()) {
            throw new PermissionException("Bạn chỉ có thể thao tác trên sân của chính mình");
        }
        return user;
    }

    private User requireAdmin() {
        String email = SecurityUtil.getCurrentUserLogin()
                .orElseThrow(() -> new PermissionException("Chưa đăng nhập"));
        User user = users.findByEmail(email)
                .orElseThrow(() -> new PermissionException("Tài khoản không tồn tại"));
        if (user.getRole() == null || !"ADMIN".equalsIgnoreCase(user.getRole().getName())) {
            throw new PermissionException("Chỉ quản trị viên mới có quyền kiểm duyệt");
        }
        return user;
    }
}
