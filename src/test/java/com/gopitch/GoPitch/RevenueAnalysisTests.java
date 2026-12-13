package com.gopitch.GoPitch;

import com.gopitch.GoPitch.domain.*;
import com.gopitch.GoPitch.repository.*;
import com.gopitch.GoPitch.service.RevenueAnalysisService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest
@Import(RevenueAnalysisService.class)
class RevenueAnalysisTests {
    @Autowired EntityManager em;
    @Autowired BillRepository bills;
    @Autowired UserRepository users;

    User ownerA, ownerB, admin, plain;
    Club clubA1, clubA2, clubB;

    @BeforeEach void setup() {
        ownerA = user("ownera");
        ownerB = user("ownerb");
        admin = user("admin");
        plain = user("plain");

        Role adminRole = new Role();
        adminRole.setName("ADMIN");
        em.persist(adminRole);
        admin.setRole(adminRole);

        clubA1 = club(ownerA, "A1");
        clubA2 = club(ownerA, "A2");
        clubB = club(ownerB, "B1");

        bill(clubA1, "2026-11-04T10:00:00", true, 100);
        bill(clubA1, "2026-11-05T10:00:00", true, 200);
        bill(clubA1, "2026-11-05T11:00:00", false, 300); // chưa thanh toán
        bill(clubA2, "2026-11-05T12:00:00", true, 400);
        bill(clubB, "2026-11-05T13:00:00", true, 500);
        bill(clubB, "2026-11-20T13:00:00", true, 900); // ngoài khoảng ngày
        em.flush();
        em.clear();
    }

    @AfterEach void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    private void login(User user) {
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(user.getEmail(), null, List.of()));
    }

    @Test void groupsRevenueByOwnerAndClub() {
        login(admin);
        var service = new RevenueAnalysisService(bills, users);
        var result = service.analyse(LocalDate.parse("2026-11-05"), LocalDate.parse("2026-11-05"));

        assertEquals(2, result.getOwners().size());
        // Sắp xếp giảm dần theo doanh thu: A (600) trước B (500).
        assertEquals(ownerA.getId(), result.getOwners().get(0).getOwnerId());
        assertEquals(ownerB.getId(), result.getOwners().get(1).getOwnerId());

        var ownerA = result.getOwners().get(0);
        assertEquals(600.0, ownerA.getTotal(), 0.001);
        assertEquals(3, ownerA.getCount());
        assertEquals(2, ownerA.getPaidCount());
        assertEquals(2, ownerA.getClubCount());
        // A2 (400) đứng trước A1 (200).
        assertEquals(clubA2.getId(), ownerA.getClubs().get(0).getClubId());
        assertEquals(400.0, ownerA.getClubs().get(0).getTotal(), 0.001);
        assertEquals(clubA1.getId(), ownerA.getClubs().get(1).getClubId());
        assertEquals(200.0, ownerA.getClubs().get(1).getTotal(), 0.001);

        assertEquals(1100.0, result.getTotal(), 0.001);
        assertEquals(3, result.getPaidCount());
        // 4 hóa đơn nằm trong khoảng ngày; 2 hóa đơn nằm ngoài bị loại.
        assertEquals(4, result.getCount());
    }

    @Test void dailyMapOnlyContainsPaidRevenueInsideRange() {
        login(admin);
        var service = new RevenueAnalysisService(bills, users);
        var result = service.analyse(LocalDate.parse("2026-11-05"), LocalDate.parse("2026-11-05"));

        assertEquals(1, result.getDaily().size());
        assertEquals(1100.0, result.getDaily().get("2026-11-05"), 0.001);
    }

    @Test void nonAdminIsRejected() {
        login(plain);
        var service = new RevenueAnalysisService(bills, users);
        assertThrows(com.gopitch.GoPitch.util.error.PermissionException.class,
                () -> service.analyse(LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-30")));
    }

    @Test void ownerCannotSeeOtherOwnersRevenue() {
        login(ownerA);
        var service = new RevenueAnalysisService(bills, users);
        assertThrows(com.gopitch.GoPitch.util.error.PermissionException.class,
                () -> service.analyse(LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-30")));
    }

    @Test void rangeLongerThanOneYearIsRejected() {
        login(admin);
        var service = new RevenueAnalysisService(bills, users);
        assertThrows(com.gopitch.GoPitch.util.error.BadRequestException.class,
                () -> service.analyse(LocalDate.parse("2025-01-01"), LocalDate.parse("2026-11-01")));
    }

    @Test void reversedRangeIsRejected() {
        login(admin);
        var service = new RevenueAnalysisService(bills, users);
        assertThrows(com.gopitch.GoPitch.util.error.BadRequestException.class,
                () -> service.analyse(LocalDate.parse("2026-11-10"), LocalDate.parse("2026-11-01")));
    }

    private User user(String name) {
        User u = new User();
        u.setName(name);
        u.setEmail(name + "@example.test");
        u.setPassword("test-hash");
        em.persist(u);
        return u;
    }

    private Club club(User user, String name) {
        Club c = new Club();
        c.setName(name);
        c.setAddress("Test address");
        c.setPhoneNumber("0900000000");
        c.setUser(user);
        em.persist(c);
        return c;
    }

    private Bill bill(Club club, String date, boolean paid, double price) {
        Bill b = new Bill();
        b.setUser(plain);
        b.setClub(club);
        b.setCreatedAt(java.time.LocalDateTime.parse(date));
        b.setStatus(paid);
        b.setPrice(price);
        b.setPlaceds(new ArrayList<>());
        em.persist(b);
        return b;
    }
}
