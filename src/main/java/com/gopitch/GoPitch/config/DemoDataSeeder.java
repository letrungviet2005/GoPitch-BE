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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.gopitch.GoPitch.domain.Calender;
import com.gopitch.GoPitch.domain.CalendarHold;
import com.gopitch.GoPitch.domain.Club;
import com.gopitch.GoPitch.domain.Permission;
import com.gopitch.GoPitch.domain.Pitch;
import com.gopitch.GoPitch.domain.PitchPrice;
import com.gopitch.GoPitch.domain.Role;
import com.gopitch.GoPitch.domain.User;
import com.gopitch.GoPitch.repository.CalenderRepository;
import com.gopitch.GoPitch.repository.CalendarHoldRepository;
import com.gopitch.GoPitch.repository.ClubRepository;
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
            DemoScheduleSeedService demoScheduleSeed) {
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

        saveUser("Người chơi Demo", "user@gopitch.dev", "GoPitch@2026", userRole);
        User owner = saveUser("Chủ sân Demo", "owner@gopitch.dev", "GoPitch@2026", ownerRole);
        saveUser("Quản trị viên Demo", "admin@gopitch.dev", "GoPitch@2026", adminRole);

        // 1. Import 15 địa điểm Đà Nẵng dạng danh bạ đã duyệt (không có lịch giả)
        var importResult = daNangImport.importFromCsv(true);
        log.info("[DEMO] Imported 15 Da Nang venues: {}", importResult);

        // 2. Fixture lịch cầu lông tách riêng gắn nhãn "Dữ liệu minh họa" (demoData = true)
        Club demoBadminton = new Club();
        demoBadminton.setName("Cầu lông Demo Hòa Xuân (Dữ liệu minh họa)");
        demoBadminton.setDescription("Sân cầu lông minh họa cho kiểm thử luồng đặt sân & chatbot tại Hòa Xuân, Đà Nẵng.");
        demoBadminton.setSport("Cầu lông");
        demoBadminton.setCity("Đà Nẵng");
        demoBadminton.setArea("Hòa Xuân");
        demoBadminton.setAddress("207 Quách Thị Trang, Hòa Xuân, Đà Nẵng");
        demoBadminton.setLatitude(16.0095);
        demoBadminton.setLongitude(108.2215);
        demoBadminton.setPhoneNumber("0900000001");
        demoBadminton.setTimeStart(LocalTime.of(5, 0));
        demoBadminton.setTimeEnd(LocalTime.of(23, 0));
        demoBadminton.setUser(owner);
        demoBadminton.setOwnerVerified(true);
        demoBadminton.setListingType("BOOKABLE");
        demoBadminton.setDemoData(true);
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

        PitchPrice price1 = new PitchPrice();
        price1.setClub(demoBadminton);
        price1.setPitch(court1);
        price1.setName("Giờ tối minh họa");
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

        // 3. Hai sân bóng đá minh họa tách riêng ("Dữ liệu minh họa") để nghiệm thu hội thoại nhiều lượt & chọn "sân thứ hai"
        seedDemoFootball(owner, tomorrow,
                "Sân Bóng đá Demo Mỹ Khê (Dữ liệu minh họa)",
                "An Hải", "45 Mỹ Khê 4, An Hải, Đà Nẵng", "0900000002", "Sân 5 số 1", 200000);
        seedDemoFootball(owner, tomorrow,
                "Sân Bóng đá Demo Hòa Xuân (Dữ liệu minh họa)",
                "Hòa Xuân", "120 Nguyễn Phước Lan, Hòa Xuân, Đà Nẵng", "0900000003", "Sân 5 số 2", 220000);

        // 4. Fixture Ca B: Sân bóng rổ Demo Go Pitch (Dữ liệu minh họa) — Sân 1 trống liên tục 19:00-21:00, Sân 2 bị khóa 20:00-21:00
        seedDemoBasketball(owner, tomorrow);

        // 5. Seed lịch & giá minh họa 30 ngày (idempotent) cho toàn bộ 19 địa điểm công khai trong DB demo (bao gồm 15 sân Đà Nẵng & BDC)
        var seed30d = demoScheduleSeed.seedAllPublicVenues(DemoScheduleSeedService.DEFAULT_DAYS);
        log.info("[DEMO] 30-day schedule seed completed: {}", seed30d);
    }

    private void seedDemoBasketball(User owner, LocalDate date) {
        Club c = new Club();
        c.setName("Sân bóng rổ Demo Go Pitch (Dữ liệu minh họa)");
        c.setDescription("Sân bóng rổ minh họa có lịch và giá test trực tuyến để kiểm thử luồng đặt hộ & thanh toán sandbox.");
        c.setSport("Bóng rổ");
        c.setCity("Đà Nẵng");
        c.setArea("Hòa Cường");
        c.setAddress("55 Phan Đăng Lưu, Hòa Cường, Đà Nẵng");
        c.setLatitude(16.0365);
        c.setLongitude(108.2198);
        c.setPhoneNumber("0900000004");
        c.setTimeStart(LocalTime.of(5, 0));
        c.setTimeEnd(LocalTime.of(23, 0));
        c.setUser(owner);
        c.setOwnerVerified(true);
        c.setListingType("BOOKABLE");
        c.setDemoData(true);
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
        pp.setName("Giờ tối minh họa");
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
        c.setDescription("Sân bóng đá minh họa dùng để kiểm thử luồng chat tìm sân, chọn phương án và thanh toán sandbox.");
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
        c.setDemoData(true);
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
        pp.setName("Giờ tối minh họa");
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
}
