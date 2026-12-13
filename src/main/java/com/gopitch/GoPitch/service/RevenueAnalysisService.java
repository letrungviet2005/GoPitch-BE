package com.gopitch.GoPitch.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.gopitch.GoPitch.domain.Bill;
import com.gopitch.GoPitch.domain.User;
import com.gopitch.GoPitch.domain.response.revenue.ClubRevenueDTO;
import com.gopitch.GoPitch.domain.response.revenue.OwnerRevenueDTO;
import com.gopitch.GoPitch.domain.response.revenue.RevenueAnalysisDTO;
import com.gopitch.GoPitch.repository.BillRepository;
import com.gopitch.GoPitch.repository.UserRepository;
import com.gopitch.GoPitch.util.SecurityUtil;
import com.gopitch.GoPitch.util.error.BadRequestException;
import com.gopitch.GoPitch.util.error.PermissionException;

/**
 * Phân tích doanh thu theo từng chủ sân.
 *
 * Đơn vị phân tích là **chủ sân** (owner), không phải CLB: một chủ có thể
 * sở hữu nhiều CLB và doanh thu phải gộp lại theo chủ để Admin biết ai
 * đang đóng góp nhiều nhất. Mỗi chủ lại có thể tách tiếp theo CLB.
 *
 * Chỉ ADMIN được xem toàn hệ thống. Owner gọi endpoint này sẽ bị từ chối —
 * owner dùng `/owner/operations/report` để xem doanh thu CLB của mình.
 */
@Service
public class RevenueAnalysisService {

    private final BillRepository billRepository;
    private final UserRepository userRepository;

    public RevenueAnalysisService(BillRepository billRepository, UserRepository userRepository) {
        this.billRepository = billRepository;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public RevenueAnalysisDTO analyse(LocalDate from, LocalDate to) {
        requireAdmin();

        if (from.isAfter(to)) {
            throw new BadRequestException("Ngày bắt đầu phải trước ngày kết thúc");
        }
        if (from.plusYears(1).isBefore(to)) {
            throw new BadRequestException("Khoảng báo cáo tối đa một năm");
        }

        List<Bill> bills = billRepository.findForAdminReport(from.atStartOfDay(), to.plusDays(1).atStartOfDay());

        // Gom theo chủ sân -> theo CLB.
        Map<Long, List<Bill>> byOwner = bills.stream()
                .filter(b -> b.getClub() != null && b.getClub().getUser() != null)
                .collect(Collectors.groupingBy(b -> b.getClub().getUser().getId()));

        List<OwnerRevenueDTO> owners = new ArrayList<>();
        Map<String, Double> daily = new LinkedHashMap<>();

        double total = 0;
        long paidCount = 0;

        for (Map.Entry<Long, List<Bill>> entry : byOwner.entrySet()) {
            List<Bill> ownerBills = entry.getValue();
            var owner = ownerBills.get(0).getClub().getUser();

            Map<Long, List<Bill>> byClub = ownerBills.stream()
                    .collect(Collectors.groupingBy(b -> b.getClub().getId()));

            List<ClubRevenueDTO> clubs = new ArrayList<>();
            double ownerTotal = 0;
            long ownerCount = 0;
            long ownerPaid = 0;

            for (Map.Entry<Long, List<Bill>> clubEntry : byClub.entrySet()) {
                List<Bill> clubBills = clubEntry.getValue();
                var club = clubBills.get(0).getClub();
                double clubTotal = clubBills.stream()
                        .filter(Bill::isStatus)
                        .mapToDouble(Bill::getPrice)
                        .sum();
                long clubPaid = clubBills.stream().filter(Bill::isStatus).count();
                clubs.add(new ClubRevenueDTO(club.getId(), club.getName(), clubTotal, clubBills.size(), clubPaid));
                ownerTotal += clubTotal;
                ownerCount += clubBills.size();
                ownerPaid += clubPaid;
            }

            clubs.sort(Comparator.comparingDouble(ClubRevenueDTO::getTotal).reversed());

            long clubCount = clubs.size();
            owners.add(new OwnerRevenueDTO(owner.getId(), owner.getName(), owner.getEmail(),
                    clubCount, ownerTotal, ownerCount, ownerPaid, clubs));

            total += ownerTotal;
            paidCount += ownerPaid;

            for (Bill bill : ownerBills) {
                if (!bill.isStatus()) {
                    continue;
                }
                String day = bill.getCreatedAt() == null ? "" : bill.getCreatedAt().toLocalDate().toString();
                if (day.isEmpty()) {
                    continue;
                }
                daily.merge(day, bill.getPrice(), Double::sum);
            }
        }

        owners.sort(Comparator.comparingDouble(OwnerRevenueDTO::getTotal).reversed());

        return new RevenueAnalysisDTO(owners, daily, total, paidCount, bills.size(),
                from.toString(), to.toString());
    }

    private void requireAdmin() {
        String email = SecurityUtil.getCurrentUserLogin()
                .orElseThrow(() -> new PermissionException("Chưa đăng nhập"));
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new PermissionException("Tài khoản không tồn tại"));
        boolean admin = user.getRole() != null
                && "ADMIN".equalsIgnoreCase(user.getRole().getName());
        if (!admin) {
            throw new PermissionException("Chỉ quản trị viên được xem phân tích doanh thu toàn hệ thống");
        }
    }
}
