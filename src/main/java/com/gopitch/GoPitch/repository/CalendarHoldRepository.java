package com.gopitch.GoPitch.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.gopitch.GoPitch.domain.CalendarHold;

public interface CalendarHoldRepository extends JpaRepository<CalendarHold, Long> {
    Optional<CalendarHold> findByCalendarId(Long calendarId);

    List<CalendarHold> findByCalendarIdIn(List<Long> calendarIds);

    List<CalendarHold> findByOrderId(Long orderId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from CalendarHold h where h.orderId = :orderId")
    int deleteByOrderId(Long orderId);
}
