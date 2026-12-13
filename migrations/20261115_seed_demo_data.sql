-- ============================================================================
-- GoPitch — Seed dữ liệu giả (dev/local) — 2026-11-15
-- ============================================================================
-- Mục đích: tạo dữ liệu mẫu đủ để demo/test luồng đặt sân end-to-end
--   (đăng nhập → tìm CLB → chọn lịch → thanh toán → lịch sử → đánh giá),
--   đồng thời có doanh thu theo từng chủ sân cho trang phân tích doanh thu.
--
-- AN TOÀN:
--   * Chỉ INSERT/UPDATE mục tiêu, không DELETE/DROP/TRUNCATE.
--   * Idempotent: chạy lại nhiều lần không nhân bản dữ liệu (NOT EXISTS guard
--     + email unique + order_code unique).
--   * Không sửa `active` của CLB/sân đang có (nhiều CLB/sân cũ đang inactive
--     trong DB dev); thay vào đó tạo CLB/sân MỚI đã active.
--   * Chỉ cập nhật `password` của 4 tài khoản demo nêu dưới (để đăng nhập
--     được với mật khẩu biết trước). Không đụng tới tài khoản khác.
--   * KHÔNG chạy trên DB production.
--
-- THỨ TỰ: chạy SAU khi Hibernate đã tạo schema (ddl-auto=update) và SAU
--   20261114_seed_roles_permissions.sql (cần role USER/OWNER/ADMIN tồn tại).
--
-- TÀI KHOẢN MẪU (mật khẩu: GoPitch@2026 — BCrypt, cùng encoder production):
--   user@gopitch.dev    — người dùng đặt sân (USER)
--   owner@gopitch.dev   — chủ sân quản lý CLB (OWNER)
--   admin@gopitch.dev   — quản trị viên (ADMIN)
--   demo@gopitch.dev    — tài khoản demo bổ sung (USER)
-- ============================================================================

SET @pwd := '$2a$10$PgzstvW/QsUqTpXyYxZrSurqfw0x4HghxEjrT9JSevvsAUSeaH2y2';

-- ------------------------------------------------------------------ users
-- Tạo nếu chưa có; nếu có sẵn thì reset mật khẩu + bật active + gán role
-- để tài khoản demo luôn đăng nhập được.
INSERT INTO users (name, email, password, active, point, streak_count, role_id, created_at, created_by)
SELECT s.name, s.email, @pwd, b'1', s.point, s.streak, r.id, NOW(6), 'seed'
FROM (
  SELECT 'Nguyễn Minh Anh' AS name, 'user@gopitch.dev' AS email, 120 AS point, 5 AS streak, 'USER' AS role UNION ALL
  SELECT 'Trần Quốc Bảo',  'owner@gopitch.dev',  480, 12, 'OWNER' UNION ALL
  SELECT 'Lê Thu Hà',      'admin@gopitch.dev', 900, 30, 'ADMIN' UNION ALL
  SELECT 'Phạm Gia Bảo',   'demo@gopitch.dev',   60,  2, 'USER'
) s
JOIN roles r ON r.name = s.role
WHERE NOT EXISTS (SELECT 1 FROM users u WHERE u.email = s.email);

UPDATE users u
JOIN roles r ON r.name = CASE u.email
  WHEN 'owner@gopitch.dev' THEN 'OWNER'
  WHEN 'admin@gopitch.dev' THEN 'ADMIN'
  ELSE 'USER' END
SET u.password = @pwd, u.active = b'1', u.role_id = r.id, u.updated_at = NOW(6)
WHERE u.email IN ('user@gopitch.dev','owner@gopitch.dev','admin@gopitch.dev','demo@gopitch.dev');

-- ------------------------------------------------------------------ user_info
INSERT INTO user_info (user_id, full_name, phone_number, address, latitude, longitude)
SELECT u.id, u.name, CONCAT('09', LPAD(FLOOR(RAND()*100000000), 8, '0')),
       '123 Nguyễn Huệ, Quận 1, TP.HCM', 10.7769, 106.7009
FROM users u
WHERE u.email IN ('user@gopitch.dev','demo@gopitch.dev')
  AND NOT EXISTS (SELECT 1 FROM user_info ui WHERE ui.user_id = u.id);

-- ------------------------------------------------------------------ clubs
-- Tạo CLB mới (đã active) cho nhiều chủ sân khác nhau để trang phân tích doanh
-- thu theo chủ sân có số liệu. CLB cũ (id 19–21) giữ nguyên.
INSERT INTO clubs (name, description, address, phone_number, image_avatar, active,
                   latitude, longitude, time_start, time_end, user_id, created_at, created_by)
SELECT s.name, s.description, s.address, s.phone, s.avatar, b'1',
       s.lat, s.lng, CAST('06:00:00' AS time), CAST('22:00:00' AS time), u.id, NOW(6), 'seed'
FROM (
  SELECT 'CLB Cầu Lông Quận 7' AS name,
         'Sân cầu lông tiêu chuẩn, mặt sân gọn, khu vực dễ đỗ xe' AS description,
         '88 Lê Văn Viện, Phường 15, Quận 7, TP.HCM' AS address,
         '0901234001' AS phone,
         'https://images.unsplash.com/photo-1626224583764-f87db24ac4ea?w=800' AS avatar,
         10.7290 AS lat, 106.7190 AS lng, 'owner@gopitch.dev' AS owner UNION ALL
  SELECT 'CLB Pickleball Thạch Điền',
         '4 sân Pickleball tiêu chuẩn, sàn chống trơn, ánh sáng tốt',
         '12 Nguyễn Hữu Cảnh, Bình Thạnh, TP.HCM',
         '0901234002',
         'https://images.unsplash.com/photo-1622163642998-1ea32b0bbc67?w=800',
         10.8060, 106.7220, 'demo@gopitch.dev' UNION ALL
  SELECT 'Sân Tennis Ciputra',
         'Sân tennis nhựa 2 sân, có phòng thay đồ và căng tin',
         '15 Điện Biên Phủ, Quận 3, TP.HCM',
         '0901234003',
         'https://images.unsplash.com/photo-1554068865-24cecd4e34b8?w=800',
         10.7760, 106.6860, 'owner@gopitch.dev' UNION ALL
  SELECT 'CLB Bóng Đá Mini Yên Phước',
         'Sân bóng đá 7 người mặt cỏ tự nhiên, đèn chiếu sân ban đêm',
         '40 Lê Đức Thọ, Gò Vấp, TP.HCM',
         '0901234004',
         'https://images.unsplash.com/photo-1579952363873-27f3bade9f55?w=800',
         10.8340, 106.6560, 'demo@gopitch.dev'
) s
JOIN users u ON u.email = s.owner
WHERE NOT EXISTS (SELECT 1 FROM clubs c WHERE c.name = s.name);

-- ------------------------------------------------------------------ pitches
INSERT INTO pitches (name, active, time_start, time_end, club_id, created_at, created_by)
SELECT CONCAT(s.pitch_prefix, ' ', n.seq), b'1',
       CAST('06:00:00' AS time), CAST('22:00:00' AS time), c.id, NOW(6), 'seed'
FROM (
  SELECT 'Sân cầu lông' AS pitch_prefix, 3 AS cnt, 'CLB Cầu Lông Quận 7' AS club UNION ALL
  SELECT 'Sân Pickleball', 4, 'CLB Pickleball Thạch Điền' UNION ALL
  SELECT 'Sân Tennis', 2, 'Sân Tennis Ciputra' UNION ALL
  SELECT 'Sân bóng đá', 2, 'CLB Bóng Đá Mini Yên Phước'
) s
JOIN clubs c ON c.name = s.club
JOIN (
  SELECT 1 AS seq UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4
) n ON n.seq <= s.cnt
WHERE NOT EXISTS (
  SELECT 1 FROM pitches p WHERE p.club_id = c.id AND p.name = CONCAT(s.pitch_prefix, ' ', n.seq)
);

-- ------------------------------------------------------------------ pitch_prices
-- Giá theo khung giờ; khớp với các khung giờ dùng để sinh lịch.
INSERT INTO pitch_prices (name, price, time_start, time_end, club_id, pitch_id, created_at)
SELECT s.slot_name, s.price,
       CAST(s.t_start AS time), CAST(s.t_end AS time), p.club_id, p.id, NOW(6)
FROM (
  SELECT 'Khung giờ sáng'  AS slot_name, 80000.0  AS price, '06:00:00' AS t_start, '12:00:00' AS t_end UNION ALL
  SELECT 'Khung giờ chiều', 120000.0, '12:00:00', '17:00:00' UNION ALL
  SELECT 'Khung giờ tối',  150000.0, '17:00:00', '22:00:00'
) s
JOIN pitches p ON p.name LIKE 'Sân cầu lông%'
WHERE NOT EXISTS (SELECT 1 FROM pitch_prices pp WHERE pp.pitch_id = p.id AND pp.name = s.slot_name);

INSERT INTO pitch_prices (name, price, time_start, time_end, club_id, pitch_id, created_at)
SELECT s.slot_name, s.price,
       CAST(s.t_start AS time), CAST(s.t_end AS time), p.club_id, p.id, NOW(6)
FROM (
  SELECT 'Khung giờ sáng' AS slot_name, 90000.0  AS price, '06:00:00' AS t_start, '12:00:00' AS t_end UNION ALL
  SELECT 'Khung giờ tối',  140000.0, '12:00:00', '22:00:00'
) s
JOIN pitches p ON p.name LIKE 'Sân Pickleball%'
WHERE NOT EXISTS (SELECT 1 FROM pitch_prices pp WHERE pp.pitch_id = p.id AND pp.name = s.slot_name);

INSERT INTO pitch_prices (name, price, time_start, time_end, club_id, pitch_id, created_at)
SELECT 'Khung giờ ban ngày', 180000.0,
       CAST('06:00:00' AS time), CAST('22:00:00' AS time), p.club_id, p.id, NOW(6)
FROM pitches p
WHERE p.name LIKE 'Sân Tennis%'
  AND NOT EXISTS (SELECT 1 FROM pitch_prices pp WHERE pp.pitch_id = p.id AND pp.name = 'Khung giờ ban ngày');

INSERT INTO pitch_prices (name, price, time_start, time_end, club_id, pitch_id, created_at)
SELECT 'Khung giờ chiều tối', 300000.0,
       CAST('14:00:00' AS time), CAST('22:00:00' AS time), p.club_id, p.id, NOW(6)
FROM pitches p
WHERE p.name LIKE 'Sân bóng đá%'
  AND NOT EXISTS (SELECT 1 FROM pitch_prices pp WHERE pp.pitch_id = p.id AND pp.name = 'Khung giờ chiều tối');

-- ------------------------------------------------------------------ extra_services
INSERT INTO extra_services (name, price, unit, club_id)
SELECT s.name, s.price, s.unit, c.id
FROM (
  SELECT 'Thuê vợt' AS name, 20000.0 AS price, 'lượt' AS unit, 'CLB Cầu Lông Quận 7' AS club UNION ALL
  SELECT 'Thuê giày', 35000.0, 'đôi', 'CLB Cầu Lông Quận 7' UNION ALL
  SELECT 'Thuê vợt', 25000.0, 'lượt', 'CLB Pickleball Thạch Điền' UNION ALL
  SELECT 'Bóng mới', 40000.0, 'quả', 'CLB Bóng Đá Mini Yên Phước'
) s
JOIN clubs c ON c.name = s.club
WHERE NOT EXISTS (
  SELECT 1 FROM extra_services es WHERE es.club_id = c.id AND es.name = s.name
);

-- ------------------------------------------------------------------ image_clubs
INSERT INTO image_clubs (image_url, club_id)
SELECT s.img, c.id
FROM (
  SELECT 'https://images.unsplash.com/photo-1626224583764-f87db24ac4ea?w=1200' AS img, 'CLB Cầu Lông Quận 7' AS club UNION ALL
  SELECT 'https://images.unsplash.com/photo-1622277457466-62c75fcf7ed7?w=1200', 'CLB Cầu Lông Quận 7' UNION ALL
  SELECT 'https://images.unsplash.com/photo-1622163642998-1ea32b0bbc67?w=1200', 'CLB Pickleball Thạch Điền' UNION ALL
  SELECT 'https://images.unsplash.com/photo-1554068865-24cecd4e34b8?w=1200', 'Sân Tennis Ciputra' UNION ALL
  SELECT 'https://images.unsplash.com/photo-1579952363873-27f3bade9f55?w=1200', 'CLB Bóng Đá Mini Yên Phước'
) s
JOIN clubs c ON c.name = s.club
WHERE NOT EXISTS (
  SELECT 1 FROM image_clubs ic WHERE ic.club_id = c.id AND ic.image_url = s.img
);

-- ------------------------------------------------------------------ comments
INSERT INTO comments (content, rate, created_at, user_id, club_id)
SELECT s.content, s.rate, NOW(6), u.id, c.id
FROM (
  SELECT 'Sân đẹp, mặt sân chuẩn, đặt nhiều lần rồi.' AS content, 5 AS rate, 'user@gopitch.dev' AS reviewer, 'CLB Cầu Lông Quận 7' AS club UNION ALL
  SELECT 'Giá hợp lý so với khu vực, nhân viên thân thiện.', 4, 'demo@gopitch.dev', 'CLB Cầu Lông Quận 7' UNION ALL
  SELECT 'Sân mới, sạch, có cửa hàng nước.', 5, 'user@gopitch.dev', 'CLB Pickleball Thạch Điền' UNION ALL
  SELECT 'Ánh sáng ban đêm tốt, đặt khung tối rất ổn.', 5, 'demo@gopitch.dev', 'CLB Pickleball Thạch Điền' UNION ALL
  SELECT 'Mặt sân cứng, dùng giày ên chân.', 4, 'user@gopitch.dev', 'Sân Tennis Ciputra' UNION ALL
  SELECT 'Sân cỏ tự nhiên, đá bóng rất thích.', 5, 'demo@gopitch.dev', 'CLB Bóng Đá Mini Yên Phước'
) s
JOIN users u ON u.email = s.reviewer
JOIN clubs c ON c.name = s.club
WHERE NOT EXISTS (
  SELECT 1 FROM comments cm WHERE cm.club_id = c.id AND cm.user_id = u.id AND cm.content = s.content
);

-- ------------------------------------------------------------------ calendars
-- Sinh lịch 60 phút cho 14 ngày tới theo khung giá của từng sân.
-- `active = 1` và chưa có `placed` nghĩa là slot còn trống, đặt sân được.
SET @today := CURDATE();

INSERT INTO calendars (active, price, start_time, end_time, pitch_id, created_by)
WITH RECURSIVE days AS (
  SELECT 0 AS d
  UNION ALL SELECT d + 1 FROM days WHERE d + 1 < 14
),
slots AS (
  SELECT 0 AS h UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL
  SELECT 4 UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL
  SELECT 8 UNION ALL SELECT 9 UNION ALL SELECT 10 UNION ALL SELECT 11 UNION ALL
  SELECT 12 UNION ALL SELECT 13 UNION ALL SELECT 14 UNION ALL SELECT 15 UNION ALL
  SELECT 16 UNION ALL SELECT 17 UNION ALL SELECT 18 UNION ALL SELECT 19 UNION ALL
  SELECT 20 UNION ALL SELECT 21
)
SELECT b'1', pp.price,
       TIMESTAMPADD(HOUR, slots.h, DATE_ADD(@today, INTERVAL days.d DAY)),
       TIMESTAMPADD(HOUR, slots.h + 1, DATE_ADD(@today, INTERVAL days.d DAY)),
       p.id, 'seed'
FROM days
CROSS JOIN slots
JOIN pitches p ON p.active = b'1'
JOIN pitch_prices pp ON pp.pitch_id = p.id
WHERE TIME(TIMESTAMPADD(HOUR, slots.h, DATE_ADD(@today, INTERVAL days.d DAY))) >= pp.time_start
  AND TIME(TIMESTAMPADD(HOUR, slots.h + 1, DATE_ADD(@today, INTERVAL days.d DAY))) <= pp.time_end
  AND NOT EXISTS (
    SELECT 1 FROM calendars c
    WHERE c.pitch_id = p.id
      AND c.start_time = TIMESTAMPADD(HOUR, slots.h, DATE_ADD(@today, INTERVAL days.d DAY))
  );

-- ------------------------------------------------------------------ bills (doanh thu mẫu)
-- Hóa đơn đã thanh toán trong 30 ngày qua, rải rác cho nhiều chủ sân để
-- trang "Phân tích doanh thu" có số liệu.
-- Dải order_code 950001+ được chọn vì DB dev đã dùng 900001–903557;
-- order_code có UNIQUE nên chạy lại script không nhân bản dữ liệu.
INSERT INTO bills (status, created_at, price, order_code, user_id, club_id)
SELECT b'1',
       DATE_FORMAT(DATE_SUB(NOW(), INTERVAL b.days_ago DAY), '%Y-%m-%d'),
       b.price, 950000 + b.seq, u.id, c.id
FROM (
  SELECT 1 AS seq,  1 AS days_ago, 150000.0 AS price, 'CLB Cầu Lông Quận 7' AS club, 'user@gopitch.dev' AS buyer UNION ALL
  SELECT 2,  2, 240000.0, 'CLB Cầu Lông Quận 7', 'demo@gopitch.dev' UNION ALL
  SELECT 3,  3, 90000.0,  'CLB Pickleball Thạch Điền', 'user@gopitch.dev' UNION ALL
  SELECT 4,  5, 180000.0, 'Sân Tennis Ciputra', 'demo@gopitch.dev' UNION ALL
  SELECT 5,  7, 300000.0, 'CLB Bóng Đá Mini Yên Phước', 'user@gopitch.dev' UNION ALL
  SELECT 6,  9, 150000.0, 'CLB Cầu Lông Quận 7', 'demo@gopitch.dev' UNION ALL
  SELECT 7,  12, 120000.0, 'CLB Pickleball Thạch Điền', 'user@gopitch.dev' UNION ALL
  SELECT 8,  15, 900000.0, 'CLB Bóng Đá Mini Yên Phước', 'demo@gopitch.dev' UNION ALL
  SELECT 9,  18, 240000.0, 'Sân Tennis Ciputra', 'user@gopitch.dev' UNION ALL
  SELECT 10, 22, 150000.0, 'CLB Cầu Lông Quận 7', 'demo@gopitch.dev' UNION ALL
  SELECT 11, 25, 90000.0,  'CLB Pickleball Thạch Điền', 'demo@gopitch.dev' UNION ALL
  SELECT 12, 28, 120000.0, 'Sân Tennis Ciputra', 'user@gopitch.dev'
) b
JOIN clubs c ON c.name = b.club
JOIN users u ON u.email = b.buyer
WHERE NOT EXISTS (SELECT 1 FROM bills bl WHERE bl.order_code = 950000 + b.seq);

-- ------------------------------------------------------------------ verification
SELECT 'users'       AS entity, COUNT(*) AS total FROM users
UNION ALL SELECT 'clubs',        COUNT(*) FROM clubs
UNION ALL SELECT 'pitches',      COUNT(*) FROM pitches
UNION ALL SELECT 'pitch_prices', COUNT(*) FROM pitch_prices
UNION ALL SELECT 'calendars',    COUNT(*) FROM calendars
UNION ALL SELECT 'bills',        COUNT(*) FROM bills
UNION ALL SELECT 'comments',     COUNT(*) FROM comments;
