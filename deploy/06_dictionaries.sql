-- 在目标库运行。保留已有代码、名称、顺序和启停状态。
SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS dict_type (
  code VARCHAR(48) NOT NULL PRIMARY KEY,
  name VARCHAR(64) NOT NULL UNIQUE,
  sort_order INT NOT NULL DEFAULT 0,
  enabled BOOLEAN NOT NULL DEFAULT TRUE,
  builtin BOOLEAN NOT NULL DEFAULT FALSE,
  version INT NOT NULL DEFAULT 0
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TABLE IF NOT EXISTS dict_item (
  type_code VARCHAR(48) NOT NULL,
  code VARCHAR(48) NOT NULL,
  name VARCHAR(80) NOT NULL,
  sort_order INT NOT NULL DEFAULT 0,
  enabled BOOLEAN NOT NULL DEFAULT TRUE,
  builtin BOOLEAN NOT NULL DEFAULT FALSE,
  version INT NOT NULL DEFAULT 0,
  PRIMARY KEY(type_code,code),
  UNIQUE(type_code,name),
  FOREIGN KEY(type_code) REFERENCES dict_type(code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
START TRANSACTION;
INSERT INTO dict_type(code,name,sort_order,builtin) VALUES
('VESSEL_STATUS','档案状态',10,TRUE),
('VESSEL_TYPE','渔船类型',20,TRUE),
('OPERATION_TYPE','作业方式',30,TRUE),
('CERTIFICATE_KIND','证照类型',40,TRUE)
ON DUPLICATE KEY UPDATE code=dict_type.code;
INSERT INTO dict_item(type_code,code,name,sort_order,builtin) VALUES
('VESSEL_STATUS','ACTIVE','在册',10,TRUE),
('VESSEL_STATUS','PENDING','待核验',20,TRUE),
('VESSEL_STATUS','INACTIVE','停用',30,TRUE),
('VESSEL_STATUS','CANCELLED','注销',40,TRUE),
('VESSEL_TYPE','机动渔船','机动渔船',10,TRUE),
('OPERATION_TYPE','围网','围网',10,TRUE),
('OPERATION_TYPE','刺网','刺网',20,TRUE),
('OPERATION_TYPE','拖网','拖网',30,TRUE),
('OPERATION_TYPE','钓具','钓具',40,TRUE),
('CERTIFICATE_KIND','REGISTRATION','登记证书',10,TRUE),
('CERTIFICATE_KIND','INSPECTION','检验证书',20,TRUE),
('CERTIFICATE_KIND','FISHING','捕捞许可证',30,TRUE),
('CERTIFICATE_KIND','COMPETENCY','适任证书',40,TRUE),
('CERTIFICATE_KIND','INSURANCE','保险凭证',50,TRUE)
ON DUPLICATE KEY UPDATE code=dict_item.code;

INSERT INTO permission(code,name) VALUES ('dict:read','查看数据字典')
ON DUPLICATE KEY UPDATE code=permission.code;
SET @dict_parent=(SELECT id FROM permission WHERE code='dict:read');
INSERT INTO permission(code,name,parent_id) VALUES ('dict:write','维护数据字典',@dict_parent)
ON DUPLICATE KEY UPDATE parent_id=@dict_parent;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r CROSS JOIN permission p
WHERE r.code='ADMIN' AND p.code IN ('dict:read','dict:write')
AND NOT EXISTS(SELECT 1 FROM role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id);
COMMIT;
