package com.gopitch.GoPitch.service;

import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gopitch.GoPitch.domain.Calender;
import com.gopitch.GoPitch.domain.ChatSession;
import com.gopitch.GoPitch.domain.Club;
import com.gopitch.GoPitch.domain.User;
import com.gopitch.GoPitch.repository.CalenderRepository;
import com.gopitch.GoPitch.repository.CalendarHoldRepository;
import com.gopitch.GoPitch.repository.ChatSessionRepository;
import com.gopitch.GoPitch.repository.ClubRepository;
import com.gopitch.GoPitch.repository.UserRepository;
import com.gopitch.GoPitch.util.SecurityUtil;
import com.gopitch.GoPitch.util.error.BadRequestException;
import com.gopitch.GoPitch.util.error.PermissionException;

@Service
public class ChatService {
    private final ChatSessionRepository sessions;
    private final InternalAIClient ai;
    private final BookingService booking;
    private final PaymentService paymentService;
    private final ClubRepository clubs;
    private final CalenderRepository calendars;
    private final CalendarHoldRepository holds;
    private final UserRepository users;
    private final ObjectMapper json;

    public ChatService(
            ChatSessionRepository sessions,
            InternalAIClient ai,
            BookingService booking,
            PaymentService paymentService,
            ClubRepository clubs,
            CalenderRepository calendars,
            CalendarHoldRepository holds,
            UserRepository users,
            ObjectMapper json) {
        this.sessions = sessions;
        this.ai = ai;
        this.booking = booking;
        this.paymentService = paymentService;
        this.clubs = clubs;
        this.calendars = calendars;
        this.holds = holds;
        this.users = users;
        this.json = json;
    }

    public static String norm(String s) {
        if (s == null) {
            return "";
        }
        return Normalizer.normalize(s.toLowerCase(Locale.ROOT).replace('đ', 'd'), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .trim();
    }

    public record Request(
            String conversationId,
            String message,
            String optionId,
            boolean reset,
            Boolean confirm,
            String guestSessionId) {
        public Request(String conversationId, String message, String optionId, boolean reset) {
            this(conversationId, message, optionId, reset, null, null);
        }
    }

    private Optional<User> resolveCurrentUser() {
        return SecurityUtil.getCurrentUserLogin()
                .filter(e -> !e.isBlank() && !"anonymousUser".equalsIgnoreCase(e))
                .flatMap(users::findByEmail);
    }

    private Map<String, Object> readMap(String s) {
        try {
            return json.readValue(s, new TypeReference<>() {});
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private List<Map<String, Object>> readOptions(String s) {
        try {
            return json.readValue(s, new TypeReference<>() {});
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String write(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> chat(Request r) {
        Optional<User> currentUser = resolveCurrentUser();
        long uid = currentUser.map(User::getId).orElse(0L);
        String guestKey = (r.guestSessionId() != null && !r.guestSessionId().isBlank())
                ? r.guestSessionId().trim()
                : null;

        ChatSession session;
        if (r.conversationId() == null || r.conversationId().isBlank()) {
            session = new ChatSession();
            session.setId(UUID.randomUUID().toString());
            session.setUserId(uid);
            session.setGuestSessionId(uid == 0L ? (guestKey != null ? guestKey : UUID.randomUUID().toString()) : null);
        } else {
            ChatSession existing = sessions.findById(r.conversationId())
                    .orElseThrow(() -> new PermissionException("Phiên không thuộc tài khoản này"));
            if (uid > 0L) {
                if (existing.getUserId() == uid) {
                    session = existing;
                } else if (existing.getUserId() == 0L
                        && (existing.getGuestSessionId() == null
                                || existing.getGuestSessionId().equals(guestKey))) {
                    // Khách vừa đăng nhập: chuyển quyền sở hữu phiên draft sang tài khoản thật.
                    existing.setUserId(uid);
                    session = existing;
                } else {
                    throw new PermissionException("Phiên không thuộc tài khoản này");
                }
            } else {
                if (existing.getUserId() != 0L
                        || (existing.getGuestSessionId() != null
                                && !existing.getGuestSessionId().equals(guestKey))) {
                    throw new PermissionException("Phiên không thuộc khách hiện tại");
                }
                session = existing;
            }
            if (session.getExpiresAt() != null && session.getExpiresAt().isBefore(Instant.now())) {
                session.setContextJson("{}");
                session.setOptionsJson("[]");
                session.setSelectedId(null);
            }
        }
        session.setExpiresAt(Instant.now().plusSeconds(1800));
        sessions.save(session);

        Map<String, Object> ctx = readMap(session.getContextJson());
        List<Map<String, Object>> options = readOptions(session.getOptionsJson());
        if (r.reset()) {
            ctx.clear();
            options.clear();
            session.setSelectedId(null);
            return reply(session, ctx, options, List.of(), "Đã bắt đầu cuộc trao đổi mới.", "COLLECTING", "MISSING_INFO", null, null);
        }
        if (Boolean.TRUE.equals(r.confirm()) && session.getSelectedId() != null) {
            return select(session, ctx, options, session.getSelectedId(), true, uid);
        }
        if (r.optionId() != null && !r.optionId().isBlank()) {
            return select(session, ctx, options, r.optionId(), Boolean.TRUE.equals(r.confirm()), uid);
        }

        String message = r.message() == null ? "" : r.message().trim();
        if (message.isEmpty() || message.length() > 1000) {
            throw new BadRequestException("Tin nhắn phải dài từ 1 đến 1000 ký tự");
        }

        String n = norm(message);
        boolean aiFallback = false;
        Map<String, Object> analysis;
        Map<String, Object> aiState = new LinkedHashMap<>();
        aiState.put("conversationId", session.getId());
        aiState.put("expectedSlot", ctx.getOrDefault("expectedSlot", ""));
        aiState.put("slots", ctx);
        aiState.put("options", options);
        aiState.put("hasOptions", !options.isEmpty());
        aiState.put("hasSelected", session.getSelectedId() != null);
        try {
            analysis = ai.call("/chat/analyze", Map.of(
                    "message", message,
                    "now", ZonedDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh")).toOffsetDateTime().toString(),
                    "state", aiState));
            if (!"out_of_scope".equals(analysis.get("intent")) && analysis.get("pipelineMeta") instanceof Map<?, ?> meta) {
                ctx.put("pipelineMeta", meta);
            }
        } catch (Exception ex) {
            aiFallback = true;
            analysis = fallbackAnalyze(n, ctx);
        }

        String intent = String.valueOf(analysis.getOrDefault("intent", "find"));
        String proposedIntent = String.valueOf(analysis.getOrDefault("proposedIntent", intent));
        String followUpAction = analysis.get("followUpAction") == null ? null : String.valueOf(analysis.get("followUpAction"));
        boolean isBookingRequest = "book".equals(intent) || Boolean.TRUE.equals(analysis.get("bookingRequest"));
        boolean refersToLastVenue = Boolean.TRUE.equals(analysis.get("refersToLastVenue"));
        Map<String, Object> updates = new HashMap<>((Map<String, Object>) analysis.getOrDefault("slots", Map.of()));
        List<String> ambiguous = (List<String>) analysis.getOrDefault("ambiguities", List.of());

        // Bỏ qua các câu hỏi ngoài phạm vi CHỈ KHI không trích được slot hợp lệ và không phải câu tiếp nối theo ngữ cảnh.
        if (ambiguous.contains("negation")) {
            return reply(session, ctx, options, List.of(),
                    "Bạn muốn bỏ lựa chọn hay sửa ngày, giờ? Chưa có đơn nào bị hủy.",
                    "CLARIFY", "MISSING_INFO", null, null);
        }
        if ("clarify".equals(intent) && "cancel".equals(proposedIntent) && updates.isEmpty()) {
            return reply(session, ctx, options, List.of(),
                    "Bạn muốn bắt đầu lại cuộc trao đổi? Dùng nút Làm mới; booking đã thanh toán không thay đổi.",
                    "CLARIFY", "MISSING_INFO", null, null);
        }
        if ("cancel".equals(intent) && updates.isEmpty()) {
            ctx.clear();
            options.clear();
            session.setSelectedId(null);
            return reply(session, ctx, options, List.of(),
                    "Đã hủy cuộc trao đổi. Booking đã thanh toán không thay đổi.",
                    "COLLECTING", "MISSING_INFO", null, null);
        }

        // Xử lý chọn phương án bằng số thứ tự ("sân thứ hai", "chọn phương án thứ hai")
        if (updates.containsKey("choice")) {
            int i = ((Number) updates.get("choice")).intValue() - 1;
            if (i < 0 || i >= options.size()) {
                return reply(session, ctx, options, List.of(),
                        "Số phương án không có trong danh sách hiện tại.",
                        "CLARIFY", "MISSING_INFO", null, null);
            }
            return select(session, ctx, options, String.valueOf(options.get(i).get("id")), false, uid);
        }

        // Xử lý hỏi giá sân đang chọn / vừa gợi ý ("sân đó giá nhiêu")
        if ("ask_price".equals(followUpAction) && !options.isEmpty()) {
            Map<String, Object> target = session.getSelectedId() != null
                    ? options.stream().filter(o -> session.getSelectedId().equals(o.get("id"))).findFirst().orElse(options.get(0))
                    : options.get(0);
            long amount = ((Number) target.get("amount")).longValue();
            String msg = target.get("clubName") + " — " + target.get("pitchName")
                    + " (" + target.get("startTime") + "–" + target.get("endTime") + ") có tổng giá "
                    + String.format(Locale.US, "%,d", amount).replace(',', '.') + " VND (giá lấy từ lịch server).";
            return reply(session, ctx, options, List.of(), msg,
                    session.getSelectedId() != null ? "SELECTED" : "OPTIONS", "FOUND", null,
                    session.getSelectedId() != null ? toConfirmation(target) : null);
        }

        // Xử lý "còn sân nào khác"
        if ("more_options".equals(followUpAction) && !options.isEmpty()) {
            List<Map<String, Object>> others = session.getSelectedId() != null
                    ? options.stream().filter(o -> !session.getSelectedId().equals(o.get("id"))).toList()
                    : options;
            if (others.isEmpty()) {
                return reply(session, ctx, options, List.of(),
                        "Hiện chưa có sân nào khác còn trống cho khung giờ này. Bạn có muốn đổi khung giờ hoặc khu vực không?",
                        "OPTIONS", "FOUND", null, null);
            }
            return reply(session, ctx, others, List.of(),
                    "Đây là các phương án còn trống khác khớp điều kiện của bạn. Hãy chọn số thứ tự hoặc bấm Chọn khung giờ.",
                    "OPTIONS", "FOUND", null, null);
        }

        // Xử lý xác nhận / "đặt giúp tôi"
        if ("confirm".equals(intent) || "book_or_confirm".equals(followUpAction)) {
            if (session.getSelectedId() != null) {
                return select(session, ctx, options, session.getSelectedId(), true, uid);
            }
            if (options.size() == 1) {
                // Nếu chỉ có 1 phương án duy nhất và người dùng nói "đặt giúp tôi", mở thẻ xác nhận trước khi tạo đơn.
                return select(session, ctx, options, String.valueOf(options.get(0).get("id")), false, uid);
            }
            if (!options.isEmpty()) {
                ctx.put("expectedSlot", "selection");
                return reply(session, ctx, options, List.of(),
                        "Bạn muốn chọn phương án số mấy (ví dụ: sân thứ nhất, sân thứ hai) trước khi tôi tạo đơn đặt sân?",
                        "CLARIFY", "MISSING_INFO", null, null);
            }
            return reply(session, ctx, options, List.of(),
                    "Bạn cần tìm và chọn một phương án còn trống trước khi đặt sân.",
                    "CLARIFY", "MISSING_INFO", null, null);
        }

        // Chỉ truy vấn trên các hồ sơ CÔNG KHAI ĐÃ DUYỆT (active=true & approvalStatus=APPROVED).
        List<Club> publicClubs = clubs.findAll().stream()
                .filter(c -> c.isActive() && "APPROVED".equals(c.getApprovalStatus()))
                .toList();

        // Khi người dùng đổi sang môn thể thao mới mà không nhắc khu vực cũ -> nới lỏng area về cấp thành phố (city).
        if (updates.containsKey("sport") && ctx.containsKey("sport")
                && !String.valueOf(updates.get("sport")).equalsIgnoreCase(String.valueOf(ctx.get("sport")))
                && !updates.containsKey("area")) {
            ctx.remove("area");
        }
        // Khi câu mới có mốc giờ cụ thể (time) -> bỏ khung buổi cũ (ví dụ chiều 13:00-18:00).
        if (updates.containsKey("time")) {
            ctx.remove("windowStart");
            ctx.remove("windowEnd");
        }
        // Khi câu mới dùng khoảng buổi (windowStart/windowEnd) mà không có mốc giờ cụ thể -> bỏ mốc giờ cũ.
        if (updates.containsKey("windowStart") && !updates.containsKey("time")) {
            ctx.remove("time");
            ctx.remove("endTime");
            ctx.remove("start_time");
            ctx.remove("end_time");
            ctx.remove("durationMinutes");
        }

        boolean hasPlacePreposition = n.matches(".*\\b(?:sang|tai|o|gan|khu vuc|chuyen qua)\\s+.*");
        String place = hasPlacePreposition
                ? n.replaceFirst("^.*?\\b(?:sang|tai|o|gan|khu vuc|chuyen qua)\\s+", "")
                        .replaceFirst("\\s+(?:toi|sang|chieu|ngay|hom|thu|luc|trong|choi|voi|tu)\\b.*$", "")
                        .trim()
                : "";

        String citySlot = updates.containsKey("city") ? norm(String.valueOf(updates.get("city"))) : (ctx.containsKey("city") ? norm(String.valueOf(ctx.get("city"))) : "");
        String areaSlot = updates.containsKey("area") ? norm(String.valueOf(updates.get("area"))) : (ctx.containsKey("area") ? norm(String.valueOf(ctx.get("area"))) : "");
        String venueSlot = updates.containsKey("venue_name") ? norm(String.valueOf(updates.get("venue_name"))) : "";

        boolean locationMentioned = !citySlot.isEmpty() || !areaSlot.isEmpty() || !venueSlot.isEmpty()
                || (place.length() >= 3 && !place.contains("?") && !place.matches(".*(mua|thoi tiet|bao nhieu|hom nay).*"));

        List<Club> matched = publicClubs.stream().filter(c -> {
            String full = norm(c.getName());
            String shortName = full.replaceFirst("^(clb|san|cau|cl) ", "");
            String addr = norm(c.getAddress());
            String city = norm(c.getCity());
            String area = norm(c.getArea());
            String hay = full + " " + addr + " " + city + " " + area;

            if (!venueSlot.isEmpty() && full.contains(venueSlot)) {
                return true;
            }
            if (!citySlot.isEmpty() || !areaSlot.isEmpty()) {
                boolean cityOk = citySlot.isEmpty() || city.contains(citySlot) || addr.contains(citySlot);
                boolean areaOk;
                if (areaSlot.isEmpty()) {
                    areaOk = true;
                } else if ("gan bien".equals(areaSlot)) {
                    areaOk = hay.matches(".*(ngu hanh son|an hai|son tra|vo nguyen giap|my khe|chuong duong|truong sa).*");
                } else {
                    areaOk = area.contains(areaSlot) || addr.contains(areaSlot) || full.contains(areaSlot);
                }
                return cityOk && areaOk;
            }
            boolean byName = !full.isEmpty() && (n.contains(full) || (shortName.length() >= 5 && n.contains(shortName)));
            boolean byPlace = place.length() >= 3 && !place.contains("?")
                    && !place.matches(".*(mua|thoi tiet|bao nhieu|hom nay).*")
                    && hay.contains(place);
            return byName || byPlace;
        }).toList();

        // Kiểm tra ngoài phạm vi SAU khi đã trích slots và khớp địa điểm (không bao giờ loại nhầm "bóng đá", "ở đà nẵng"!).
        // Nếu câu chỉ trích được "date" (ví dụ "hôm nay có mưa không") trong khi bot không hỏi ngày -> vẫn là OUT_OF_SCOPE.
        boolean onlyIncidentalDate = updates.size() == 1 && updates.containsKey("date")
                && !"date".equals(ctx.get("expectedSlot"));
        if ((updates.isEmpty() || onlyIncidentalDate) && matched.isEmpty() && followUpAction == null && !isBookingRequest && !refersToLastVenue) {
            if ("out_of_scope".equals(proposedIntent) || "out_of_scope".equals(intent)) {
                return reply(session, ctx, options, List.of(),
                        "Tôi chỉ hỗ trợ sân, lịch và giá. Bạn có thể hỏi lại về nhu cầu đặt sân.",
                        "OUT_OF_SCOPE", "NO_RESULTS", null, null);
            }
        }

        if (!venueSlot.isEmpty() && !matched.isEmpty()) {
            Club firstMatched = matched.get(0);
            ctx.put("requestedVenueName", firstMatched.getName());
            ctx.put("clubIds", matched.stream().map(Club::getId).toList());
            if (!ctx.containsKey("sport") && !updates.containsKey("sport") && firstMatched.getSport() != null) {
                String inferred = inferSportKey(firstMatched.getSport());
                if (inferred != null) {
                    ctx.put("sport", inferred);
                }
            }
        } else if (!matched.isEmpty()) {
            if (!areaSlot.isEmpty()) {
                ctx.put("area", updates.getOrDefault("area", ctx.get("area")));
            }
            if (!citySlot.isEmpty()) {
                ctx.put("city", updates.getOrDefault("city", ctx.get("city")));
            }
            ctx.put("location", !areaSlot.isEmpty() ? areaSlot : (!citySlot.isEmpty() ? citySlot : place));
            ctx.put("clubIds", matched.stream().map(Club::getId).toList());
        } else if (locationMentioned && (!areaSlot.isEmpty() || !citySlot.isEmpty())) {
            ctx.put("clubIds", List.of());
        }

        if (isBookingRequest) {
            ctx.put("intentMode", "BOOK");
        }

        boolean wasShift = updates.containsKey("shiftMinutes");
        if (wasShift) {
            if (!ctx.containsKey("time")) {
                ctx.put("expectedSlot", "time");
                return reply(session, ctx, options, List.of(), "Bạn muốn đổi từ giờ bắt đầu nào?", "CLARIFY", "MISSING_INFO", null, null);
            }
            LocalTime old = LocalTime.parse(ctx.get("time").toString());
            long shift = ((Number) updates.remove("shiftMinutes")).longValue();
            if (old.toSecondOfDay() + shift * 60 < 0 || old.toSecondOfDay() + shift * 60 >= 86400) {
                return reply(session, ctx, options, List.of(), "Thay đổi này vượt ngày hiện tại. Hãy chọn lại ngày và giờ.", "CLARIFY", "MISSING_INFO", null, null);
            }
            updates.put("time", old.plusMinutes(shift).toString());
            updates.remove("endTime");
        }

        boolean changed = !updates.isEmpty() || !matched.isEmpty() || isBookingRequest;
        if (changed) {
            // Bất kỳ thay đổi điều kiện nào đều hủy bản chọn/xác nhận cũ để tránh đặt nhầm.
            ctx.putAll(updates);
            ctx.remove("expectedSlot");
            ctx.remove("pendingOrderCode");
            options = new ArrayList<>();
            session.setSelectedId(null);
        }

        if (!ambiguous.isEmpty()) {
            return reply(session, ctx, options, List.of(),
                    ambiguous.contains("budgetUnit") ? "Ngân sách là mỗi giờ hay tổng tiền cả buổi?"
                            : "Bạn vui lòng ghi rõ ngày hợp lệ và giờ sáng hoặc tối.",
                    "CLARIFY", "MISSING_INFO", null, null);
        }
        if ("clarify".equals(intent) && !changed) {
            return reply(session, ctx, options, List.of(),
                    "Tôi chưa hiểu rõ. Bạn muốn tìm sân, hỏi giá hay sửa điều kiện?",
                    "CLARIFY", "MISSING_INFO", null, null);
        }
        if ("greet".equals(intent) || "help".equals(intent)) {
            String rendered = renderSafe(intent, List.of(), aiFallback);
            return reply(session, ctx, options, List.of(), rendered, "COLLECTING", "MISSING_INFO", null, null);
        }
        if (((Number) ctx.getOrDefault("courtCount", 1)).intValue() != 1) {
            return reply(session, ctx, options, List.of(),
                    "Hiện mỗi yêu cầu đặt một sân. Bạn muốn tiếp tục với một sân không?",
                    "CLARIFY", "MISSING_INFO", null, null);
        }
        if (!ctx.containsKey("sport")) {
            ctx.put("expectedSlot", "sport");
            return reply(session, ctx, options, List.of(),
                    "Bạn muốn chơi cầu lông, bóng đá, pickleball, tennis, bóng rổ hay golf?",
                    "COLLECTING", "MISSING_INFO", null, null);
        }
        if (!ctx.containsKey("clubIds")) {
            // Nếu chưa chọn địa điểm và app có mặc định Đà Nẵng (cùng quy ước trang tìm sân /pitch) -> áp dụng Đà Nẵng cho môn đã chọn nếu chỉ có ở Đà Nẵng.
            String reqSportNow = String.valueOf(ctx.get("sport"));
            List<Club> daNangDefault = publicClubs.stream()
                    .filter(c -> norm(c.getCity()).contains("da nang") || norm(c.getAddress()).contains("da nang"))
                    .toList();
            boolean hasDaNangForSport = daNangDefault.stream().anyMatch(c -> clubMatchesSport(c, reqSportNow));
            if (hasDaNangForSport && !isBookingRequest && !n.contains("dat")) {
                ctx.put("city", "Đà Nẵng");
                ctx.put("location", "da nang");
                ctx.put("defaultCity", true);
                ctx.put("clubIds", daNangDefault.stream().map(Club::getId).toList());
            } else {
                ctx.put("expectedSlot", "location");
                return reply(session, ctx, options, List.of(),
                        "Bạn muốn chơi ở thành phố, khu vực hoặc cụm sân nào? (Ví dụ: Đà Nẵng, Hòa Xuân, Thanh Khê...)",
                        "COLLECTING", "MISSING_INFO", null, null);
            }
        }

        String requestedSport = String.valueOf(ctx.get("sport"));
        List<Long> candidateClubIds = ((List<?>) ctx.get("clubIds")).stream()
                .map(x -> Long.parseLong(x.toString()))
                .toList();
        List<Club> sportMatchedClubs = publicClubs.stream()
                .filter(c -> candidateClubIds.contains(c.getId()) && clubMatchesSport(c, requestedSport))
                .toList();

        if ("info".equals(intent)) {
            List<Map<String, Object>> venues = sportMatchedClubs.stream()
                    .map(c -> toVenueCard(c, null, "DIRECTORY".equals(c.getListingType()) ? "Chưa có dữ liệu lịch trống" : "Xem lịch trực tuyến",
                            "Khớp môn và khu vực yêu cầu"))
                    .toList();
            String detail = sportMatchedClubs.stream()
                    .map(c -> c.getName() + ": " + c.getAddress()
                            + (c.getPhoneNumber() != null && !c.getPhoneNumber().isBlank() ? ", ĐT " + c.getPhoneNumber() : ""))
                    .reduce((a, b) -> a + "; " + b)
                    .orElse("Không tìm thấy CLB hoạt động phù hợp.");
            return reply(session, ctx, options, venues, detail, "COLLECTING",
                    venues.isEmpty() ? "NO_RESULTS" : "FOUND", null, null);
        }

        boolean bookingMode = isBookingRequest || "BOOK".equals(ctx.get("intentMode"));
        boolean hasAnyBookable = sportMatchedClubs.stream().anyMatch(c -> "BOOKABLE".equals(c.getListingType()) && c.isOwnerVerified());

        // Ca A: Sân khớp CHỈ có hồ sơ danh bạ (DIRECTORY) chưa tích hợp lịch trực tuyến.
        if (!sportMatchedClubs.isEmpty() && !hasAnyBookable) {
            List<Map<String, Object>> directoryVenues = sportMatchedClubs.stream()
                    .limit(5)
                    .map(c -> toVenueCard(c, null, "Chưa có dữ liệu lịch trống",
                            "Khớp môn " + (c.getSport() != null ? c.getSport() : requestedSport)
                                    + (c.getArea() != null ? " tại " + c.getArea() : "")))
                    .toList();
            ctx.put("lastVenueIds", sportMatchedClubs.stream().map(Club::getId).toList());

            if (bookingMode) {
                Club primary = sportMatchedClubs.get(0);
                String shortName = primary.getName().contains("–")
                        ? primary.getName().split("–")[0].trim()
                        : primary.getName();
                String timePhrase = buildTimePhrase(ctx);
                String phoneText = (primary.getPhoneNumber() != null && !primary.getPhoneNumber().isBlank())
                        ? " Bạn có thể liên hệ sân qua " + formatPhoneDisplay(primary.getPhoneNumber()) + "."
                        : " Bạn có thể mở hồ sơ sân để xem thông tin liên hệ.";
                String msg = "Mình chưa thể giữ " + shortName + timePhrase
                        + " vì sân chưa có lịch đặt trực tuyến trên Go Pitch." + phoneText;
                return reply(session, ctx, List.of(), directoryVenues, msg,
                        "BOOKING_UNAVAILABLE_DIRECTORY", aiFallback ? "AI_ERROR" : "FOUND", null, null);
            }

            String cityNote = Boolean.TRUE.equals(ctx.get("defaultCity")) ? " tại Đà Nẵng" : "";
            String msg = (aiFallback ? "[Chế độ dự phòng] " : "")
                    + "Tìm thấy " + directoryVenues.size()
                    + " địa điểm phù hợp" + cityNote + " trong danh bạ (chưa có dữ liệu lịch trống trực tuyến). Bạn có thể mở hồ sơ sân để xem thông tin hoặc liên hệ sân.";
            return reply(session, ctx, List.of(), directoryVenues, msg, "DIRECTORY_RESULTS",
                    aiFallback ? "AI_ERROR" : "FOUND", null, null);
        }

        if (!ctx.containsKey("date")) {
            ctx.put("expectedSlot", "date");
            return reply(session, ctx, options, List.of(), "Bạn muốn chơi ngày nào?", "COLLECTING", "MISSING_INFO", null, null);
        }
        if (!ctx.containsKey("time") && !ctx.containsKey("windowStart")) {
            ctx.put("expectedSlot", "time");
            return reply(session, ctx, options, List.of(),
                    "Bạn muốn bắt đầu lúc mấy giờ? Ghi rõ sáng hoặc tối.",
                    "COLLECTING", "MISSING_INFO", null, null);
        }
        if (!ctx.containsKey("durationMinutes")) {
            ctx.put("expectedSlot", "time");
            String ask = ctx.containsKey("windowStart") && !ctx.containsKey("time")
                    ? "Bạn muốn chơi từ mấy giờ đến mấy giờ? (Ví dụ: từ 7 tới 9 giờ tối, mỗi slot 60 phút)."
                    : "Bạn muốn chơi bao lâu? Lịch hiện dùng các slot 60 phút (ví dụ: 1 tiếng hoặc 2 tiếng).";
            return reply(session, ctx, options, List.of(), ask, "COLLECTING", "MISSING_INFO", null, null);
        }
        if (ctx.containsKey("budget") && !ctx.containsKey("budgetUnit")) {
            ctx.put("expectedSlot", "budgetUnit");
            return reply(session, ctx, options, List.of(),
                    "Ngân sách tính mỗi giờ hay tổng tiền?",
                    "CLARIFY", "MISSING_INFO", null, null);
        }
        int duration = ((Number) ctx.get("durationMinutes")).intValue();
        if (duration < 60 || duration > 720 || duration % 60 != 0) {
            return reply(session, ctx, options, List.of(),
                    "Lịch dùng slot 60 phút. Hãy chọn thời lượng 60, 120 phút hoặc bội số 60; tôi chưa tự đổi thời lượng của bạn.",
                    "CLARIFY", "MISSING_INFO", null, null);
        }

        options = search(ctx, duration);
        boolean usedNearestAlternative = false;
        String requestedTimeBeforeFallback = ctx.get("time") != null ? String.valueOf(ctx.get("time")) : null;
        if (options.isEmpty() && !wasShift && ctx.containsKey("time")) {
            Map<String, Object> relaxed = new HashMap<>(ctx);
            relaxed.remove("time");
            relaxed.remove("endTime");
            relaxed.put("windowStart", "06:00");
            relaxed.put("windowEnd", "22:00");
            List<Map<String, Object>> alt = search(relaxed, duration);
            if (!alt.isEmpty()) {
                LocalTime reqT = LocalTime.parse(requestedTimeBeforeFallback);
                options = alt.stream()
                        .sorted(Comparator.comparingLong(o -> Math.abs(
                                LocalTime.parse(String.valueOf(o.get("startTime"))).toSecondOfDay() - reqT.toSecondOfDay())))
                        .limit(5)
                        .toList();
                usedNearestAlternative = true;
            }
        }
        List<Map<String, Object>> venues = new ArrayList<>();
        for (Map<String, Object> opt : options) {
            long cid = ((Number) opt.get("clubId")).longValue();
            publicClubs.stream().filter(c -> c.getId() == cid).findFirst().ifPresent(c ->
                    venues.add(toVenueCard(c, ((Number) opt.get("amount")).longValue(), "Còn trống " + opt.get("startTime") + "–" + opt.get("endTime"),
                            String.valueOf(opt.get("reason")))));
        }

        // Nếu người dùng yêu cầu đặt (bookingMode) và chỉ có ĐÚNG 1 suất phù hợp (khớp đúng giờ yêu cầu) -> hiện thẳng thẻ xác nhận giữ sân.
        if (bookingMode && !usedNearestAlternative && options.size() == 1) {
            return select(session, ctx, options, String.valueOf(options.get(0).get("id")), false, uid);
        }

        if (options.isEmpty()) {
            for (Club c : sportMatchedClubs) {
                if ("DIRECTORY".equals(c.getListingType())) {
                    venues.add(toVenueCard(c, null, "Chưa có dữ liệu lịch trống", "Hồ sơ danh bạ khớp môn và khu vực"));
                }
            }
        }

        String answer = usedNearestAlternative
                ? "Khung giờ " + requestedTimeBeforeFallback + " đã không còn trống. Dưới đây là khung giờ gần nhất còn trống trong ngày " + ctx.get("date") + " (đã đổi khung giờ so với yêu cầu ban đầu):"
                : renderSafe(intent, options, aiFallback);
        if (options.isEmpty() && !venues.isEmpty()) {
            answer = bookingMode
                    ? "Hiện chưa có suất đặt trực tuyến còn trống cho khung giờ này. Dưới đây là " + venues.size()
                            + " địa điểm danh bạ phù hợp để bạn liên hệ trực tiếp."
                    : "Chưa có dữ liệu lịch trống trực tuyến cho khung giờ này, nhưng tìm thấy " + venues.size()
                            + " địa điểm tham khảo phù hợp để bạn xem thông tin.";
        }
        String queryStatus = aiFallback ? "AI_ERROR" : (!options.isEmpty() || !venues.isEmpty() ? "FOUND" : "NO_RESULTS");
        if (!options.isEmpty()) {
            ctx.put("expectedSlot", "selection");
        }
        return reply(session, ctx, options, venues, answer,
                options.isEmpty() ? (venues.isEmpty() ? "NO_MATCH" : (bookingMode ? "BOOKING_UNAVAILABLE_DIRECTORY" : "DIRECTORY_RESULTS")) : "OPTIONS",
                queryStatus, null, null);
    }

    private List<Map<String, Object>> search(Map<String, Object> ctx, int minutes) {
        LocalDate date = LocalDate.parse(ctx.get("date").toString());
        if (date.isBefore(BookingService.now().toLocalDate()) || date.isAfter(BookingService.now().toLocalDate().plusDays(90))) {
            throw new BadRequestException("Chỉ tìm lịch trong 90 ngày tới");
        }
        List<Calender> slots = calendars.findByStartTimeBetween(date.atStartOfDay(), date.atTime(23, 59));
        List<?> ids = (List<?>) ctx.get("clubIds");
        String sport = ctx.get("sport").toString();
        Instant nowInstant = Instant.now();
        List<Map<String, Object>> found = new ArrayList<>();

        for (Calender c : slots) {
            var pitch = c.getPitch();
            var club = pitch.getClub();
            if (!club.isActive() || !"APPROVED".equals(club.getApprovalStatus())
                    || !"BOOKABLE".equals(club.getListingType()) || !club.isOwnerVerified()) {
                continue;
            }
            if (ids.stream().noneMatch(x -> Long.parseLong(x.toString()) == club.getId())) {
                continue;
            }
            if (!pitchOrClubMatchesSport(pitch.getName(), club, sport)) {
                continue;
            }
            LocalTime time = c.getStartTime().toLocalTime();
            if (ctx.containsKey("time") && !time.equals(LocalTime.parse(ctx.get("time").toString()))) {
                continue;
            }
            if (!ctx.containsKey("time")
                    && (time.isBefore(LocalTime.parse(ctx.get("windowStart").toString()))
                            || c.getStartTime().plusMinutes(minutes).toLocalTime().isAfter(LocalTime.parse(ctx.get("windowEnd").toString())))) {
                continue;
            }
            if (ctx.containsKey("endTime")
                    && c.getStartTime().plusMinutes(minutes).toLocalTime().isAfter(LocalTime.parse(ctx.get("endTime").toString()))) {
                continue;
            }
            List<Long> selected = new ArrayList<>();
            for (int i = 0; i < minutes / 60; i++) {
                var at = c.getStartTime().plusMinutes(i * 60L);
                var next = slots.stream()
                        .filter(x -> x.getPitch().getId() == pitch.getId() && x.getStartTime().equals(at))
                        .findFirst();
                if (next.isPresent()) {
                    selected.add(next.get().getId());
                }
            }
            if (selected.size() != minutes / 60) {
                continue;
            }
            boolean heldByActiveOrder = holds.findByCalendarIdIn(selected).stream()
                    .anyMatch(h -> h.getExpiresAt().isAfter(nowInstant));
            if (heldByActiveOrder) {
                continue;
            }
            try {
                long total = booking.total(booking.validate(selected, club.getId(), true));
                if (ctx.containsKey("budget")) {
                    double budget = ((Number) ctx.get("budget")).doubleValue();
                    if ("hour".equals(ctx.get("budgetUnit"))) {
                        budget *= minutes / 60.0;
                    }
                    if (total > budget) {
                        continue;
                    }
                }
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("id", UUID.randomUUID().toString());
                o.put("clubId", club.getId());
                o.put("clubName", club.getName());
                o.put("sport", club.getSport());
                o.put("imageAvatar", club.getImageAvatar());
                o.put("demoData", club.isDemoData());
                o.put("address", club.getAddress());
                o.put("pitchId", pitch.getId());
                o.put("pitchName", pitch.getName());
                o.put("date", date.toString());
                o.put("startTime", time.toString());
                o.put("endTime", c.getStartTime().plusMinutes(minutes).toLocalTime().toString());
                o.put("durationMinutes", minutes);
                o.put("amount", total);
                o.put("calendarIds", selected);
                o.put("detailUrl", "/detailpitch/" + club.getId());
                o.put("reason", "Đúng môn, địa điểm, giờ và thời lượng; giá từ lịch server.");
                found.add(o);
            } catch (BadRequestException ignored) {
            }
        }
        return found.stream()
                .sorted(Comparator.<Map<String, Object>>comparingLong(o -> ((Number) o.get("amount")).longValue())
                        .thenComparing(o -> o.get("startTime").toString()))
                .limit(5)
                .toList();
    }

    private Map<String, Object> select(
            ChatSession s,
            Map<String, Object> ctx,
            List<Map<String, Object>> options,
            String id,
            boolean confirm,
            long uid) {
        var option = options.stream()
                .filter(o -> id.equals(o.get("id")))
                .findFirst()
                .orElseThrow(() -> new BadRequestException("Phương án không còn trong danh sách hiện tại"));
        List<Long> ids = ((List<?>) option.get("calendarIds")).stream().map(x -> Long.valueOf(x.toString())).toList();
        long clubId = ((Number) option.get("clubId")).longValue();
        long expectedAmount = ((Number) option.get("amount")).longValue();
        Instant nowInstant = Instant.now();

        // Kiểm tra xem slot có đang bị đơn KHÁC giữ chỗ không (nếu là xác nhận lặp cho chính đơn của phiên này thì cho phép idempotent!).
        Object existingOrderObj = ctx.get("pendingOrderCode");
        Long existingOrderCode = existingOrderObj instanceof Number n ? n.longValue() : null;
        boolean heldByOther = holds.findByCalendarIdIn(ids).stream()
                .anyMatch(h -> h.getExpiresAt().isAfter(nowInstant)
                        && (existingOrderCode == null || !existingOrderCode.equals(h.getOrderId())));
        if (heldByOther) {
            s.setSelectedId(null);
            ctx.remove("pendingOrderCode");
            return reply(s, ctx, List.of(), List.of(),
                    "Khung giờ này vừa được người khác giữ chỗ. Vui lòng chọn phương án hoặc khung giờ khác.",
                    "STALE", "NO_RESULTS", null, null);
        }
        try {
            long price = booking.total(booking.validate(ids, clubId, true));
            if (price != expectedAmount) {
                throw new BadRequestException("Giá thay đổi");
            }
        } catch (BadRequestException e) {
            s.setSelectedId(null);
            ctx.remove("pendingOrderCode");
            return reply(s, ctx, List.of(), List.of(),
                    "Lịch hoặc giá đã thay đổi. Vui lòng tìm lại để lấy báo giá mới nhất.",
                    "STALE", "NO_RESULTS", null, null);
        }

        s.setSelectedId(id);
        Map<String, Object> confirmation = toConfirmation(option);

        if (!confirm) {
            ctx.put("expectedSlot", "confirm");
            return reply(s, ctx, options, List.of(),
                    "Đã chọn " + option.get("clubName") + " — " + option.get("pitchName")
                            + " (" + option.get("date") + ", " + option.get("startTime") + "–" + option.get("endTime")
                            + ", " + String.format(Locale.US, "%,d", expectedAmount).replace(',', '.')
                            + " VND, giữ chỗ 15 phút). Hãy xác nhận để tạo đơn và link thanh toán.",
                    "SELECTED", "FOUND", null, confirmation);
        }

        // Bước xác nhận đặt: nếu là khách chưa đăng nhập -> giữ nguyên draft, yêu cầu đăng nhập.
        if (uid <= 0L) {
            ctx.put("expectedSlot", "confirm");
            return reply(s, ctx, options, List.of(),
                    "Bạn cần đăng nhập để giữ chỗ và tạo link thanh toán. Sau khi đăng nhập, phiên đặt sân của bạn sẽ được khôi phục tự động.",
                    "LOGIN_REQUIRED", "MISSING_INFO", null, confirmation);
        }

        // Đã đăng nhập & xác nhận rõ ràng: tạo đơn chờ thanh toán + hold 15p + link thanh toán qua PaymentService (idempotent).
        String idempotencyKey = ("chat-" + id).replaceAll("[^A-Za-z0-9_-]", "");
        Map<String, Object> checkoutPayload = new LinkedHashMap<>(option);
        try {
            Map<String, Object> paymentRes = paymentService.createPaymentLink(clubId, ids, idempotencyKey);
            checkoutPayload.put("orderCode", paymentRes.get("orderCode"));
            checkoutPayload.put("orderState", paymentRes.getOrDefault("state", "PENDING"));
            checkoutPayload.put("checkoutUrl", paymentRes.get("checkoutUrl"));
            checkoutPayload.put("expiresAt", paymentRes.get("expiresAt"));
            if (paymentRes.get("qrCode") != null) checkoutPayload.put("qrCode", paymentRes.get("qrCode"));
            if (paymentRes.get("accountName") != null) checkoutPayload.put("accountName", paymentRes.get("accountName"));
            if (paymentRes.get("accountNumber") != null) checkoutPayload.put("accountNumber", paymentRes.get("accountNumber"));
            if (paymentRes.get("orderCode") != null) {
                ctx.put("pendingOrderCode", paymentRes.get("orderCode"));
            }
            String text = "Đã tạo đơn chờ thanh toán #" + paymentRes.get("orderCode")
                    + " (trạng thái PENDING, giữ chỗ 15 phút). Sân chưa được đặt thành công cho đến khi bạn hoàn tất thanh toán qua nút Thanh toán bên dưới.";
            return reply(s, ctx, options, List.of(), text, "READY_TO_CHECKOUT", "FOUND", checkoutPayload, confirmation);
        } catch (BadRequestException ex) {
            // Ví dụ: môi trường không cấu hình PayOS hoặc tạo link lỗi -> giữ nguyên option để người dùng thử lại an toàn.
            checkoutPayload.put("orderState", "PAYMENT_LINK_ERROR");
            checkoutPayload.put("paymentError", ex.getMessage());
            return reply(s, ctx, options, List.of(),
                    "Đã kiểm tra lại lịch và giá hợp lệ nhưng chưa tạo được link thanh toán (" + ex.getMessage()
                            + "). Bạn có thể thử lại hoặc sang trang thanh toán.",
                    "READY_TO_CHECKOUT", "FOUND", checkoutPayload, confirmation);
        }
    }

    private String buildTimePhrase(Map<String, Object> ctx) {
        StringBuilder sb = new StringBuilder();
        Object tStart = ctx.get("time");
        Object tEnd = ctx.get("endTime");
        if (tStart != null && tEnd != null) {
            sb.append(" từ ").append(tStart).append(" đến ").append(tEnd);
        } else if (tStart != null) {
            sb.append(" lúc ").append(tStart);
        }
        Object dateObj = ctx.get("date");
        if (dateObj != null) {
            String dStr = String.valueOf(dateObj);
            LocalDate tomorrow = BookingService.now().toLocalDate().plusDays(1);
            if (tomorrow.toString().equals(dStr)) {
                sb.append(" ngày mai");
            } else {
                sb.append(" ngày ").append(dStr);
            }
        }
        return sb.toString();
    }

    private String inferSportKey(String rawSport) {
        String s = norm(rawSport);
        if (s.contains("cau long") || s.contains("badminton")) return "Badminton";
        if (s.contains("pickle")) return "Pickleball";
        if (s.contains("bong da") || s.contains("football")) return "Football";
        if (s.contains("tennis") || s.contains("quan vot")) return "Tennis";
        if (s.contains("bong ro") || s.contains("basketball")) return "Basketball";
        if (s.contains("golf") || s.contains("gon")) return "Golf";
        return null;
    }

    private String formatPhoneDisplay(String phone) {
        String digits = phone.replaceAll("\\D", "");
        if (digits.length() == 10) {
            return digits.substring(0, 4) + " " + digits.substring(4, 7) + " " + digits.substring(7);
        }
        return phone.trim();
    }

    private Map<String, Object> toConfirmation(Map<String, Object> option) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("optionId", option.get("id"));
        c.put("clubId", option.get("clubId"));
        c.put("clubName", option.get("clubName"));
        c.put("address", option.get("address"));
        c.put("pitchId", option.get("pitchId"));
        c.put("pitchName", option.get("pitchName"));
        c.put("date", option.get("date"));
        c.put("startTime", option.get("startTime"));
        c.put("endTime", option.get("endTime"));
        c.put("durationMinutes", option.get("durationMinutes"));
        c.put("amount", option.get("amount"));
        c.put("holdMinutes", 15);
        return c;
    }

    private Map<String, Object> reply(
            ChatSession s,
            Map<String, Object> ctx,
            List<Map<String, Object>> opts,
            List<Map<String, Object>> venues,
            String text,
            String state,
            String queryStatus,
            Object checkout,
            Object confirmation) {
        s.setContextJson(write(ctx));
        s.setOptionsJson(write(opts));
        sessions.save(s);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("conversationId", s.getId());
        if (s.getGuestSessionId() != null) {
            r.put("guestSessionId", s.getGuestSessionId());
        }
        r.put("reply", text);
        r.put("state", state);
        r.put("queryStatus", queryStatus);
        r.put("slots", ctx);
        r.put("options", opts);
        r.put("venues", venues);
        r.put("confirmation", confirmation);
        r.put("checkout", checkout);
        return r;
    }

    private Map<String, Object> toVenueCard(Club c, Long price, String scheduleStatus, String matchReason) {
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("id", c.getId());
        card.put("seedKey", c.getSeedKey());
        card.put("name", c.getName());
        card.put("sport", c.getSport());
        card.put("city", c.getCity());
        card.put("area", c.getArea());
        card.put("address", c.getAddress());
        card.put("publicPhone", c.getPhoneNumber());
        String displayHours = "conflict".equalsIgnoreCase(c.getPublicHoursStatus())
                ? "Liên hệ xác nhận"
                : c.getPublicHoursReference();
        card.put("publicHoursReference", displayHours);
        card.put("publicHoursStatus", c.getPublicHoursStatus());
        card.put("galleryReferenceUrl", c.getGalleryReferenceUrl());
        card.put("photoPublicationStatus", c.getPhotoPublicationStatus());
        card.put("venueDetailsReference", c.getVenueDetailsReference());
        card.put("matchReason", matchReason);
        card.put("price", price);
        card.put("scheduleStatus", scheduleStatus);
        card.put("listingType", c.getListingType());
        card.put("demoData", c.isDemoData());
        card.put("latitude", c.getLatitude());
        card.put("longitude", c.getLongitude());
        card.put("detailUrl", "/detailpitch/" + c.getId());
        return card;
    }

    private boolean clubMatchesSport(Club club, String requestedSport) {
        String clubSport = norm(club.getSport());
        if (!clubSport.isEmpty()) {
            return sportTokenMatches(clubSport, requestedSport);
        }
        if (club.getPitches() != null && !club.getPitches().isEmpty()) {
            return club.getPitches().stream().anyMatch(p -> sportTokenMatches(norm(p.getName()), requestedSport));
        }
        return sportTokenMatches(norm(club.getName()), requestedSport);
    }

    private boolean pitchOrClubMatchesSport(String pitchName, Club club, String requestedSport) {
        return sportTokenMatches(norm(pitchName), requestedSport)
                || (!norm(club.getSport()).isEmpty() && sportTokenMatches(norm(club.getSport()), requestedSport));
    }

    private boolean sportTokenMatches(String text, String requestedSport) {
        return switch (requestedSport) {
            case "Badminton" -> text.matches(".*(cau long|c[.]long|clong|badminton|cl\\d).*");
            case "Pickleball" -> text.contains("pickle");
            case "Football" -> text.matches(".*(bong da|da banh|football|soccer|san 5|san 7).*");
            case "Tennis" -> text.matches(".*(tennis|quan vot).*");
            case "Basketball" -> text.matches(".*(bong ro|basketball).*");
            case "Golf" -> text.matches(".*(golf|gon).*");
            default -> true;
        };
    }

    private String renderSafe(String intent, List<Map<String, Object>> options, boolean aiFallback) {
        if (!aiFallback) {
            try {
                Map<String, Object> req = new LinkedHashMap<>();
                req.put("intent", intent);
                req.put("candidates", options);
                Map<String, Object> resp = ai.call("/chat/render", req);
                if (resp != null && resp.get("reply") != null) {
                    return resp.get("reply").toString();
                }
            } catch (Exception ignored) {
            }
        }
        if (!options.isEmpty()) {
            return "Tìm thấy " + options.size() + " khung giờ phù hợp. Bạn hãy chọn một phương án để kiểm tra trước khi đặt.";
        }
        return switch (intent) {
            case "greet" -> "Chào bạn! Bạn muốn tìm sân môn gì, ở khu vực nào và lúc mấy giờ?";
            case "help" -> "Tôi hỗ trợ tra cứu sân, giá và lịch trống. Ví dụ: Tìm sân cầu lông ở Đà Nẵng tối mai từ 19h đến 21h.";
            default -> "Chưa có lịch trống khớp điều kiện hiện tại. Bạn có muốn đổi khung giờ hoặc khu vực khác không?";
        };
    }

    private Map<String, Object> fallbackAnalyze(String n, Map<String, Object> ctx) {
        Map<String, Object> slots = new HashMap<>();
        if (n.contains("cau long") || n.contains("badminton")) slots.put("sport", "Badminton");
        else if (n.contains("pickle")) slots.put("sport", "Pickleball");
        else if (n.contains("bong da") || n.contains("da banh") || n.contains("football")) slots.put("sport", "Football");
        else if (n.contains("tennis") || n.contains("quan vot")) slots.put("sport", "Tennis");
        else if (n.contains("bong ro") || n.contains("basketball")) slots.put("sport", "Basketball");
        else if (n.contains("golf")) slots.put("sport", "Golf");

        if (n.contains("da nang")) slots.put("city", "Đà Nẵng");
        if (n.contains("hoa xuan")) slots.put("area", "Hòa Xuân");
        else if (n.contains("thanh khe")) slots.put("area", "Thanh Khê");
        else if (n.contains("ngu hanh son")) slots.put("area", "Ngũ Hành Sơn");
        else if (n.contains("hoa cuong")) slots.put("area", "Hòa Cường");
        else if (n.contains("hoa khanh")) slots.put("area", "Hòa Khánh");
        else if (n.contains("an hai")) slots.put("area", "An Hải");
        else if (n.contains("an khe")) slots.put("area", "An Khê");
        else if (n.contains("gan bien")) slots.put("area", "Gần biển");

        if (n.contains("mai")) {
            slots.put("date", BookingService.now().toLocalDate().plusDays(1).toString());
        } else if (n.contains("hom nay") || n.contains("toi nay")) {
            slots.put("date", BookingService.now().toLocalDate().toString());
        }
        if (n.contains("toi mai") || n.contains("toi nay") || n.contains("buoi toi")) {
            slots.put("windowStart", "18:00");
            slots.put("windowEnd", "22:00");
        }
        return Map.of("intent", slots.isEmpty() ? "clarify" : "find", "proposedIntent", "find", "slots", slots, "ambiguities", List.of());
    }
}
