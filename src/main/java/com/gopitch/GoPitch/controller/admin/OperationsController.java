package com.gopitch.GoPitch.controller.admin;
import com.gopitch.GoPitch.service.*;
import com.gopitch.GoPitch.repository.*;
import com.gopitch.GoPitch.util.error.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;
@RestController @RequestMapping("/api/v1/owner/operations")
public class OperationsController {
    private final BookingService booking;private final PitchRepository pitches;private final CalenderRepository calendars;
    private final BillRepository bills;private final PaymentOrderRepository orders;
    public OperationsController(BookingService b,PitchRepository p,CalenderRepository c,BillRepository bi,PaymentOrderRepository o){booking=b;pitches=p;calendars=c;bills=bi;orders=o;}
    @PatchMapping("/calendars/{id}/active") @Transactional
    public Map<String,Object> active(@PathVariable long id,@RequestParam boolean active) {
        var c=calendars.findById(id).orElseThrow(() -> new ResourceNotFoundException("Lịch không tồn tại"));
        pitches.lockById(c.getPitch().getId());booking.manage(c.getPitch().getClub());
        if(c.getPlaceds().stream().anyMatch(x->x.isStatus())) throw new BadRequestException("Không thay đổi lịch đã có booking");
        c.setActive(active);return Map.of("id",id,"active",active);
    }
    @GetMapping("/report") @Transactional(readOnly=true)
    public Map<String,Object> report(@RequestParam LocalDate from,@RequestParam LocalDate to) {
        if(from.isAfter(to) || from.plusYears(1).isBefore(to))throw new BadRequestException("Khoảng báo cáo tối đa một năm");
        var user=booking.currentUser();boolean admin=user.getRole()!=null && "ADMIN".equalsIgnoreCase(user.getRole().getName());
        LocalDateTime fromDt = from.atStartOfDay();
        LocalDateTime nextDayDt = to.plusDays(1).atStartOfDay();
        var selected = admin ? bills.findForAdminReport(fromDt, nextDayDt)
                : bills.findForOwnerReport(user.getId(), fromDt, nextDayDt);
        Map<String,Double> daily=new TreeMap<>();selected.stream().filter(b->b.isStatus() && b.getCreatedAt()!=null).forEach(b->daily.merge(b.getCreatedAt().toLocalDate().toString(),b.getPrice(),Double::sum));
        var rows=selected.stream().map(b->Map.of("id",(Object)b.getId(),"club",b.getClub().getName(),"amount",b.getPrice(),"paid",b.isStatus(),"date",b.getCreatedAt()!=null?b.getCreatedAt().toString():"","slots",b.getPlaceds().stream().map(p->Map.of("pitch",p.getCalendar().getPitch().getName(),"start",p.getCalendar().getStartTime(),"end",p.getCalendar().getEndTime())).toList())).toList();
        var conflictOrders = admin ? orders.findByState("PAID_CONFLICT")
                : orders.findByStateAndClubUserId("PAID_CONFLICT", user.getId());
        var conflicts=conflictOrders.stream().map(o->Map.of("orderCode",o.getId(),"amount",o.getAmount(),"state",o.getState())).toList();
        return Map.of("transactions",rows,"daily",daily,"total",daily.values().stream().mapToDouble(Double::doubleValue).sum(),"paidCount",selected.stream().filter(b->b.isStatus()).count(),"conflicts",conflicts);
    }

    @GetMapping("/orders") @Transactional(readOnly=true)
    public List<Map<String,Object>> listOrders(
            @RequestParam(required=false) String state,
            @RequestParam(required=false) String search) {
        var user = booking.currentUser();
        boolean admin = user.getRole() != null && "ADMIN".equalsIgnoreCase(user.getRole().getName());
        var list = admin ? orders.findAllByOrderByCreatedAtDesc()
                : orders.findByClubUserIdOrderByCreatedAtDesc(user.getId());
        String stateFilter = state == null ? "" : state.trim().toUpperCase();
        String q = search == null ? "" : search.trim().toLowerCase();
        List<Map<String,Object>> out = new ArrayList<>();
        for (var o : list) {
            if (!stateFilter.isEmpty() && !stateFilter.equalsIgnoreCase(o.getState())) continue;
            String customerName = o.getUser() != null && o.getUser().getName() != null ? o.getUser().getName() : "";
            String customerEmail = o.getUser() != null && o.getUser().getEmail() != null ? o.getUser().getEmail() : "";
            String clubName = o.getClub() != null && o.getClub().getName() != null ? o.getClub().getName() : "";
            if (!q.isEmpty()) {
                boolean match = String.valueOf(o.getId()).contains(q)
                        || customerName.toLowerCase().contains(q)
                        || customerEmail.toLowerCase().contains(q)
                        || clubName.toLowerCase().contains(q);
                if (!match) continue;
            }
            List<Long> calIds = Arrays.stream(o.getCalendarIds().split(","))
                    .filter(s -> !s.isBlank()).map(Long::valueOf).toList();
            var slotList = calendars.findAllById(calIds).stream()
                    .sorted(Comparator.comparing(com.gopitch.GoPitch.domain.Calender::getStartTime))
                    .map(c -> Map.<String,Object>of(
                            "calendarId", c.getId(),
                            "pitchName", c.getPitch() != null ? c.getPitch().getName() : "",
                            "startTime", c.getStartTime().toString(),
                            "endTime", c.getEndTime().toString(),
                            "price", c.getPrice()))
                    .toList();
            Map<String,Object> row = new LinkedHashMap<>();
            row.put("orderCode", o.getId());
            row.put("state", o.getState());
            row.put("amount", o.getAmount());
            row.put("billId", o.getBillId());
            row.put("createdAt", o.getCreatedAt());
            row.put("expiresAt", o.getExpiresAt());
            row.put("checkoutUrl", o.getCheckoutUrl());
            row.put("refundReference", o.getRefundReference());
            row.put("refundedAt", o.getRefundedAt());
            row.put("clubId", o.getClub() != null ? o.getClub().getId() : null);
            row.put("clubName", clubName);
            row.put("customerName", customerName);
            row.put("customerEmail", customerEmail);
            row.put("slots", slotList);
            out.add(row);
        }
        return out;
    }

    @PostMapping("/orders/{orderCode}/cancel")
    public Map<String,Object> cancelOrder(@PathVariable long orderCode) {
        var o = orders.findById(orderCode).orElseThrow(() -> new ResourceNotFoundException("Đơn hàng không tồn tại"));
        booking.manage(o.getClub());
        if ("PENDING".equals(o.getState()) || "PROCESSING".equals(o.getState())) {
            return booking.markExternalState(orderCode, "CANCELLED");
        }
        if ("BOOKED".equals(o.getState()) && o.getBillId() != null) {
            return booking.cancelBooking(o.getBillId());
        }
        throw new BadRequestException("Không thể hủy đơn ở trạng thái: " + o.getState());
    }

    @PostMapping("/orders/{orderCode}/refund")
    public Map<String,Object> refundOrder(@PathVariable long orderCode, @RequestBody Map<String,String> body) {
        return booking.confirmRefund(orderCode, body != null ? body.get("refundReference") : null);
    }
}
