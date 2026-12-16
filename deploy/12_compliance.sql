SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS compliance_preview (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  vessel_id BIGINT NOT NULL,
  actor_id BIGINT NOT NULL,
  checked_at DATETIME(3) NOT NULL,
  snapshot JSON NOT NULL,
  FOREIGN KEY (vessel_id) REFERENCES vessel(id),
  FOREIGN KEY (actor_id) REFERENCES account(id),
  KEY (vessel_id,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

START TRANSACTION;
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='rule:read');
INSERT INTO permission(code,name,parent_id) SELECT 'rule:read','查看合规规则与试跑',NULL WHERE @fresh;
SET @root=(SELECT id FROM permission WHERE code='rule:read');
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='rule:read' WHERE @fresh AND r.code IN ('STAFF','ADMIN');
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='rule:check');
INSERT INTO permission(code,name,parent_id) SELECT 'rule:check','船舶预检与历史',@root WHERE @fresh;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='rule:check' WHERE @fresh AND r.code IN ('STAFF');
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='rule:edit');
INSERT INTO permission(code,name,parent_id) SELECT 'rule:edit','编制规则草稿',@root WHERE @fresh;
INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM app_role r JOIN permission p ON p.code='rule:edit' WHERE @fresh AND r.code IN ('ADMIN');
SET @fresh=NOT EXISTS(SELECT 1 FROM permission WHERE code='rule:publish');
INSERT INTO permission(code,name,parent_id) SELECT 'rule:publish','发布与停用规则',@root WHERE @fresh;
-- 独立的教学条款，正文存储在 chunk 中，无外部法规文件。
SET @source='海渔通模拟出海规则';
INSERT INTO attachment(object_key,file_name,sha256,uploader_id)
SELECT 'teaching/m04/v1','模拟规则依据.txt',SHA2(@source,256),MIN(id) FROM account
HAVING NOT EXISTS(SELECT 1 FROM attachment WHERE object_key='teaching/m04/v1');
INSERT INTO doc_version(doc_code,title,region,revision,file_id,valid_from,status)
SELECT 'M04-TRAINING',@source,'教学模拟',1,id,'2020-01-01','PUBLISHED' FROM attachment
WHERE object_key='teaching/m04/v1' AND NOT EXISTS(SELECT 1 FROM doc_version WHERE doc_code='M04-TRAINING' AND revision=1);
SET @doc=(SELECT id FROM doc_version WHERE doc_code='M04-TRAINING' AND revision=1);

INSERT INTO chunk(doc_id,strategy,ordinal_no,clause,content,locator,metadata)
SELECT @doc,'CLAUSE',1,'模拟第1条','检验证书须有效。',JSON_OBJECT('section',1),JSON_OBJECT('simulation',true)
WHERE NOT EXISTS(SELECT 1 FROM chunk WHERE doc_id=@doc AND strategy='CLAUSE' AND ordinal_no=1);
INSERT INTO rule_version(code,name,revision,priority,decision,conditions,guidance,chunk_id,status,valid_from)
SELECT 'R-001','检验证书有效性',1,10,'DENY','{"types":[],"logic":"ANY","terms":[{"field":"inspection","op":"LT","threshold":1}],"entry":"证照台账"}','补齐有效检验证书',id,'PUBLISHED','2020-01-01'
FROM chunk WHERE doc_id=@doc AND strategy='CLAUSE' AND ordinal_no=1
AND NOT EXISTS(SELECT 1 FROM rule_version WHERE code='R-001');

INSERT INTO chunk(doc_id,strategy,ordinal_no,clause,content,locator,metadata)
SELECT @doc,'CLAUSE',2,'模拟第2条','捕捞许可证须有效。',JSON_OBJECT('section',2),JSON_OBJECT('simulation',true)
WHERE NOT EXISTS(SELECT 1 FROM chunk WHERE doc_id=@doc AND strategy='CLAUSE' AND ordinal_no=2);
INSERT INTO rule_version(code,name,revision,priority,decision,conditions,guidance,chunk_id,status,valid_from)
SELECT 'R-002','捕捞许可有效性',1,20,'DENY','{"types":[],"logic":"ANY","terms":[{"field":"fishing","op":"LT","threshold":1}],"entry":"证照台账"}','补齐有效捕捞许可证',id,'PUBLISHED','2020-01-01'
FROM chunk WHERE doc_id=@doc AND strategy='CLAUSE' AND ordinal_no=2
AND NOT EXISTS(SELECT 1 FROM rule_version WHERE code='R-002');

INSERT INTO chunk(doc_id,strategy,ordinal_no,clause,content,locator,metadata)
SELECT @doc,'CLAUSE',3,'模拟第3条','船长、轮机长各至少一名，至少五人在船。',JSON_OBJECT('section',3),JSON_OBJECT('simulation',true)
WHERE NOT EXISTS(SELECT 1 FROM chunk WHERE doc_id=@doc AND strategy='CLAUSE' AND ordinal_no=3);
INSERT INTO rule_version(code,name,revision,priority,decision,conditions,guidance,chunk_id,status,valid_from)
SELECT 'R-003','职务船员最低配备',1,30,'LIMIT','{"types":[],"logic":"ANY","terms":[{"field":"captain","op":"LT","threshold":1},{"field":"engineer","op":"LT","threshold":1},{"field":"crew","op":"LT","threshold":5}],"entry":"船员管理"}','配齐船长、轮机长及在船人员',id,'PUBLISHED','2020-01-01'
FROM chunk WHERE doc_id=@doc AND strategy='CLAUSE' AND ordinal_no=3
AND NOT EXISTS(SELECT 1 FROM rule_version WHERE code='R-003');

INSERT INTO chunk(doc_id,strategy,ordinal_no,clause,content,locator,metadata)
SELECT @doc,'CLAUSE',4,'模拟第4条','全员适任范围须匹配。',JSON_OBJECT('section',4),JSON_OBJECT('simulation',true)
WHERE NOT EXISTS(SELECT 1 FROM chunk WHERE doc_id=@doc AND strategy='CLAUSE' AND ordinal_no=4);
INSERT INTO rule_version(code,name,revision,priority,decision,conditions,guidance,chunk_id,status,valid_from)
SELECT 'R-004','船员适任范围',1,40,'LIMIT','{"types":[],"logic":"ANY","terms":[{"field":"unfit","op":"GE","threshold":1}],"entry":"船员管理"}','核对岗位、等级、吨位、功率和作业方式',id,'PUBLISHED','2020-01-01'
FROM chunk WHERE doc_id=@doc AND strategy='CLAUSE' AND ordinal_no=4
AND NOT EXISTS(SELECT 1 FROM rule_version WHERE code='R-004');

INSERT INTO chunk(doc_id,strategy,ordinal_no,clause,content,locator,metadata)
SELECT @doc,'CLAUSE',5,'模拟第5条','救生、消防各至少一件可用。',JSON_OBJECT('section',5),JSON_OBJECT('simulation',true)
WHERE NOT EXISTS(SELECT 1 FROM chunk WHERE doc_id=@doc AND strategy='CLAUSE' AND ordinal_no=5);
INSERT INTO rule_version(code,name,revision,priority,decision,conditions,guidance,chunk_id,status,valid_from)
SELECT 'R-005','救生消防设备',1,50,'DENY','{"types":[],"logic":"ANY","terms":[{"field":"life","op":"LT","threshold":1},{"field":"fire","op":"LT","threshold":1}],"entry":"渔船档案"}','补齐有效救生、消防设备',id,'PUBLISHED','2020-01-01'
FROM chunk WHERE doc_id=@doc AND strategy='CLAUSE' AND ordinal_no=5
AND NOT EXISTS(SELECT 1 FROM rule_version WHERE code='R-005');

INSERT INTO chunk(doc_id,strategy,ordinal_no,clause,content,locator,metadata)
SELECT @doc,'CLAUSE',6,'模拟第6条','通信、导航各至少一件可用。',JSON_OBJECT('section',6),JSON_OBJECT('simulation',true)
WHERE NOT EXISTS(SELECT 1 FROM chunk WHERE doc_id=@doc AND strategy='CLAUSE' AND ordinal_no=6);
INSERT INTO rule_version(code,name,revision,priority,decision,conditions,guidance,chunk_id,status,valid_from)
SELECT 'R-006','通信导航设备',1,60,'LIMIT','{"types":[],"logic":"ANY","terms":[{"field":"radio","op":"LT","threshold":1},{"field":"navigation","op":"LT","threshold":1}],"entry":"渔船档案"}','补齐可用通信、导航设备',id,'PUBLISHED','2020-01-01'
FROM chunk WHERE doc_id=@doc AND strategy='CLAUSE' AND ordinal_no=6
AND NOT EXISTS(SELECT 1 FROM rule_version WHERE code='R-006');

INSERT INTO chunk(doc_id,strategy,ordinal_no,clause,content,locator,metadata)
SELECT @doc,'CLAUSE',7,'模拟第7条','本年度累计记分须低于十二分。',JSON_OBJECT('section',7),JSON_OBJECT('simulation',true)
WHERE NOT EXISTS(SELECT 1 FROM chunk WHERE doc_id=@doc AND strategy='CLAUSE' AND ordinal_no=7);
INSERT INTO rule_version(code,name,revision,priority,decision,conditions,guidance,chunk_id,status,valid_from)
SELECT 'R-007','年度累计记分',1,70,'DENY','{"types":[],"logic":"ANY","terms":[{"field":"points","op":"GE","threshold":12}],"entry":"记分流水"}','核查年度记分和冲销流水',id,'PUBLISHED','2020-01-01'
FROM chunk WHERE doc_id=@doc AND strategy='CLAUSE' AND ordinal_no=7
AND NOT EXISTS(SELECT 1 FROM rule_version WHERE code='R-007');

INSERT INTO chunk(doc_id,strategy,ordinal_no,clause,content,locator,metadata)
SELECT @doc,'CLAUSE',8,'模拟第8条','不得命中三级（橙色）及以上预警。',JSON_OBJECT('section',8),JSON_OBJECT('simulation',true)
WHERE NOT EXISTS(SELECT 1 FROM chunk WHERE doc_id=@doc AND strategy='CLAUSE' AND ordinal_no=8);
INSERT INTO rule_version(code,name,revision,priority,decision,conditions,guidance,chunk_id,status,valid_from)
SELECT 'R-008','橙色及以上气象预警',1,80,'DENY','{"types":[],"logic":"ANY","terms":[{"field":"weather","op":"GE","threshold":3}],"entry":"气象事件"}','核对命中区域和预警时段',id,'PUBLISHED','2020-01-01'
FROM chunk WHERE doc_id=@doc AND strategy='CLAUSE' AND ordinal_no=8
AND NOT EXISTS(SELECT 1 FROM rule_version WHERE code='R-008');

INSERT INTO chunk(doc_id,strategy,ordinal_no,clause,content,locator,metadata)
SELECT @doc,'CLAUSE',9,'模拟第9条','登记证书须有效。',JSON_OBJECT('section',9),JSON_OBJECT('simulation',true)
WHERE NOT EXISTS(SELECT 1 FROM chunk WHERE doc_id=@doc AND strategy='CLAUSE' AND ordinal_no=9);
INSERT INTO rule_version(code,name,revision,priority,decision,conditions,guidance,chunk_id,status,valid_from)
SELECT 'R-009','登记证书有效性',1,90,'DENY','{"types":[],"logic":"ANY","terms":[{"field":"registration","op":"LT","threshold":1}],"entry":"证照台账"}','补齐有效登记证书',id,'PUBLISHED','2020-01-01'
FROM chunk WHERE doc_id=@doc AND strategy='CLAUSE' AND ordinal_no=9
AND NOT EXISTS(SELECT 1 FROM rule_version WHERE code='R-009');

INSERT INTO chunk(doc_id,strategy,ordinal_no,clause,content,locator,metadata)
SELECT @doc,'CLAUSE',10,'模拟第10条','全员保险须有效。',JSON_OBJECT('section',10),JSON_OBJECT('simulation',true)
WHERE NOT EXISTS(SELECT 1 FROM chunk WHERE doc_id=@doc AND strategy='CLAUSE' AND ordinal_no=10);
INSERT INTO rule_version(code,name,revision,priority,decision,conditions,guidance,chunk_id,status,valid_from)
SELECT 'R-010','船员保险凭证',1,100,'LIMIT','{"types":[],"logic":"ANY","terms":[{"field":"uninsured","op":"GE","threshold":1}],"entry":"证照台账"}','为名单中缺保人员补齐有效凭证',id,'PUBLISHED','2020-01-01'
FROM chunk WHERE doc_id=@doc AND strategy='CLAUSE' AND ordinal_no=10
AND NOT EXISTS(SELECT 1 FROM rule_version WHERE code='R-010');

INSERT INTO chunk(doc_id,strategy,ordinal_no,clause,content,locator,metadata)
SELECT @doc,'CLAUSE',11,'模拟第11条','关联整改均须销号。',JSON_OBJECT('section',11),JSON_OBJECT('simulation',true)
WHERE NOT EXISTS(SELECT 1 FROM chunk WHERE doc_id=@doc AND strategy='CLAUSE' AND ordinal_no=11);
INSERT INTO rule_version(code,name,revision,priority,decision,conditions,guidance,chunk_id,status,valid_from)
SELECT 'R-011','未销号整改',1,110,'LIMIT','{"types":[],"logic":"ANY","terms":[{"field":"tasks","op":"GE","threshold":1}],"entry":"整改任务"}','完成关联任务并申请销号',id,'PUBLISHED','2020-01-01'
FROM chunk WHERE doc_id=@doc AND strategy='CLAUSE' AND ordinal_no=11
AND NOT EXISTS(SELECT 1 FROM rule_version WHERE code='R-011');
COMMIT;
