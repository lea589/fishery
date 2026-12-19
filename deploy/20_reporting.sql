-- 01_schema 已包含 export_job 和 quarter_report。保留历史任务及管理员后续撤权。
SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS report_document (
  attachment_id BIGINT PRIMARY KEY,
  content LONGBLOB NOT NULL,
  FOREIGN KEY(attachment_id) REFERENCES attachment(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

START TRANSACTION;
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='report:export');
INSERT INTO permission(code,name,parent_id)
SELECT 'report:export','导出台账与查看季报',id FROM permission WHERE code='analytics:read' AND @fresh;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='report:export' WHERE @fresh AND r.code='STAFF';
SET @recalc=NOT EXISTS(SELECT 1 FROM permission WHERE code='report:revise');
INSERT INTO permission(code,name,parent_id)
SELECT 'report:revise','生成与修订季报',id FROM permission WHERE code='report:export' AND @recalc;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='report:revise' WHERE @recalc AND r.code='STAFF';
COMMIT;
