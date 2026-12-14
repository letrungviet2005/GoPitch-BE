package com.gopitch.GoPitch.controller.admin;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.gopitch.GoPitch.domain.Club;
import com.gopitch.GoPitch.repository.ClubRepository;
import com.gopitch.GoPitch.service.InternalAIClient;

/**
 * Admin/Developer endpoints for the NLP Debug Dashboard (AI Playground) and Hybrid RAG index synchronization.
 * Protected under /api/v1/admin/** (ADMIN role required).
 */
@RestController
@RequestMapping("/api/v1/admin/ai")
public class AdminAIController {

    private final InternalAIClient ai;
    private final ClubRepository clubs;

    public AdminAIController(InternalAIClient ai, ClubRepository clubs) {
        this.ai = ai;
        this.clubs = clubs;
    }

    @GetMapping("/rag/status")
    public Map<String, Object> ragStatus() {
        return ai.get("/rag/status");
    }

    @GetMapping("/traces")
    public Map<String, Object> listTraces() {
        return ai.get("/traces");
    }

    @GetMapping("/traces/{traceId}")
    public Map<String, Object> getTrace(@org.springframework.web.bind.annotation.PathVariable String traceId) {
        return ai.get("/traces/" + traceId);
    }

    @GetMapping("/evaluation")
    public Map<String, Object> latestEvaluation() {
        return ai.get("/evaluation/latest");
    }

    @PostMapping("/rag/reindex")
    public Map<String, Object> reindex() {
        List<Map<String, Object>> venues = loadApprovedPublicVenues();
        return ai.call("/rag/reindex", Map.of("venues", venues));
    }

    @PostMapping("/playground")
    public Map<String, Object> playground(
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Map<String, Object> payload = new LinkedHashMap<>(body);
        payload.putIfAbsent("venues", loadApprovedPublicVenues());
        return ai.call("/chat/orchestrate", payload, authorization);
    }

    private List<Map<String, Object>> loadApprovedPublicVenues() {
        return clubs.findAll().stream()
                .filter(c -> c.isActive() && "APPROVED".equalsIgnoreCase(c.getApprovalStatus()))
                .map(this::toPublicVenueDoc)
                .toList();
    }

    private Map<String, Object> toPublicVenueDoc(Club c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId());
        m.put("name", c.getName());
        m.put("sport", c.getSport());
        m.put("address", c.getAddress());
        m.put("area", c.getArea());
        m.put("city", c.getCity());
        m.put("description", c.getDescription());
        m.put("notes", c.getNotes());
        m.put("venueDetailsReference", c.getVenueDetailsReference());
        m.put("publicHoursReference", c.getPublicHoursReference());
        m.put("timeStart", c.getTimeStart() != null ? c.getTimeStart().toString() : null);
        m.put("timeEnd", c.getTimeEnd() != null ? c.getTimeEnd().toString() : null);
        m.put("phoneNumber", c.getPhoneNumber());
        m.put("listingType", c.getListingType());
        m.put("approvalStatus", c.getApprovalStatus());
        m.put("active", c.isActive());
        m.put("demoData", c.isDemoData());
        m.put("latitude", c.getLatitude());
        m.put("longitude", c.getLongitude());
        m.put("sourceUrl", c.getSourceUrl());
        m.put("imageAvatar", c.getImageAvatar());
        if (c.getPitchPrices() != null && !c.getPitchPrices().isEmpty()) {
            double minP = c.getPitchPrices().stream().mapToDouble(p -> p.getPrice()).filter(p -> p > 0).min().orElse(0);
            double maxP = c.getPitchPrices().stream().mapToDouble(p -> p.getPrice()).filter(p -> p > 0).max().orElse(0);
            if (minP > 0) {
                m.put("minPrice", (long) minP);
                m.put("maxPrice", (long) maxP);
            }
        }
        return m;
    }
}
