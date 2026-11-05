package com.gopitch.GoPitch.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import com.gopitch.GoPitch.domain.Bill;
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

    @Query("SELECT b FROM Bill b WHERE b.createdAt >= :fromStr AND b.createdAt < :nextDayStr ORDER BY b.id DESC")
    List<Bill> findForAdminReport(@Param("fromStr") String fromStr, @Param("nextDayStr") String nextDayStr);

    @Query("SELECT b FROM Bill b WHERE b.club.user.id = :ownerId AND b.createdAt >= :fromStr AND b.createdAt < :nextDayStr ORDER BY b.id DESC")
    List<Bill> findForOwnerReport(@Param("ownerId") Long ownerId, @Param("fromStr") String fromStr,
                                @Param("nextDayStr") String nextDayStr);

    List<Bill> findByUserEmailOrderByCreatedAtDesc(String email);

    boolean existsByOrderCode(Long orderCode);
}
