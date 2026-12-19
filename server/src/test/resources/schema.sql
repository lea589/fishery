CREATE TABLE org (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `name` VARCHAR(80) NOT NULL COMMENT '名称',
  `parent_id` BIGINT NULL COMMENT '上级 → org',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (parent_id) REFERENCES org(id)
);
CREATE TABLE port (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `code` VARCHAR(32) NOT NULL COMMENT '港口码',
  `name` VARCHAR(80) NOT NULL COMMENT '港名',
  `org_id` BIGINT NOT NULL COMMENT '主管机构 → org',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (org_id) REFERENCES org(id),
  UNIQUE (code)
);
CREATE TABLE account (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `login` VARCHAR(64) NOT NULL COMMENT '登录名',
  `display_name` VARCHAR(64) NOT NULL COMMENT '姓名',
  `password_hash` VARCHAR(255) NULL COMMENT '密码摘要',
  `enabled` BOOLEAN NOT NULL COMMENT '是否启用',
  `org_id` BIGINT NOT NULL COMMENT '机构 → org',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (org_id) REFERENCES org(id),
  UNIQUE (login)
);
CREATE TABLE app_role (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `code` VARCHAR(48) NOT NULL COMMENT '编码',
  `name` VARCHAR(48) NOT NULL COMMENT '名称',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  UNIQUE (code)
);
CREATE TABLE permission (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `code` VARCHAR(96) NOT NULL COMMENT '资源动作码',
  `name` VARCHAR(64) NOT NULL COMMENT '名称',
  `parent_id` BIGINT NULL COMMENT '上级 → permission',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (parent_id) REFERENCES permission(id),
  UNIQUE (code)
);
CREATE TABLE account_role (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `user_id` BIGINT NOT NULL COMMENT '用户 → account',
  `role_id` BIGINT NOT NULL COMMENT '角色 → app_role',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (user_id) REFERENCES account(id),
  FOREIGN KEY (role_id) REFERENCES app_role(id),
  UNIQUE (user_id,role_id)
);
CREATE TABLE role_permission (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `role_id` BIGINT NOT NULL COMMENT '角色 → app_role',
  `permission_id` BIGINT NOT NULL COMMENT '功能 → permission',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (role_id) REFERENCES app_role(id),
  FOREIGN KEY (permission_id) REFERENCES permission(id),
  UNIQUE (role_id,permission_id)
);
CREATE TABLE account_port (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `user_id` BIGINT NOT NULL COMMENT '用户 → account',
  `port_id` BIGINT NOT NULL COMMENT '港口 → port',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (user_id) REFERENCES account(id),
  FOREIGN KEY (port_id) REFERENCES port(id),
  UNIQUE (user_id,port_id)
);
CREATE TABLE vessel (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `vessel_no` VARCHAR(48) NOT NULL COMMENT '船号',
  `name` VARCHAR(80) NOT NULL COMMENT '船名',
  `owner_id` BIGINT NOT NULL COMMENT '船东 → account',
  `port_id` BIGINT NOT NULL COMMENT '监管港 → port',
  `registry_id` BIGINT NOT NULL COMMENT '船籍港 → port',
  `vessel_type` VARCHAR(32) NOT NULL COMMENT '船型',
  `length_m` DECIMAL(13,2) NOT NULL COMMENT '船长米',
  `tonnage` DECIMAL(13,2) NOT NULL COMMENT '总吨位',
  `power_kw` DECIMAL(13,2) NOT NULL COMMENT '主机千瓦',
  `operation_type` VARCHAR(32) NOT NULL COMMENT '作业类型',
  `ground` VARCHAR(80) NOT NULL COMMENT '渔场',
  `status` VARCHAR(24) NOT NULL COMMENT '档案状态',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (owner_id) REFERENCES account(id),
  FOREIGN KEY (port_id) REFERENCES port(id),
  FOREIGN KEY (registry_id) REFERENCES port(id),
  UNIQUE (vessel_no),
  CHECK (length_m>0 AND tonnage>0 AND power_kw>=0)
);
CREATE TABLE vessel_acl (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `vessel_id` BIGINT NOT NULL COMMENT '船 → vessel',
  `user_id` BIGINT NOT NULL COMMENT '代办人 → account',
  `start_at` DATETIME(3) NOT NULL COMMENT '授权开始',
  `end_at` DATETIME(3) NULL COMMENT '截止',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (vessel_id) REFERENCES vessel(id),
  FOREIGN KEY (user_id) REFERENCES account(id),
  UNIQUE (vessel_id,user_id,start_at),
  CHECK (end_at IS NULL OR end_at>start_at)
);
CREATE TABLE operation_log (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `actor_id` BIGINT NULL COMMENT '空为系统 → account',
  `action` VARCHAR(64) NOT NULL COMMENT '动作',
  `target` VARCHAR(128) NOT NULL COMMENT '类型与主键',
  `request_id` VARCHAR(80) NOT NULL COMMENT '请求号',
  `detail` TEXT NOT NULL COMMENT '结果及脱敏差异',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (actor_id) REFERENCES account(id),
  INDEX (target,created_at),
  INDEX (request_id)
);

CREATE TABLE IF NOT EXISTS account_profile (
    user_id BIGINT NOT NULL PRIMARY KEY,
    phone VARCHAR(24) NOT NULL DEFAULT '',
    email VARCHAR(254) NOT NULL DEFAULT '',
    last_login_at DATETIME(3) NULL,
    version INT NOT NULL DEFAULT 0,
    FOREIGN KEY (user_id) REFERENCES account(id)
);

CREATE TABLE IF NOT EXISTS dict_type (
  code VARCHAR(48) NOT NULL PRIMARY KEY,
  name VARCHAR(64) NOT NULL UNIQUE,
  sort_order INT NOT NULL DEFAULT 0,
  enabled BOOLEAN NOT NULL DEFAULT TRUE,
  builtin BOOLEAN NOT NULL DEFAULT FALSE,
  version INT NOT NULL DEFAULT 0
);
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
);



CREATE TABLE setting (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `config_key` VARCHAR(96) NOT NULL COMMENT '键名',
  `scope_code` VARCHAR(48) NOT NULL COMMENT '全局或港口编码',
  `revision` INT NOT NULL COMMENT '修订号',
  `payload` TEXT NOT NULL COMMENT '值及单位',
  `valid_from` DATETIME(3) NOT NULL COMMENT '生效时间',
  `editor_id` BIGINT NOT NULL COMMENT '维护人 → account',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (editor_id) REFERENCES account(id),
  UNIQUE (config_key,scope_code,revision)
);

CREATE TABLE notice (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `user_id` BIGINT NOT NULL COMMENT '接收人 → account',
  `dedup` VARCHAR(180) NOT NULL COMMENT '业务版本等级组合键',
  `body` TEXT NOT NULL COMMENT '正文及跳转对象',
  `status` VARCHAR(24) NOT NULL COMMENT '待发已发失败关闭',
  `attempts` INT NOT NULL COMMENT '尝试次数',
  `read_at` DATETIME(3) NULL COMMENT '已读时间',
  `confirmed_at` DATETIME(3) NULL COMMENT '业务确认',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (user_id) REFERENCES account(id),
  UNIQUE (user_id,dedup),
  INDEX (status,created_at)
);

CREATE TABLE vessel_history(id BIGINT AUTO_INCREMENT PRIMARY KEY,vessel_id BIGINT,port_id BIGINT,status VARCHAR(24),effective_at DATETIME(3),facts TEXT,unique(vessel_id,effective_at));
CREATE TABLE assignment(id BIGINT AUTO_INCREMENT PRIMARY KEY,version INT DEFAULT 0,duty VARCHAR(48),vessel_id BIGINT,crew_id BIGINT,start_at DATETIME,end_at DATETIME);
CREATE TABLE certificate(id BIGINT AUTO_INCREMENT PRIMARY KEY,version INT DEFAULT 0,serial_no VARCHAR(80),issuer VARCHAR(120),scope_json TEXT,file_id BIGINT,kind VARCHAR(48),vessel_id BIGINT,crew_id BIGINT,revision INT,
 valid_from DATE, expires_on DATE,status VARCHAR(24),verified_at DATETIME,created_at DATETIME DEFAULT CURRENT_TIMESTAMP,updated_at DATETIME DEFAULT CURRENT_TIMESTAMP);
CREATE TABLE voyage(id BIGINT AUTO_INCREMENT PRIMARY KEY,version INT DEFAULT 0,plan TEXT,depart_port_id BIGINT,return_port_id BIGINT,actual_port_id BIGINT,departed_at DATETIME,arrived_at DATETIME,vessel_id BIGINT,port_id BIGINT,state VARCHAR(24),applicant_id BIGINT,plan_start DATETIME,plan_end DATETIME,voyage_no VARCHAR(40));
CREATE TABLE audit_run(id BIGINT AUTO_INCREMENT PRIMARY KEY,declaration_id BIGINT,rule_set VARCHAR(64),facts TEXT,voyage_id BIGINT,checked_at DATETIME,stage VARCHAR(24),decision VARCHAR(24));
CREATE TABLE alert(status VARCHAR(24),id BIGINT AUTO_INCREMENT PRIMARY KEY,version INT DEFAULT 0,fence_id BIGINT,last_at DATETIME,recovered_at DATETIME,occurrences INT,evidence TEXT,handler_id BIGINT,finding TEXT,voyage_id BIGINT,kind VARCHAR(32),first_at DATETIME);
CREATE TABLE incident(id BIGINT AUTO_INCREMENT PRIMARY KEY,weather_id BIGINT,summary TEXT,severity INT,handler_id BIGINT,status VARCHAR(24),version INT DEFAULT 0,vessel_id BIGINT,alert_id BIGINT,reported_at DATETIME,deadline DATETIME,responded_at DATETIME);
CREATE TABLE violation(id BIGINT AUTO_INCREMENT PRIMARY KEY,facts TEXT,chunk_id BIGINT,file_id BIGINT,actor_id BIGINT,version INT DEFAULT 0,vessel_id BIGINT,voyage_id BIGINT,alert_id BIGINT UNIQUE,kind VARCHAR(48),happened_at DATETIME,status VARCHAR(24));

CREATE TABLE crew(id BIGINT AUTO_INCREMENT PRIMARY KEY,name VARCHAR(64),doc_type VARCHAR(32),doc_digest VARCHAR(64),
 doc_cipher VARCHAR(512),phone_cipher VARCHAR(512),version INT DEFAULT 0,UNIQUE(doc_type,doc_digest));
CREATE TABLE crew_register(crew_id BIGINT PRIMARY KEY,port_id BIGINT);
CREATE TABLE crew_document(attachment_id BIGINT PRIMARY KEY,content BLOB);
CREATE TABLE voyage_crew(duty VARCHAR(48),voyage_id BIGINT,crew_id BIGINT,snapshot TEXT);
CREATE TABLE fence(geojson TEXT,id BIGINT AUTO_INCREMENT PRIMARY KEY,code VARCHAR(48),name VARCHAR(96),revision INT,kind VARCHAR(32),valid_from DATETIME,valid_to DATETIME);
CREATE TABLE vessel_zone(max_distance_m DECIMAL(13,2),vessel_id BIGINT,fence_id BIGINT,PRIMARY KEY(vessel_id,fence_id));
CREATE TABLE attachment(id BIGINT AUTO_INCREMENT PRIMARY KEY,object_key VARCHAR(255) UNIQUE,file_name VARCHAR(255),sha256 VARCHAR(64),uploader_id BIGINT);
CREATE TABLE equipment_document(attachment_id BIGINT PRIMARY KEY,content BLOB);
CREATE TABLE equipment(id BIGINT AUTO_INCREMENT PRIMARY KEY,vessel_id BIGINT,code VARCHAR(48),category VARCHAR(48),quantity INT,available INT,expires_on DATE,verifier_id BIGINT,file_id BIGINT,version INT DEFAULT 0,UNIQUE(vessel_id,code));
CREATE TABLE doc_version(id BIGINT AUTO_INCREMENT PRIMARY KEY,doc_code VARCHAR(64),region VARCHAR(48),file_id BIGINT,version INT DEFAULT 0,unique(doc_code,revision),title VARCHAR(200),revision INT,status VARCHAR(24),valid_from DATE,valid_to DATE);
CREATE TABLE chunk(id BIGINT AUTO_INCREMENT PRIMARY KEY,ordinal_no INT,locator TEXT,metadata TEXT,doc_id BIGINT,strategy VARCHAR(32),clause VARCHAR(160),content TEXT);
CREATE TABLE rule_version(id BIGINT AUTO_INCREMENT PRIMARY KEY,code VARCHAR(32),name VARCHAR(96),revision INT,priority INT,decision VARCHAR(12),
 conditions TEXT,guidance VARCHAR(255),chunk_id BIGINT,status VARCHAR(24),valid_from DATETIME,valid_to DATETIME,version INT DEFAULT 0,unique(code,revision));
CREATE TABLE compliance_preview(id BIGINT AUTO_INCREMENT PRIMARY KEY,vessel_id BIGINT,actor_id BIGINT,checked_at DATETIME,snapshot TEXT);
CREATE TABLE score_log(id BIGINT AUTO_INCREMENT PRIMARY KEY,created_at DATETIME DEFAULT CURRENT_TIMESTAMP,reversal_id BIGINT UNIQUE,reason VARCHAR(200),violation_id BIGINT,period_year INT,delta INT);
CREATE TABLE weather(id BIGINT AUTO_INCREMENT PRIMARY KEY,kind VARCHAR(32),area TEXT,body TEXT,source_no VARCHAR(64),revision INT,start_at DATETIME,end_at DATETIME,severity INT);
CREATE TABLE weather_target(weather_id BIGINT,vessel_id BIGINT,voyage_id BIGINT,reason VARCHAR(128),unique(weather_id,vessel_id));
CREATE TABLE weather_scope(weather_id BIGINT PRIMARY KEY,port_id BIGINT,issuer_id BIGINT,released_at DATETIME);
CREATE TABLE incident_scope(incident_id BIGINT PRIMARY KEY,port_id BIGINT,location_text VARCHAR(160));
CREATE TABLE incident_step(id BIGINT AUTO_INCREMENT PRIMARY KEY,incident_id BIGINT,actor_id BIGINT,action VARCHAR(32),detail TEXT,file_id BIGINT,created_at DATETIME DEFAULT CURRENT_TIMESTAMP);
CREATE TABLE incident_document(attachment_id BIGINT PRIMARY KEY,content BLOB);
CREATE TABLE rectification(id BIGINT AUTO_INCREMENT PRIMARY KEY,created_at DATETIME DEFAULT CURRENT_TIMESTAMP,violation_id BIGINT,assignee_id BIGINT,requirement TEXT,deadline DATETIME,version INT DEFAULT 0,vessel_id BIGINT,closed_at DATETIME,status VARCHAR(24));
CREATE TABLE audit_hit(audit_id BIGINT,rule_id BIGINT,outcome VARCHAR(24),evidence TEXT);
CREATE TABLE declaration(id BIGINT AUTO_INCREMENT PRIMARY KEY,voyage_id BIGINT,revision INT,form_json TEXT,submitted_at DATETIME,status VARCHAR(24),version INT DEFAULT 0,unique(voyage_id,revision));
CREATE TABLE voyage_event(id BIGINT AUTO_INCREMENT PRIMARY KEY,voyage_id BIGINT,actor_id BIGINT,action VARCHAR(32),old_state VARCHAR(24),new_state VARCHAR(24),reason VARCHAR(255),audit_id BIGINT,created_at DATETIME DEFAULT CURRENT_TIMESTAMP);
CREATE TABLE request_record(user_id BIGINT,route VARCHAR(160),token VARCHAR(96),digest VARCHAR(64),response TEXT,expires_at DATETIME,PRIMARY KEY(user_id,route,token));
CREATE TABLE device_binding(id BIGINT AUTO_INCREMENT PRIMARY KEY,device_no VARCHAR(64),vessel_id BIGINT,start_at DATETIME,end_at DATETIME);
CREATE TABLE point_error(raw_json TEXT,reason VARCHAR(255));
CREATE TABLE track_point(source VARCHAR(32),msg_no VARCHAR(96),binding_id BIGINT,speed_kn DOUBLE,heading DOUBLE,UNIQUE(source,msg_no),id BIGINT AUTO_INCREMENT PRIMARY KEY,voyage_id BIGINT,sampled_at DATETIME,lon DECIMAL(10,7),lat DECIMAL(10,7));

CREATE TABLE rect_step(id BIGINT AUTO_INCREMENT PRIMARY KEY,task_id BIGINT,actor_id BIGINT,action VARCHAR(32),detail TEXT,file_id BIGINT,completed_at DATETIME,created_at DATETIME DEFAULT CURRENT_TIMESTAMP);
CREATE TABLE IF NOT EXISTS penalty_kind (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  port_id BIGINT NOT NULL,
  name VARCHAR(48) NOT NULL,
  vessel_type VARCHAR(64) NOT NULL,
  points INT NOT NULL CHECK(points BETWEEN 1 AND 99),
  valid_from DATE NOT NULL,
  valid_to DATE,
  UNIQUE(port_id,name,vessel_type,valid_from),
  FOREIGN KEY(port_id) REFERENCES port(id),
  CHECK(valid_to IS NULL OR valid_to>valid_from)
);
CREATE TABLE IF NOT EXISTS enforcement_file (
  attachment_id BIGINT PRIMARY KEY,
  content BLOB NOT NULL,
  FOREIGN KEY(attachment_id) REFERENCES attachment(id)
);
CREATE TABLE IF NOT EXISTS violation_source (
  violation_id BIGINT PRIMARY KEY,
  kind_id BIGINT NOT NULL,
  snapshot TEXT NOT NULL,
  FOREIGN KEY(violation_id) REFERENCES violation(id),
  FOREIGN KEY(kind_id) REFERENCES penalty_kind(id)
);

CREATE TABLE ingest_job(id BIGINT AUTO_INCREMENT PRIMARY KEY,doc_id BIGINT,stage VARCHAR(32),status VARCHAR(24),config TEXT,counts TEXT,error_text TEXT,version INT DEFAULT 0,updated_at DATETIME DEFAULT CURRENT_TIMESTAMP);
CREATE TABLE qa_session(id BIGINT AUTO_INCREMENT PRIMARY KEY,user_id BIGINT,title VARCHAR(128),version INT DEFAULT 0,updated_at DATETIME DEFAULT CURRENT_TIMESTAMP);
CREATE TABLE qa_turn(id BIGINT AUTO_INCREMENT PRIMARY KEY,session_id BIGINT,seq INT,question TEXT,answer TEXT,trace TEXT,status VARCHAR(24),request_key CHAR(36),created_at DATETIME DEFAULT CURRENT_TIMESTAMP,unique(session_id,seq),unique(session_id,request_key));
CREATE TABLE qa_source(id BIGINT AUTO_INCREMENT PRIMARY KEY,chunk_id BIGINT,turn_id BIGINT,rank_no INT,excerpt TEXT,unique(turn_id,rank_no));
CREATE TABLE evaluation_run(id BIGINT AUTO_INCREMENT PRIMARY KEY,owner_id BIGINT NOT NULL,active_owner BIGINT UNIQUE,title VARCHAR(96),region VARCHAR(48),status VARCHAR(24),total INT,dataset TEXT,config TEXT,error_text VARCHAR(200),created_at DATETIME DEFAULT CURRENT_TIMESTAMP,updated_at DATETIME DEFAULT CURRENT_TIMESTAMP);
CREATE TABLE evaluation_item(run_id BIGINT,seq INT,result_json TEXT,PRIMARY KEY(run_id,seq));
CREATE TABLE evaluation_reference(id BIGINT PRIMARY KEY,title VARCHAR(96),region VARCHAR(48),total INT,measured_on DATE,detail CLOB);

CREATE TABLE export_job (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `user_id` BIGINT NOT NULL COMMENT '发起人 → account',
  `kind` VARCHAR(48) NOT NULL COMMENT '报表类型',
  `filters` TEXT NOT NULL COMMENT '权限及筛选快照',
  `template_ver` VARCHAR(32) NOT NULL COMMENT '模板版本',
  `status` VARCHAR(24) NOT NULL COMMENT '状态',
  `file_id` BIGINT NULL COMMENT '成果 → attachment',
  `error_text` TEXT NULL COMMENT '失败原因',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (user_id) REFERENCES account(id),
  FOREIGN KEY (file_id) REFERENCES attachment(id),
  KEY (user_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='导出任务';

CREATE TABLE quarter_report (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `port_id` BIGINT NOT NULL COMMENT '监管港 → port',
  `year_no` INT NOT NULL COMMENT '年份',
  `quarter_no` INT NOT NULL COMMENT '季度',
  `revision` INT NOT NULL COMMENT '修订',
  `metrics` TEXT NOT NULL COMMENT '指标分子分母',
  `job_id` BIGINT NOT NULL COMMENT '导出任务 → export_job',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (port_id) REFERENCES port(id),
  FOREIGN KEY (job_id) REFERENCES export_job(id),
  UNIQUE (port_id,year_no,quarter_no,revision),
  CHECK (quarter_no BETWEEN 1 AND 4)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='季报快照';
CREATE TABLE report_document(attachment_id BIGINT PRIMARY KEY,content BLOB NOT NULL);
