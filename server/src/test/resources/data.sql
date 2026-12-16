INSERT INTO org(id,name) VALUES (1,'广东沿海教学区');
INSERT INTO port(id,code,name,org_id) VALUES(1,'ZJ','湛江港',1),(2,'YJ','阳江港',1);
INSERT INTO account(id,login,display_name,enabled,org_id) VALUES
(1,'staff','李监管',1,1),(2,'owner','陈船东',1,1),(3,'west','林监管',1,1),(4,'other','周船东',0,1);
INSERT INTO app_role(id,code,name) VALUES(1,'STAFF','渔政监管员'),(2,'OWNER','渔船船东');
INSERT INTO permission(id,code,name) VALUES(1,'fleet:read','查阅档案');
INSERT INTO role_permission(role_id,permission_id) VALUES(1,1),(2,1);
INSERT INTO account_role(user_id,role_id) VALUES(1,1),(2,2),(3,1),(4,2);
INSERT INTO account_port(user_id,port_id) VALUES(1,1),(3,2);
INSERT INTO vessel(id,vessel_no,name,owner_id,port_id,registry_id,vessel_type,length_m,tonnage,power_kw,operation_type,ground,status) VALUES
(1,'粤湛渔02118','南海星号',2,1,1,'机动渔船',20.6,48,90,'围网','雷州湾','ACTIVE'),
(2,'粤湛渔02119','海丰号',2,1,1,'机动渔船',21.6,54,100,'刺网','雷州湾','ACTIVE'),
(3,'粤湛渔02120','长风号',2,1,1,'机动渔船',22.6,60,110,'钓具','雷州湾','PENDING'),
(4,'粤湛渔02121','渔光号',4,1,1,'机动渔船',23.6,66,120,'拖网','雷州湾','ACTIVE'),
(5,'粤湛渔02122','远洋号',4,1,1,'机动渔船',24.6,72,130,'围网','雷州湾','INACTIVE'),
(6,'粤湛渔02123','晨曦号',4,1,1,'机动渔船',25.6,78,140,'刺网','雷州湾','ACTIVE'),
(7,'粤湛渔02124','海盛号',4,1,1,'机动渔船',26.6,84,150,'钓具','雷州湾','ACTIVE'),
(8,'粤湛渔02125','乘风号',4,1,1,'机动渔船',27.6,90,160,'拖网','雷州湾','PENDING'),
(9,'粤湛渔02126','顺达号',4,1,1,'机动渔船',28.6,96,170,'围网','雷州湾','ACTIVE'),
(10,'粤湛渔02127','碧波号',4,1,1,'机动渔船',29.6,102,180,'刺网','雷州湾','ACTIVE'),
(11,'粤阳渔02128','海宁号',4,2,2,'机动渔船',30.6,108,190,'钓具','海陵湾','INACTIVE'),
(12,'粤阳渔02129','启航号',4,2,2,'机动渔船',31.6,114,200,'拖网','海陵湾','ACTIVE'),
(13,'粤阳渔02130','明珠号',4,2,2,'机动渔船',32.6,120,210,'围网','海陵湾','PENDING');
INSERT INTO account(id,login,display_name,enabled,org_id) VALUES (5,'admin','系统管理员',1,1);
INSERT INTO app_role(id,code,name) VALUES(3,'ADMIN','系统管理员');
INSERT INTO permission(id,code,name) VALUES(2,'iam:manage','管理账号与角色'),(3,'iam:audit','查看操作日志');
INSERT INTO role_permission(role_id,permission_id) VALUES(3,2),(3,3);
INSERT INTO account_role(user_id,role_id) VALUES(5,3);

UPDATE account SET password_hash='$2a$10$DXn.uN4dfoW4EnYRkYas.OANF/1htq9mGLRlKZFYC1ILJ/cqPzxEq' WHERE enabled=true;

INSERT INTO permission(id,code,name,parent_id) VALUES (4,'fleet:detail','查看渔船详情',1),(5,'iam:audit:detail','查看变更详情',3);
INSERT INTO role_permission(role_id,permission_id) VALUES (1,4),(2,4),(3,5);

INSERT INTO permission(id,code,name,parent_id) VALUES (6,'directory:org','查看机构',NULL);
INSERT INTO role_permission(role_id,permission_id) VALUES (3,6);
INSERT INTO permission(id,code,name,parent_id) VALUES (7,'directory:org:write','维护机构',6);
INSERT INTO role_permission(role_id,permission_id) VALUES (3,7);
INSERT INTO permission(id,code,name,parent_id) VALUES (8,'directory:port','查看港口',NULL);
INSERT INTO role_permission(role_id,permission_id) VALUES (3,8);
INSERT INTO permission(id,code,name,parent_id) VALUES (9,'directory:port:write','维护港口',8);
INSERT INTO role_permission(role_id,permission_id) VALUES (3,9);

INSERT INTO dict_type(code,name,sort_order,builtin) VALUES
('VESSEL_STATUS','档案状态',10,TRUE),
('VESSEL_TYPE','渔船类型',20,TRUE),
('OPERATION_TYPE','作业方式',30,TRUE),
('CERTIFICATE_KIND','证照类型',40,TRUE);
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
('CERTIFICATE_KIND','INSURANCE','保险凭证',50,TRUE);
INSERT INTO permission(id,code,name,parent_id) VALUES(10,'dict:read','查看数据字典',NULL),(11,'dict:write','维护数据字典',10);
INSERT INTO role_permission(role_id,permission_id) VALUES(3,10),(3,11);

INSERT INTO permission(id,code,name,parent_id) VALUES (12,'iam:login','查看登录日志',NULL),(13,'settings:read','查看系统参数',NULL),(14,'settings:write','发布系统参数',13);
INSERT INTO role_permission(role_id,permission_id) VALUES (3,12),(3,13),(3,14);
