-- V2: Bổ sung metadata 15 hồ sơ sân Đà Nẵng (JSON enrichment) và guestSessionId cho chat_sessions.
CREATE TABLE IF NOT EXISTS clubs (
    id BIGINT AUTO_INCREMENT PRIMARY KEY
);
CREATE TABLE IF NOT EXISTS chat_sessions (
    id VARCHAR(36) PRIMARY KEY
);

ALTER TABLE clubs ADD COLUMN IF NOT EXISTS public_hours_reference VARCHAR(200);
ALTER TABLE clubs ADD COLUMN IF NOT EXISTS public_hours_status VARCHAR(40);
ALTER TABLE clubs ADD COLUMN IF NOT EXISTS hours_source_url VARCHAR(500);
ALTER TABLE clubs ADD COLUMN IF NOT EXISTS gallery_reference_url VARCHAR(500);
ALTER TABLE clubs ADD COLUMN IF NOT EXISTS candidate_photo_url VARCHAR(500);
ALTER TABLE clubs ADD COLUMN IF NOT EXISTS photo_publication_status VARCHAR(50);
ALTER TABLE clubs ADD COLUMN IF NOT EXISTS venue_details_reference VARCHAR(600);
ALTER TABLE clubs ADD COLUMN IF NOT EXISTS booking_setup_status VARCHAR(60);

ALTER TABLE chat_sessions ADD COLUMN IF NOT EXISTS guest_session_id VARCHAR(64);
