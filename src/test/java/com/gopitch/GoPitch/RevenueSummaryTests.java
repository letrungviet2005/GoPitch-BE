package com.gopitch.GoPitch;

import com.gopitch.GoPitch.domain.*;
import com.gopitch.GoPitch.repository.BillRepository;
import com.gopitch.GoPitch.service.BillService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import jakarta.persistence.EntityManager;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@DataJpaTest
@Import(BillService.class)
class RevenueSummaryTests {
    @Autowired BillService service;
    @Autowired EntityManager em;

    @Test void emptyTableReturnsTypedZeros() {
        assertEquals(Map.of("total", 0.0, "count", 0L, "paidCount", 0L), service.getAdminRevenueSummary());
    }

    @Test void onlyPaidBillsContributeToRevenue() {
        User user = new User();
        user.setName("Revenue test"); user.setEmail("revenue@example.test");
        user.setPassword("test-hash"); em.persist(user);
        Club club = new Club(); club.setName("Revenue club"); club.setUser(user);
        club.setAddress("Test address"); club.setPhoneNumber("0900000000"); em.persist(club);
        addBill(user, club, false, 900000);
        assertEquals(Map.of("total", 0.0, "count", 1L, "paidCount", 0L), service.getAdminRevenueSummary());
        addBill(user, club, true, 100000);
        addBill(user, club, true, 150000);
        em.flush(); em.clear();
        assertEquals(Map.of("total", 250000.0, "count", 3L, "paidCount", 2L), service.getAdminRevenueSummary());
    }

    private void addBill(User user, Club club, boolean paid, double amount) {
        Bill bill = new Bill(); bill.setUser(user); bill.setClub(club);
        bill.setStatus(paid); bill.setPrice(amount); em.persist(bill);
    }

    @Test void nullProjectionAndFieldsAreSafe() {
        BillRepository repository = mock(BillRepository.class);
        BillService isolated = new BillService(repository);
        var zeros = Map.of("total", 0.0, "count", 0L, "paidCount", 0L);
        assertEquals(zeros, isolated.getAdminRevenueSummary());
        var projection = mock(BillRepository.RevenueSummaryProjection.class);
        when(projection.getTotal()).thenReturn(null);
        when(projection.getCount()).thenReturn(null);
        when(projection.getPaidCount()).thenReturn(null);
        when(repository.getRevenueSummary()).thenReturn(projection);
        assertEquals(zeros, isolated.getAdminRevenueSummary());
        verify(repository, never()).findAll();
    }
}
