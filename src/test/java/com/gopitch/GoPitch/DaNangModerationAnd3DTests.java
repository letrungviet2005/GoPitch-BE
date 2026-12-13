package com.gopitch.GoPitch;

import com.gopitch.GoPitch.domain.*;
import com.gopitch.GoPitch.domain.request.club.ClubRequestDTO;
import com.gopitch.GoPitch.repository.*;
import com.gopitch.GoPitch.service.*;
import com.gopitch.GoPitch.util.error.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class DaNangModerationAnd3DTests {

    @Autowired DaNangVenueImportService importService;
    @Autowired ClubApprovalService approvalService;
    @Autowired Model3DStorageService model3dService;
    @Autowired ClubService clubService;
    @Autowired ClubRepository clubRepo;
    @Autowired ClubApprovalAuditRepository auditRepo;
    @Autowired UserRepository userRepo;
    @Autowired RoleRepository roleRepo;
    @Autowired MockMvc mvc;

    User ownerA, ownerB, admin;

    @BeforeEach
    void setup() {
        Role ownerRole = roleRepo.findByName("OWNER").orElseGet(() -> {
            Role r = new Role(); r.setName("OWNER"); r.setActive(true); return roleRepo.save(r);
        });
        Role adminRole = roleRepo.findByName("ADMIN").orElseGet(() -> {
            Role r = new Role(); r.setName("ADMIN"); r.setActive(true); return roleRepo.save(r);
        });
        ownerA = makeUser(ownerRole, "ownerA");
        ownerB = makeUser(ownerRole, "ownerB");
        admin = makeUser(adminRole, "admin");
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private User makeUser(Role role, String prefix) {
        User u = new User();
        u.setName(prefix);
        u.setEmail(prefix + "-" + UUID.randomUUID() + "@example.test");
        u.setPassword("hashed-password-123");
        u.setActive(true);
        u.setRole(role);
        return userRepo.save(u);
    }

    private void login(User u) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(u.getEmail(), null, List.of()));
    }

    private byte[] buildValidGlb(String jsonContent) {
        byte[] jsonBytes = jsonContent.getBytes(StandardCharsets.UTF_8);
        int pad = (4 - (jsonBytes.length % 4)) % 4;
        int chunkLen = jsonBytes.length + pad;
        int totalLen = 12 + 8 + chunkLen;
        ByteBuffer buf = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(0x46546C67); // "glTF"
        buf.putInt(2);          // version 2
        buf.putInt(totalLen);
        buf.putInt(chunkLen);
        buf.putInt(0x4E4F534A); // "JSON"
        buf.put(jsonBytes);
        for (int i = 0; i < pad; i++) buf.put((byte) 0x20);
        return buf.array();
    }

    @Test
    @SuppressWarnings("unchecked")
    void importDaNangCsvTwiceIsIdempotentAndProtectsOwnerEdits() throws Exception {
        // Lần 1: import 15 địa điểm Đà Nẵng vào PENDING_REVIEW / DIRECTORY
        Map<String, Object> first = importService.importFromCsv(false);
        assertEquals(15, first.get("totalCsvRows"));

        List<Club> seeded = clubRepo.findAll().stream()
                .filter(c -> c.getSeedKey() != null && c.getSeedKey().startsWith("dn-"))
                .toList();
        assertEquals(15, seeded.size());
        assertEquals(15, seeded.stream().map(Club::getSeedKey).distinct().count());
        assertTrue(seeded.stream().allMatch(c -> "DIRECTORY".equals(c.getListingType()) && !c.isOwnerVerified() && c.getUser() == null));

        // Đánh dấu 1 sân đã được chủ sân sửa -> lần import thứ 2 không được ghi đè
        Club edited = seeded.stream().filter(c -> "dn-betaera-badminton".equals(c.getSeedKey())).findFirst().orElseThrow();
        edited.setOwnerEdited(true);
        edited.setNotes("Ghi chú chủ sân đã cập nhật");
        clubRepo.save(edited);

        Map<String, Object> second = importService.importFromCsv(false);
        assertEquals(0, second.get("inserted"));
        assertTrue(((List<String>) second.get("skippedOwnerEdited")).contains("dn-betaera-badminton"));
        assertEquals("Ghi chú chủ sân đã cập nhật",
                clubRepo.findById(edited.getId()).orElseThrow().getNotes());

        // Sân PENDING_REVIEW không được xuất hiện trên public browse
        var publicPage = clubService.fetchAllClubs(org.springframework.data.domain.PageRequest.of(0, 50), null, true, "Đà Nẵng", null);
        assertTrue(publicPage.getResult().stream().noneMatch(c -> "PENDING_REVIEW".equals(c.getApprovalStatus())));
    }

    @Test
    void fullOwnerDraftGlbApprovalAndRevisionWorkflow() throws Exception {
        login(ownerA);
        ClubRequestDTO req = new ClubRequestDTO();
        req.setName("Sân Cầu Lông Hòa Xuân V1");
        req.setAddress("123 Hòa Xuân, Đà Nẵng");
        req.setPhoneNumber("0901234567");
        req.setTimeStart(LocalTime.of(6, 0));
        req.setTimeEnd(LocalTime.of(22, 0));

        var draft = approvalService.createDraftClub(req);
        long clubId = draft.getId();
        assertEquals("DRAFT", draft.getApprovalStatus());

        // Sân DRAFT không hiển thị trên public detail
        assertThrows(ResourceNotFoundException.class, () -> clubService.getClubById(clubId));

        // File sai định dạng & GLB có tham chiếu ngoài bị từ chối
        MockMultipartFile badExt = new MockMultipartFile("file", "bad.txt", "text/plain", "hello".getBytes());
        assertThrows(BadRequestException.class, () -> model3dService.uploadGlb(clubId, null, badExt));

        byte[] externalUriGlb = buildValidGlb("{\"asset\":{\"version\":\"2.0\"},\"buffers\":[{\"uri\":\"https://evil.example/a.bin\"}]}");
        MockMultipartFile badGlb = new MockMultipartFile("file", "ext.glb", "model/gltf-binary", externalUriGlb);
        assertThrows(BadRequestException.class, () -> model3dService.uploadGlb(clubId, null, badGlb));

        // Chủ sân khác (ownerB) không được upload hay gửi duyệt sân của ownerA
        byte[] validGlbBytes = buildValidGlb("{\"asset\":{\"version\":\"2.0\"},\"scenes\":[{}]}");
        MockMultipartFile goodGlb = new MockMultipartFile("file", "court.glb", "model/gltf-binary", validGlbBytes);
        login(ownerB);
        assertThrows(PermissionException.class, () -> model3dService.uploadGlb(clubId, null, goodGlb));
        assertThrows(PermissionException.class, () -> approvalService.submitForReview(clubId));

        // Owner A upload GLB hợp lệ -> khách công khai chưa được tải file nháp (403)
        login(ownerA);
        var asset = model3dService.uploadGlb(clubId, null, goodGlb);
        SecurityContextHolder.clearContext();
        mvc.perform(get("/api/v1/models/" + asset.getId() + "/file")).andExpect(status().isForbidden());

        // Owner A gửi duyệt -> Admin từ chối ghi lý do -> kiểm tra audit
        login(ownerA);
        approvalService.submitForReview(clubId);
        login(admin);
        approvalService.rejectClub(clubId, "Thiếu mô tả tiện ích");
        assertEquals("REJECTED", clubRepo.findById(clubId).orElseThrow().getApprovalStatus());
        assertTrue(auditRepo.findByClubIdOrderByDecidedAtDesc(clubId).stream().anyMatch(a -> "REJECT".equals(a.getAction())));

        // Owner A gửi lại -> Admin duyệt -> khách xem được sân & tải được GLB 200 OK
        login(ownerA);
        approvalService.submitForReview(clubId);
        login(admin);
        approvalService.approveClub(clubId, "Đạt tiêu chuẩn");
        assertEquals("APPROVED", clubRepo.findById(clubId).orElseThrow().getApprovalStatus());

        SecurityContextHolder.clearContext();
        assertEquals("Sân Cầu Lông Hòa Xuân V1", clubService.getClubById(clubId).getName());
        mvc.perform(get("/api/v1/models/" + asset.getId() + "/file")).andExpect(status().isOk());

        // Owner A gửi bản sửa V2 cho sân đã công khai -> khách VẪN thấy V1 cho đến khi Admin duyệt
        login(ownerA);
        ClubRequestDTO rev = new ClubRequestDTO();
        rev.setName("Sân Cầu Lông Hòa Xuân V2");
        rev.setAddress("123 Hòa Xuân, Đà Nẵng");
        rev.setPhoneNumber("0901234567");
        approvalService.submitRevisionForApprovedClub(clubId, rev);

        SecurityContextHolder.clearContext();
        assertEquals("Sân Cầu Lông Hòa Xuân V1", clubService.getClubById(clubId).getName());

        login(admin);
        approvalService.approveClub(clubId, "Duyệt bản V2");
        SecurityContextHolder.clearContext();
        var published = clubService.getClubById(clubId);
        assertEquals("Sân Cầu Lông Hòa Xuân V2", published.getName());
        assertEquals(2, published.getPublishedVersion());
    }
}
