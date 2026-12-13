package com.gopitch.GoPitch;

import com.gopitch.GoPitch.controller.admin.OperationsController;
import com.gopitch.GoPitch.domain.*;
import com.gopitch.GoPitch.repository.*;
import com.gopitch.GoPitch.service.BookingService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import java.time.LocalDate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.junit.jupiter.api.AfterEach;

@DataJpaTest
@Import(BookingService.class)
class OperationsReportTests {
    @Autowired EntityManager em;
    @Autowired BillRepository bills;
    @Autowired PaymentOrderRepository orders;
    @Autowired PitchRepository pitches;
    @Autowired CalenderRepository calendars;
    User owner, other;
    Club club, otherClub;
    Bill first, last, foreign;
    PaymentOrder ownConflict, otherConflict;
    @Autowired BookingService booking;
    OperationsController controller;

    @BeforeEach void setup() {
        owner = user("owner"); other = user("other");
        club = club(owner); otherClub = club(other);
        bill(club, "2026-11-04T23:59:59", true, 900);
        first = bill(club, "2026-11-05T00:00:00", true, 100);
        last = bill(club, "2026-11-06T23:59:59.999999", false, 500);
        bill(club, "2026-11-07T00:00:00", true, 900);
        foreign = bill(otherClub, "2026-11-06T12:00:00", true, 200);
        ownConflict = order(club, "PAID_CONFLICT");
        otherConflict = order(otherClub, "PAID_CONFLICT");
        order(club, "PENDING"); order(club, "BOOKED");
        em.flush(); em.clear();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner.getEmail(), null, List.of()));
        controller = new OperationsController(booking, pitches, calendars, bills, orders);
    }

    @AfterEach void clearAuthentication() { SecurityContextHolder.clearContext(); }

    @Test void ownerReportFiltersDatesOwnershipAndConflictStateInDatabase() {
        assertEquals(List.of(last.getId(), first.getId()), bills.findForOwnerReport(owner.getId(), LocalDate.parse("2026-11-05").atStartOfDay(), LocalDate.parse("2026-11-07").atStartOfDay()).stream().map(Bill::getId).toList());
        var report = controller.report(LocalDate.parse("2026-11-05"), LocalDate.parse("2026-11-06"));
        assertEquals(Set.of("transactions", "daily", "total", "paidCount", "conflicts"), report.keySet());
        assertEquals(100.0, report.get("total")); assertEquals(1L, report.get("paidCount"));
        assertEquals(Map.of("2026-11-05", 100.0), report.get("daily"));
        assertEquals(2, ((List<?>) report.get("transactions")).size());
        assertEquals(List.of(Map.of("orderCode", ownConflict.getId(), "amount", 100L, "state", "PAID_CONFLICT")), report.get("conflicts"));
    }

    @Test void adminReportIncludesAllOwnersButExcludesDatesOutsideRange() {
        Role admin = new Role(); admin.setName("ADMIN"); em.persist(admin);
        em.find(User.class, owner.getId()).setRole(admin); em.flush();
        assertEquals(List.of(foreign.getId(), last.getId(), first.getId()), bills.findForAdminReport(LocalDate.parse("2026-11-05").atStartOfDay(), LocalDate.parse("2026-11-07").atStartOfDay()).stream().map(Bill::getId).toList());
        var report = controller.report(LocalDate.parse("2026-11-05"), LocalDate.parse("2026-11-06"));
        assertEquals(300.0, report.get("total")); assertEquals(2L, report.get("paidCount"));
        assertEquals(3, ((List<?>) report.get("transactions")).size());
        assertEquals(2, ((List<?>) report.get("conflicts")).size());
        assertEquals(Set.of(ownConflict.getId(), otherConflict.getId()), orders.findByState("PAID_CONFLICT").stream().map(PaymentOrder::getId).collect(java.util.stream.Collectors.toSet()));
    }

    @Test void emptyDateRangeKeepsConflictListIndependentOfDates() {
        var report = controller.report(LocalDate.parse("2026-12-01"), LocalDate.parse("2026-12-01"));
        assertEquals(List.of(), report.get("transactions")); assertEquals(Map.of(), report.get("daily"));
        assertEquals(0.0, report.get("total")); assertEquals(0L, report.get("paidCount"));
        assertEquals(1, ((List<?>) report.get("conflicts")).size());
    }

    private User user(String name) {
        User u = new User(); u.setName(name); u.setEmail(name + "@example.test"); u.setPassword("test-hash"); em.persist(u); return u;
    }
    private Club club(User user) {
        Club c = new Club(); c.setName("Test club"); c.setAddress("Test address"); c.setPhoneNumber("0900000000"); c.setUser(user); em.persist(c); return c;
    }
    private Bill bill(Club club, String date, boolean paid, double price) {
        Bill b = new Bill(); b.setUser(owner); b.setClub(club); b.setCreatedAt(java.time.LocalDateTime.parse(date)); b.setStatus(paid); b.setPrice(price); b.setPlaceds(new ArrayList<>()); em.persist(b); return b;
    }
    private PaymentOrder order(Club club, String state) {
        PaymentOrder o = new PaymentOrder(); o.setUser(owner); o.setClub(club); o.setState(state); o.setCalendarIds("1"); o.setAmount(100); o.setRequestKey(UUID.randomUUID().toString()); em.persist(o); return o;
    }
}
