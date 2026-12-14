-- V3: Bổ sung trường VietQR / PayOS cho bảng payment_orders.
CREATE TABLE IF NOT EXISTS payment_orders (
    id BIGINT AUTO_INCREMENT PRIMARY KEY
);

ALTER TABLE payment_orders ADD COLUMN IF NOT EXISTS qr_code VARCHAR(2000);
ALTER TABLE payment_orders ADD COLUMN IF NOT EXISTS account_name VARCHAR(200);
ALTER TABLE payment_orders ADD COLUMN IF NOT EXISTS account_number VARCHAR(64);
ALTER TABLE payment_orders ADD COLUMN IF NOT EXISTS bin VARCHAR(32);
ALTER TABLE payment_orders ADD COLUMN IF NOT EXISTS payment_link_id VARCHAR(120);
