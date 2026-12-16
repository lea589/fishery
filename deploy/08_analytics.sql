-- 默认授予监管员一次。重复执行保留管理员后续调整。
SET NAMES utf8mb4;
START TRANSACTION;
SET @new_dashboard = NOT EXISTS(SELECT 1 FROM permission WHERE code='analytics:read');
INSERT INTO permission(code,name)
SELECT 'analytics:read','查看监管统计与明细' WHERE @new_dashboard;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r CROSS JOIN permission p
WHERE @new_dashboard AND r.code='STAFF' AND p.code='analytics:read';
COMMIT;
