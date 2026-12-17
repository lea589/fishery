SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS weather_scope (
  weather_id BIGINT PRIMARY KEY,
  port_id BIGINT NOT NULL,
  issuer_id BIGINT NOT NULL,
  released_at DATETIME(3),
  FOREIGN KEY(weather_id) REFERENCES weather(id),
  FOREIGN KEY(port_id) REFERENCES port(id),
  FOREIGN KEY(issuer_id) REFERENCES account(id)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS incident_scope (
  incident_id BIGINT PRIMARY KEY,
  port_id BIGINT NOT NULL,
  location_text VARCHAR(160) NOT NULL,
  FOREIGN KEY(incident_id) REFERENCES incident(id),
  FOREIGN KEY(port_id) REFERENCES port(id)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS incident_document (
  attachment_id BIGINT PRIMARY KEY,
  content MEDIUMBLOB NOT NULL,
  FOREIGN KEY(attachment_id) REFERENCES attachment(id)
) ENGINE=InnoDB;
START TRANSACTION;
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='emergency:manage');
INSERT INTO permission(code,name) SELECT 'emergency:manage','气象预警与应急处置' WHERE @fresh;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='emergency:manage' WHERE @fresh AND r.code='STAFF';
COMMIT;
