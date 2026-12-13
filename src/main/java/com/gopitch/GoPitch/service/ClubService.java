package com.gopitch.GoPitch.service;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import jakarta.persistence.criteria.Predicate;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.gopitch.GoPitch.domain.Club;
import com.gopitch.GoPitch.domain.ExtraService;
import com.gopitch.GoPitch.domain.ImageClub;
import com.gopitch.GoPitch.domain.Pitch;
import com.gopitch.GoPitch.domain.PitchPrice;
import com.gopitch.GoPitch.domain.request.club.ClubRequestDTO;
import com.gopitch.GoPitch.domain.response.ResultPaginationDTO;
import com.gopitch.GoPitch.domain.response.club.ClubResponseDTO;
import com.gopitch.GoPitch.repository.ClubRepository;
import com.gopitch.GoPitch.util.error.BadRequestException;
import com.gopitch.GoPitch.util.error.DuplicateResourceException;
import com.gopitch.GoPitch.util.error.PermissionException;
import com.gopitch.GoPitch.util.error.ResourceNotFoundException;
import com.gopitch.GoPitch.util.SecurityUtil;
import com.gopitch.GoPitch.domain.User;
import com.gopitch.GoPitch.repository.UserRepository;

@Service
public class ClubService {
    private final ClubRepository clubRepository;
    private final StreakService streakService;
    private final UserRepository userRepository;

    public ClubService(ClubRepository clubRepository, StreakService streakService, UserRepository userRepository) {
        this.clubRepository = clubRepository;
        this.streakService = streakService;
        this.userRepository = userRepository;
    }

    private ClubResponseDTO convertToClubResponseDTO(Club club) {
        if (club == null)
            return null;

        ClubResponseDTO response = new ClubResponseDTO();
        response.setId(club.getId());
        response.setName(club.getName());
        response.setDescription(club.getDescription());
        response.setAddress(club.getAddress());
        response.setPhoneNumber(club.getPhoneNumber());
        response.setImageAvatar(club.getImageAvatar());
        response.setActive(club.isActive());
        response.setTimeStart(club.getTimeStart());
        response.setTimeEnd(club.getTimeEnd());
        response.setLatitude(club.getLatitude());
        response.setLongitude(club.getLongitude());
        response.setSeedKey(club.getSeedKey());
        response.setSport(club.getSport());
        response.setCity(club.getCity());
        response.setArea(club.getArea());
        response.setSourceUrl(club.getSourceUrl());
        response.setSecondSourceUrl(club.getSecondSourceUrl());
        response.setCheckedOn(club.getCheckedOn());
        response.setNotes(club.getNotes());
        response.setListingType(club.getListingType());
        response.setDemoData(club.isDemoData());
        response.setOwnerVerified(club.isOwnerVerified());
        response.setApprovalStatus(club.getApprovalStatus());
        response.setPublishedVersion(club.getPublishedVersion());
        response.setPendingRevisionStatus(club.getPendingRevisionStatus());
        response.setRejectionReason(club.getRejectionReason());
        response.setPublicHoursReference(club.getPublicHoursReference());
        response.setPublicHoursStatus(club.getPublicHoursStatus());
        response.setHoursSourceUrl(club.getHoursSourceUrl());
        response.setGalleryReferenceUrl(club.getGalleryReferenceUrl());
        response.setCandidatePhotoUrl(club.getCandidatePhotoUrl());
        response.setPhotoPublicationStatus(club.getPhotoPublicationStatus());
        response.setVenueDetailsReference(club.getVenueDetailsReference());
        response.setBookingSetupStatus(club.getBookingSetupStatus());

        // 1. Map Pitch Prices
        if (club.getPitchPrices() != null) {
            response.setPitchPrices(club.getPitchPrices().stream().map(pp -> {
                ClubResponseDTO.PitchPriceDTO dto = new ClubResponseDTO.PitchPriceDTO();
                dto.setId(pp.getId());
                if (pp.getPitch() != null) {
                    dto.setPitchId(pp.getPitch().getId()); // Quan trọng để map với sân con
                }
                dto.setName(pp.getName());
                dto.setPrice(pp.getPrice());
                dto.setTimeStart(pp.getTimeStart());
                dto.setTimeEnd(pp.getTimeEnd());
                return dto;
            }).collect(Collectors.toList()));
        }

        // 2. Map Image Clubs
        if (club.getImageClubs() != null) {
            response.setImageClubs(club.getImageClubs().stream().map(img -> {
                ClubResponseDTO.ImageClubDTO dto = new ClubResponseDTO.ImageClubDTO();
                dto.setImageUrl(img.getImageUrl());
                return dto;
            }).collect(Collectors.toList()));
        }

        // 3. Map Comments
        if (club.getComments() != null) {
            response.setComments(club.getComments().stream().map(cmt -> {
                ClubResponseDTO.CommentDTO dto = new ClubResponseDTO.CommentDTO();
                dto.setId(cmt.getId());
                dto.setContent(cmt.getContent());
                dto.setRate(cmt.getRate());
                dto.setUserName(cmt.getUser() != null ? cmt.getUser().getName() : "Ẩn danh");
                return dto;
            }).collect(Collectors.toList()));
        }

        // 4. Map Pitches 
        if (club.getPitches() != null) {
            response.setPitches(club.getPitches().stream().map(p -> {
                ClubResponseDTO.PitchDTO dto = new ClubResponseDTO.PitchDTO();
                dto.setId(p.getId());
                dto.setName(p.getName());
                dto.setActive(p.isActive());
                return dto;
            }).collect(Collectors.toList()));
        }



        return response;
    }

    private void validateClub(ClubRequestDTO r) {
        if(r.getName()==null||r.getName().isBlank()||r.getAddress()==null||r.getAddress().isBlank()||r.getTimeStart()==null||r.getTimeEnd()==null||!r.getTimeStart().isBefore(r.getTimeEnd())) throw new BadRequestException("Tên, địa chỉ và giờ mở đóng cửa hợp lệ là bắt buộc");
        if(r.getPitches()!=null) for(var p:r.getPitches()) {
            var prices=p.getPitchPrices()!=null?p.getPitchPrices():r.getPitchPrices()==null?java.util.List.<ClubRequestDTO.PitchPriceDTO>of():r.getPitchPrices().stream().filter(x->java.util.Objects.equals(x.getPitchId(),p.getId())).toList();
            var sorted=new ArrayList<>(prices);sorted.sort(java.util.Comparator.comparing(ClubRequestDTO.PitchPriceDTO::getTimeStart,java.util.Comparator.nullsFirst(java.util.Comparator.naturalOrder())));
            java.time.LocalTime last=null;
            for(var pp:sorted) {
                if(pp.getTimeStart()==null||pp.getTimeEnd()==null||!pp.getTimeStart().isBefore(pp.getTimeEnd())||pp.getTimeStart().isBefore(r.getTimeStart())||pp.getTimeEnd().isAfter(r.getTimeEnd())||!Double.isFinite(pp.getPrice())||pp.getPrice()<=0||pp.getPrice()%1!=0||(last!=null&&pp.getTimeStart().isBefore(last))) throw new BadRequestException("Bảng giá không hợp lệ hoặc chồng lấn");
                last=pp.getTimeEnd();
            }
        }
    }

    private void verifyClubOwnership(Club club) {
        String email = SecurityUtil.getCurrentUserLogin()
                .orElseThrow(() -> new BadRequestException("Chưa đăng nhập"));

        User currentUser = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User không tồn tại"));

        boolean isAdmin = currentUser.getRole() != null && "ADMIN".equalsIgnoreCase(currentUser.getRole().getName());
        boolean isOwner = club.getUser() != null && email.equals(club.getUser().getEmail());

        if (!isAdmin && !isOwner) {
            throw new PermissionException("Bạn không có quyền thao tác CLB này.");
        }
    }

    @Transactional
    public ClubResponseDTO createClub(ClubRequestDTO requestDTO) {
        validateClub(requestDTO);
        String email = SecurityUtil.getCurrentUserLogin()
                .orElseThrow(() -> new BadRequestException("Chưa đăng nhập"));
        User currentUser = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User không tồn tại"));

        if (currentUser.getRole() == null
                || (!"OWNER".equalsIgnoreCase(currentUser.getRole().getName())
                        && !"ADMIN".equalsIgnoreCase(currentUser.getRole().getName()))) {
            throw new PermissionException("Chỉ chủ sân hoặc admin mới được tạo CLB.");
        }

        Club club = new Club();
        club.setName(requestDTO.getName());
        club.setAddress(requestDTO.getAddress());
        club.setPhoneNumber(requestDTO.getPhoneNumber());
        club.setDescription(requestDTO.getDescription());
        club.setImageAvatar(requestDTO.getImageAvatar());
        club.setTimeStart(requestDTO.getTimeStart());
        club.setTimeEnd(requestDTO.getTimeEnd());
        club.setActive(requestDTO.isActive());
        club.setLatitude(requestDTO.getLatitude());
        club.setLongitude(requestDTO.getLongitude());
        club.setUser(currentUser);

        if (requestDTO.getPitches() != null) {
            List<Pitch> pitches = requestDTO.getPitches().stream().map(pDTO -> {
                Pitch pitch = new Pitch();
                pitch.setName(pDTO.getName());
                pitch.setActive(pDTO.isActive());
                pitch.setClub(club);

                if (pDTO.getPitchPrices() != null) {
                    List<PitchPrice> prices = pDTO.getPitchPrices().stream().map(ppDTO -> {
                        PitchPrice pp = new PitchPrice();
                        pp.setName(ppDTO.getName());
                        pp.setPrice(ppDTO.getPrice());
                        pp.setTimeStart(ppDTO.getTimeStart());
                        pp.setTimeEnd(ppDTO.getTimeEnd());
                        pp.setClub(club);
                        pp.setPitch(pitch);
                        return pp;
                    }).collect(Collectors.toList());
                    pitch.setPitchPrices(prices);
                }
                return pitch;
            }).collect(Collectors.toList());
            club.setPitches(pitches);
        }

        if (requestDTO.getImageClubs() != null) {
            List<ImageClub> imageClubs = requestDTO.getImageClubs().stream().map(imgDTO -> {
                ImageClub imageClub = new ImageClub();
                imageClub.setImageUrl(imgDTO.getImageUrl());
                imageClub.setClub(club); 
                return imageClub;
            }).collect(Collectors.toList());
            club.setImageClubs(imageClubs);
        }

        if (requestDTO.getExtraServices() != null) {
            List<ExtraService> services = requestDTO.getExtraServices().stream().map(sDTO -> {
                ExtraService service = new ExtraService();
                service.setName(sDTO.getName());
                service.setPrice(sDTO.getPrice());
                service.setClub(club);
                return service;
            }).collect(Collectors.toList());
            club.setExtraServices(services);
        }

        Club savedClub = clubRepository.save(club);
        return convertToClubResponseDTO(savedClub);
    }

    @Transactional
    public ClubResponseDTO updateClub(long id, ClubRequestDTO requestDTO)
            throws ResourceNotFoundException, DuplicateResourceException, BadRequestException {

        Club clubDB = clubRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Club not found with id: " + id));

        verifyClubOwnership(clubDB);
        validateClub(requestDTO);

        clubDB.setName(requestDTO.getName());
        clubDB.setDescription(requestDTO.getDescription());
        clubDB.setAddress(requestDTO.getAddress());
        clubDB.setPhoneNumber(requestDTO.getPhoneNumber());
        clubDB.setImageAvatar(requestDTO.getImageAvatar());
        clubDB.setActive(requestDTO.isActive());
        clubDB.setTimeStart(requestDTO.getTimeStart());
        clubDB.setTimeEnd(requestDTO.getTimeEnd());
        clubDB.setLatitude(requestDTO.getLatitude());
        clubDB.setLongitude(requestDTO.getLongitude());
        clubDB.setOwnerEdited(true);

        clubDB.getImageClubs().clear();
        clubDB.getExtraServices().clear();
        // Retain pitch identities and all historical calendars/bookings.
        var existingPitches = new java.util.HashMap<Long, Pitch>();
        clubDB.getPitches().forEach(p -> { existingPitches.put(p.getId(), p); p.setActive(false); });



        if (requestDTO.getImageClubs() != null) {
            requestDTO.getImageClubs().stream()
                    .filter(imgDTO -> imgDTO.getImageUrl() != null && !imgDTO.getImageUrl().trim().isEmpty())
                    .forEach(imgDTO -> {
                        ImageClub img = new ImageClub();
                        img.setImageUrl(imgDTO.getImageUrl());
                        img.setClub(clubDB);
                        clubDB.getImageClubs().add(img);
                    });
        }

        if (requestDTO.getExtraServices() != null) {
            requestDTO.getExtraServices().forEach(sDTO -> {
                ExtraService service = new ExtraService();
                service.setName(sDTO.getName());
                service.setPrice(sDTO.getPrice());
                service.setClub(clubDB);
                clubDB.getExtraServices().add(service);
            });
        }

        if (requestDTO.getPitches() != null) {
            for (var pd : requestDTO.getPitches()) {
                Pitch pitch;
                if (pd.getId() != null && pd.getId() > 0) {
                    pitch = existingPitches.get(pd.getId());
                    if (pitch == null) throw new PermissionException("Sân không thuộc CLB");
                } else {
                    pitch = new Pitch(); pitch.setClub(clubDB);
                    pitch.setPitchPrices(new ArrayList<>()); clubDB.getPitches().add(pitch);
                }
                pitch.setName(pd.getName()); pitch.setActive(pd.isActive());
                var prices = pd.getPitchPrices() != null ? pd.getPitchPrices() :
                    requestDTO.getPitchPrices() == null ? null : requestDTO.getPitchPrices().stream()
                        .filter(x -> java.util.Objects.equals(x.getPitchId(), pd.getId())).toList();
                if (prices != null) {
                    clubDB.getPitchPrices().removeAll(pitch.getPitchPrices());
                    pitch.getPitchPrices().clear();
                    for (var price : prices) {
                        if (price.getTimeStart() == null || price.getTimeEnd() == null || !price.getTimeStart().isBefore(price.getTimeEnd()) || price.getPrice() <= 0)
                            throw new BadRequestException("Bảng giá không hợp lệ");
                        PitchPrice pp = new PitchPrice(); pp.setClub(clubDB); pp.setPitch(pitch);
                        pp.setName(price.getName()); pp.setPrice(price.getPrice());
                        pp.setTimeStart(price.getTimeStart()); pp.setTimeEnd(price.getTimeEnd());
                        pitch.getPitchPrices().add(pp); clubDB.getPitchPrices().add(pp);
                    }
                }
            }
        }

        // 8. Lưu và trả về
        Club updatedClub = clubRepository.save(clubDB);
        return convertToClubResponseDTO(updatedClub);
    }

    @Transactional(readOnly = true)
    public ClubResponseDTO getClubById(long id) throws ResourceNotFoundException {
        Club club = clubRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Club not found with id: " + id));
        if (!club.isActive() || !"APPROVED".equals(club.getApprovalStatus())) {
            throw new ResourceNotFoundException("Club not found with id: " + id);
        }
        return convertToClubResponseDTO(club);
    }

    @Transactional(readOnly = true)
    public ClubResponseDTO getClubByIdForOwner(long id) {
        Club club = clubRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Club not found with id: " + id));
        verifyClubOwnership(club);
        return convertToClubResponseDTO(club);
    }

    @Transactional
    public void deleteClub(long id) throws ResourceNotFoundException {
        Club clubToDelete = clubRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Club not found with id: " + id));

        verifyClubOwnership(clubToDelete);
        clubToDelete.setActive(false);
        clubRepository.save(clubToDelete);
    }

    @Transactional(readOnly = true)
    public ResultPaginationDTO<ClubResponseDTO> fetchAllClubs(Pageable pageable, String name, Boolean active) {
        return fetchAllClubs(pageable, name, active, null, null);
    }

    @Transactional(readOnly = true)
    public ResultPaginationDTO<ClubResponseDTO> fetchAllClubs(
            Pageable pageable, String name, Boolean active, String city, String sport) {
        Specification<Club> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            // Sân chưa duyệt không bao giờ xuất hiện ở trang công khai / tìm kiếm.
            predicates.add(cb.equal(root.get("approvalStatus"), "APPROVED"));
            predicates.add(cb.equal(root.get("active"), active == null ? Boolean.TRUE : active));
            if (name != null && !name.trim().isEmpty()) {
                String pattern = "%" + name.trim().toLowerCase(java.util.Locale.ROOT) + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("name")), pattern),
                        cb.like(cb.lower(root.get("address")), pattern),
                        cb.like(cb.lower(cb.coalesce(root.get("area"), "")), pattern),
                        cb.like(cb.lower(cb.coalesce(root.get("sport"), "")), pattern)
                ));
            }
            if (city != null && !city.trim().isEmpty()) {
                predicates.add(cb.like(cb.lower(cb.coalesce(root.get("city"), "")),
                        "%" + city.trim().toLowerCase(java.util.Locale.ROOT) + "%"));
            }
            if (sport != null && !sport.trim().isEmpty()) {
                predicates.add(cb.like(cb.lower(cb.coalesce(root.get("sport"), "")),
                        "%" + sport.trim().toLowerCase(java.util.Locale.ROOT) + "%"));
            }
            // Đưa Đà Nẵng lên đầu mặc định khi không lọc riêng thành phố.
            if (query != null && Long.class != query.getResultType() && long.class != query.getResultType()) {
                var daNangFirst = cb.selectCase()
                        .when(cb.like(cb.lower(cb.coalesce(root.get("city"), "")), "%đà nẵng%"), 0)
                        .when(cb.like(cb.lower(cb.coalesce(root.get("city"), "")), "%da nang%"), 0)
                        .otherwise(1);
                query.orderBy(cb.asc(daNangFirst), cb.asc(root.get("id")));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };

        Page<Club> pageClub = clubRepository.findAll(spec, pageable);
        List<ClubResponseDTO> clubDTOs = pageClub.getContent().stream()
                .map(this::convertToClubResponseDTO)
                .collect(Collectors.toList());

        ResultPaginationDTO.Meta meta = new ResultPaginationDTO.Meta(
                pageable.getPageNumber() + 1,
                pageable.getPageSize(),
                pageClub.getTotalPages(),
                pageClub.getTotalElements());

        return new ResultPaginationDTO<>(meta, clubDTOs);
    }

    @Transactional(readOnly = true)
    public ResultPaginationDTO<ClubResponseDTO> searchClubs(String keyword, Pageable pageable) {
        return fetchAllClubs(pageable, keyword, true, null, null);
    }

    @Transactional(readOnly = true)
    public ResultPaginationDTO<ClubResponseDTO> fetchClubsByOwner(Pageable pageable) {
        String currentUserEmail = SecurityUtil.getCurrentUserLogin()
                .orElseThrow(() -> new BadRequestException("Không tìm thấy thông tin đăng nhập"));

        Page<Club> pageClub = clubRepository.findByUserEmail(currentUserEmail, pageable);

        List<ClubResponseDTO> listDTO = pageClub.getContent().stream()
                .map(this::convertToClubResponseDTO)
                .collect(Collectors.toList());

        ResultPaginationDTO.Meta meta = new ResultPaginationDTO.Meta(
                pageable.getPageNumber() + 1,
                pageable.getPageSize(),
                pageClub.getTotalPages(),
                pageClub.getTotalElements());

        return new ResultPaginationDTO<>(meta, listDTO);
    }
    @Transactional(readOnly = true)
    public ResultPaginationDTO<ClubResponseDTO> fetchClubsByOwner(Pageable pageable, String name) {
        String email=SecurityUtil.getCurrentUserLogin().orElseThrow(() -> new PermissionException("Chưa đăng nhập"));
        User user=userRepository.findByEmail(email).orElseThrow();
        boolean admin=user.getRole()!=null && "ADMIN".equalsIgnoreCase(user.getRole().getName());
        Specification<Club> spec=(root,q,cb)-> {
            List<Predicate> filters=new ArrayList<>();
            if(!admin) filters.add(cb.equal(root.get("user").get("id"),user.getId()));
            if(name!=null&&!name.isBlank())filters.add(cb.like(cb.lower(root.get("name")),"%"+name.toLowerCase(java.util.Locale.ROOT)+"%"));
            return cb.and(filters.toArray(new Predicate[0]));
        };
        var page=clubRepository.findAll(spec,pageable);
        return new ResultPaginationDTO<>(new ResultPaginationDTO.Meta(page.getNumber()+1,page.getSize(),page.getTotalPages(),page.getTotalElements()),page.getContent().stream().map(this::convertToClubResponseDTO).toList());
    }
}
