SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS penalty_kind (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  port_id BIGINT NOT NULL,
  name VARCHAR(48) NOT NULL,
  vessel_type VARCHAR(64) NOT NULL,
  points INT NOT NULL CHECK(points BETWEEN 1 AND 99),
  valid_from DATE NOT NULL,
  valid_to DATE,
  UNIQUE(port_id,name,vessel_type,valid_from),
  FOREIGN KEY(port_id) REFERENCES port(id),
  CHECK(valid_to IS NULL OR valid_to>valid_from)
);
CREATE TABLE IF NOT EXISTS enforcement_file (
  attachment_id BIGINT PRIMARY KEY,
  content MEDIUMBLOB NOT NULL,
  FOREIGN KEY(attachment_id) REFERENCES attachment(id)
);
CREATE TABLE IF NOT EXISTS violation_source (
  violation_id BIGINT PRIMARY KEY,
  kind_id BIGINT NOT NULL,
  snapshot JSON NOT NULL,
  FOREIGN KEY(violation_id) REFERENCES violation(id),
  FOREIGN KEY(kind_id) REFERENCES penalty_kind(id)
);
START TRANSACTION;
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='enforcement:read');
INSERT INTO permission(code,name,parent_id) SELECT 'enforcement:read','查看违规与整改',NULL WHERE @fresh;
SET @root=(SELECT id FROM permission WHERE code='enforcement:read');
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='enforcement:read' WHERE @fresh AND r.code IN ('STAFF','OWNER');
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='enforcement:manage');
INSERT INTO permission(code,name,parent_id) SELECT 'enforcement:manage','登记违规、记分与复查',@root WHERE @fresh;
SET @root=(SELECT id FROM permission WHERE code='enforcement:read');
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='enforcement:manage' WHERE @fresh AND r.code IN ('STAFF');
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='enforcement:submit');
INSERT INTO permission(code,name,parent_id) SELECT 'enforcement:submit','确认整改与提交材料',@root WHERE @fresh;
SET @root=(SELECT id FROM permission WHERE code='enforcement:read');
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='enforcement:submit' WHERE @fresh AND r.code IN ('OWNER');
INSERT INTO penalty_kind(port_id,name,vessel_type,points,valid_from)
SELECT p.id,'未按规定开启 AIS','*',6,'2020-01-01' FROM port p
WHERE NOT EXISTS(SELECT 1 FROM penalty_kind k WHERE k.port_id=p.id AND k.name='未按规定开启 AIS');
INSERT INTO penalty_kind(port_id,name,vessel_type,points,valid_from)
SELECT p.id,'超核定作业区作业','*',12,'2020-01-01' FROM port p
WHERE NOT EXISTS(SELECT 1 FROM penalty_kind k WHERE k.port_id=p.id AND k.name='超核定作业区作业');
INSERT INTO penalty_kind(port_id,name,vessel_type,points,valid_from)
SELECT p.id,'救生筏超期未检','*',3,'2020-01-01' FROM port p
WHERE NOT EXISTS(SELECT 1 FROM penalty_kind k WHERE k.port_id=p.id AND k.name='救生筏超期未检');
INSERT INTO penalty_kind(port_id,name,vessel_type,points,valid_from)
SELECT p.id,'职务船员配备不足','*',3,'2020-01-01' FROM port p
WHERE NOT EXISTS(SELECT 1 FROM penalty_kind k WHERE k.port_id=p.id AND k.name='职务船员配备不足');
COMMIT;
