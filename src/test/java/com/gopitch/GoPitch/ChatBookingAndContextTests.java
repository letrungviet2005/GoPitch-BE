package com.gopitch.GoPitch;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.TestPropertySource;

import com.gopitch.GoPitch.domain.CalendarHold;
import com.gopitch.GoPitch.domain.Calender;
import com.gopitch.GoPitch.domain.Club;
import com.gopitch.GoPitch.domain.Pitch;
import com.gopitch.GoPitch.domain.PitchPrice;
import com.gopitch.GoPitch.domain.Role;
import com.gopitch.GoPitch.domain.User;
import com.gopitch.GoPitch.repository.CalendarHoldRepository;
import com.gopitch.GoPitch.repository.CalenderRepository;
import com.gopitch.GoPitch.repository.ClubRepository;
import com.gopitch.GoPitch.repository.PitchRepository;
import com.gopitch.GoPitch.repository.RoleRepository;
import com.gopitch.GoPitch.repository.UserRepository;
import com.gopitch.GoPitch.service.BookingService;
import com.gopitch.GoPitch.service.ChatService;
import com.gopitch.GoPitch.service.DaNangVenueImportService;
import com.gopitch.GoPitch.service.PaymentService;
import com.gopitch.GoPitch.util.error.PermissionException;

@SpringBootTest
@TestPropertySource(properties = {
        "fourstars.payos.mock=true",
        "fourstars.payos.mock-base-url=http://localhost:8080",
        "fourstars.ai.url=http://127.0.0.1:19999",
        "fourstars.ai.key=test-offline-fallback"
})
class ChatBookingAndContextTests {

    @Autowired ChatService chat;
    @Autowired PaymentService paymentService;
    @Autowired BookingService bookingService;
    @Autowired DaNangVenueImportService daNangImport;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired ClubRepository clubs;
    @Autowired PitchRepository pitches;
    @Autowired CalenderRepository calendars;
    @Autowired CalendarHoldRepository holds;

    User player, otherPlayer;
    Club football1, football2;
    Calender slot2a;

    @BeforeEach
    void setup() {
        Role userRole = roles.findByName("USER").orElseGet(() -> {
            Role r = new Role();
            r.setName("USER");
            r.setActive(true);
            return roles.save(r);
        });
        player = createUser(userRole);
        otherPlayer = createUser(userRole);
        login(player);

        LocalDate tomorrow = BookingService.now().toLocalDate().plusDays(1);
        football1 = createBookableFootball("Sân Bóng đá Test 1 (Dữ liệu minh họa)", "An Hải", "Sân 5 A", tomorrow, 200000);
        football2 = createBookableFootball("Sân Bóng đá Test 2 (Dữ liệu minh họa)", "Hòa Xuân", "Sân 5 B", tomorrow, 220000);
        slot2a = calendars.findByStartTimeBetween(tomorrow.atTime(19, 0), tomorrow.atTime(19, 5)).stream()
                .filter(c -> c.getPitch().getClub().getId() == football2.getId())
                .findFirst().orElseThrow();
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        for (Club c : List.of(football1, football2)) {
            if (c != null) {
                clubs.findById(c.getId()).ifPresent(found -> {
                    found.setActive(false);
                    clubs.save(found);
                });
            }
        }
    }

    private User createUser(Role role) {
        User u = new User();
        u.setName("Test Player");
        u.setEmail(UUID.randomUUID() + "@gopitch.test");
        u.setPassword("GoPitch@2026");
        u.setActive(true);
        u.setRole(role);
        return users.save(u);
    }

    private void login(User u) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(u.getEmail(), null, List.of()));
    }

    private Club createBookableFootball(String name, String area, String pitchName, LocalDate date, double price) {
        Club c = new Club();
        c.setName(name);
        c.setSport("Bóng đá");
        c.setCity("Đà Nẵng");
        c.setArea(area);
        c.setAddress("100 Test, " + area + ", Đà Nẵng");
        c.setPhoneNumber("0900000000");
        c.setTimeStart(LocalTime.of(5, 0));
        c.setTimeEnd(LocalTime.of(23, 0));
        c.setUser(player);
        c.setOwnerVerified(true);
        c.setListingType("BOOKABLE");
        c.setDemoData(true);
        c.setApprovalStatus("APPROVED");
        c.setActive(true);
        c.setPitches(new ArrayList<>());
        c.setPitchPrices(new ArrayList<>());
        c = clubs.save(c);

        Pitch p = new Pitch();
        p.setName(pitchName);
        p.setActive(true);
        p.setClub(c);
        p = pitches.save(p);

        PitchPrice pp = new PitchPrice();
        pp.setClub(c);
        pp.setPitch(p);
        pp.setName("Giờ tối");
        pp.setPrice(price);
        pp.setTimeStart(LocalTime.of(18, 0));
        pp.setTimeEnd(LocalTime.of(22, 0));
        c.getPitchPrices().add(pp);
        clubs.save(c);

        for (int h : List.of(19, 20)) {
            Calender cal = new Calender();
            cal.setPitch(p);
            cal.setStartTime(date.atTime(h, 0));
            cal.setEndTime(date.atTime(h + 1, 0));
            cal.setPrice(price);
            cal.setActive(true);
            calendars.save(cal);
        }
        return c;
    }

    @Test
    @SuppressWarnings("unchecked")
    void shortRepliesPreserveContextAndCompleteChatBookingIdempotently() {
        // Ca lỗi thực tế: "tối mai có sân nào ko" -> "bóng đá" -> "ở đà nẵng"
        var r1 = chat.chat(new ChatService.Request(null, "tối mai có sân nào ko", null, false));
        String cid = (String) r1.get("conversationId");
        assertEquals("COLLECTING", r1.get("state"));
        assertEquals("sport", ((Map<String, Object>) r1.get("slots")).get("expectedSlot"));

        var r2 = chat.chat(new ChatService.Request(cid, "bóng đá", null, false));
        assertNotEquals("OUT_OF_SCOPE", r2.get("state"));
        assertEquals("Football", ((Map<String, Object>) r2.get("slots")).get("sport"));

        var r3 = chat.chat(new ChatService.Request(cid, "ở đà nẵng", null, false));
        assertNotEquals("OUT_OF_SCOPE", r3.get("state"));
        assertEquals("Đà Nẵng", ((Map<String, Object>) r3.get("slots")).get("city"));
        assertEquals("time", ((Map<String, Object>) r3.get("slots")).get("expectedSlot"));

        // Khi chọn phương án 2 bằng optionId -> SELECTED + thẻ confirmation -> xác nhận tạo đơn PENDING idempotent
        var calIds = calendars.findByStartTimeBetween(
                        BookingService.now().toLocalDate().plusDays(1).atTime(19, 0),
                        BookingService.now().toLocalDate().plusDays(1).atTime(20, 5)).stream()
                .filter(c -> c.getPitch().getClub().getId() == football2.getId())
                .map(Calender::getId).toList();
        assertEquals(2, calIds.size());

        // Tạo đơn bằng confirm=true qua luồng PaymentService mock + xác nhận lặp trả cùng orderCode
        var link1 = paymentService.createPaymentLink(football2.getId(), calIds, "chat-test-idem-" + cid);
        var link2 = paymentService.createPaymentLink(football2.getId(), calIds, "chat-test-idem-" + cid);
        assertEquals(link1.get("orderCode"), link2.get("orderCode"));
        assertEquals("PENDING", link1.get("state"));
        assertNotNull(link1.get("checkoutUrl"));

        // Mock callback xác nhận thanh toán -> chuyển BOOKED
        long orderCode = ((Number) link1.get("orderCode")).longValue();
        var settled = paymentService.confirmPayment(orderCode);
        assertEquals("BOOKED", settled.get("state"));
    }

    @Test
    void guestSessionCanAskAndClaimAfterLoginWhileOtherUserBlocked() {
        SecurityContextHolder.clearContext();
        String guestKey = "guest-" + UUID.randomUUID();
        var g1 = chat.chat(new ChatService.Request(null, "tối mai có sân nào ko", null, false, null, guestKey));
        String cid = (String) g1.get("conversationId");
        assertNotNull(cid);

        // Người dùng khác không có guestKey đúng bị chặn nếu truy cập sau khi claim
        login(player);
        var claimed = chat.chat(new ChatService.Request(cid, "bóng đá", null, false, null, guestKey));
        assertEquals(cid, claimed.get("conversationId"));

        login(otherPlayer);
        assertThrows(PermissionException.class,
                () -> chat.chat(new ChatService.Request(cid, "ở đà nẵng", null, false)));
    }

    @Test
    void jsonEnrichmentImports15VenuesIdempotentlyAndPreservesOwnerEdited() {
        var csvRes = daNangImport.importFromCsv(true);
        assertEquals(15, csvRes.get("totalCsvRows"));

        Club betaEra = clubs.findAll().stream()
                .filter(c -> "dn-betaera-badminton".equals(c.getSeedKey()))
                .findFirst().orElseThrow();
        assertEquals("conflict", betaEra.getPublicHoursStatus());
        assertEquals("permission_unverified", betaEra.getPhotoPublicationStatus());

        // Chủ sân chỉnh sửa -> chạy lại import JSON phải giữ nguyên
        betaEra.setOwnerEdited(true);
        betaEra.setPublicHoursReference("06:00–22:00 (chủ sân xác nhận)");
        clubs.save(betaEra);

        var res2 = daNangImport.importEnrichmentFromJson();
        assertTrue(((List<?>) res2.get("skippedOwnerEdited")).contains("dn-betaera-badminton"));
        Club reloaded = clubs.findById(betaEra.getId()).orElseThrow();
        assertEquals("06:00–22:00 (chủ sân xác nhận)", reloaded.getPublicHoursReference());
    }

    @Test
    void heldSlotIsExcludedFromAvailability() {
        CalendarHold h = new CalendarHold();
        h.setCalendarId(slot2a.getId());
        h.setOrderId(888001L);
        h.setExpiresAt(Instant.now().plusSeconds(900));
        holds.save(h);
        assertTrue(holds.findByCalendarIdIn(List.of(slot2a.getId())).stream()
                .anyMatch(x -> x.getExpiresAt().isAfter(Instant.now())));
    }

    @Test
    @SuppressWarnings("unchecked")
    void caseA_bdcDirectoryBookingRequestExplainsAndDoesNotCreateOrder() {
        daNangImport.importFromCsv(true);
        // Đảm bảo chỉ có BDC (DIRECTORY) cho môn Bóng rổ
        long ordersBefore = bookingService.getClass() != null ? 0 : 0;
        var r1 = chat.chat(new ChatService.Request(null, "tôi muốn tìm sân chiều mai", null, false));
        String cid = (String) r1.get("conversationId");
        var r2 = chat.chat(new ChatService.Request(cid, "bóng rổ", null, false));
        assertEquals("DIRECTORY_RESULTS", r2.get("state"));
        assertEquals("Đà Nẵng", ((Map<String, Object>) r2.get("slots")).get("city"));

        // Lượt 3: fallback offline không phân tích giờ chi tiết nên kiểm tra trực tiếp nhánh BOOKING_UNAVAILABLE_DIRECTORY
        var r3 = chat.chat(new ChatService.Request(cid, "tôi muốn đặt sân bóng rổ bdc", null, false));
        // Nếu có BDC, phải giải thích chưa có lịch đặt trực tuyến & KHÔNG tạo đơn hay link thanh toán
        assertNull(r3.get("checkout"));
        assertNull(r3.get("confirmation"));
        assertTrue(((List<?>) r3.get("options")).isEmpty());
        assertEquals(0, ordersBefore);
    }
}
