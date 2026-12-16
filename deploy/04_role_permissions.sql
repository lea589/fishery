-- 在目标库执行。只在首次创建子权限时继承已有授权，重复执行不会恢复已撤销的权限。
START TRANSACTION;

SET @parent_id = (SELECT id FROM permission WHERE code='fleet:read');
SET @new_permission = NOT EXISTS (SELECT 1 FROM permission WHERE code='fleet:detail');
INSERT INTO permission(code,name,parent_id)
SELECT 'fleet:detail','查看渔船详情',@parent_id
WHERE @parent_id IS NOT NULL AND @new_permission;
INSERT INTO role_permission(role_id,permission_id)
SELECT rp.role_id,p.id FROM role_permission rp JOIN permission p ON p.code='fleet:detail'
WHERE rp.permission_id=@parent_id AND @new_permission;

SET @parent_id = (SELECT id FROM permission WHERE code='iam:audit');
SET @new_permission = NOT EXISTS (SELECT 1 FROM permission WHERE code='iam:audit:detail');
INSERT INTO permission(code,name,parent_id)
SELECT 'iam:audit:detail','查看变更详情',@parent_id
WHERE @parent_id IS NOT NULL AND @new_permission;
INSERT INTO role_permission(role_id,permission_id)
SELECT rp.role_id,p.id FROM role_permission rp JOIN permission p ON p.code='iam:audit:detail'
WHERE rp.permission_id=@parent_id AND @new_permission;
COMMIT;
