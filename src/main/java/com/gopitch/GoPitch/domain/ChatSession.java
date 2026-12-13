package com.gopitch.GoPitch.domain;
import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;
@Entity @Table(name="chat_sessions") @Getter @Setter @NoArgsConstructor
public class ChatSession {
    @Id @Column(length=36) private String id;
    private long userId;
    @Column(name = "guest_session_id", length = 64)
    private String guestSessionId;
    private Instant expiresAt;
    @Lob private String contextJson="{}";
    @Lob private String optionsJson="[]";
    private String selectedId;
}
