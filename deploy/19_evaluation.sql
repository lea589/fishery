SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS evaluation_run (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  owner_id BIGINT NOT NULL,
  active_owner BIGINT NULL UNIQUE,
  title VARCHAR(96) NOT NULL,
  region VARCHAR(48) NOT NULL,
  status VARCHAR(24) NOT NULL,
  total INT NOT NULL,
  dataset JSON NOT NULL,
  config JSON NOT NULL,
  error_text VARCHAR(200) NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  FOREIGN KEY (owner_id) REFERENCES account(id),
  KEY (owner_id,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS evaluation_item (
  run_id BIGINT NOT NULL,
  seq INT NOT NULL,
  result_json JSON NOT NULL,
  PRIMARY KEY(run_id,seq),
  FOREIGN KEY (run_id) REFERENCES evaluation_run(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

START TRANSACTION;
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='knowledge:evaluate');
INSERT INTO permission(code,name,parent_id) SELECT 'knowledge:evaluate','法规检索评测',NULL WHERE @fresh;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='knowledge:evaluate'
WHERE @fresh AND r.code IN ('ADMIN','STAFF');
COMMIT;
