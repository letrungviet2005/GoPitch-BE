package com.gopitch.GoPitch.repository;

import java.util.List;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import com.gopitch.GoPitch.domain.PitchModelAsset;

public interface PitchModelAssetRepository extends JpaRepository<PitchModelAsset, Long> {
    @EntityGraph(attributePaths = { "club", "club.user", "pitch" })
    List<PitchModelAsset> findByClubIdOrderByVersionNumberDesc(Long clubId);

    @EntityGraph(attributePaths = { "club", "pitch" })
    List<PitchModelAsset> findByClubIdAndStatusOrderByVersionNumberDesc(Long clubId, String status);

    @EntityGraph(attributePaths = { "club", "club.user", "pitch" })
    java.util.Optional<PitchModelAsset> findWithClubById(Long id);
}
