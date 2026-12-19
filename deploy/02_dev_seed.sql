-- 仅限本地开发空库。先执行 01_schema.sql。
-- 使用遇错即停模式，报错时执行 ROLLBACK 并检查，勿继续提交。
-- 与 01_schema.sql 使用同一目标库，不切换调用方选择的数据库。
SET NAMES utf8mb4;
START TRANSACTION;
INSERT INTO org(id,name) VALUES (1,'广东沿海教学区');
INSERT INTO port(id,code,name,org_id) VALUES(1,'ZJ','湛江港',1),(2,'YJ','阳江港',1);
INSERT INTO account(id,login,display_name,password_hash,enabled,org_id) VALUES
(1,'staff','李监管','$2a$10$LjIW8Q3ZHKDUUUGPtkZePuXkIdLCnn.nU/D.RMC6V6Whcrqdgf2Qy',1,1),(2,'owner','陈船东','$2a$10$kQ0WVssKR6inq2KGyWeA7uZHxcWZkW/yiCSgMfi.2DN4U0zAZyKhy',1,1),(3,'west','林监管','$2a$10$4l1MTygMVDOJHJ37pPqyBOPBWwjWaOloZDEL6m4IWVB1I9zobs0Qm',1,1),(4,'other','周船东',NULL,0,1);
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

INSERT INTO vessel_history(vessel_id,port_id,status,facts,effective_at)
SELECT id,port_id,status,JSON_OBJECT('tonnage',tonnage,'powerKw',power_kw,'lengthM',length_m),NOW(3)
FROM vessel WHERE id BETWEEN 1 AND 13;
COMMIT;
SELECT (SELECT COUNT(*) FROM account WHERE enabled=1 AND password_hash IS NOT NULL) AS login_accounts,
       (SELECT COUNT(*) FROM vessel) AS vessels,
       (SELECT COUNT(*) FROM vessel_history) AS history_rows;
