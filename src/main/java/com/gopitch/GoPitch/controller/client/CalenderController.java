package com.gopitch.GoPitch.controller.client;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import com.gopitch.GoPitch.domain.Calender;
import com.gopitch.GoPitch.repository.CalendarHoldRepository;
import com.gopitch.GoPitch.repository.CalenderRepository;
import com.gopitch.GoPitch.repository.PlacedRepository;
import com.gopitch.GoPitch.service.CalenderService;

@RestController
@RequestMapping("/api/v1/calendars")
@CrossOrigin("*")
public class CalenderController {

    @Autowired
    private CalenderService calenderService;

    @Autowired
    private CalenderRepository calenderRepository;

    @Autowired
    private CalendarHoldRepository calendarHoldRepository;

    @Autowired
    private PlacedRepository placedRepository;

    @PostMapping("/generate")
    public ResponseEntity<String> generateSlots(
            @RequestParam Long pitchId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {

        calenderService.generateForPitch(pitchId, date);
        return ResponseEntity.ok("Success: Generated slots for " + date);
    }

    /**
     * API Lấy lịch hiển thị FE: GET /api/v1/calendars?pitchId=1&date=2026-12-14
     * Trả đầy đủ trạng thái: AVAILABLE / HELD (đang giữ chỗ 15p) / BOOKED (đã đặt) / LOCKED (chủ sân khóa).
     */
    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> getCalendarsByDate(
            @RequestParam Long pitchId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {

        LocalDateTime startOfDay = date.atStartOfDay();
        LocalDateTime endOfDay = date.atTime(LocalTime.MAX);

        List<Calender> list = calenderRepository.findByPitchIdAndStartTimeBetween(pitchId, startOfDay, endOfDay);
        List<Long> ids = list.stream().map(Calender::getId).toList();
        Instant now = Instant.now();

        Set<Long> heldIds = ids.isEmpty()
                ? Set.of()
                : calendarHoldRepository.findByCalendarIdIn(ids).stream()
                        .filter(h -> h.getExpiresAt().isAfter(now))
                        .map(h -> h.getCalendarId())
                        .collect(Collectors.toSet());

        List<Map<String, Object>> response = list.stream().map(c -> {
            boolean booked = placedRepository.existsByCalendarIdAndStatusTrue(c.getId());
            boolean held = !booked && heldIds.contains(c.getId());
            boolean locked = !booked && !held && !c.isActive();
            String status = booked ? "BOOKED" : (held ? "HELD" : (locked ? "LOCKED" : "AVAILABLE"));

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.getId());
            m.put("startTime", c.getStartTime());
            m.put("endTime", c.getEndTime());
            m.put("price", c.getPrice());
            m.put("active", c.isActive() && !booked && !held);
            m.put("held", held);
            m.put("booked", booked);
            m.put("locked", locked);
            m.put("status", status);
            return m;
        }).toList();

        return ResponseEntity.ok(response);
    }
}
