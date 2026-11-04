package com.gopitch.GoPitch.repository;

import org.springframework.stereotype.Repository;
import org.springframework.data.jpa.repository.JpaRepository;
import com.gopitch.GoPitch.domain.Pitch;
import com.gopitch.GoPitch.domain.Club;
import java.time.LocalTime;
import java.util.List;

@Repository
public interface PitchRepository extends JpaRepository<Pitch, Long> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select p from Pitch p where p.id=:id")
    java.util.Optional<Pitch> lockById(Long id);

    List<Pitch> findByClub(Club club);

    boolean existsByTimeStartBeforeAndTimeEndAfter(LocalTime startTime, LocalTime endTime);

}
