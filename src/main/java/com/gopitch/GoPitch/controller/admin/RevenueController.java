package com.gopitch.GoPitch.controller.admin;

import java.time.LocalDate;
import java.util.Map;

import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.gopitch.GoPitch.domain.response.ResultPaginationDTO;
import com.gopitch.GoPitch.domain.response.bill.BillResponseDTO;
import com.gopitch.GoPitch.domain.response.revenue.RevenueAnalysisDTO;
import com.gopitch.GoPitch.service.BillService;
import com.gopitch.GoPitch.service.RevenueAnalysisService;
import com.gopitch.GoPitch.util.annotation.ApiMessage;

@RestController
@RequestMapping("/api/v1/admin/revenue")
public class RevenueController {

    private final BillService billService;
    private final RevenueAnalysisService revenueAnalysisService;

    public RevenueController(BillService billService, RevenueAnalysisService revenueAnalysisService) {
        this.billService = billService;
        this.revenueAnalysisService = revenueAnalysisService;
    }

    @GetMapping("/transactions")
    @ApiMessage("Fetch payment transactions for admin")
    public ResponseEntity<ResultPaginationDTO<BillResponseDTO>> getTransactions(Pageable pageable) {
        return ResponseEntity.ok(billService.getAllForAdmin(pageable));
    }

    @GetMapping("/summary")
    @ApiMessage("Fetch revenue summary for admin")
    public ResponseEntity<Map<String, Object>> getSummary() {
        return ResponseEntity.ok(billService.getAdminRevenueSummary());
    }

    /**
     * Phân tích doanh thu theo từng chủ sân trong khoảng ngày.
     *
     * Đơn vị phân tích là chủ sân, mỗi chủ tách tiếp theo CLB. Khoảng ngày tối
     * đa một năm; `from` mặc định là 30 ngày trước `to`.
     */
    @GetMapping("/by-owner")
    @ApiMessage("Analyse revenue grouped by court owner")
    public ResponseEntity<RevenueAnalysisDTO> getByOwner(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        LocalDate end = to == null ? LocalDate.now() : to;
        LocalDate start = from == null ? end.minusDays(29) : from;
        return ResponseEntity.ok(revenueAnalysisService.analyse(start, end));
    }
}
