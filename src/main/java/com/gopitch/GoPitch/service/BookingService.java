package com.gopitch.GoPitch.service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.gopitch.GoPitch.domain.Bill;
import com.gopitch.GoPitch.domain.Calender;
import com.gopitch.GoPitch.domain.CalendarHold;
import com.gopitch.GoPitch.domain.Club;
import com.gopitch.GoPitch.domain.PaymentOrder;
import com.gopitch.GoPitch.domain.Placed;
import com.gopitch.GoPitch.domain.User;
import com.gopitch.GoPitch.repository.BillRepository;
import com.gopitch.GoPitch.repository.CalenderRepository;
import com.gopitch.GoPitch.repository.CalendarHoldRepository;
import com.gopitch.GoPitch.repository.PaymentOrderRepository;
import com.gopitch.GoPitch.repository.PitchRepository;
import com.gopitch.GoPitch.repository.PlacedRepository;
import com.gopitch.GoPitch.repository.UserRepository;
import com.gopitch.GoPitch.util.SecurityUtil;
import com.gopitch.GoPitch.util.error.BadRequestException;
import com.gopitch.GoPitch.util.error.PermissionException;

/**
 * Sole write path for paid bookings, slot holds, expiry, settlement and cancellations.
 * Lock order: user/order -> pitch IDs ascending.
 */
@Service
public class BookingService {
    private static final Set<String> TERMINAL_SETTLED_STATES = Set.of(
            "BOOKED", "PAID_CONFLICT", "REFUNDED", "CANCELLED_REFUND_PENDING");
    private static final long SETTLE_GRACE_MINUTES = 15L;

    private final PaymentOrderRepository orders;
    private final UserRepository users;
    private final PitchRepository pitches;
    private final CalenderRepository calendars;
    private final PlacedRepository placed;
    private final BillRepository bills;
    private final CalendarHoldRepository holds;
    private final TransactionTemplate requiresNewTx;
    private final org.springframework.beans.factory.ObjectProvider<NotificationService> notifications;

    public BookingService(
            PaymentOrderRepository orders,
            UserRepository users,
            PitchRepository pitches,
            CalenderRepository calendars,
            PlacedRepository placed,
            BillRepository bills,
            CalendarHoldRepository holds,
            PlatformTransactionManager txManager,
            org.springframework.beans.factory.ObjectProvider<NotificationService> notifications) {
        this.orders = orders;
        this.users = users;
        this.pitches = pitches;
        this.calendars = calendars;
        this.placed = placed;
        this.bills = bills;
        this.holds = holds;
        this.requiresNewTx = new TransactionTemplate(txManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.notifications = notifications;
    }

    private static volatile java.time.Clock clock = java.time.Clock.system(ZoneId.of("Asia/Ho_Chi_Minh"));

    public static void setClockForTest(java.time.Clock customClock) {
        clock = customClock == null ? java.time.Clock.system(ZoneId.of("Asia/Ho_Chi_Minh")) : customClock;
    }

    public static LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    public User currentUser() {
        return users.findByEmail(SecurityUtil.getCurrentUserLogin()
                .orElseThrow(() -> new PermissionException("Chưa đăng nhập")))
                .orElseThrow(() -> new PermissionException("Tài khoản không tồn tại"));
    }

    public void manage(Club c) {
        User u = currentUser();
        if (u.getRole() != null && "ADMIN".equalsIgnoreCase(u.getRole().getName())) {
            return;
        }
        if (u.getRole() == null || !"OWNER".equalsIgnoreCase(u.getRole().getName())
                || c.getUser().getId() != u.getId()) {
            throw new PermissionException("Không có quyền quản lý CLB");
        }
    }

    @Transactional(readOnly = true, noRollbackFor = BadRequestException.class)
    public List<Calender> validate(List<Long> ids, long clubId, boolean future) {
        return validateInternal(ids, clubId, future, null);
    }

    private List<Calender> validateInternal(List<Long> ids, long clubId, boolean future, Long settlingOrderId) {
        if (ids == null || ids.isEmpty() || ids.size() > 12 || new HashSet<>(ids).size() != ids.size()) {
            throw new BadRequestException("Chọn từ 1 đến 12 slot khác nhau");
        }
        List<Calender> slots = ids.stream()
                .map(id -> calendars.findById(id).orElseThrow(() -> new BadRequestException("Lịch không tồn tại")))
                .sorted(Comparator.comparing(Calender::getStartTime))
                .toList();
        long pitchId = slots.get(0).getPitch().getId();
        LocalDateTime currentTime = now();
        Instant nowInstant = Instant.now();

        for (int i = 0; i < slots.size(); i++) {
            Calender c = slots.get(i);
            Club club = c.getPitch().getClub();
            if (club.getId() != clubId || c.getPitch().getId() != pitchId) {
                throw new BadRequestException("Các slot phải cùng sân và CLB");
            }
            if (!club.isActive() || !"APPROVED".equals(club.getApprovalStatus())
                    || !"BOOKABLE".equals(club.getListingType()) || !club.isOwnerVerified()
                    || !c.getPitch().isActive() || !c.isActive()
                    || placed.existsByCalendarIdAndStatusTrue(c.getId())) {
                throw new BadRequestException("Lịch không còn khả dụng");
            }
            if (future) {
                if (settlingOrderId == null) {
                    if (!c.getStartTime().isAfter(currentTime)) {
                        throw new BadRequestException("Lịch phải trong tương lai");
                    }
                } else {
                    // Cho phép hoàn tất thanh toán sát giờ chơi (grace period 15 phút) miễn slot chưa kết thúc.
                    boolean withinGrace = c.getEndTime().isAfter(currentTime)
                            && c.getStartTime().plusMinutes(SETTLE_GRACE_MINUTES).isAfter(currentTime);
                    if (!withinGrace) {
                        throw new BadRequestException("Lịch đã quá thời gian thanh toán");
                    }
                }
            }
            if (!c.getStartTime().toLocalDate().equals(c.getEndTime().toLocalDate())
                    || Duration.between(c.getStartTime(), c.getEndTime()).toMinutes() != 60) {
                throw new BadRequestException("Slot hiện tại phải dài 60 phút");
            }
            if (club.getTimeStart() == null || club.getTimeEnd() == null
                    || c.getStartTime().toLocalTime().isBefore(club.getTimeStart())
                    || c.getEndTime().toLocalTime().isAfter(club.getTimeEnd())) {
                throw new BadRequestException("Ngoài giờ hoạt động");
            }
            if (i > 0 && !slots.get(i - 1).getEndTime().equals(c.getStartTime())) {
                throw new BadRequestException("Các slot phải liên tục");
            }
            if (!Double.isFinite(c.getPrice()) || c.getPrice() <= 0) {
                throw new BadRequestException("Giá lịch không hợp lệ");
            }
            if (settlingOrderId != null) {
                var activeHold = holds.findByCalendarId(c.getId());
                if (activeHold.isPresent()
                        && !activeHold.get().getOrderId().equals(settlingOrderId)
                        && activeHold.get().getExpiresAt().isAfter(nowInstant)) {
                    throw new BadRequestException("Khung giờ đang được giữ chỗ bởi đơn hàng khác");
                }
            }
        }
        return slots;
    }

    public long total(List<Calender> slots) {
        try {
            return slots.stream()
                    .map(c -> BigDecimal.valueOf(c.getPrice()))
                    .reduce(BigDecimal.ZERO, BigDecimal::add)
                    .longValueExact();
        } catch (ArithmeticException e) {
            throw new BadRequestException("Giá VND phải là số nguyên");
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public PaymentOrder prepare(long clubId, List<Long> ids, String key) {
        if (key == null || !key.matches("[A-Za-z0-9_-]{8,80}")) {
            throw new BadRequestException("Idempotency-Key không hợp lệ");
        }
        if (ids == null || ids.isEmpty() || ids.size() > 12 || new HashSet<>(ids).size() != ids.size()) {
            throw new BadRequestException("Chọn từ 1 đến 12 slot khác nhau");
        }
        User user = currentUser();
        users.lockById(user.getId());
        String canonical = ids.stream().sorted().map(String::valueOf).collect(Collectors.joining(","));

        var previous = orders.findByUserIdAndRequestKey(user.getId(), key);
        if (previous.isPresent()) {
            var old = previous.get();
            if (old.getClub().getId() != clubId || !old.getCalendarIds().equals(canonical)) {
                throw new BadRequestException("Không dùng lại key cho lựa chọn khác");
            }
            return old;
        }

        // Khóa pitch IDs tăng dần trước khi kiểm tra & tạo hold (cùng thứ tự khóa với settle).
        List<Long> pitchIds = ids.stream()
                .map(id -> calendars.findById(id).orElseThrow(() -> new BadRequestException("Lịch không tồn tại")).getPitch().getId())
                .distinct()
                .sorted()
                .toList();
        pitchIds.forEach(pitches::lockById);

        List<Calender> slots = validateInternal(ids, clubId, true, null);
        Instant nowInstant = Instant.now();

        List<CalendarHold> existingHolds = holds.findByCalendarIdIn(ids);
        for (CalendarHold existing : existingHolds) {
            if (existing.getExpiresAt().isAfter(nowInstant)) {
                throw new BadRequestException("Khung giờ đang được người khác giữ chỗ thanh toán, vui lòng thử lại sau");
            }
            // Hold đã hết hạn: đánh dấu đơn cũ EXPIRED nếu còn PENDING và chỉ giải phóng hold của đơn đó.
            orders.findById(existing.getOrderId()).ifPresent(staleOrder -> {
                if ("PENDING".equals(staleOrder.getState()) && !staleOrder.getExpiresAt().isAfter(nowInstant)) {
                    staleOrder.setState("EXPIRED");
                    orders.save(staleOrder);
                }
            });
            holds.delete(existing);
        }
        if (!existingHolds.isEmpty()) {
            holds.flush();
        }

        PaymentOrder o = new PaymentOrder();
        o.setUser(user);
        o.setClub(slots.get(0).getPitch().getClub());
        o.setRequestKey(key);
        o.setCalendarIds(canonical);
        o.setAmount(total(slots));
        if (o.getAmount() > Integer.MAX_VALUE) {
            throw new BadRequestException("Số tiền vượt giới hạn");
        }
        o = orders.saveAndFlush(o);

        try {
            for (Calender slot : slots) {
                CalendarHold hold = new CalendarHold();
                hold.setCalendarId(slot.getId());
                hold.setOrderId(o.getId());
                hold.setExpiresAt(o.getExpiresAt());
                holds.save(hold);
            }
            holds.flush();
        } catch (DataIntegrityViolationException ex) {
            throw new BadRequestException("Khung giờ vừa được người khác giữ chỗ, vui lòng chọn khung giờ khác");
        }
        return o;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public PaymentOrder getAndCheckBeforeExternalCheckout(long orderId) {
        PaymentOrder order = orders.lockById(orderId)
                .orElseThrow(() -> new BadRequestException("Đơn hàng không tồn tại"));
        if (order.getCheckoutUrl() != null || !"PENDING".equals(order.getState())) {
            return order;
        }
        if (!order.getExpiresAt().isAfter(Instant.now())) {
            order.setState("EXPIRED");
            orders.save(order);
            holds.deleteByOrderId(order.getId());
            throw new BadRequestException("Đơn đã hết hạn, hãy tạo yêu cầu mới");
        }
        return order;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Map<String, Object> saveCheckoutUrl(long orderId, String checkoutUrl) {
        return saveCheckoutDetails(orderId, checkoutUrl, null, null, null, null, null);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Map<String, Object> saveCheckoutDetails(
            long orderId,
            String checkoutUrl,
            String qrCode,
            String accountName,
            String accountNumber,
            String bin,
            String paymentLinkId) {
        PaymentOrder order = orders.lockById(orderId)
                .orElseThrow(() -> new BadRequestException("Đơn hàng không tồn tại"));
        if (order.getCheckoutUrl() == null && "PENDING".equals(order.getState())) {
            order.setCheckoutUrl(checkoutUrl);
            if (qrCode != null && !qrCode.isBlank()) order.setQrCode(qrCode);
            if (accountName != null && !accountName.isBlank()) order.setAccountName(accountName);
            if (accountNumber != null && !accountNumber.isBlank()) order.setAccountNumber(accountNumber);
            if (bin != null && !bin.isBlank()) order.setBin(bin);
            if (paymentLinkId != null && !paymentLinkId.isBlank()) order.setPaymentLinkId(paymentLinkId);
            orders.save(order);
        }
        return result(order);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Map<String, Object> markExternalState(long orderId, String status) {
        PaymentOrder order = orders.lockById(orderId)
                .orElseThrow(() -> new BadRequestException("Đơn hàng không tồn tại"));
        if (List.of("PENDING", "PROCESSING").contains(order.getState())) {
            order.setState(status);
            orders.save(order);
            if ("CANCELLED".equalsIgnoreCase(status) || "EXPIRED".equalsIgnoreCase(status)) {
                holds.deleteByOrderId(order.getId());
            }
        }
        return result(order);
    }

    public int expirePendingOrders() {
        List<PaymentOrder> expired = orders.findByStateAndExpiresAtBefore("PENDING", Instant.now());
        int count = 0;
        for (PaymentOrder candidate : expired) {
            Boolean updated = requiresNewTx.execute(status -> expireOrderInternal(candidate.getId()));
            if (Boolean.TRUE.equals(updated)) {
                count++;
            }
        }
        return count;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean expireOrder(long orderId) {
        return expireOrderInternal(orderId);
    }

    private boolean expireOrderInternal(long orderId) {
        var opt = orders.lockById(orderId);
        if (opt.isEmpty()) {
            return false;
        }
        PaymentOrder order = opt.get();
        if (!"PENDING".equals(order.getState()) || order.getExpiresAt().isAfter(Instant.now())) {
            return false;
        }
        order.setState("EXPIRED");
        orders.save(order);
        // Chỉ giải phóng hold thuộc đúng đơn đang được hết hạn.
        holds.deleteByOrderId(order.getId());
        return true;
    }

    @Transactional
    public Map<String, Object> settle(long id, long amount) {
        PaymentOrder o = orders.lockById(id)
                .orElseThrow(() -> new BadRequestException("Đơn hàng không tồn tại"));
        if (amount != o.getAmount()) {
            throw new BadRequestException("Số tiền thanh toán không khớp");
        }
        if (TERMINAL_SETTLED_STATES.contains(o.getState())) {
            return result(o);
        }
        List<Long> ids = Arrays.stream(o.getCalendarIds().split(",")).map(Long::valueOf).toList();
        List<Long> pitchIds = ids.stream()
                .map(x -> calendars.findById(x).orElseThrow().getPitch().getId())
                .distinct()
                .sorted()
                .toList();
        pitchIds.forEach(pitches::lockById);

        List<Calender> slots;
        try {
            slots = validateInternal(ids, o.getClub().getId(), true, id);
        } catch (BadRequestException e) {
            o.setState("PAID_CONFLICT");
            holds.deleteByOrderId(id);
            orders.save(o);
            return result(o);
        }

        Bill bill = new Bill();
        bill.setUser(o.getUser());
        bill.setClub(o.getClub());
        bill.setPrice(o.getAmount());
        bill.setOrderCode(id);
        bill.setStatus(true);
        bill.setCreatedAt(now());
        bill = bills.save(bill);

        for (Calender c : slots) {
            Placed p = new Placed();
            p.setBill(bill);
            p.setCalendar(c);
            p.setStatus(true);
            placed.save(p);
            c.setActive(false);
            calendars.save(c);
        }
        holds.deleteByOrderId(id);
        o.setBillId(bill.getId());
        o.setState("BOOKED");
        orders.save(o);
        final long confirmedBillId = bill.getId();
        final String recipientEmail = o.getUser().getEmail();
        final long paidAmount = o.getAmount();
        notifications.ifAvailable(n -> n.sendBookingConfirmation(recipientEmail, confirmedBillId, id, paidAmount));
        return result(o);
    }

    @Transactional
    public Map<String, Object> cancelBooking(long billId) {
        User u = currentUser();
        Bill bill = bills.findById(billId)
                .orElseThrow(() -> new BadRequestException("Hóa đơn không tồn tại"));
        boolean isAdmin = u.getRole() != null && "ADMIN".equalsIgnoreCase(u.getRole().getName());
        boolean isOwnerOfClub = u.getRole() != null && "OWNER".equalsIgnoreCase(u.getRole().getName())
                && bill.getClub() != null && bill.getClub().getUser() != null
                && bill.getClub().getUser().getId() == u.getId();
        boolean isBillOwner = bill.getUser() != null && bill.getUser().getId() == u.getId();
        if (!isAdmin && !isOwnerOfClub && !isBillOwner) {
            throw new PermissionException("Không có quyền hủy hóa đơn này");
        }
        if (!bill.isStatus()) {
            throw new BadRequestException("Hóa đơn đã được hủy hoặc chưa thanh toán");
        }

        List<Placed> activePlaced = bill.getPlaceds() == null ? List.of()
                : bill.getPlaceds().stream().filter(Placed::isStatus).toList();
        LocalDateTime currentTime = now();
        for (Placed p : activePlaced) {
            if (p.getCalendar() != null && !p.getCalendar().getStartTime().isAfter(currentTime)) {
                throw new BadRequestException("Không thể hủy lịch đã hoặc đang diễn ra");
            }
        }

        List<Long> pitchIds = activePlaced.stream()
                .map(p -> p.getCalendar().getPitch().getId())
                .distinct()
                .sorted()
                .toList();
        pitchIds.forEach(pitches::lockById);

        for (Placed p : activePlaced) {
            p.setStatus(false);
            placed.save(p);
            Calender c = p.getCalendar();
            c.setActive(true);
            calendars.save(c);
        }
        bill.setStatus(false);
        bills.save(bill);

        String orderState = "CANCELLED_REFUND_PENDING";
        if (bill.getOrderCode() != null) {
            var orderOpt = orders.lockById(bill.getOrderCode());
            if (orderOpt.isPresent()) {
                PaymentOrder order = orderOpt.get();
                order.setState("CANCELLED_REFUND_PENDING");
                orders.save(order);
                orderState = order.getState();
            }
        }

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("billId", bill.getId());
        resp.put("orderCode", bill.getOrderCode());
        resp.put("state", orderState);
        resp.put("releasedSlots", activePlaced.size());
        return resp;
    }

    @Transactional
    public Map<String, Object> confirmRefund(long orderCode, String refundReference) {
        User u = currentUser();
        if (u.getRole() == null || !"ADMIN".equalsIgnoreCase(u.getRole().getName())) {
            throw new PermissionException("Chỉ ADMIN mới được xác nhận hoàn tiền");
        }
        if (refundReference == null || refundReference.isBlank()) {
            throw new BadRequestException("Mã xác nhận hoàn tiền (refundReference) là bắt buộc");
        }
        PaymentOrder order = orders.lockById(orderCode)
                .orElseThrow(() -> new BadRequestException("Đơn hàng không tồn tại"));
        if (!List.of("PAID_CONFLICT", "CANCELLED_REFUND_PENDING").contains(order.getState())) {
            throw new BadRequestException("Đơn hàng không ở trạng thái chờ hoàn tiền: " + order.getState());
        }
        order.setState("REFUNDED");
        order.setRefundReference(refundReference.trim());
        order.setRefundedAt(Instant.now());
        orders.save(order);
        return result(order);
    }

    public Map<String, Object> result(PaymentOrder o) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("orderCode", o.getId());
        r.put("amount", o.getAmount());
        r.put("state", o.getState());
        r.put("expiresAt", o.getExpiresAt());
        r.put("billId", o.getBillId());
        r.put("checkoutUrl", o.getCheckoutUrl());
        if (o.getQrCode() != null) r.put("qrCode", o.getQrCode());
        if (o.getAccountName() != null) r.put("accountName", o.getAccountName());
        if (o.getAccountNumber() != null) r.put("accountNumber", o.getAccountNumber());
        if (o.getBin() != null) r.put("bin", o.getBin());
        if (o.getPaymentLinkId() != null) r.put("paymentLinkId", o.getPaymentLinkId());
        if (o.getRefundReference() != null) {
            r.put("refundReference", o.getRefundReference());
            r.put("refundedAt", o.getRefundedAt());
        }
        return r;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> myOrders() {
        User u = currentUser();
        Instant nowInstant = Instant.now();
        return orders.findByUserIdOrderByCreatedAtDesc(u.getId()).stream()
                .map(o -> toOrderSummary(o, nowInstant))
                .toList();
    }

    private Map<String, Object> toOrderSummary(PaymentOrder o, Instant nowInstant) {
        Map<String, Object> r = result(o);
        boolean isPending = "PENDING".equals(o.getState()) || "PROCESSING".equals(o.getState());
        boolean isExpiredHold = isPending && o.getExpiresAt() != null && !o.getExpiresAt().isAfter(nowInstant);
        String effectiveState = isExpiredHold ? "EXPIRED" : o.getState();
        r.put("state", effectiveState);
        r.put("rawState", o.getState());
        r.put("createdAt", o.getCreatedAt());
        r.put("canContinuePayment", isPending && !isExpiredHold && o.getCheckoutUrl() != null);
        if (o.getClub() != null) {
            r.put("clubId", o.getClub().getId());
            r.put("clubName", o.getClub().getName());
            r.put("clubAddress", o.getClub().getAddress());
            r.put("clubSport", o.getClub().getSport());
            r.put("clubImageAvatar", o.getClub().getImageAvatar());
            r.put("demoData", o.getClub().isDemoData());
        }
        List<Long> calIds = o.getCalendarIds() == null || o.getCalendarIds().isBlank()
                ? List.of()
                : Arrays.stream(o.getCalendarIds().split(","))
                        .map(String::trim)
                        .filter(s -> !s.isEmpty())
                        .map(Long::valueOf)
                        .toList();
        List<Calender> slots = calendars.findAllById(calIds).stream()
                .sorted(Comparator.comparing(Calender::getStartTime))
                .toList();
        if (!slots.isEmpty()) {
            Calender first = slots.get(0);
            Calender last = slots.get(slots.size() - 1);
            r.put("pitchId", first.getPitch() != null ? first.getPitch().getId() : null);
            r.put("pitchName", first.getPitch() != null ? first.getPitch().getName() : null);
            r.put("date", first.getStartTime().toLocalDate().toString());
            r.put("startTime", first.getStartTime().toLocalTime().toString().substring(0, 5));
            r.put("endTime", last.getEndTime().toLocalTime().toString().substring(0, 5));
            r.put("slotCount", slots.size());
        }
        return r;
    }

    public PaymentOrder owned(long id) {
        var o = orders.findById(id).orElseThrow(() -> new BadRequestException("Đơn hàng không tồn tại"));
        if (o.getUser().getId() != currentUser().getId()) {
            throw new PermissionException("Đơn hàng thuộc tài khoản khác");
        }
        return o;
    }
}
