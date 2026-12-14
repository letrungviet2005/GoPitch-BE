package com.gopitch.GoPitch.repository;
import com.gopitch.GoPitch.domain.PaymentOrder;
import org.springframework.data.jpa.repository.*;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.List;
public interface PaymentOrderRepository extends JpaRepository<PaymentOrder,Long> {
    List<PaymentOrder> findByState(String state);
    List<PaymentOrder> findByStateAndClubUserId(String state, Long userId);
    List<PaymentOrder> findByStateAndExpiresAtBefore(String state, Instant cutoff);
    List<PaymentOrder> findByUserIdOrderByCreatedAtDesc(long userId);
    List<PaymentOrder> findAllByOrderByCreatedAtDesc();
    List<PaymentOrder> findByClubUserIdOrderByCreatedAtDesc(Long userId);
    long countByState(String state);
    Optional<PaymentOrder> findByUserIdAndRequestKey(long userId, String requestKey);
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select o from PaymentOrder o where o.id=:id")
    Optional<PaymentOrder> lockById(Long id);
}
