package com.gopitch.GoPitch.controller.client;

import java.util.List;
import java.util.Map;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.gopitch.GoPitch.domain.response.ResultPaginationDTO;
import com.gopitch.GoPitch.domain.response.bill.BillResponseDTO;
import com.gopitch.GoPitch.service.BillService;
import com.gopitch.GoPitch.service.BookingService;
import com.gopitch.GoPitch.util.annotation.ApiMessage;

@RestController
@RequestMapping("/api/v1/bills")
public class BillController {

    private final BillService billService;
    private final BookingService bookingService;

    public BillController(BillService billService, BookingService bookingService) {
        this.billService = billService;
        this.bookingService = bookingService;
    }

    @GetMapping("/my-history")
    @ApiMessage("Get booking history for current user")
    public ResponseEntity<List<BillResponseDTO>> getMyHistory() {
        return ResponseEntity.ok(billService.getMyHistory());
    }

    /**
     * Lịch sử đặt sân có phân trang (dùng cho app mobile).
     *
     * @param page  trang bắt đầu từ 0
     * @param size  số bản ghi mỗi trang (mặc định 20, tối đa 100)
     */
    @GetMapping("/my-history/paged")
    @ApiMessage("Get paginated booking history for current user")
    public ResponseEntity<ResultPaginationDTO<BillResponseDTO>> getMyHistoryPaged(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        int safePage = Math.max(page, 0);
        Pageable pageable = PageRequest.of(safePage, safeSize,
                Sort.by(Sort.Direction.DESC, "createdAt"));
        return ResponseEntity.ok(billService.getMyHistoryPaged(pageable));
    }

    @GetMapping("/{id}")
    @ApiMessage("Get bill detail for current user")
    public ResponseEntity<BillResponseDTO> getBillDetail(@PathVariable Long id) {
        return ResponseEntity.ok(billService.getBillDetail(id));
    }

    @PostMapping("/{id}/cancel")
    @ApiMessage("Cancel future booking and release calendar slots")
    public ResponseEntity<Map<String, Object>> cancelBooking(@PathVariable Long id) {
        return ResponseEntity.ok(bookingService.cancelBooking(id));
    }
}
