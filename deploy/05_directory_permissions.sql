-- 在目标库执行，可重复运行。仅为内置管理员补充机构与港口权限。
START TRANSACTION;
INSERT INTO permission(code,name) VALUES ('directory:org','查看机构') ON DUPLICATE KEY UPDATE code=permission.code;
SET @directory_parent = (SELECT id FROM permission WHERE code='directory:org');
INSERT INTO permission(code,name,parent_id) VALUES ('directory:org:write','维护机构',@directory_parent) ON DUPLICATE KEY UPDATE parent_id=@directory_parent;
INSERT INTO permission(code,name) VALUES ('directory:port','查看港口') ON DUPLICATE KEY UPDATE code=permission.code;
SET @directory_parent = (SELECT id FROM permission WHERE code='directory:port');
INSERT INTO permission(code,name,parent_id) VALUES ('directory:port:write','维护港口',@directory_parent) ON DUPLICATE KEY UPDATE parent_id=@directory_parent;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r CROSS JOIN permission p
WHERE r.code='ADMIN' AND p.code IN ('directory:org','directory:org:write','directory:port','directory:port:write')
AND NOT EXISTS (SELECT 1 FROM role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id);
COMMIT;
