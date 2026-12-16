-- 执行于项目目标库，复用 operation_log、setting、notice，不修改历史业务记录。
SET NAMES utf8mb4;
START TRANSACTION;
UPDATE permission SET name='查看操作日志' WHERE code='iam:audit' AND name='查看授权记录';
INSERT INTO permission(code,name) VALUES ('iam:login','查看登录日志'),('settings:read','查看系统参数')
ON DUPLICATE KEY UPDATE code=permission.code;
SET @settings_parent=(SELECT id FROM permission WHERE code='settings:read');
INSERT INTO permission(code,name,parent_id) VALUES ('settings:write','发布系统参数',@settings_parent)
ON DUPLICATE KEY UPDATE parent_id=@settings_parent;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r CROSS JOIN permission p
WHERE r.code='ADMIN' AND p.code IN ('iam:login','settings:read','settings:write')
AND NOT EXISTS(SELECT 1 FROM role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id);
COMMIT;
