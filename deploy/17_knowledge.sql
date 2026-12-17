SET NAMES utf8mb4;
-- 01_schema.sql 已创建 doc_version、ingest_job、chunk。重复执行不恢复手工撤销的授权。
START TRANSACTION;
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='knowledge:manage');
INSERT INTO permission(code,name,parent_id) SELECT 'knowledge:manage','管理法规知识库',NULL WHERE @fresh;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='knowledge:manage'
WHERE @fresh AND r.code IN ('STAFF','ADMIN');
COMMIT;
