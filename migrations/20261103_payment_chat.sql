-- Run manually against a BACKED-UP development/staging MySQL 8 database first.
-- Additive only; no DROP, DELETE, or update to existing booking history.
-- Hibernate field naming uses snake_case. Check SHOW CREATE TABLE on your DB.
CREATE TABLE IF NOT EXISTS payment_orders (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  request_key VARCHAR(80) NOT NULL,
  user_id BIGINT NOT NULL,
  club_id BIGINT NOT NULL,
  calendar_ids VARCHAR(2000) NOT NULL,
  amount BIGINT NOT NULL,
  state VARCHAR(255) NOT NULL,
  checkout_url VARCHAR(2000),
  created_at DATETIME(6),
  expires_at DATETIME(6),
  bill_id BIGINT,
  CONSTRAINT uq_payment_user_key UNIQUE(user_id, request_key),
  CONSTRAINT fk_payment_user FOREIGN KEY(user_id) REFERENCES users(id),
  CONSTRAINT fk_payment_club FOREIGN KEY(club_id) REFERENCES clubs(id)
);
CREATE TABLE IF NOT EXISTS chat_sessions (
  id VARCHAR(36) NOT NULL PRIMARY KEY,
  user_id BIGINT NOT NULL,
  expires_at DATETIME(6),
  context_json LONGTEXT,
  options_json LONGTEXT,
  selected_id VARCHAR(255)
);
-- Existing bills already use order_code. New order IDs must be above all historical
-- provider order codes; otherwise a callback could reference the wrong generation.
SET @next_order = GREATEST(
  COALESCE((SELECT MAX(order_code)+1 FROM bills),1),
  COALESCE((SELECT MAX(id)+1 FROM payment_orders),1),
  FLOOR(UNIX_TIMESTAMP(CURRENT_TIMESTAMP(3))*1000)
);
SET @ddl = CONCAT('ALTER TABLE payment_orders AUTO_INCREMENT = ', @next_order);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
-- Preflight: investigate any duplicates; do NOT remove history automatically.
SELECT pitch_id,start_time,COUNT(*) AS duplicates
FROM calendars GROUP BY pitch_id,start_time HAVING COUNT(*)>1;
SELECT calendar_id,COUNT(*) AS active_bookings
FROM placed WHERE status=1 GROUP BY calendar_id HAVING COUNT(*)>1;
