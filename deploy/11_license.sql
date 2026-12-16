SET NAMES utf8mb4;
START TRANSACTION;
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='license:read');
INSERT INTO permission(code,name,parent_id) SELECT 'license:read','查阅证照台账',NULL WHERE @fresh;
SET @license_read=(SELECT id FROM permission WHERE code='license:read');
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='license:read' WHERE @fresh AND r.code='STAFF';
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='license:write');
INSERT INTO permission(code,name,parent_id) SELECT 'license:write','录入与换证',@license_read WHERE @fresh;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='license:write' WHERE @fresh AND r.code='STAFF';
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='license:verify');
INSERT INTO permission(code,name,parent_id) SELECT 'license:verify','核验与撤销证照',@license_read WHERE @fresh;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='license:verify' WHERE @fresh AND r.code='STAFF';
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='license:file');
INSERT INTO permission(code,name,parent_id) SELECT 'license:file','下载证照原件',@license_read WHERE @fresh;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='license:file' WHERE @fresh AND r.code='STAFF';
COMMIT;
