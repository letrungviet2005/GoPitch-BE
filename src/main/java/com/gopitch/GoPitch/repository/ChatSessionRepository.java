package com.gopitch.GoPitch.repository;
import com.gopitch.GoPitch.domain.ChatSession;
import org.springframework.data.jpa.repository.*;
import java.util.Optional;
public interface ChatSessionRepository extends JpaRepository<ChatSession,String> {
    @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from ChatSession s where s.id=:id and s.userId=:userId")
    Optional<ChatSession> lockOwned(String id,long userId);
}
