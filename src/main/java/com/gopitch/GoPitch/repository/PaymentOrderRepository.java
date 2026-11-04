package com.gopitch.GoPitch.repository;
import com.gopitch.GoPitch.domain.PaymentOrder;
import org.springframework.data.jpa.repository.*;
import jakarta.persistence.LockModeType;
import java.util.Optional;
public interface PaymentOrderRepository extends JpaRepository<PaymentOrder,Long> {
    Optional<PaymentOrder> findByUserIdAndRequestKey(long userId, String requestKey);
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select o from PaymentOrder o where o.id=:id")
    Optional<PaymentOrder> lockById(Long id);
}
