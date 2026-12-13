package com.gopitch.GoPitch.controller.admin;

import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.gopitch.GoPitch.domain.PitchModelAsset;
import com.gopitch.GoPitch.domain.request.club.ClubRequestDTO;
import com.gopitch.GoPitch.domain.response.club.ClubResponseDTO;
import com.gopitch.GoPitch.service.ClubApprovalService;
import com.gopitch.GoPitch.service.DaNangVenueImportService;
import com.gopitch.GoPitch.service.Model3DStorageService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1")
public class ClubModerationController {

    private final ClubApprovalService approvalService;
    private final Model3DStorageService model3dService;
    private final DaNangVenueImportService daNangImportService;
    private final ObjectProvider<com.gopitch.GoPitch.service.DemoScheduleSeedService> demoScheduleSeedProvider;

    public ClubModerationController(
            ClubApprovalService approvalService,
            Model3DStorageService model3dService,
            DaNangVenueImportService daNangImportService,
            ObjectProvider<com.gopitch.GoPitch.service.DemoScheduleSeedService> demoScheduleSeedProvider) {
        this.approvalService = approvalService;
        this.model3dService = model3dService;
        this.daNangImportService = daNangImportService;
        this.demoScheduleSeedProvider = demoScheduleSeedProvider;
    }

    public record DecisionRequest(String reason) {}

    // --- OWNER: Tạo nháp, gửi duyệt, gửi bản sửa & quản lý GLB 3D ---

    @PostMapping("/owner/clubs/draft")
    public ResponseEntity<ClubResponseDTO> createDraft(@Valid @RequestBody ClubRequestDTO request) {
        return ResponseEntity.status(201).body(approvalService.createDraftClub(request));
    }

    @PostMapping("/owner/clubs/{clubId}/submit")
    public ResponseEntity<Map<String, Object>> submit(@PathVariable long clubId) {
        return ResponseEntity.ok(approvalService.submitForReview(clubId));
    }

    @PostMapping("/owner/clubs/{clubId}/revisions")
    public ResponseEntity<Map<String, Object>> submitRevision(
            @PathVariable long clubId,
            @RequestBody ClubRequestDTO revision) {
        return ResponseEntity.ok(approvalService.submitRevisionForApprovedClub(clubId, revision));
    }

    @PostMapping(value = "/owner/clubs/{clubId}/models", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, Object>> uploadModel(
            @PathVariable long clubId,
            @RequestParam(required = false) Long pitchId,
            @RequestParam("file") MultipartFile file) {
        PitchModelAsset saved = model3dService.uploadGlb(clubId, pitchId, file);
        return ResponseEntity.status(201).body(toAssetMap(saved));
    }

    @GetMapping("/owner/clubs/{clubId}/models")
    public ResponseEntity<List<Map<String, Object>>> listOwnerModels(@PathVariable long clubId) {
        return ResponseEntity.ok(model3dService.listAllAssetsForManager(clubId).stream().map(this::toAssetMap).toList());
    }

    @DeleteMapping("/owner/clubs/{clubId}/models/{assetId}")
    public ResponseEntity<Void> deleteModel(@PathVariable long clubId, @PathVariable long assetId) {
        model3dService.removeAsset(clubId, assetId);
        return ResponseEntity.noContent().build();
    }

    // --- ADMIN: Hàng chờ duyệt, duyệt/từ chối & import 15 sân Đà Nẵng ---

    @GetMapping("/admin/moderation/clubs")
    public ResponseEntity<List<Map<String, Object>>> queue() {
        return ResponseEntity.ok(approvalService.listModerationQueue());
    }

    @PostMapping("/admin/moderation/clubs/{clubId}/approve")
    public ResponseEntity<Map<String, Object>> approve(
            @PathVariable long clubId,
            @RequestBody(required = false) DecisionRequest body) {
        return ResponseEntity.ok(approvalService.approveClub(clubId, body == null ? null : body.reason()));
    }

    @PostMapping("/admin/moderation/clubs/{clubId}/reject")
    public ResponseEntity<Map<String, Object>> reject(
            @PathVariable long clubId,
            @RequestBody DecisionRequest body) {
        return ResponseEntity.ok(approvalService.rejectClub(clubId, body == null ? null : body.reason()));
    }

    @PostMapping("/admin/moderation/import-danang")
    public ResponseEntity<Map<String, Object>> importDaNang(
            @RequestParam(defaultValue = "false") boolean approveDemoDirectory) {
        return ResponseEntity.ok(daNangImportService.importFromCsv(approveDemoDirectory));
    }

    @PostMapping("/admin/moderation/import-danang-json")
    public ResponseEntity<Map<String, Object>> importDaNangJson() {
        return ResponseEntity.ok(daNangImportService.importEnrichmentFromJson());
    }

    @PostMapping("/admin/moderation/seed-demo-schedules")
    public ResponseEntity<Map<String, Object>> seedDemoSchedules(
            @RequestParam(defaultValue = "60") int days,
            @RequestParam(defaultValue = "2") int courts) {
        var seeder = demoScheduleSeedProvider.getIfAvailable();
        if (seeder == null) {
            return ResponseEntity.status(403).body(Map.of("message", "Chỉ bật trong môi trường dev/demo"));
        }
        return ResponseEntity.ok(seeder.seedAllPublicVenues(days, courts));
    }

    // --- PUBLIC / ACCESS-CONTROLLED 3D MODEL ACCESS ---

    @GetMapping("/clubs/{clubId}/models/public")
    public ResponseEntity<List<Map<String, Object>>> listPublicModels(@PathVariable long clubId) {
        return ResponseEntity.ok(model3dService.listPublicApprovedAssets(clubId).stream().map(this::toAssetMap).toList());
    }

    @GetMapping("/models/{assetId}/file")
    public ResponseEntity<Resource> downloadModelFile(@PathVariable long assetId) {
        Resource resource = model3dService.loadAssetResource(assetId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, "model/gltf-binary")
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=300")
                .body(resource);
    }

    private Map<String, Object> toAssetMap(PitchModelAsset a) {
        return Map.of(
                "id", a.getId(),
                "clubId", a.getClub().getId(),
                "pitchId", a.getPitch() == null ? 0L : a.getPitch().getId(),
                "versionNumber", a.getVersionNumber(),
                "status", a.getStatus(),
                "fileName", a.getOriginalFileName(),
                "fileSizeBytes", a.getFileSizeBytes(),
                "sha256", a.getSha256(),
                "fileUrl", "/api/v1/models/" + a.getId() + "/file");
    }
}
