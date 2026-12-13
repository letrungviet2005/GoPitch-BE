package com.gopitch.GoPitch.controller.client;

import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import com.gopitch.GoPitch.domain.response.ResultPaginationDTO;
import com.gopitch.GoPitch.domain.response.club.ClubResponseDTO;
import com.gopitch.GoPitch.service.ClubService;
import com.gopitch.GoPitch.util.annotation.ApiMessage;
import com.gopitch.GoPitch.util.error.ResourceNotFoundException;

@RestController("clientClubController")
@RequestMapping("/api/v1/clubs")
public class ClubController {

    private final ClubService clubService;

    public ClubController(ClubService clubService) {
        this.clubService = clubService;
    }

    @GetMapping("/{id}")
    @ApiMessage("Fetch a club by its ID")
    public ResponseEntity<ClubResponseDTO> getClubById(@PathVariable long id) throws ResourceNotFoundException {
        ClubResponseDTO club = clubService.getClubById(id);
        if (club == null) {
            throw new ResourceNotFoundException("Club not found with ID: " + id);
        }
        return ResponseEntity.ok(club);
    }

    @GetMapping
    @ApiMessage("Fetch all clubs with pagination and filtering")
    public ResponseEntity<ResultPaginationDTO<ClubResponseDTO>> getAllClubs(
            @PageableDefault(size = 9, page = 0) Pageable pageable,
            @RequestParam(name = "name", required = false) String name,
            @RequestParam(name = "active", required = false) Boolean active,
            @RequestParam(name = "city", required = false) String city,
            @RequestParam(name = "sport", required = false) String sport) {
        ResultPaginationDTO<ClubResponseDTO> result = clubService.fetchAllClubs(pageable, name, active, city, sport);
        return ResponseEntity.ok(result);
    }

    @GetMapping("/search")
    @ApiMessage("Search clubs by keyword, city and sport")
    public ResponseEntity<ResultPaginationDTO<ClubResponseDTO>> searchClubs(
            @PageableDefault(size = 9, page = 0) Pageable pageable,
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "city", required = false) String city,
            @RequestParam(name = "sport", required = false) String sport) {
        ResultPaginationDTO<ClubResponseDTO> result = clubService.fetchAllClubs(pageable, keyword, true, city, sport);
        return ResponseEntity.ok(result);
    }
}
