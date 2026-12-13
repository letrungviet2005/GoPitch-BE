package com.gopitch.GoPitch.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import com.gopitch.GoPitch.domain.Bill;
import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface BillRepository extends JpaRepository<Bill, Long> {
    interface RevenueSummaryProjection {
        Double getTotal();
        Long getCount();
        Long getPaidCount();
    }

    @Query("SELECT " +
            "COALESCE(SUM(CASE WHEN b.status = true THEN b.price ELSE 0.0 END), 0.0) as total, " +
            "COUNT(b) as count, " +
            "COALESCE(SUM(CASE WHEN b.status = true THEN 1L ELSE 0L END), 0L) as paidCount " +
            "FROM Bill b")
    RevenueSummaryProjection getRevenueSummary();

    @Query("SELECT b FROM Bill b JOIN FETCH b.club c JOIN FETCH c.user WHERE b.createdAt >= :from AND b.createdAt < :nextDay ORDER BY b.id DESC")
    List<Bill> findForAdminReport(@Param("from") LocalDateTime from, @Param("nextDay") LocalDateTime nextDay);

    @Query("SELECT b FROM Bill b JOIN FETCH b.club c JOIN FETCH c.user WHERE c.user.id = :ownerId AND b.createdAt >= :from AND b.createdAt < :nextDay ORDER BY b.id DESC")
    List<Bill> findForOwnerReport(@Param("ownerId") Long ownerId, @Param("from") LocalDateTime from,
                                @Param("nextDay") LocalDateTime nextDay);

    List<Bill> findByUserEmailOrderByCreatedAtDesc(String email);

    Page<Bill> findByUserEmailOrderByCreatedAtDesc(String email, Pageable pageable);

    boolean existsByOrderCode(Long orderCode);
}
