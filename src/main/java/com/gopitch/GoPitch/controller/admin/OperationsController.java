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
        var selected=bills.findAll().stream().filter(b->admin || b.getClub().getUser().getId()==user.getId()).filter(b->{
            try{var d=LocalDate.parse(b.getCreatedAt().substring(0,10));return !d.isBefore(from)&&!d.isAfter(to);}catch(Exception e){return false;}
        }).toList();
        Map<String,Double> daily=new TreeMap<>();selected.stream().filter(b->b.isStatus()).forEach(b->daily.merge(b.getCreatedAt().substring(0,10),b.getPrice(),Double::sum));
        var rows=selected.stream().sorted(Comparator.comparing(com.gopitch.GoPitch.domain.Bill::getId).reversed()).map(b->Map.of("id",(Object)b.getId(),"club",b.getClub().getName(),"amount",b.getPrice(),"paid",b.isStatus(),"date",b.getCreatedAt(),"slots",b.getPlaceds().stream().map(p->Map.of("pitch",p.getCalendar().getPitch().getName(),"start",p.getCalendar().getStartTime(),"end",p.getCalendar().getEndTime())).toList())).toList();
        var conflicts=orders.findAll().stream().filter(o->o.getState().equals("PAID_CONFLICT") && (admin||o.getClub().getUser().getId()==user.getId())).map(o->Map.of("orderCode",o.getId(),"amount",o.getAmount(),"state",o.getState())).toList();
        return Map.of("transactions",rows,"daily",daily,"total",daily.values().stream().mapToDouble(Double::doubleValue).sum(),"paidCount",selected.stream().filter(b->b.isStatus()).count(),"conflicts",conflicts);
    }
}
