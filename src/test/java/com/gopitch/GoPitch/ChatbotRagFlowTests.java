package com.gopitch.GoPitch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gopitch.GoPitch.domain.*;
import com.gopitch.GoPitch.repository.*;
import com.gopitch.GoPitch.service.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class ChatbotRagFlowTests {

    @Autowired ChatSessionRepository sessionRepo;
    @Autowired DaNangVenueImportService importService;
    @Autowired BookingService bookingService;
    @Autowired PaymentService paymentService;
    @Autowired UserRepository userRepo;
    @Autowired RoleRepository roleRepo;
    @Autowired ClubRepository clubRepo;
    @Autowired PitchRepository pitchRepo;
    @Autowired CalenderRepository calendarRepo;
    @Autowired CalendarHoldRepository holdRepo;
    @Autowired ObjectMapper objectMapper;

    BiFunction<String, Map<String, Object>, Map<String, Object>> aiStub;
    ChatService chatService;

    User player, otherPlayer, owner;
    Club bookableBadminton;
    Calender slot19, slot20;

    @BeforeEach
    void setup() {
        Role userRole = roleRepo.findByName("USER").orElseGet(() -> {
            Role r = new Role(); r.setName("USER"); r.setActive(true); return roleRepo.save(r);
        });
        Role ownerRole = roleRepo.findByName("OWNER").orElseGet(() -> {
            Role r = new Role(); r.setName("OWNER"); r.setActive(true); return roleRepo.save(r);
        });
        player = makeUser(userRole, "player");
        otherPlayer = makeUser(userRole, "other");
        owner = makeUser(ownerRole, "owner");

        // Import 15 địa điểm Đà Nẵng ở chế độ APPROVED danh bạ (DIRECTORY)
        importService.importFromCsv(true);

        // Tạo 1 sân cầu lông Hòa Xuân (Đà Nẵng) có lịch demo tách riêng gắn nhãn demoData=true
        bookableBadminton = new Club();
        bookableBadminton.setName("Cầu lông Demo Hòa Xuân");
        bookableBadminton.setSport("Cầu lông");
        bookableBadminton.setCity("Đà Nẵng");
        bookableBadminton.setArea("Hòa Xuân");
        bookableBadminton.setAddress("207 Quách Thị Trang, Hòa Xuân, Đà Nẵng");
        bookableBadminton.setPhoneNumber("0900000001");
        bookableBadminton.setTimeStart(LocalTime.of(5, 0));
        bookableBadminton.setTimeEnd(LocalTime.of(23, 0));
        bookableBadminton.setUser(owner);
        bookableBadminton.setOwnerVerified(true);
        bookableBadminton.setListingType("BOOKABLE");
        bookableBadminton.setDemoData(true);
        bookableBadminton.setApprovalStatus("APPROVED");
        bookableBadminton = clubRepo.save(bookableBadminton);

        Pitch pitch = new Pitch();
        pitch.setName("Sân Cầu lông 1");
        pitch.setClub(bookableBadminton);
        pitch = pitchRepo.save(pitch);

        LocalDate tomorrow = BookingService.now().toLocalDate().plusDays(1);
        slot19 = new Calender();
        slot19.setPitch(pitch);
        slot19.setStartTime(tomorrow.atTime(19, 0));
        slot19.setEndTime(tomorrow.atTime(20, 0));
        slot19.setPrice(120000);
        slot19 = calendarRepo.save(slot19);

        slot20 = new Calender();
        slot20.setPitch(pitch);
        slot20.setStartTime(tomorrow.atTime(20, 0));
        slot20.setEndTime(tomorrow.atTime(21, 0));
        slot20.setPrice(120000);
        slot20 = calendarRepo.save(slot20);

        // Tạo 1 sân DRAFT để đảm bảo không bao giờ xuất hiện trong chatbot
        Club draftClub = new Club();
        draftClub.setName("Sân Nháp Chưa Duyệt Đà Nẵng");
        draftClub.setSport("Cầu lông");
        draftClub.setCity("Đà Nẵng");
        draftClub.setArea("Hòa Xuân");
        draftClub.setAddress("Hòa Xuân, Đà Nẵng");
        draftClub.setUser(owner);
        draftClub.setApprovalStatus("DRAFT");
        clubRepo.save(draftClub);

        InternalAIClient stubClient = new InternalAIClient("http://127.0.0.1:18000", "test-key") {
            @Override
            @SuppressWarnings("unchecked")
            public Map<String, Object> call(String path, Object body) {
                return aiStub.apply(path, body instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of());
            }
        };
        chatService = new ChatService(sessionRepo, stubClient, bookingService, paymentService, clubRepo, calendarRepo, holdRepo, userRepo, objectMapper);
        login(player);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private User makeUser(Role role, String prefix) {
        User u = new User();
        u.setName(prefix);
        u.setEmail(prefix + "-" + UUID.randomUUID() + "@example.test");
        u.setPassword("hashed-password");
        u.setActive(true);
        u.setRole(role);
        return userRepo.save(u);
    }

    private void login(User u) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(u.getEmail(), null, List.of()));
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    @SuppressWarnings("unchecked")
    void badmintonDaNangConversationFollowupAreaHeldSlotAndAiFallback() {
        LocalDate tomorrow = BookingService.now().toLocalDate().plusDays(1);

        // 1. "Tôi muốn tìm sân cầu lông ở Đà Nẵng từ 7 đến 9 giờ tối mai"
        aiStub = (path, body) -> "/chat/render".equals(path)
                ? Map.of("reply", "Tìm thấy các phương án phù hợp.")
                : Map.of(
                        "intent", "find",
                        "slots", Map.of(
                                "sport", "Badminton",
                                "city", "Đà Nẵng",
                                "date", tomorrow.toString(),
                                "time", "19:00",
                                "endTime", "21:00",
                                "durationMinutes", 120),
                        "ambiguities", List.of());

        var turn1 = chatService.chat(new ChatService.Request(null, "Tôi muốn tìm sân cầu lông ở Đà Nẵng từ 7 đến 9 giờ tối mai", null, false));
        assertEquals("OPTIONS", turn1.get("state"), () -> "turn1=" + turn1);
        assertEquals("FOUND", turn1.get("queryStatus"));
        var options = (List<Map<String, Object>>) turn1.get("options");
        assertFalse(options.isEmpty());
        // Không bao giờ trả sân DRAFT
        assertTrue(options.stream().noneMatch(o -> String.valueOf(o.get("clubName")).contains("Nháp")));

        // 2. Bổ sung khu vực "khu vực Hòa Xuân" -> giữ ngữ cảnh
        String convId = (String) turn1.get("conversationId");
        aiStub = (path, body) -> "/chat/render".equals(path)
                ? Map.of("reply", "Tìm thấy sân tại Hòa Xuân.")
                : Map.of("intent", "update", "slots", Map.of("area", "Hòa Xuân"), "ambiguities", List.of());
        var turn2 = chatService.chat(new ChatService.Request(convId, "khu vực Hòa Xuân", null, false));
        assertEquals("OPTIONS", turn2.get("state"));
        var opt2 = ((List<Map<String, Object>>) turn2.get("options")).get(0);
        assertEquals(bookableBadminton.getId(), ((Number) opt2.get("clubId")).longValue());

        // 3. Slot bị người khác giữ (CalendarHold) sau lần tra trước -> chọn phương án trả STALE
        CalendarHold hold = new CalendarHold();
        hold.setCalendarId(slot19.getId());
        hold.setOrderId(999999L);
        hold.setExpiresAt(Instant.now().plusSeconds(600));
        holdRepo.save(hold);

        var staleTurn = chatService.chat(new ChatService.Request(convId, "", String.valueOf(opt2.get("id")), false));
        assertEquals("STALE", staleTurn.get("state"));

        // 4. Truy vấn Pickleball Đà Nẵng (chỉ có trong danh bạ DIRECTORY, chưa có lịch)
        aiStub = (path, body) -> Map.of(
                "intent", "find",
                "slots", Map.of("sport", "Pickleball", "city", "Đà Nẵng"),
                "ambiguities", List.of());
        var pickleTurn = chatService.chat(new ChatService.Request(null, "Tìm sân pickleball ở Đà Nẵng", null, false));
        assertEquals("DIRECTORY_RESULTS", pickleTurn.get("state"));
        var venues = (List<Map<String, Object>>) pickleTurn.get("venues");
        assertFalse(venues.isEmpty());
        assertEquals("Chưa có dữ liệu lịch trống", venues.get(0).get("scheduleStatus"));
        assertNull(venues.get(0).get("price"));

        // 5. Lỗi AI Service -> fallback có cấu trúc không crash 500
        aiStub = (path, body) -> { throw new RuntimeException("AI timeout"); };
        var fallbackTurn = chatService.chat(new ChatService.Request(null, "Tìm sân bóng đá ở Đà Nẵng", null, false));
        assertEquals("AI_ERROR", fallbackTurn.get("queryStatus"));
        assertEquals("DIRECTORY_RESULTS", fallbackTurn.get("state"));
        assertFalse(((List<?>) fallbackTurn.get("venues")).isEmpty());
    }
}
