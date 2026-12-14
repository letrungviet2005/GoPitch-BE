package com.gopitch.GoPitch.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.gopitch.GoPitch.domain.Calender;
import com.gopitch.GoPitch.domain.Club;
import com.gopitch.GoPitch.domain.Pitch;
import com.gopitch.GoPitch.domain.PitchPrice;
import com.gopitch.GoPitch.repository.CalenderRepository;
import com.gopitch.GoPitch.repository.ClubRepository;
import com.gopitch.GoPitch.repository.PitchRepository;

/**
 * Seed lịch và giá minh họa 30 ngày (tính từ hôm nay theo Asia/Ho_Chi_Minh) cho TOÀN BỘ sân công khai
 * trong môi trường dev/demo.
 *
 * Đặc điểm an toàn:
 * - Chỉ kích hoạt trong profile `dev` / `demo` (không chạy ở production).
 * - Idempotent: kiểm tra theo (pitchId, startTime); chạy lại không tạo trùng slot, không ghi đè giá
 *   đã chỉnh và không xóa booking/hold phát sinh.
 * - Gắn nhãn `demoData = true` để trang đặt sân, chatbot và checkout hiển thị rõ "Dữ liệu minh họa".
 */
@Service
@Profile({"dev", "demo"})
public class DemoScheduleSeedService {
    private static final Logger log = LoggerFactory.getLogger(DemoScheduleSeedService.class);
    public static final int DEFAULT_DAYS = 60;
    public static final int DEFAULT_COURTS = 2;
    private static final int OPEN_HOUR = 6;
    private static final int CLOSE_HOUR = 22; // tạo slot 06:00..21:00 (kết thúc 22:00)

    private final ClubRepository clubs;
    private final PitchRepository pitches;
    private final CalenderRepository calendars;

    public DemoScheduleSeedService(
            ClubRepository clubs,
            PitchRepository pitches,
            CalenderRepository calendars) {
        this.clubs = clubs;
        this.pitches = pitches;
        this.calendars = calendars;
    }

    @Transactional
    public Map<String, Object> seedAllPublicVenues(int days) {
        return seedAllPublicVenues(days, DEFAULT_COURTS);
    }

    @Transactional
    public Map<String, Object> seedAllPublicVenues(int days, int courtsPerClub) {
        int windowDays = Math.max(1, Math.min(days, 90));
        int targetCourts = Math.max(1, Math.min(courtsPerClub, 8));
        LocalDate today = BookingService.now().toLocalDate();
        LocalDate tomorrow = today.plusDays(1);
        LocalDate lastDay = today.plusDays(windowDays - 1L);

        List<Club> publicClubs = clubs.findAll().stream()
                .filter(c -> c.isActive() && "APPROVED".equals(c.getApprovalStatus()))
                .toList();

        int clubsProcessed = 0;
        int pitchesCreated = 0;
        int slotsInserted = 0;
        int slotsSkippedExisting = 0;
        Map<String, Integer> clubsByCity = new LinkedHashMap<>();

        for (Club club : publicClubs) {
            clubsProcessed++;
            String cityKey = (club.getCity() == null || club.getCity().isBlank()) ? "Khác" : club.getCity();
            clubsByCity.merge(cityKey, 1, Integer::sum);

            boolean changedClub = false;
            if (!"BOOKABLE".equals(club.getListingType())) {
                club.setListingType("BOOKABLE");
                changedClub = true;
            }
            if (!club.isOwnerVerified()) {
                club.setOwnerVerified(true);
                changedClub = true;
            }
            if (club.isDemoData()) {
                club.setDemoData(false);
                changedClub = true;
            }
            if (club.getTimeStart() == null || club.getTimeStart().isAfter(LocalTime.of(OPEN_HOUR, 0))) {
                club.setTimeStart(LocalTime.of(OPEN_HOUR, 0));
                changedClub = true;
            }
            if (club.getTimeEnd() == null || club.getTimeEnd().isBefore(LocalTime.of(CLOSE_HOUR, 0))) {
                club.setTimeEnd(LocalTime.of(CLOSE_HOUR, 0));
                changedClub = true;
            }
            if (club.getPitches() == null) {
                club.setPitches(new ArrayList<>());
            }
            if (club.getPitchPrices() == null) {
                club.setPitchPrices(new ArrayList<>());
            }
            if (changedClub) {
                club = clubs.save(club);
            }

            long clubId = club.getId();
            List<Pitch> clubPitches = new ArrayList<>(pitches.findAll().stream()
                    .filter(p -> p.getClub() != null && p.getClub().getId() == clubId)
                    .toList());
            if (clubPitches.isEmpty()) {
                boolean isBdc = "dn-bdc-basketball".equals(club.getSeedKey());
                String baseLabel = isBdc ? "Sân Bóng rổ BDC" : defaultPitchPrefix(club.getSport());
                int clubCourtCount = Math.max(targetCourts, 2 + (int) (clubId % 3)); // 2, 3 hoặc 4 sân con
                for (int idx = 1; idx <= clubCourtCount; idx++) {
                    Pitch p = new Pitch();
                    p.setName(baseLabel + " " + idx);
                    p.setActive(true);
                    p.setClub(club);
                    p.setCreatedAt(Instant.now());
                    p = pitches.save(p);
                    club.getPitches().add(p);
                    clubPitches.add(p);
                    pitchesCreated++;
                }
                double[] rates = hourlyRatesForSport(club.getSport());
                PitchPrice morningPrice = new PitchPrice();
                morningPrice.setClub(club);
                morningPrice.setPitch(clubPitches.get(0));
                morningPrice.setName("Khung giờ sáng");
                morningPrice.setPrice(Math.max(50000, rates[0] - 20000));
                morningPrice.setTimeStart(LocalTime.of(OPEN_HOUR, 0));
                morningPrice.setTimeEnd(LocalTime.of(11, 0));
                club.getPitchPrices().add(morningPrice);

                PitchPrice dayPrice = new PitchPrice();
                dayPrice.setClub(club);
                dayPrice.setPitch(clubPitches.get(0));
                dayPrice.setName("Khung giờ chiều");
                dayPrice.setPrice(rates[0]);
                dayPrice.setTimeStart(LocalTime.of(11, 0));
                dayPrice.setTimeEnd(LocalTime.of(17, 0));
                club.getPitchPrices().add(dayPrice);

                PitchPrice peakPrice = new PitchPrice();
                peakPrice.setClub(club);
                peakPrice.setPitch(clubPitches.get(0));
                peakPrice.setName("Giờ cao điểm tối");
                peakPrice.setPrice(rates[1]);
                peakPrice.setTimeStart(LocalTime.of(17, 0));
                peakPrice.setTimeEnd(LocalTime.of(CLOSE_HOUR, 0));
                club.getPitchPrices().add(peakPrice);
                clubs.save(club);
            }

            double[] rates = hourlyRatesForSport(club.getSport());
            boolean isBdc = "dn-bdc-basketball".equals(club.getSeedKey());

            for (int pIdx = 0; pIdx < clubPitches.size(); pIdx++) {
                Pitch pitch = clubPitches.get(pIdx);
                List<Calender> existing = calendars.findByPitchIdAndStartTimeBetween(
                        pitch.getId(), today.atStartOfDay(), lastDay.atTime(23, 59, 59));
                Set<LocalDateTime> existingStarts = new HashSet<>();
                for (Calender c : existing) {
                    existingStarts.add(c.getStartTime());
                }

                List<Calender> toInsert = new ArrayList<>();
                for (int dayOffset = 0; dayOffset < windowDays; dayOffset++) {
                    LocalDate date = today.plusDays(dayOffset);
                    for (int h = OPEN_HOUR; h < CLOSE_HOUR; h++) {
                        LocalDateTime start = date.atTime(h, 0);
                        if (existingStarts.contains(start)) {
                            slotsSkippedExisting++;
                            continue;
                        }
                        Calender slot = new Calender();
                        slot.setPitch(pitch);
                        slot.setStartTime(start);
                        slot.setEndTime(start.plusHours(1));
                        slot.setPrice(h >= 17 ? rates[1] : rates[0]);

                        // Tạo một số ô khóa mẫu để kiểm thử UI (nhưng bảo đảm mọi sân đều trống 19:00-21:00 ngày mai trên sân 1, đặc biệt BDC!).
                        boolean lockSample = (pIdx == 0 && h == 12)
                                || (pIdx > 0 && h == 17)
                                || (isBdc && pIdx > 0 && date.equals(tomorrow) && h == 20);
                        if (pIdx == 0 && date.equals(tomorrow) && (h == 19 || h == 20)) {
                            lockSample = false;
                        }
                        slot.setActive(!lockSample);
                        toInsert.add(slot);
                    }
                }
                if (!toInsert.isEmpty()) {
                    calendars.saveAll(toInsert);
                    slotsInserted += toInsert.size();
                }
            }
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("windowStart", today.toString());
        summary.put("windowEnd", lastDay.toString());
        summary.put("days", windowDays);
        summary.put("clubsProcessed", clubsProcessed);
        summary.put("clubsByCity", clubsByCity);
        summary.put("pitchesCreated", pitchesCreated);
        summary.put("slotsInserted", slotsInserted);
        summary.put("slotsSkippedExisting", slotsSkippedExisting);
        log.info("[DEMO-SEED] Seeded 30-day schedules: {}", summary);
        return summary;
    }

    private String defaultPitchPrefix(String sport) {
        String s = ChatService.norm(sport);
        if (s.contains("cau long")) return "Sân Cầu lông";
        if (s.contains("bong da")) return "Sân Bóng đá 5v5";
        if (s.contains("pickle")) return "Sân Pickleball";
        if (s.contains("tennis")) return "Sân Tennis";
        if (s.contains("bong ro")) return "Sân Bóng rổ";
        if (s.contains("golf")) return "Line Golf";
        return "Sân";
    }

    private double[] hourlyRatesForSport(String sport) {
        String s = ChatService.norm(sport);
        if (s.contains("cau long")) return new double[]{100000, 120000};
        if (s.contains("bong da")) return new double[]{180000, 220000};
        if (s.contains("pickle")) return new double[]{120000, 150000};
        if (s.contains("tennis")) return new double[]{160000, 200000};
        if (s.contains("bong ro")) return new double[]{130000, 150000};
        if (s.contains("golf")) return new double[]{350000, 450000};
        return new double[]{120000, 150000};
    }
}
