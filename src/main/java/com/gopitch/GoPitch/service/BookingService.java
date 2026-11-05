package com.gopitch.GoPitch.service;
import com.gopitch.GoPitch.domain.*;
import com.gopitch.GoPitch.repository.*;
import com.gopitch.GoPitch.util.SecurityUtil;
import com.gopitch.GoPitch.util.error.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import java.math.BigDecimal;

/** Sole write path for paid bookings. Lock order: order/user, then pitch IDs ascending. */
@Service
public class BookingService {
    private final PaymentOrderRepository orders; private final UserRepository users;
    private final PitchRepository pitches; private final CalenderRepository calendars;
    private final PlacedRepository placed; private final BillRepository bills;
    public BookingService(PaymentOrderRepository o, UserRepository u, PitchRepository p, CalenderRepository c, PlacedRepository pl, BillRepository b) {
        orders=o; users=u; pitches=p; calendars=c; placed=pl; bills=b;
    }
    public static LocalDateTime now() { return LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh")); }
    public User currentUser() { return users.findByEmail(SecurityUtil.getCurrentUserLogin().orElseThrow(() -> new PermissionException("Chưa đăng nhập"))).orElseThrow(() -> new PermissionException("Tài khoản không tồn tại")); }
    public void manage(Club c) {
        User u=currentUser();
        if (u.getRole()!=null && "ADMIN".equalsIgnoreCase(u.getRole().getName())) return;
        if (u.getRole()==null || !"OWNER".equalsIgnoreCase(u.getRole().getName()) || c.getUser().getId()!=u.getId()) throw new PermissionException("Không có quyền quản lý CLB");
    }
    @Transactional(readOnly=true, noRollbackFor=BadRequestException.class)
    public List<Calender> validate(List<Long> ids, long clubId, boolean future) {
        if(ids==null || ids.isEmpty() || ids.size()>12 || new HashSet<>(ids).size()!=ids.size()) throw new BadRequestException("Chọn từ 1 đến 12 slot khác nhau");
        List<Calender> slots=ids.stream().map(id -> calendars.findById(id).orElseThrow(() -> new BadRequestException("Lịch không tồn tại"))).sorted(Comparator.comparing(Calender::getStartTime)).toList();
        long pitchId=slots.get(0).getPitch().getId();
        for(int i=0;i<slots.size();i++) {
            Calender c=slots.get(i); Club club=c.getPitch().getClub();
            if(club.getId()!=clubId || c.getPitch().getId()!=pitchId) throw new BadRequestException("Các slot phải cùng sân và CLB");
            if(!club.isActive() || !c.getPitch().isActive() || !c.isActive() || placed.existsByCalendarIdAndStatusTrue(c.getId())) throw new BadRequestException("Lịch không còn khả dụng");
            if(future && !c.getStartTime().isAfter(now())) throw new BadRequestException("Lịch phải trong tương lai");
            if(!c.getStartTime().toLocalDate().equals(c.getEndTime().toLocalDate()) || Duration.between(c.getStartTime(),c.getEndTime()).toMinutes()!=60) throw new BadRequestException("Slot hiện tại phải dài 60 phút");
            if(club.getTimeStart()==null || club.getTimeEnd()==null || c.getStartTime().toLocalTime().isBefore(club.getTimeStart()) || c.getEndTime().toLocalTime().isAfter(club.getTimeEnd())) throw new BadRequestException("Ngoài giờ hoạt động");
            if(i>0 && !slots.get(i-1).getEndTime().equals(c.getStartTime())) throw new BadRequestException("Các slot phải liên tục");
            if(!Double.isFinite(c.getPrice()) || c.getPrice()<=0) throw new BadRequestException("Giá lịch không hợp lệ");
        }
        return slots;
    }
    public long total(List<Calender> slots) {
        try {return slots.stream().map(c -> BigDecimal.valueOf(c.getPrice())).reduce(BigDecimal.ZERO,BigDecimal::add).longValueExact();}
        catch(ArithmeticException e) {throw new BadRequestException("Giá VND phải là số nguyên");}
    }
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public PaymentOrder prepare(long clubId, List<Long> ids, String key) {
        if(key==null || !key.matches("[A-Za-z0-9_-]{8,80}")) throw new BadRequestException("Idempotency-Key không hợp lệ");
        User user=currentUser(); users.lockById(user.getId());
        String canonical=ids.stream().sorted().map(String::valueOf).collect(Collectors.joining(","));
        var previous=orders.findByUserIdAndRequestKey(user.getId(),key);
        if(previous.isPresent()) {
            var old=previous.get();
            if(old.getClub().getId()!=clubId || !old.getCalendarIds().equals(canonical)) throw new BadRequestException("Không dùng lại key cho lựa chọn khác");
            return old;
        }
        var slots=validate(ids,clubId,true);
        PaymentOrder o=new PaymentOrder();o.setUser(user);o.setClub(slots.get(0).getPitch().getClub());
        o.setRequestKey(key);o.setCalendarIds(canonical);o.setAmount(total(slots));
        if(o.getAmount()>Integer.MAX_VALUE) throw new BadRequestException("Số tiền vượt giới hạn");
        return orders.saveAndFlush(o);
    }
    @Transactional
    public Map<String,Object> settle(long id, long amount) {
        PaymentOrder o=orders.lockById(id).orElseThrow(() -> new BadRequestException("Đơn hàng không tồn tại"));
        if(amount!=o.getAmount()) throw new BadRequestException("Số tiền thanh toán không khớp");
        if(!List.of("PENDING", "PROCESSING").contains(o.getState())) return result(o);
        var ids=Arrays.stream(o.getCalendarIds().split(",")).map(Long::valueOf).toList();
        var pitchIds=ids.stream().map(x -> calendars.findById(x).orElseThrow().getPitch().getId()).distinct().sorted().toList();
        pitchIds.forEach(pitches::lockById);
        List<Calender> slots;
        try {slots=validate(ids,o.getClub().getId(),true);}
        catch(BadRequestException e) {o.setState("PAID_CONFLICT");return result(o);}
        Bill bill=new Bill();bill.setUser(o.getUser());bill.setClub(o.getClub());bill.setPrice(o.getAmount());bill.setOrderCode(id);bill.setStatus(true);bill.setCreatedAt(now().toString());
        bill=bills.save(bill);
        for(var c:slots) {Placed p=new Placed();p.setBill(bill);p.setCalendar(c);p.setStatus(true);placed.save(p);c.setActive(false);calendars.save(c);}
        o.setBillId(bill.getId());o.setState("BOOKED");return result(o);
    }
    public Map<String,Object> result(PaymentOrder o) {
        Map<String,Object> r=new LinkedHashMap<>();r.put("orderCode",o.getId());r.put("amount",o.getAmount());r.put("state",o.getState());r.put("expiresAt",o.getExpiresAt());r.put("billId",o.getBillId());r.put("checkoutUrl",o.getCheckoutUrl());return r;
    }
    public PaymentOrder owned(long id) {
        var o=orders.findById(id).orElseThrow(() -> new BadRequestException("Đơn hàng không tồn tại"));
        if(o.getUser().getId()!=currentUser().getId()) throw new PermissionException("Đơn hàng thuộc tài khoản khác");return o;
    }
}
