SET NAMES utf8mb4;
START TRANSACTION;
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='tracking:read');
INSERT INTO permission(code,name,parent_id) SELECT 'tracking:read','查看船位与航迹',NULL WHERE @fresh;
SET @tracking=(SELECT id FROM permission WHERE code='tracking:read');
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='tracking:read' WHERE @fresh AND r.code IN ('STAFF','OWNER');
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='tracking:manage');
INSERT INTO permission(code,name,parent_id) SELECT 'tracking:manage','模拟船位与处置告警',@tracking WHERE @fresh;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='tracking:manage' WHERE @fresh AND r.code IN ('STAFF');
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='tracking:publish');
INSERT INTO permission(code,name,parent_id) SELECT 'tracking:publish','发布公共教学围栏',@tracking WHERE @fresh;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='tracking:publish' WHERE @fresh AND r.code IN ('STAFF');
COMMIT;
