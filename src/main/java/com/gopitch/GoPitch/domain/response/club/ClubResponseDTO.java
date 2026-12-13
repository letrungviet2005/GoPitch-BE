package com.gopitch.GoPitch.domain.response.club;

import java.time.LocalTime;
import lombok.Getter;
import lombok.Setter;
import lombok.Data;
import java.util.List;

@Getter
@Setter
public class ClubResponseDTO {
    private long id;
    private String name;
    private String description;
    private String address;
    private String phoneNumber;
    private String imageAvatar;
    private boolean active;
    private LocalTime timeStart;
    private LocalTime timeEnd;

    private List<PitchDTO> pitches;
    private List<PitchPriceDTO> pitchPrices;
    private List<ImageClubDTO> imageClubs;
    private List<CommentDTO> comments;

    @Data
    public static class PitchDTO {
        private long id;
        private String name;
        private boolean active;
    }

    @Data
    public static class PitchPriceDTO {
        private Long id; // Phải có
        private Long pitchId;
        private String name;
        private double price;
        private LocalTime timeStart;
        private LocalTime timeEnd;
    }

    @Data
    public static class ImageClubDTO {
        private String imageUrl;
    }

    @Data
    public static class CommentDTO {
        private long id;
        private String content;
        private int rate;
        private String userName;
    }

    private Double latitude;
    private Double longitude;
    private String seedKey;
    private String sport;
    private String city;
    private String area;
    private String sourceUrl;
    private String secondSourceUrl;
    private String checkedOn;
    private String notes;
    private String listingType;
    private boolean demoData;
    private boolean ownerVerified;
    private String approvalStatus;
    private int publishedVersion;
    private String pendingRevisionStatus;
    private String rejectionReason;
    private String publicHoursReference;
    private String publicHoursStatus;
    private String hoursSourceUrl;
    private String galleryReferenceUrl;
    private String candidatePhotoUrl;
    private String photoPublicationStatus;
    private String venueDetailsReference;
    private String bookingSetupStatus;
}