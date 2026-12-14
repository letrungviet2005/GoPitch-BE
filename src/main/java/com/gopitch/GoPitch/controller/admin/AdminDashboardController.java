package com.gopitch.GoPitch.controller.admin;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.gopitch.GoPitch.repository.BillRepository;
import com.gopitch.GoPitch.repository.ClubRepository;
import com.gopitch.GoPitch.repository.PaymentOrderRepository;
import com.gopitch.GoPitch.repository.UserRepository;
import com.gopitch.GoPitch.util.annotation.ApiMessage;

@RestController
@RequestMapping("/api/v1/admin/dashboard")
public class AdminDashboardController {

    private final UserRepository userRepository;
    private final ClubRepository clubRepository;
    private final BillRepository billRepository;
    private final PaymentOrderRepository orderRepository;

    public AdminDashboardController(
            UserRepository userRepository,
            ClubRepository clubRepository,
            BillRepository billRepository,
            PaymentOrderRepository orderRepository) {
        this.userRepository = userRepository;
        this.clubRepository = clubRepository;
        this.billRepository = billRepository;
        this.orderRepository = orderRepository;
    }

    @GetMapping("/metrics")
    @ApiMessage("Fetch admin dashboard metrics")
    public ResponseEntity<Map<String, Object>> getMetrics() {
        var summary = billRepository.getRevenueSummary();
        double revenue = summary == null || summary.getTotal() == null ? 0.0 : summary.getTotal();
        long billCount = summary == null || summary.getCount() == null ? 0L : summary.getCount();
        long pendingModeration = clubRepository.findAll().stream()
                .filter(c -> "PENDING_REVIEW".equalsIgnoreCase(c.getApprovalStatus()))
                .count();
        long activeClubs = clubRepository.findAll().stream().filter(c -> c.isActive()).count();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("users", userRepository.count());
        result.put("clubs", clubRepository.count());
        result.put("activeClubs", activeClubs);
        result.put("bills", billCount);
        result.put("revenue", revenue);
        result.put("pendingModeration", pendingModeration);
        result.put("activeHolds", orderRepository.countByState("PENDING"));
        result.put("paidOrders", orderRepository.countByState("BOOKED"));
        result.put("conflictOrders", orderRepository.countByState("PAID_CONFLICT"));
        return ResponseEntity.ok(result);
    }
}
