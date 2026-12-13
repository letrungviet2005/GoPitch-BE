-- V1: Booking slot holds, password reset tokens, and performance indexes
-- Compatible with H2 (MODE=MySQL) and MySQL 8.0+.

CREATE TABLE IF NOT EXISTS calendar_holds (
    id BIGINT NOT NULL AUTO_INCREMENT,
    calendar_id BIGINT NOT NULL,
    order_id BIGINT NOT NULL,
    expires_at TIMESTAMP NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_calendar_holds_calendar UNIQUE (calendar_id)
);

CREATE INDEX idx_calendar_holds_expires_at ON calendar_holds (expires_at);
CREATE INDEX idx_calendar_holds_order_id ON calendar_holds (order_id);

CREATE TABLE IF NOT EXISTS password_reset_tokens (
    id BIGINT NOT NULL AUTO_INCREMENT,
    token VARCHAR(120) NOT NULL,
    user_id BIGINT NOT NULL,
    expires_at TIMESTAMP NOT NULL,
    used BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (id),
    CONSTRAINT uk_password_reset_token UNIQUE (token)
);

CREATE INDEX idx_password_reset_user ON password_reset_tokens (user_id);
