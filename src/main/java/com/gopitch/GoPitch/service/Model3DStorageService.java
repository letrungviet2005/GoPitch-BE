package com.gopitch.GoPitch.service;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gopitch.GoPitch.domain.Club;
import com.gopitch.GoPitch.domain.Pitch;
import com.gopitch.GoPitch.domain.PitchModelAsset;
import com.gopitch.GoPitch.domain.User;
import com.gopitch.GoPitch.repository.ClubRepository;
import com.gopitch.GoPitch.repository.PitchModelAssetRepository;
import com.gopitch.GoPitch.repository.PitchRepository;
import com.gopitch.GoPitch.repository.UserRepository;
import com.gopitch.GoPitch.util.SecurityUtil;
import com.gopitch.GoPitch.util.error.BadRequestException;
import com.gopitch.GoPitch.util.error.PermissionException;
import com.gopitch.GoPitch.util.error.ResourceNotFoundException;

/**
 * Lưu trữ và kiểm tra tính toàn vẹn/an toàn của file mô hình 3D (.glb tự chứa).
 */
@Service
public class Model3DStorageService {
    private static final int GLB_MAGIC = 0x46546C67; // "glTF"
    private static final int GLB_VERSION_2 = 2;
    private static final int CHUNK_TYPE_JSON = 0x4E4F534A; // "JSON"

    private final PitchModelAssetRepository assets;
    private final ClubRepository clubs;
    private final PitchRepository pitches;
    private final UserRepository users;
    private final ObjectMapper mapper;
    private final Path storageRoot;
    private final long maxBytes;

    public Model3DStorageService(
            PitchModelAssetRepository assets,
            ClubRepository clubs,
            PitchRepository pitches,
            UserRepository users,
            ObjectMapper mapper,
            @Value("${fourstars.model3d-dir:./uploads/models3d}") String model3dDir,
            @Value("${fourstars.model3d.max-bytes:26214400}") long maxBytes) {
        this.assets = assets;
        this.clubs = clubs;
        this.pitches = pitches;
        this.users = users;
        this.mapper = mapper;
        this.storageRoot = Paths.get(model3dDir).toAbsolutePath().normalize();
        this.maxBytes = maxBytes;
    }

    @Transactional
    public PitchModelAsset uploadGlb(long clubId, Long pitchId, MultipartFile file) {
        Club club = clubs.findById(clubId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy CLB id: " + clubId));
        User actor = requireClubManager(club);

        Pitch pitch = null;
        if (pitchId != null) {
            pitch = pitches.findById(pitchId)
                    .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy sân con id: " + pitchId));
            if (pitch.getClub() == null || pitch.getClub().getId() != club.getId()) {
                throw new BadRequestException("Sân con không thuộc CLB này");
            }
        }

        if (file == null || file.isEmpty()) {
            throw new BadRequestException("File mô hình 3D (.glb) không được rỗng");
        }
        String originalName = file.getOriginalFilename() == null ? "model.glb" : file.getOriginalFilename().trim();
        if (!originalName.toLowerCase(Locale.ROOT).endsWith(".glb")) {
            throw new BadRequestException("Chỉ chấp nhận định dạng GLB tự chứa (.glb)");
        }
        if (file.getSize() > maxBytes) {
            throw new BadRequestException("Kích thước file vượt quá giới hạn cho phép (" + (maxBytes / (1024 * 1024)) + " MB)");
        }

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new BadRequestException("Không thể đọc nội dung file tải lên");
        }
        validateSelfContainedGlb(bytes);

        String sha256 = sha256Hex(bytes);
        List<PitchModelAsset> existing = assets.findByClubIdOrderByVersionNumberDesc(clubId);
        int nextVersion = existing.isEmpty() ? 1 : existing.get(0).getVersionNumber() + 1;

        String safeFileName = "club-" + clubId + (pitch != null ? "-pitch-" + pitch.getId() : "")
                + "-v" + nextVersion + "-" + UUID.randomUUID() + ".glb";
        Path target = storageRoot.resolve(safeFileName).normalize();
        if (!target.startsWith(storageRoot)) {
            throw new BadRequestException("Đường dẫn lưu trữ không hợp lệ");
        }
        try {
            Files.createDirectories(storageRoot);
            Files.write(target, bytes);
        } catch (IOException ex) {
            throw new BadRequestException("Không thể lưu file mô hình 3D: " + ex.getMessage());
        }

        PitchModelAsset asset = new PitchModelAsset();
        asset.setClub(club);
        asset.setPitch(pitch);
        asset.setVersionNumber(nextVersion);
        asset.setStatus("PENDING_REVIEW".equals(club.getApprovalStatus()) ? "PENDING_REVIEW" : "DRAFT");
        asset.setStoragePath(target.toString());
        asset.setOriginalFileName(originalName);
        asset.setContentType("model/gltf-binary");
        asset.setFileSizeBytes(bytes.length);
        asset.setSha256(sha256);
        asset.setUploadedBy(actor.getEmail());
        asset.setUploadedAt(Instant.now());
        return assets.save(asset);
    }

    @Transactional
    public void removeAsset(long clubId, long assetId) {
        Club club = clubs.findById(clubId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy CLB id: " + clubId));
        requireClubManager(club);
        PitchModelAsset asset = assets.findWithClubById(assetId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy mô hình 3D id: " + assetId));
        if (asset.getClub().getId() != clubId) {
            throw new PermissionException("Mô hình không thuộc CLB này");
        }
        asset.setStatus("ARCHIVED");
        assets.save(asset);
    }

    @Transactional(readOnly = true)
    public List<PitchModelAsset> listPublicApprovedAssets(long clubId) {
        Club club = clubs.findById(clubId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy CLB id: " + clubId));
        if (!club.isActive() || !"APPROVED".equals(club.getApprovalStatus())) {
            return List.of();
        }
        return assets.findByClubIdAndStatusOrderByVersionNumberDesc(clubId, "APPROVED");
    }

    @Transactional(readOnly = true)
    public List<PitchModelAsset> listAllAssetsForManager(long clubId) {
        Club club = clubs.findById(clubId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy CLB id: " + clubId));
        requireClubManager(club);
        return assets.findByClubIdOrderByVersionNumberDesc(clubId);
    }

    @Transactional(readOnly = true)
    public Resource loadAssetResource(long assetId) {
        PitchModelAsset asset = assets.findWithClubById(assetId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy mô hình 3D id: " + assetId));

        if (!"APPROVED".equals(asset.getStatus()) || !"APPROVED".equals(asset.getClub().getApprovalStatus())) {
            // File nháp / chờ duyệt / bị từ chối chỉ chủ sân sở hữu hoặc Admin được đọc.
            requireClubManager(asset.getClub());
        }

        Path path = Paths.get(asset.getStoragePath()).toAbsolutePath().normalize();
        if (!path.startsWith(storageRoot) || !Files.isRegularFile(path)) {
            throw new ResourceNotFoundException("File mô hình 3D không tồn tại trên bộ nhớ");
        }
        try {
            return new ByteArrayResource(Files.readAllBytes(path));
        } catch (IOException ex) {
            throw new BadRequestException("Không thể đọc file mô hình 3D");
        }
    }

    public void validateSelfContainedGlb(byte[] bytes) {
        if (bytes == null || bytes.length < 20) {
            throw new BadRequestException("File GLB không hợp lệ (quá ngắn)");
        }
        if (bytes.length > maxBytes) {
            throw new BadRequestException("Kích thước file GLB vượt quá giới hạn cho phép");
        }
        ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        int magic = buf.getInt(0);
        int version = buf.getInt(4);
        int totalLength = buf.getInt(8);
        if (magic != GLB_MAGIC || version != GLB_VERSION_2) {
            throw new BadRequestException("File không phải chuẩn GLB nhị phân (glTF 2.0)");
        }
        if (totalLength != bytes.length) {
            throw new BadRequestException("Độ dài header GLB không khớp kích thước file");
        }
        int chunk0Length = buf.getInt(12);
        int chunk0Type = buf.getInt(16);
        if (chunk0Type != CHUNK_TYPE_JSON || chunk0Length <= 0 || 20L + chunk0Length > bytes.length) {
            throw new BadRequestException("Chunk JSON của file GLB không hợp lệ");
        }
        String jsonText = new String(bytes, 20, chunk0Length, StandardCharsets.UTF_8).trim();
        JsonNode root;
        try {
            root = mapper.readTree(jsonText);
        } catch (IOException ex) {
            throw new BadRequestException("Không thể phân tích JSON bên trong file GLB");
        }
        // Chặn mọi tham chiếu tài nguyên ngoài (chỉ chấp nhận bufferView nhúng hoặc data: URI).
        checkNoExternalUri(root.path("buffers"));
        checkNoExternalUri(root.path("images"));
    }

    private void checkNoExternalUri(JsonNode arrayNode) {
        if (!arrayNode.isArray()) {
            return;
        }
        Iterator<JsonNode> it = arrayNode.elements();
        while (it.hasNext()) {
            JsonNode item = it.next();
            JsonNode uriNode = item.get("uri");
            if (uriNode != null && uriNode.isTextual()) {
                String uri = uriNode.asText().trim();
                if (!uri.isEmpty() && !uri.toLowerCase(Locale.ROOT).startsWith("data:")) {
                    throw new BadRequestException("File GLB chứa tham chiếu ngoài không được phép: " + uri);
                }
            }
        }
    }

    private User requireClubManager(Club club) {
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
            throw new PermissionException("Bạn không có quyền thao tác trên CLB này");
        }
        return user;
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
