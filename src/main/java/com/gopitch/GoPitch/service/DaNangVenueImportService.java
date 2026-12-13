package com.gopitch.GoPitch.service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gopitch.GoPitch.domain.Club;
import com.gopitch.GoPitch.repository.ClubRepository;
import com.gopitch.GoPitch.util.error.BadRequestException;

/**
 * Nhập 15 địa điểm thể thao Đà Nẵng từ CSV UTF-8 + bổ sung metadata từ JSON theo `seed_key` một cách idempotent.
 * - Không ghi đè dữ liệu đã được chủ sân cập nhật (`ownerEdited = true`).
 * - Đối chiếu tên & địa chỉ chuẩn hóa để báo các trường hợp cần đối soát thay vì tạo trùng.
 * - Tuyệt đối không tạo owner giả hay lịch trống giả cho dữ liệu thật; mặc định vào PENDING_REVIEW & DIRECTORY.
 */
@Service
public class DaNangVenueImportService {
    private static final String CSV_PATH = "data/GoPitch-15-san-Da-Nang.csv";
    private static final String JSON_PATH = "data/GoPitch-DaNang-15-ho-so-bo-sung.json";

    private final ClubRepository clubs;
    private final ObjectMapper mapper;

    public DaNangVenueImportService(ClubRepository clubs, ObjectMapper mapper) {
        this.clubs = clubs;
        this.mapper = mapper;
    }

    @Transactional
    public Map<String, Object> importFromCsv(boolean approveForDemoDirectory) {
        List<Map<String, String>> rows = readCsvRows();
        int inserted = 0;
        int updated = 0;
        List<String> skippedOwnerEdited = new ArrayList<>();
        List<Map<String, String>> needsReconciliation = new ArrayList<>();

        List<Club> existingAll = clubs.findAll();

        for (Map<String, String> row : rows) {
            String seedKey = row.getOrDefault("seed_key", "").trim();
            String name = row.getOrDefault("name", "").trim();
            String sport = row.getOrDefault("sport", "").trim();
            String city = row.getOrDefault("city", "").trim();
            String area = row.getOrDefault("area", "").trim();
            String address = row.getOrDefault("address", "").trim();
            String publicPhone = row.getOrDefault("public_phone", "").trim();
            String sourceUrl = row.getOrDefault("source_url", "").trim();
            String secondSourceUrl = row.getOrDefault("second_source_url", "").trim();
            String checkedOn = row.getOrDefault("checked_on", "").trim();
            String notes = row.getOrDefault("notes", "").trim();

            if (seedKey.isEmpty() || name.isEmpty() || address.isEmpty()) {
                continue;
            }

            Club bySeed = existingAll.stream()
                    .filter(c -> seedKey.equals(c.getSeedKey()))
                    .findFirst()
                    .orElse(null);

            if (bySeed != null) {
                if (bySeed.isOwnerEdited()) {
                    skippedOwnerEdited.add(seedKey);
                    continue;
                }
                bySeed.setSourceUrl(sourceUrl.isEmpty() ? null : sourceUrl);
                bySeed.setSecondSourceUrl(secondSourceUrl.isEmpty() ? null : secondSourceUrl);
                bySeed.setCheckedOn(checkedOn.isEmpty() ? null : checkedOn);
                bySeed.setNotes(notes.isEmpty() ? null : notes);
                if (approveForDemoDirectory && !"APPROVED".equals(bySeed.getApprovalStatus())) {
                    bySeed.setApprovalStatus("APPROVED");
                    bySeed.setApprovedBy("demo-directory-fixture");
                    bySeed.setApprovedAt(Instant.now());
                }
                clubs.save(bySeed);
                updated++;
                continue;
            }

            // Đối chiếu tên & địa chỉ chuẩn hóa với các bản ghi đang có chưa gắn seed_key
            String normName = ChatService.norm(name);
            String normAddr = ChatService.norm(address);
            Club duplicateCandidate = existingAll.stream()
                    .filter(c -> c.getSeedKey() == null
                            && (ChatService.norm(c.getName()).equals(normName)
                                    || (normAddr.length() >= 8 && ChatService.norm(c.getAddress()).equals(normAddr))))
                    .findFirst()
                    .orElse(null);
            if (duplicateCandidate != null) {
                needsReconciliation.add(Map.of(
                        "seedKey", seedKey,
                        "csvName", name,
                        "existingClubId", String.valueOf(duplicateCandidate.getId()),
                        "existingName", duplicateCandidate.getName()));
                continue;
            }

            Club club = new Club();
            club.setSeedKey(seedKey);
            club.setName(name);
            club.setSport(sport);
            club.setCity(city);
            club.setArea(area.isEmpty() ? null : area);
            club.setAddress(address);
            // Giữ trống hotline nếu CSV không có hoặc mâu thuẫn
            club.setPhoneNumber(publicPhone.isEmpty() ? null : publicPhone);
            club.setSourceUrl(sourceUrl.isEmpty() ? null : sourceUrl);
            club.setSecondSourceUrl(secondSourceUrl.isEmpty() ? null : secondSourceUrl);
            club.setCheckedOn(checkedOn.isEmpty() ? null : checkedOn);
            club.setNotes(notes.isEmpty() ? null : notes);
            // Giữ giá, tọa độ, giờ mở cửa, số sân con, hình ảnh ở trạng thái chưa có dữ liệu (null)
            club.setLatitude(null);
            club.setLongitude(null);
            club.setTimeStart(null);
            club.setTimeEnd(null);
            club.setImageAvatar(null);
            // Hồ sơ tham khảo danh bạ: KHÔNG tạo owner giả, KHÔNG bật đặt trực tuyến
            club.setUser(null);
            club.setOwnerVerified(false);
            club.setListingType("DIRECTORY");
            club.setDemoData(false);
            club.setOwnerEdited(false);
            club.setActive(true);
            club.setCreatedAt(Instant.now());
            club.setApprovalStatus(approveForDemoDirectory ? "APPROVED" : "PENDING_REVIEW");
            if (approveForDemoDirectory) {
                club.setApprovedBy("demo-directory-fixture");
                club.setApprovedAt(Instant.now());
            }

            Club saved = clubs.save(club);
            existingAll.add(saved);
            inserted++;
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("totalCsvRows", rows.size());
        result.put("inserted", inserted);
        result.put("updated", updated);
        result.put("skippedOwnerEdited", skippedOwnerEdited);
        result.put("needsReconciliation", needsReconciliation);
        // Tự động bổ sung metadata giờ tham khảo, nguồn ảnh & chi tiết từ JSON nếu file tồn tại.
        if (new ClassPathResource(JSON_PATH).exists()) {
            result.put("jsonEnrichment", importEnrichmentFromJson());
        }
        return result;
    }

    /**
     * Bổ sung chi tiết cho 15 hồ sơ Đà Nẵng từ `GoPitch-DaNang-15-ho-so-bo-sung.json` theo `seed_key`.
     * Idempotent, bỏ qua các sân đã được chủ sân chỉnh sửa (`ownerEdited = true`), giữ nguyên chế độ DIRECTORY.
     */
    @Transactional
    public Map<String, Object> importEnrichmentFromJson() {
        ClassPathResource resource = new ClassPathResource(JSON_PATH);
        if (!resource.exists()) {
            throw new BadRequestException("Không tìm thấy file JSON bổ sung: " + JSON_PATH);
        }
        List<Map<String, Object>> rows;
        try {
            rows = mapper.readValue(resource.getInputStream(), new TypeReference<>() {});
        } catch (IOException e) {
            throw new BadRequestException("Không đọc được file JSON bổ sung: " + e.getMessage());
        }

        int enriched = 0;
        int missing = 0;
        List<String> skippedOwnerEdited = new ArrayList<>();
        List<Club> existingAll = clubs.findAll();

        for (Map<String, Object> row : rows) {
            String seedKey = str(row.get("seed_key"));
            if (seedKey == null) {
                continue;
            }
            Club club = existingAll.stream()
                    .filter(c -> seedKey.equals(c.getSeedKey()))
                    .findFirst()
                    .orElse(null);
            if (club == null) {
                missing++;
                continue;
            }
            if (club.isOwnerEdited()) {
                skippedOwnerEdited.add(seedKey);
                continue;
            }
            String phone = str(row.get("public_phone"));
            if (phone != null) {
                club.setPhoneNumber(phone);
            }
            String src = str(row.get("source_url"));
            if (src != null) {
                club.setSourceUrl(src);
            }
            String src2 = str(row.get("second_source_url"));
            if (src2 != null) {
                club.setSecondSourceUrl(src2);
            }
            String checkedOn = str(row.get("checked_on"));
            if (checkedOn != null) {
                club.setCheckedOn(checkedOn);
            }
            String notes = str(row.get("notes"));
            if (notes != null) {
                club.setNotes(notes);
            }
            club.setPublicHoursReference(str(row.get("public_hours_reference")));
            club.setPublicHoursStatus(str(row.get("public_hours_status")));
            club.setHoursSourceUrl(str(row.get("hours_source_url")));
            club.setGalleryReferenceUrl(str(row.get("gallery_reference_url")));
            club.setCandidatePhotoUrl(str(row.get("candidate_photo_url")));
            club.setPhotoPublicationStatus(str(row.get("photo_publication_status")));
            club.setVenueDetailsReference(str(row.get("venue_details_reference")));
            club.setBookingSetupStatus(str(row.get("booking_setup_status")));
            clubs.save(club);
            enriched++;
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("totalJsonRows", rows.size());
        out.put("enriched", enriched);
        out.put("missingSeedKeys", missing);
        out.put("skippedOwnerEdited", skippedOwnerEdited);
        return out;
    }

    private String str(Object v) {
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }

    private List<Map<String, String>> readCsvRows() {
        ClassPathResource resource = new ClassPathResource(CSV_PATH);
        if (!resource.exists()) {
            throw new BadRequestException("Không tìm thấy file CSV: " + CSV_PATH);
        }
        List<Map<String, String>> rows = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
            String headerLine = reader.readLine();
            if (headerLine == null) {
                return rows;
            }
            if (headerLine.startsWith("\uFEFF")) {
                headerLine = headerLine.substring(1);
            }
            List<String> headers = parseCsvLine(headerLine);
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                List<String> values = parseCsvLine(line);
                Map<String, String> map = new LinkedHashMap<>();
                for (int i = 0; i < headers.size(); i++) {
                    map.put(headers.get(i).trim(), i < values.size() ? values.get(i).trim() : "");
                }
                rows.add(map);
            }
        } catch (IOException ex) {
            throw new BadRequestException("Không thể đọc file CSV: " + ex.getMessage());
        }
        return rows;
    }

    private static List<String> parseCsvLine(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                if (inQuotes && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    current.append('"');
                    i++;
                } else {
                    inQuotes = !inQuotes;
                }
            } else if (ch == ',' && !inQuotes) {
                out.add(current.toString());
                current.setLength(0);
            } else {
                current.append(ch);
            }
        }
        out.add(current.toString());
        return out;
    }
}
