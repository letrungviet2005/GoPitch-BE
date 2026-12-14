package com.gopitch.GoPitch.config;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.gopitch.GoPitch.domain.Bill;
import com.gopitch.GoPitch.domain.Calender;
import com.gopitch.GoPitch.domain.CalendarHold;
import com.gopitch.GoPitch.domain.Club;
import com.gopitch.GoPitch.domain.Comment;
import com.gopitch.GoPitch.domain.ExtraService;
import com.gopitch.GoPitch.domain.ImageClub;
import com.gopitch.GoPitch.domain.Permission;
import com.gopitch.GoPitch.domain.Pitch;
import com.gopitch.GoPitch.domain.PitchPrice;
import com.gopitch.GoPitch.domain.Role;
import com.gopitch.GoPitch.domain.User;
import com.gopitch.GoPitch.repository.BillRepository;
import com.gopitch.GoPitch.repository.CalenderRepository;
import com.gopitch.GoPitch.repository.CalendarHoldRepository;
import com.gopitch.GoPitch.repository.ClubRepository;
import com.gopitch.GoPitch.repository.CommentRepository;
import com.gopitch.GoPitch.repository.ExtraServiceRepository;
import com.gopitch.GoPitch.repository.ImageClubRepository;
import com.gopitch.GoPitch.repository.PermissionRepository;
import com.gopitch.GoPitch.repository.PitchRepository;
import com.gopitch.GoPitch.repository.RoleRepository;
import com.gopitch.GoPitch.repository.UserRepository;
import com.gopitch.GoPitch.service.BookingService;
import com.gopitch.GoPitch.service.DaNangVenueImportService;
import com.gopitch.GoPitch.service.DemoScheduleSeedService;

/**
 * Khởi tạo dữ liệu demo cục bộ tách biệt hoàn toàn với dữ liệu thật (chỉ chạy ở profile `demo`):
 * - 3 tài khoản: user@gopitch.dev, owner@gopitch.dev, admin@gopitch.dev (mật khẩu GoPitch@2026)
 * - 15 địa điểm Đà Nẵng từ CSV UTF-8 ở chế độ danh bạ đã duyệt (DIRECTORY)
 * - 1 fixture lịch cầu lông Hòa Xuân gắn nhãn `demoData = true` ("Dữ liệu minh họa"):
 *   + Sân Cầu lông 1 ngày mai 19:00–21:00 CÒN TRỐNG
 *   + Sân Cầu lông 2 ngày mai 19:00–20:00 ĐÃ BỊ GIỮ (CalendarHold)
 */
@Component
@Profile("demo")
public class DemoDataSeeder implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);

    private final RoleRepository roles;
    private final PermissionRepository permissions;
    private final UserRepository users;
    private final ClubRepository clubs;
    private final PitchRepository pitches;
    private final CalenderRepository calendars;
    private final CalendarHoldRepository holds;
    private final PasswordEncoder encoder;
    private final DaNangVenueImportService daNangImport;
    private final DemoScheduleSeedService demoScheduleSeed;
    private final JdbcTemplate jdbcTemplate;
    private final CommentRepository comments;
    private final ExtraServiceRepository extraServices;
    private final ImageClubRepository imageClubs;
    private final BillRepository bills;

    public DemoDataSeeder(
            RoleRepository roles,
            PermissionRepository permissions,
            UserRepository users,
            ClubRepository clubs,
            PitchRepository pitches,
            CalenderRepository calendars,
            CalendarHoldRepository holds,
            PasswordEncoder encoder,
            DaNangVenueImportService daNangImport,
            DemoScheduleSeedService demoScheduleSeed,
            JdbcTemplate jdbcTemplate,
            CommentRepository comments,
            ExtraServiceRepository extraServices,
            ImageClubRepository imageClubs,
            BillRepository bills) {
        this.roles = roles;
        this.permissions = permissions;
        this.users = users;
        this.clubs = clubs;
        this.pitches = pitches;
        this.calendars = calendars;
        this.holds = holds;
        this.encoder = encoder;
        this.daNangImport = daNangImport;
        this.demoScheduleSeed = demoScheduleSeed;
        this.jdbcTemplate = jdbcTemplate;
        this.comments = comments;
        this.extraServices = extraServices;
        this.imageClubs = imageClubs;
        this.bills = bills;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        List<String> adminPerms = List.of(
                "REVENUE_ANALYSIS_VIEW", "REVENUE_VIEW", "USER_MANAGE",
                "ROLE_MANAGE", "PERMISSION_MANAGE", "DASHBOARD_VIEW",
                "REPORT_VIEW", "CALENDAR_TOGGLE", "CLUB_MANAGE");
        List<String> ownerPerms = List.of("REPORT_VIEW", "CALENDAR_TOGGLE", "CLUB_MANAGE");

        List<Permission> allPerms = new ArrayList<>();
        for (String name : adminPerms) {
            Permission p = new Permission();
            p.setName(name);
            p.setApiPath("/api/v1/" + name.toLowerCase());
            p.setMethod("GET");
            p.setModule("DEMO");
            allPerms.add(permissions.save(p));
        }

        Role userRole = saveRole("USER", List.of());
        Role ownerRole = saveRole("OWNER", allPerms.stream().filter(p -> ownerPerms.contains(p.getName())).toList());
        Role adminRole = saveRole("ADMIN", allPerms);

        User mainUser = saveUser("Nguyễn Minh Khang", "user@gopitch.dev", "GoPitch@2026", userRole);
        User owner = saveUser("Trần Quốc Bảo", "owner@gopitch.dev", "GoPitch@2026", ownerRole);
        saveUser("Lê Hoàng Nam", "admin@gopitch.dev", "GoPitch@2026", adminRole);
        List<User> reviewers = List.of(
                mainUser,
                saveUser("Nguyễn Hoàng Phúc", "phuc.nguyen@gopitch.dev", "GoPitch@2026", userRole),
                saveUser("Trần Khánh Linh", "linh.tran@gopitch.dev", "GoPitch@2026", userRole),
                saveUser("Lê Quốc Duy", "duy.le@gopitch.dev", "GoPitch@2026", userRole),
                saveUser("Phạm Phương Thảo", "thao.pham@gopitch.dev", "GoPitch@2026", userRole));

        // 1. Import 15 địa điểm Đà Nẵng
        var importResult = daNangImport.importFromCsv(true);
        log.info("[SEED] Imported 15 Da Nang venues: {}", importResult);

        // 2. Cụm sân cầu lông Hòa Xuân Arena (3 sân con)
        Club demoBadminton = new Club();
        demoBadminton.setName("Cầu lông Hòa Xuân Arena");
        demoBadminton.setDescription("Cụm sân cầu lông trong nhà tiêu chuẩn thi đấu tại Hòa Xuân, Đà Nẵng. Thảm PVC chống trượt cao cấp, hệ thống đèn LED chống chói, bãi đỗ xe rộng và khu vực nghỉ ngơi thoáng mát.");
        demoBadminton.setSport("Cầu lông");
        demoBadminton.setCity("Đà Nẵng");
        demoBadminton.setArea("Hòa Xuân");
        demoBadminton.setAddress("88 Đinh Gia Trinh, Hòa Xuân, Đà Nẵng");
        demoBadminton.setLatitude(16.0095);
        demoBadminton.setLongitude(108.2215);
        demoBadminton.setPhoneNumber("0905112233");
        demoBadminton.setTimeStart(LocalTime.of(5, 0));
        demoBadminton.setTimeEnd(LocalTime.of(23, 0));
        demoBadminton.setUser(owner);
        demoBadminton.setOwnerVerified(true);
        demoBadminton.setListingType("BOOKABLE");
        demoBadminton.setDemoData(false);
        demoBadminton.setApprovalStatus("APPROVED");
        demoBadminton.setApprovedBy("admin@gopitch.dev");
        demoBadminton.setApprovedAt(Instant.now());
        demoBadminton.setPitches(new ArrayList<>());
        demoBadminton.setPitchPrices(new ArrayList<>());
        demoBadminton = clubs.save(demoBadminton);

        Pitch court1 = new Pitch();
        court1.setName("Sân Cầu lông 1");
        court1.setActive(true);
        court1.setClub(demoBadminton);
        court1 = pitches.save(court1);

        Pitch court2 = new Pitch();
        court2.setName("Sân Cầu lông 2");
        court2.setActive(true);
        court2.setClub(demoBadminton);
        court2 = pitches.save(court2);

        Pitch court3 = new Pitch();
        court3.setName("Sân Cầu lông 3");
        court3.setActive(true);
        court3.setClub(demoBadminton);
        pitches.save(court3);

        PitchPrice price1 = new PitchPrice();
        price1.setClub(demoBadminton);
        price1.setPitch(court1);
        price1.setName("Giờ cao điểm tối");
        price1.setPrice(120000);
        price1.setTimeStart(LocalTime.of(18, 0));
        price1.setTimeEnd(LocalTime.of(22, 0));
        demoBadminton.getPitchPrices().add(price1);
        clubs.save(demoBadminton);

        LocalDate tomorrow = BookingService.now().toLocalDate().plusDays(1);
        // Sân 1: 19:00-20:00 và 20:00-21:00 CÒN TRỐNG
        saveSlot(court1, tomorrow, 19, 120000);
        saveSlot(court1, tomorrow, 20, 120000);

        // Sân 2: 19:00-20:00 ĐÃ BỊ GIỮ (CalendarHold còn hạn) + 20:00-21:00
        Calender heldSlot = saveSlot(court2, tomorrow, 19, 120000);
        saveSlot(court2, tomorrow, 20, 120000);

        CalendarHold hold = new CalendarHold();
        hold.setCalendarId(heldSlot.getId());
        hold.setOrderId(999001L);
        hold.setExpiresAt(Instant.now().plusSeconds(3600));
        holds.save(hold);

        log.info("[DEMO] Seeded demo badminton club id={}, free court1, held court2 slotId={}",
                demoBadminton.getId(), heldSlot.getId());

        // 3. Hai cụm sân bóng đá tại Mỹ Khê & Hòa Xuân
        seedDemoFootball(owner, tomorrow,
                "Sân Bóng đá Mỹ Khê Sport",
                "An Hải", "45 Mỹ Khê 4, An Hải, Đà Nẵng", "0905223344", "Sân 5 số 1", 200000);
        seedDemoFootball(owner, tomorrow,
                "Sân Bóng đá Hòa Xuân Star",
                "Hòa Xuân", "120 Nguyễn Phước Lan, Hòa Xuân, Đà Nẵng", "0905334455", "Sân 5 số 2", 220000);

        // 4. Nhà thi đấu Bóng rổ Phan Đăng Lưu
        seedDemoBasketball(owner, tomorrow);

        // 5. Seed lịch & giá 60 ngày cho toàn bộ 19 địa điểm
        var seed30d = demoScheduleSeed.seedAllPublicVenues(DemoScheduleSeedService.DEFAULT_DAYS);
        log.info("[SEED] 60-day schedule seed completed: {}", seed30d);

        // 6. Bổ sung đầy đủ ảnh đại diện, bộ sưu tập ảnh, mô tả, hotline, dịch vụ đi kèm, đánh giá và hóa đơn cho TẤT CẢ các sân
        enrichAllClubs(owner, reviewers);

        // 6. Tránh trùng orderCode PayOS sau mỗi lần restart H2 in-memory (PayOS yêu cầu orderCode duy nhất toàn cục).
        try {
            long startOrderId = (System.currentTimeMillis() / 1000L) * 100L;
            jdbcTemplate.execute("ALTER TABLE payment_orders ALTER COLUMN id RESTART WITH " + startOrderId);
            log.info("[DEMO] payment_orders identity sequence initialized at {}", startOrderId);
        } catch (Exception ex) {
            log.warn("[DEMO] Could not advance payment_orders identity sequence: {}", ex.getMessage());
        }
    }

    private void seedDemoBasketball(User owner, LocalDate date) {
        Club c = new Club();
        c.setName("Nhà thi đấu Bóng rổ Phan Đăng Lưu");
        c.setDescription("Sân bóng rổ sàn gỗ tiêu chuẩn trong nhà tại Hòa Cường, Đà Nẵng. Đèn chiếu sáng công suất lớn, bảng rổ kính cường lực, khu vực khán đài và căn tin nước uống đầy đủ.");
        c.setSport("Bóng rổ");
        c.setCity("Đà Nẵng");
        c.setArea("Hòa Cường");
        c.setAddress("55 Phan Đăng Lưu, Hòa Cường, Đà Nẵng");
        c.setLatitude(16.0365);
        c.setLongitude(108.2198);
        c.setPhoneNumber("0905445566");
        c.setTimeStart(LocalTime.of(5, 0));
        c.setTimeEnd(LocalTime.of(23, 0));
        c.setUser(owner);
        c.setOwnerVerified(true);
        c.setListingType("BOOKABLE");
        c.setDemoData(false);
        c.setApprovalStatus("APPROVED");
        c.setApprovedBy("admin@gopitch.dev");
        c.setApprovedAt(Instant.now());
        c.setPitches(new ArrayList<>());
        c.setPitchPrices(new ArrayList<>());
        c = clubs.save(c);

        Pitch p1 = new Pitch();
        p1.setName("Sân Bóng rổ 1");
        p1.setActive(true);
        p1.setClub(c);
        p1 = pitches.save(p1);

        Pitch p2 = new Pitch();
        p2.setName("Sân Bóng rổ 2");
        p2.setActive(true);
        p2.setClub(c);
        p2 = pitches.save(p2);

        PitchPrice pp = new PitchPrice();
        pp.setClub(c);
        pp.setPitch(p1);
        pp.setName("Giờ cao điểm tối");
        pp.setPrice(150000);
        pp.setTimeStart(LocalTime.of(18, 0));
        pp.setTimeEnd(LocalTime.of(22, 0));
        c.getPitchPrices().add(pp);
        clubs.save(c);

        // Sân 1: trống liên tục 19:00-20:00 và 20:00-21:00 (300.000 VND)
        saveSlot(p1, date, 19, 150000);
        saveSlot(p1, date, 20, 150000);

        // Sân 2: 19:00-20:00 trống nhưng 20:00-21:00 bị khóa (active=false) -> bot KHÔNG được báo trống cho 19:00-21:00
        saveSlot(p2, date, 19, 150000);
        Calender locked = saveSlot(p2, date, 20, 150000);
        locked.setActive(false);
        calendars.save(locked);

        log.info("[DEMO] Seeded Sân bóng rổ Demo Go Pitch id={}, free p1 19-21, partially locked p2 20-21", c.getId());
    }

    private void seedDemoFootball(User owner, LocalDate date, String name, String area, String address, String phone, String pitchName, double hourlyPrice) {
        Club c = new Club();
        c.setName(name);
        c.setDescription("Cụm sân bóng đá cỏ nhân tạo chuẩn FIFA tại " + area + ", Đà Nẵng. Cỏ êm, thoát nước tốt, đèn pha LED sáng rõ ban đêm, có căn tin và bãi giữ xe rộng rãi.");
        c.setSport("Bóng đá");
        c.setCity("Đà Nẵng");
        c.setArea(area);
        c.setAddress(address);
        c.setLatitude(area.contains("An Hải") ? 16.0604 : 16.0068);
        c.setLongitude(area.contains("An Hải") ? 108.2452 : 108.2189);
        c.setPhoneNumber(phone);
        c.setTimeStart(LocalTime.of(5, 0));
        c.setTimeEnd(LocalTime.of(23, 0));
        c.setUser(owner);
        c.setOwnerVerified(true);
        c.setListingType("BOOKABLE");
        c.setDemoData(false);
        c.setApprovalStatus("APPROVED");
        c.setApprovedBy("admin@gopitch.dev");
        c.setApprovedAt(Instant.now());
        c.setPitches(new ArrayList<>());
        c.setPitchPrices(new ArrayList<>());
        c = clubs.save(c);

        Pitch p = new Pitch();
        p.setName(pitchName);
        p.setActive(true);
        p.setClub(c);
        p = pitches.save(p);

        PitchPrice pp = new PitchPrice();
        pp.setClub(c);
        pp.setPitch(p);
        pp.setName("Giờ cao điểm tối");
        pp.setPrice(hourlyPrice);
        pp.setTimeStart(LocalTime.of(18, 0));
        pp.setTimeEnd(LocalTime.of(22, 0));
        c.getPitchPrices().add(pp);
        clubs.save(c);

        saveSlot(p, date, 19, hourlyPrice);
        saveSlot(p, date, 20, hourlyPrice);
        log.info("[DEMO] Seeded demo football club id={} ({}), pitch={}, 19:00-21:00", c.getId(), area, pitchName);
    }

    private Role saveRole(String name, List<Permission> perms) {
        Role r = new Role();
        r.setName(name);
        r.setActive(true);
        r.setPermissions(new ArrayList<>(perms));
        return roles.save(r);
    }

    private User saveUser(String name, String email, String rawPassword, Role role) {
        User u = new User();
        u.setName(name);
        u.setEmail(email);
        u.setPassword(encoder.encode(rawPassword));
        u.setActive(true);
        u.setRole(role);
        return users.save(u);
    }

    private Calender saveSlot(Pitch pitch, LocalDate date, int hour, double price) {
        Calender c = new Calender();
        c.setPitch(pitch);
        c.setStartTime(date.atTime(hour, 0));
        c.setEndTime(date.atTime(hour + 1, 0));
        c.setPrice(price);
        c.setActive(true);
        return calendars.save(c);
    }

    private void enrichAllClubs(User owner, List<User> reviewers) {
        String[] badmintonImgs = {
                "/images/courts/cau-long/badminton-01.webp",
                "/images/courts/cau-long/badminton-02.webp",
                "/images/courts/cau-long/badminton-03.webp",
                "/images/courts/cau-long/badminton-04.webp",
                "/images/courts/cau-long/badminton-05.webp"
        };
        String[] footballImgs = {
                "/images/courts/bong-da/football-01.webp",
                "/images/courts/bong-da/football-02.webp",
                "/images/courts/bong-da/football-03.webp",
                "/images/courts/bong-da/football-04.webp",
                "/images/courts/bong-da/football-05.webp",
                "/images/courts/bong-da/football-06.webp",
                "/images/courts/bong-da/football-07.webp",
                "/images/courts/bong-da/football-08.webp"
        };
        String[] pickleballImgs = {
                "/images/hero-pickleball.jpg",
                "/images/courts/tennis-01.jpg",
                "/images/courts/cau-long/badminton-03.webp"
        };
        String[] basketballImgs = {
                "/images/courts/basketball-01.jpg",
                "/images/courts/cau-long/badminton-01.webp",
                "/images/courts/cau-long/badminton-02.webp"
        };
        String[] tennisImgs = {
                "/images/courts/tennis-01.jpg",
                "/images/hero-pickleball.jpg",
                "/images/courts/bong-da/football-04.webp"
        };
        String[] golfImgs = {
                "/images/courts/golf-01.jpg",
                "/images/courts/bong-da/football-06.webp",
                "/images/courts/tennis-01.jpg"
        };

        String[] reviewTemplates = {
                "Mặt sân rất mới và êm chân, hệ thống đèn chiếu sáng buổi tối rõ không bị chói. Nhân viên hỗ trợ đặt sân nhiệt tình!",
                "Vị trí dễ tìm, bãi đỗ xe máy và ô tô rộng rãi. Giá thuê hợp lý so với chất lượng sân ở khu vực này.",
                "Đặt sân online qua GoPitch xác nhận nhanh, tới nơi là vào đánh ngay không phải chờ đợi. Chắc chắn sẽ quay lại!",
                "Không gian thoáng mát, phòng thay đồ và nhà vệ sinh sạch sẽ. Có sẵn nước uống và cho thuê dụng cụ rất tiện.",
                "Nhóm mình chơi cố định mỗi tuần ở đây, mặt sân bám tốt, chủ sân thân thiện và linh hoạt hỗ trợ đổi giờ khi cần."
        };

        List<Club> allClubs = clubs.findAll();
        int idx = 0;
        for (Club club : allClubs) {
            idx++;
            String sport = club.getSport() != null ? club.getSport() : "Cầu lông";
            String sl = sport.toLowerCase();
            String[] pool = sl.contains("bóng đá") ? footballImgs
                    : sl.contains("pickle") ? pickleballImgs
                    : sl.contains("bóng rổ") ? basketballImgs
                    : sl.contains("tennis") ? tennisImgs
                    : sl.contains("golf") ? golfImgs
                    : badmintonImgs;

            if (club.getUser() == null) {
                club.setUser(owner);
            }
            club.setDemoData(false);
            if (club.getPhoneNumber() == null || club.getPhoneNumber().isBlank()) {
                club.setPhoneNumber(String.format("0905%06d", 610000 + idx * 137));
            }
            if (club.getDescription() == null || club.getDescription().isBlank()) {
                String areaText = (club.getArea() != null && !club.getArea().isBlank()) ? club.getArea() + ", " : "";
                club.setDescription(club.getName() + " là cụm sân " + sport.toLowerCase()
                        + " chất lượng cao tại " + areaText + "Đà Nẵng. Mặt sân đạt chuẩn, đèn LED hiện đại, bãi giữ xe rộng rãi và hỗ trợ đặt lịch trực tuyến 24/7 trên GoPitch.");
            }
            String avatar = pool[idx % pool.length];
            club.setImageAvatar(avatar);
            clubs.save(club);

            // Đảm bảo có đủ 3-4 ảnh gallery cho mỗi sân
            if (club.getImageClubs() == null || club.getImageClubs().isEmpty()) {
                int galleryCount = Math.min(4, pool.length);
                for (int g = 0; g < galleryCount; g++) {
                    ImageClub ic = new ImageClub();
                    ic.setClub(club);
                    ic.setImageUrl(pool[(idx + g) % pool.length]);
                    imageClubs.save(ic);
                }
            }

            // Bổ sung 5 dịch vụ đi kèm cho mỗi sân
            if (extraServices.findByClubId(club.getId()).isEmpty()) {
                Object[][] services = {
                        {"Nước khoáng đóng chai", 10000.0, "chai"},
                        {"Nước tăng lực / Revive", 18000.0, "chai"},
                        {"Thuê vợt / bóng tập", 35000.0, "lượt"},
                        {"Ống cầu / Bóng thi đấu", 55000.0, "bộ"},
                        {"Khăn lạnh & gửi xe", 10000.0, "lượt"}
                };
                for (Object[] sv : services) {
                    ExtraService es = new ExtraService();
                    es.setClub(club);
                    es.setName((String) sv[0]);
                    es.setPrice((Double) sv[1]);
                    es.setUnit((String) sv[2]);
                    extraServices.save(es);
                }
            }

            // Bổ sung 4-5 đánh giá thực tế từ nhiều người chơi cho mỗi sân
            if (comments.findByClubIdOrderByCreatedAtDesc(club.getId()).isEmpty()) {
                int reviewCount = 4 + (idx % 2);
                for (int r = 0; r < reviewCount; r++) {
                    Comment cm = new Comment();
                    cm.setClub(club);
                    cm.setUser(reviewers.get((idx + r) % reviewers.size()));
                    cm.setRate((r % 4 == 3) ? 4 : 5);
                    cm.setContent(reviewTemplates[(idx + r) % reviewTemplates.length]);
                    cm.setCreatedAt(BookingService.now().minusDays(2L + r * 3L + (idx % 5)));
                    comments.save(cm);
                }
            }

            // Bổ sung hóa đơn đã thanh toán trong 12 ngày gần đây để Dashboard & Doanh thu có số liệu thực tế
            if (idx <= 12) {
                Bill bill = new Bill();
                bill.setClub(club);
                bill.setUser(reviewers.get(idx % reviewers.size()));
                bill.setPrice(sl.contains("golf") ? 1800000 : sl.contains("bóng đá") ? 440000 : sl.contains("bóng rổ") ? 500000 : 240000);
                bill.setStatus(true);
                bill.setCreatedAt(BookingService.now().minusDays(idx));
                bills.save(bill);
            }
        }
        log.info("[SEED] Enriched {} clubs with photos, services, reviews, and historical bills.", allClubs.size());
    }
}
