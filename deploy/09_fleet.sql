SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS equipment_document (
    attachment_id BIGINT PRIMARY KEY,
    content MEDIUMBLOB NOT NULL,
    FOREIGN KEY(attachment_id) REFERENCES attachment(id)
) ENGINE=InnoDB;
START TRANSACTION;
INSERT INTO dict_item(type_code,code,name,sort_order,builtin)
SELECT 'VESSEL_TYPE','非机动渔船','非机动渔船',20,TRUE
WHERE NOT EXISTS(SELECT 1 FROM dict_item WHERE type_code='VESSEL_TYPE' AND (code='非机动渔船' OR name='非机动渔船'));
SET @parent=(SELECT id FROM permission WHERE code='fleet:detail');
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='fleet:create');
INSERT INTO permission(code,name,parent_id) SELECT 'fleet:create','新增渔船',@parent WHERE @fresh AND @parent IS NOT NULL;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN role_permission rp ON rp.role_id=r.id AND rp.permission_id=@parent
JOIN permission p ON p.code='fleet:create' WHERE @fresh AND r.code='STAFF';
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='fleet:edit');
INSERT INTO permission(code,name,parent_id) SELECT 'fleet:edit','编辑渔船',@parent WHERE @fresh AND @parent IS NOT NULL;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN role_permission rp ON rp.role_id=r.id AND rp.permission_id=@parent
JOIN permission p ON p.code='fleet:edit' WHERE @fresh AND r.code='STAFF';
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='fleet:verify');
INSERT INTO permission(code,name,parent_id) SELECT 'fleet:verify','核验与变更船舶状态',@parent WHERE @fresh AND @parent IS NOT NULL;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN role_permission rp ON rp.role_id=r.id AND rp.permission_id=@parent
JOIN permission p ON p.code='fleet:verify' WHERE @fresh AND r.code='STAFF';
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='fleet:transfer');
INSERT INTO permission(code,name,parent_id) SELECT 'fleet:transfer','转移监管港',@parent WHERE @fresh AND @parent IS NOT NULL;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN role_permission rp ON rp.role_id=r.id AND rp.permission_id=@parent
JOIN permission p ON p.code='fleet:transfer' WHERE @fresh AND r.code='STAFF';
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='fleet:equipment');
INSERT INTO permission(code,name,parent_id) SELECT 'fleet:equipment','维护设备',@parent WHERE @fresh AND @parent IS NOT NULL;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN role_permission rp ON rp.role_id=r.id AND rp.permission_id=@parent
JOIN permission p ON p.code='fleet:equipment' WHERE @fresh AND r.code='STAFF';
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='fleet:delegate');
INSERT INTO permission(code,name,parent_id) SELECT 'fleet:delegate','管理代办授权',@parent WHERE @fresh AND @parent IS NOT NULL;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN role_permission rp ON rp.role_id=r.id AND rp.permission_id=@parent
JOIN permission p ON p.code='fleet:delegate' WHERE @fresh AND r.code='STAFF';
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='fleet:export');
INSERT INTO permission(code,name,parent_id) SELECT 'fleet:export','导出渔船档案',@parent WHERE @fresh AND @parent IS NOT NULL;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN role_permission rp ON rp.role_id=r.id AND rp.permission_id=@parent
JOIN permission p ON p.code='fleet:export' WHERE @fresh AND r.code='STAFF';
COMMIT;
