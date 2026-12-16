SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS crew_register (
  crew_id BIGINT PRIMARY KEY,
  port_id BIGINT NOT NULL,
  FOREIGN KEY(crew_id) REFERENCES crew(id),
  FOREIGN KEY(port_id) REFERENCES port(id)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS crew_document (
  attachment_id BIGINT PRIMARY KEY,
  content MEDIUMBLOB NOT NULL,
  FOREIGN KEY(attachment_id) REFERENCES attachment(id)
) ENGINE=InnoDB;
START TRANSACTION;
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='crew:read');
INSERT INTO permission(code,name,parent_id) SELECT 'crew:read','查阅船员档案',NULL WHERE @fresh;
SET @crew_read=(SELECT id FROM permission WHERE code='crew:read');
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='crew:read'
WHERE @fresh AND r.code='STAFF';
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='crew:write');
INSERT INTO permission(code,name,parent_id) SELECT 'crew:write','维护船员档案',@crew_read WHERE @fresh;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='crew:write'
WHERE @fresh AND r.code='STAFF';
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='crew:assign');
INSERT INTO permission(code,name,parent_id) SELECT 'crew:assign','上船与下船',@crew_read WHERE @fresh;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='crew:assign'
WHERE @fresh AND r.code='STAFF';
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='crew:certify');
INSERT INTO permission(code,name,parent_id) SELECT 'crew:certify','核验船员证照',@crew_read WHERE @fresh;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='crew:certify'
WHERE @fresh AND r.code='STAFF';
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='crew:export');
INSERT INTO permission(code,name,parent_id) SELECT 'crew:export','导出脱敏船员列表',@crew_read WHERE @fresh;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='crew:export'
WHERE @fresh AND r.code='STAFF';
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='crew:sensitive');
INSERT INTO permission(code,name,parent_id) SELECT 'crew:sensitive','查看船员完整联系方式和证件',@crew_read WHERE @fresh;
COMMIT;
