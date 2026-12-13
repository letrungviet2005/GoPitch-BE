-- Seed reference data for a FRESH/EMPTY GoPitch database (dev/local only).
-- Safe to run repeatedly: plain INSERTs with NOT EXISTS guards, no DELETE/DROP.
-- Run AFTER Hibernate has created the schema (spring.jpa.hibernate.ddl-auto=update).
--
-- Context: `roles` and `permissions` are populated by operators, not by the
-- application. Without them, POST /api/v1/auth/register fails with
-- "Default USER role missing" and no user can ever hold USER/OWNER/ADMIN.

-- ---------------------------------------------------------------- roles
INSERT INTO roles (name, description, active, created_at, created_by, updated_at, updated_by)
SELECT 'USER', 'Người dùng đặt sân và chatbot', b'1', NOW(6), 'seed', NOW(6), 'seed'
WHERE NOT EXISTS (SELECT 1 FROM roles WHERE name = 'USER');

INSERT INTO roles (name, description, active, created_at, created_by, updated_at, updated_by)
SELECT 'OWNER', 'Chủ sở hữu CLB, quản lý sân và lịch', b'1', NOW(6), 'seed', NOW(6), 'seed'
WHERE NOT EXISTS (SELECT 1 FROM roles WHERE name = 'OWNER');

INSERT INTO roles (name, description, active, created_at, created_by, updated_at, updated_by)
SELECT 'ADMIN', 'Quản trị toàn hệ thống', b'1', NOW(6), 'seed', NOW(6), 'seed'
WHERE NOT EXISTS (SELECT 1 FROM roles WHERE name = 'ADMIN');

-- ------------------------------------------------------------ permissions
-- name is emitted into the JWT authorities list, so keep it stable and unique.
INSERT INTO permissions (name, api_path, method, module, created_at, created_by, updated_at, updated_by)
SELECT p.name, p.api_path, p.method, p.module, NOW(6), 'seed', NOW(6), 'seed'
FROM (
  SELECT 'CLUB_MANAGE'       AS name, '/api/v1/owner/clubs'            AS api_path, 'POST'   AS method, 'Club'  AS module UNION ALL
  SELECT 'CLUB_UPDATE'       AS name, '/api/v1/owner/clubs/{id}'       AS api_path, 'PUT'    AS method, 'Club'  AS module UNION ALL
  SELECT 'CLUB_DELETE'       AS name, '/api/v1/owner/clubs/{id}'       AS api_path, 'DELETE' AS method, 'Club'  AS module UNION ALL
  SELECT 'CALENDAR_GENERATE' AS name, '/api/v1/calendars/generate'    AS api_path, 'POST'   AS method, 'Calendar' AS module UNION ALL
  SELECT 'CALENDAR_TOGGLE'   AS name, '/api/v1/owner/operations/calendars/{id}/active' AS api_path, 'PATCH' AS method, 'Calendar' AS module UNION ALL
  SELECT 'REPORT_VIEW'       AS name, '/api/v1/owner/operations/report' AS api_path, 'GET'   AS method, 'Report' AS module UNION ALL
  SELECT 'AI_PREDICT'        AS name, '/api/v1/ai/predict'             AS api_path, 'POST'   AS method, 'AI'    AS module UNION ALL
  SELECT 'USER_MANAGE'       AS name, '/api/v1/admin/users'            AS api_path, 'GET'    AS method, 'Admin' AS module UNION ALL
  SELECT 'USER_WRITE'        AS name, '/api/v1/admin/users'            AS api_path, 'POST'   AS method, 'Admin' AS module UNION ALL
  SELECT 'ROLE_MANAGE'       AS name, '/api/v1/admin/roles'            AS api_path, 'GET'    AS method, 'Admin' AS module UNION ALL
  SELECT 'PERMISSION_MANAGE' AS name, '/api/v1/admin/permissions'      AS api_path, 'GET'    AS method, 'Admin' AS module UNION ALL
  SELECT 'REVENUE_VIEW'      AS name, '/api/v1/admin/revenue/summary'  AS api_path, 'GET'    AS method, 'Revenue' AS module UNION ALL
  SELECT 'REVENUE_ANALYSIS_VIEW' AS name, '/api/v1/admin/revenue/by-owner' AS api_path, 'GET' AS method, 'Revenue' AS module UNION ALL
  SELECT 'DASHBOARD_VIEW'    AS name, '/api/v1/admin/dashboard/metrics' AS api_path, 'GET'  AS method, 'Admin' AS module
) p
WHERE NOT EXISTS (SELECT 1 FROM permissions e WHERE e.name = p.name);

-- ------------------------------------------------- role -> permission map
-- ADMIN gets everything.
INSERT INTO permission_role (role_id, permission_id)
SELECT r.id, perm.id
FROM roles r CROSS JOIN permissions perm
WHERE r.name = 'ADMIN'
  AND NOT EXISTS (
    SELECT 1 FROM permission_role pr WHERE pr.role_id = r.id AND pr.permission_id = perm.id
  );

-- OWNER gets club/calendar/report/AI predict management.
INSERT INTO permission_role (role_id, permission_id)
SELECT r.id, perm.id
FROM roles r JOIN permissions perm
  ON perm.name IN ('CLUB_MANAGE','CLUB_UPDATE','CLUB_DELETE','CALENDAR_GENERATE','CALENDAR_TOGGLE','REPORT_VIEW','AI_PREDICT')
WHERE r.name = 'OWNER'
  AND NOT EXISTS (
    SELECT 1 FROM permission_role pr WHERE pr.role_id = r.id AND pr.permission_id = perm.id
  );

-- Verification: expected counts are 3 roles and 14 permissions.
SELECT (SELECT COUNT(*) FROM roles) AS roles,
       (SELECT COUNT(*) FROM permissions) AS permissions,
       (SELECT COUNT(*) FROM permission_role) AS permission_role;
