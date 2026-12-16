SET NAMES utf8mb4;
START TRANSACTION;
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='voyage:read');
INSERT INTO permission(code,name,parent_id) SELECT 'voyage:read','查看出海报备',NULL WHERE @fresh;
SET @voyage=(SELECT id FROM permission WHERE code='voyage:read');
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='voyage:read' WHERE @fresh AND r.code IN ('STAFF','OWNER');
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='voyage:apply');
INSERT INTO permission(code,name,parent_id) SELECT 'voyage:apply','报备、撤回与回港申报',@voyage WHERE @fresh;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='voyage:apply' WHERE @fresh AND r.code IN ('OWNER');
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='voyage:approve');
INSERT INTO permission(code,name,parent_id) SELECT 'voyage:approve','复核、审批与出港确认',@voyage WHERE @fresh;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='voyage:approve' WHERE @fresh AND r.code IN ('STAFF');
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='voyage:close');
INSERT INTO permission(code,name,parent_id) SELECT 'voyage:close','回港核销与退回',@voyage WHERE @fresh;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='voyage:close' WHERE @fresh AND r.code IN ('STAFF');
COMMIT;
