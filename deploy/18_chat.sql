SET NAMES utf8mb4;
-- 历史轮次允许空请求号，新请求在同一会话中唯一。
SET @ddl=IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='qa_turn' AND column_name='request_key'),
    'SELECT 1','ALTER TABLE qa_turn ADD request_key CHAR(36) NULL, ADD UNIQUE KEY uq_chat_request(session_id,request_key)');
PREPARE chat_ddl FROM @ddl;
EXECUTE chat_ddl;
DEALLOCATE PREPARE chat_ddl;

START TRANSACTION;
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='knowledge:chat');
INSERT INTO permission(code,name,parent_id) SELECT 'knowledge:chat','法规问答',NULL WHERE @fresh;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='knowledge:chat'
WHERE @fresh AND r.code IN ('STAFF','ADMIN','OWNER');
COMMIT;
