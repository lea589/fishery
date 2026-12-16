-- MySQL 8.0.16+ 仅在新建的空库运行一次
SET NAMES utf8mb4;
SET time_zone = '+08:00';

CREATE TABLE org (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `name` VARCHAR(80) NOT NULL COMMENT '名称',
  `parent_id` BIGINT NULL COMMENT '上级 → org',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (parent_id) REFERENCES org(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='机构';

CREATE TABLE port (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `code` VARCHAR(32) NOT NULL COMMENT '港口码',
  `name` VARCHAR(80) NOT NULL COMMENT '港名',
  `org_id` BIGINT NOT NULL COMMENT '主管机构 → org',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (org_id) REFERENCES org(id),
  UNIQUE KEY (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='渔港';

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
  UNIQUE KEY (login)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户';

CREATE TABLE app_role (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `code` VARCHAR(48) NOT NULL COMMENT '编码',
  `name` VARCHAR(48) NOT NULL COMMENT '名称',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  UNIQUE KEY (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='角色';

CREATE TABLE permission (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `code` VARCHAR(96) NOT NULL COMMENT '资源动作码',
  `name` VARCHAR(64) NOT NULL COMMENT '名称',
  `parent_id` BIGINT NULL COMMENT '上级 → permission',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (parent_id) REFERENCES permission(id),
  UNIQUE KEY (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='权限';

CREATE TABLE account_role (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `user_id` BIGINT NOT NULL COMMENT '用户 → account',
  `role_id` BIGINT NOT NULL COMMENT '角色 → app_role',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (user_id) REFERENCES account(id),
  FOREIGN KEY (role_id) REFERENCES app_role(id),
  UNIQUE KEY (user_id,role_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户角色';

CREATE TABLE role_permission (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `role_id` BIGINT NOT NULL COMMENT '角色 → app_role',
  `permission_id` BIGINT NOT NULL COMMENT '功能 → permission',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (role_id) REFERENCES app_role(id),
  FOREIGN KEY (permission_id) REFERENCES permission(id),
  UNIQUE KEY (role_id,permission_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='角色权限';

CREATE TABLE account_port (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `user_id` BIGINT NOT NULL COMMENT '用户 → account',
  `port_id` BIGINT NOT NULL COMMENT '港口 → port',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (user_id) REFERENCES account(id),
  FOREIGN KEY (port_id) REFERENCES port(id),
  UNIQUE KEY (user_id,port_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户管辖港';

CREATE TABLE setting (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `config_key` VARCHAR(96) NOT NULL COMMENT '键名',
  `scope_code` VARCHAR(48) NOT NULL COMMENT '全局或港口编码',
  `revision` INT NOT NULL COMMENT '修订号',
  `payload` JSON NOT NULL COMMENT '值及单位',
  `valid_from` DATETIME(3) NOT NULL COMMENT '生效时间',
  `editor_id` BIGINT NOT NULL COMMENT '维护人 → account',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (editor_id) REFERENCES account(id),
  UNIQUE KEY (config_key,scope_code,revision)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='字典与参数';

CREATE TABLE attachment (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `object_key` VARCHAR(255) NOT NULL COMMENT 'MinIO对象键',
  `file_name` VARCHAR(255) NOT NULL COMMENT '原文件名',
  `sha256` VARCHAR(64) NOT NULL COMMENT '文件摘要',
  `uploader_id` BIGINT NOT NULL COMMENT '上传人 → account',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (uploader_id) REFERENCES account(id),
  UNIQUE KEY (object_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='附件';

CREATE TABLE operation_log (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `actor_id` BIGINT NULL COMMENT '空为系统 → account',
  `action` VARCHAR(64) NOT NULL COMMENT '动作',
  `target` VARCHAR(128) NOT NULL COMMENT '类型与主键',
  `request_id` VARCHAR(80) NOT NULL COMMENT '请求号',
  `detail` JSON NOT NULL COMMENT '结果及脱敏差异',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (actor_id) REFERENCES account(id),
  KEY (target,created_at),
  KEY (request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='操作审计';

CREATE TABLE request_record (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `user_id` BIGINT NOT NULL COMMENT '用户 → account',
  `route` VARCHAR(160) NOT NULL COMMENT '方法与路径',
  `token` VARCHAR(96) NOT NULL COMMENT '幂等键',
  `digest` VARCHAR(64) NOT NULL COMMENT '请求摘要',
  `response` JSON NULL COMMENT '结果快照',
  `expires_at` DATETIME(3) NOT NULL COMMENT '失效时间',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (user_id) REFERENCES account(id),
  UNIQUE KEY (user_id,route,token),
  KEY (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='幂等请求';

CREATE TABLE notice (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `user_id` BIGINT NOT NULL COMMENT '接收人 → account',
  `dedup` VARCHAR(180) NOT NULL COMMENT '业务版本等级组合键',
  `body` JSON NOT NULL COMMENT '正文及跳转对象',
  `status` VARCHAR(24) NOT NULL COMMENT '待发已发失败关闭',
  `attempts` INT NOT NULL COMMENT '尝试次数',
  `read_at` DATETIME(3) NULL COMMENT '已读时间',
  `confirmed_at` DATETIME(3) NULL COMMENT '业务确认',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (user_id) REFERENCES account(id),
  UNIQUE KEY (user_id,dedup),
  KEY (status,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='消息发件箱';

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
  UNIQUE KEY (vessel_no),
  KEY (port_id,status),
  CHECK (length_m>0 AND tonnage>0 AND power_kw>=0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='渔船';

CREATE TABLE vessel_history (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `vessel_id` BIGINT NOT NULL COMMENT '船 → vessel',
  `port_id` BIGINT NOT NULL COMMENT '当时监管港 → port',
  `status` VARCHAR(24) NOT NULL COMMENT '当时状态',
  `facts` JSON NOT NULL COMMENT '历史技术参数',
  `effective_at` DATETIME(3) NOT NULL COMMENT '起效时间',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (vessel_id) REFERENCES vessel(id),
  FOREIGN KEY (port_id) REFERENCES port(id),
  UNIQUE KEY (vessel_id,effective_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='船档变更';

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
  UNIQUE KEY (vessel_id,user_id,start_at),
  CHECK (end_at IS NULL OR end_at>start_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='船舶授权';

CREATE TABLE crew (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `name` VARCHAR(64) NOT NULL COMMENT '姓名',
  `doc_type` VARCHAR(32) NOT NULL COMMENT '证件类型',
  `doc_digest` VARCHAR(64) NOT NULL COMMENT '证件匹配摘要',
  `doc_cipher` VARCHAR(512) NOT NULL COMMENT '证件密文',
  `phone_cipher` VARCHAR(512) NOT NULL COMMENT '电话密文',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  UNIQUE KEY (doc_type,doc_digest)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='船员';

CREATE TABLE assignment (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `vessel_id` BIGINT NOT NULL COMMENT '船 → vessel',
  `crew_id` BIGINT NOT NULL COMMENT '人员 → crew',
  `duty` VARCHAR(48) NOT NULL COMMENT '职务',
  `start_at` DATETIME(3) NOT NULL COMMENT '上船',
  `end_at` DATETIME(3) NULL COMMENT '下船',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (vessel_id) REFERENCES vessel(id),
  FOREIGN KEY (crew_id) REFERENCES crew(id),
  KEY (crew_id,start_at),
  KEY (vessel_id,end_at),
  CHECK (end_at IS NULL OR end_at>start_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='任职';

CREATE TABLE certificate (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `vessel_id` BIGINT NULL COMMENT '船 → vessel',
  `crew_id` BIGINT NULL COMMENT '人员 → crew',
  `kind` VARCHAR(48) NOT NULL COMMENT '证照或保险类别',
  `serial_no` VARCHAR(80) NOT NULL COMMENT '编号',
  `revision` INT NOT NULL COMMENT '版本',
  `issuer` VARCHAR(120) NOT NULL COMMENT '签发机构',
  `valid_from` DATE NOT NULL COMMENT '生效日',
  `expires_on` DATE NOT NULL COMMENT '到期日',
  `status` VARCHAR(24) NOT NULL COMMENT '核验状态',
  `scope_json` JSON NULL COMMENT '适任等级和范围',
  `file_id` BIGINT NOT NULL COMMENT '原件 → attachment',
  `verified_at` DATETIME(3) NULL COMMENT '核验时间',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (vessel_id) REFERENCES vessel(id),
  FOREIGN KEY (crew_id) REFERENCES crew(id),
  FOREIGN KEY (file_id) REFERENCES attachment(id),
  UNIQUE KEY (vessel_id,kind,serial_no,revision),
  UNIQUE KEY (crew_id,kind,serial_no,revision),
  KEY (expires_on,status),
  CHECK ((vessel_id IS NULL)<>(crew_id IS NULL) AND expires_on>=valid_from)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='证照版本';

CREATE TABLE equipment (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `vessel_id` BIGINT NOT NULL COMMENT '船 → vessel',
  `code` VARCHAR(48) NOT NULL COMMENT '编号',
  `category` VARCHAR(48) NOT NULL COMMENT '设备类别',
  `quantity` INT NOT NULL COMMENT '总数',
  `available` INT NOT NULL COMMENT '可用数',
  `expires_on` DATE NULL COMMENT '检验到期',
  `verifier_id` BIGINT NOT NULL COMMENT '核验人 → account',
  `file_id` BIGINT NULL COMMENT '凭证 → attachment',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (vessel_id) REFERENCES vessel(id),
  FOREIGN KEY (verifier_id) REFERENCES account(id),
  FOREIGN KEY (file_id) REFERENCES attachment(id),
  UNIQUE KEY (vessel_id,code),
  CHECK (quantity>=available AND available>=0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='设备';

CREATE TABLE doc_version (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `doc_code` VARCHAR(64) NOT NULL COMMENT '文号',
  `title` VARCHAR(200) NOT NULL COMMENT '标题',
  `region` VARCHAR(48) NOT NULL COMMENT '地区',
  `revision` INT NOT NULL COMMENT '版本',
  `file_id` BIGINT NOT NULL COMMENT '原文 → attachment',
  `valid_from` DATE NOT NULL COMMENT '生效日',
  `valid_to` DATE NULL COMMENT '失效日',
  `status` VARCHAR(24) NOT NULL COMMENT '发布状态',
  `reviewer_id` BIGINT NULL COMMENT '复核人 → account',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (file_id) REFERENCES attachment(id),
  FOREIGN KEY (reviewer_id) REFERENCES account(id),
  UNIQUE KEY (doc_code,revision),
  KEY (region,status),
  CHECK (valid_to IS NULL OR valid_to>valid_from)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='法规版本';

CREATE TABLE ingest_job (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `doc_id` BIGINT NOT NULL COMMENT '文档 → doc_version',
  `stage` VARCHAR(32) NOT NULL COMMENT '阶段',
  `status` VARCHAR(24) NOT NULL COMMENT '状态',
  `config` JSON NOT NULL COMMENT '模型维度与分块参数',
  `counts` JSON NOT NULL COMMENT '各阶段数量',
  `error_text` TEXT NULL COMMENT '失败原因',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (doc_id) REFERENCES doc_version(id),
  KEY (doc_id,status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='入库任务';

CREATE TABLE chunk (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `doc_id` BIGINT NOT NULL COMMENT '版本 → doc_version',
  `strategy` VARCHAR(32) NOT NULL COMMENT '分块策略',
  `ordinal_no` INT NOT NULL COMMENT '块序号',
  `clause` VARCHAR(160) NOT NULL COMMENT '条款路径',
  `content` TEXT NOT NULL COMMENT '原文',
  `locator` JSON NOT NULL COMMENT '页码段落与偏移',
  `metadata` JSON NOT NULL COMMENT '适用对象和后果',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (doc_id) REFERENCES doc_version(id),
  UNIQUE KEY (doc_id,strategy,ordinal_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='法规分块';

CREATE TABLE qa_session (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `user_id` BIGINT NOT NULL COMMENT '用户 → account',
  `title` VARCHAR(128) NOT NULL COMMENT '主题',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (user_id) REFERENCES account(id),
  KEY (user_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='问答会话';

CREATE TABLE qa_turn (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `session_id` BIGINT NOT NULL COMMENT '会话 → qa_session',
  `seq` INT NOT NULL COMMENT '轮次',
  `question` TEXT NOT NULL COMMENT '问题',
  `answer` TEXT NULL COMMENT '回答',
  `trace` JSON NOT NULL COMMENT '召回排名模型耗时与业务事实',
  `status` VARCHAR(24) NOT NULL COMMENT '生成状态',
  `feedback` TEXT NULL COMMENT '反馈',
  `reviewer_id` BIGINT NULL COMMENT '专家 → account',
  `opinion` TEXT NULL COMMENT '复核意见',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (session_id) REFERENCES qa_session(id),
  FOREIGN KEY (reviewer_id) REFERENCES account(id),
  UNIQUE KEY (session_id,seq)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='问答轮次';

CREATE TABLE qa_source (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `turn_id` BIGINT NOT NULL COMMENT '回答 → qa_turn',
  `chunk_id` BIGINT NOT NULL COMMENT '来源 → chunk',
  `rank_no` INT NOT NULL COMMENT '序号',
  `excerpt` TEXT NOT NULL COMMENT '引用原文',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (turn_id) REFERENCES qa_turn(id),
  FOREIGN KEY (chunk_id) REFERENCES chunk(id),
  UNIQUE KEY (turn_id,rank_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='回答引用';

CREATE TABLE fence (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `code` VARCHAR(48) NOT NULL COMMENT '区域代码',
  `revision` INT NOT NULL COMMENT '版本',
  `kind` VARCHAR(32) NOT NULL COMMENT '禁区作业区港区或海岸线',
  `name` VARCHAR(96) NOT NULL COMMENT '名称',
  `geojson` JSON NOT NULL COMMENT 'WGS84几何',
  `valid_from` DATETIME(3) NOT NULL COMMENT '生效',
  `valid_to` DATETIME(3) NULL COMMENT '失效',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  UNIQUE KEY (code,revision),
  CHECK (valid_to IS NULL OR valid_to>valid_from)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='地理区域';

CREATE TABLE vessel_zone (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `vessel_id` BIGINT NOT NULL COMMENT '船 → vessel',
  `fence_id` BIGINT NOT NULL COMMENT '区域 → fence',
  `max_distance_m` DECIMAL(13,2) NULL COMMENT '离岸上限米',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (vessel_id) REFERENCES vessel(id),
  FOREIGN KEY (fence_id) REFERENCES fence(id),
  UNIQUE KEY (vessel_id,fence_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='核定区域';

CREATE TABLE rule_version (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `code` VARCHAR(32) NOT NULL COMMENT '编号',
  `name` VARCHAR(96) NOT NULL COMMENT '名称',
  `revision` INT NOT NULL COMMENT '版本',
  `priority` INT NOT NULL COMMENT '越小越优先',
  `decision` VARCHAR(12) NOT NULL COMMENT '命中结论',
  `conditions` JSON NOT NULL COMMENT '适用范围与命中表达式',
  `guidance` VARCHAR(255) NOT NULL COMMENT '整改提示',
  `chunk_id` BIGINT NOT NULL COMMENT '条款 → chunk',
  `status` VARCHAR(24) NOT NULL COMMENT '发布状态',
  `valid_from` DATETIME(3) NOT NULL COMMENT '生效',
  `valid_to` DATETIME(3) NULL COMMENT '失效',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (chunk_id) REFERENCES chunk(id),
  UNIQUE KEY (code,revision),
  KEY (status,valid_from),
  CHECK (decision IN ('DENY','LIMIT') AND (valid_to IS NULL OR valid_to>valid_from))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='规则版本';

CREATE TABLE voyage (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `voyage_no` VARCHAR(64) NOT NULL COMMENT '航次号',
  `vessel_id` BIGINT NOT NULL COMMENT '船 → vessel',
  `port_id` BIGINT NOT NULL COMMENT '监管港 → port',
  `depart_port_id` BIGINT NOT NULL COMMENT '出发港 → port',
  `return_port_id` BIGINT NOT NULL COMMENT '计划返港 → port',
  `actual_port_id` BIGINT NULL COMMENT '实际返港 → port',
  `applicant_id` BIGINT NOT NULL COMMENT '申请人 → account',
  `plan_start` DATETIME(3) NOT NULL COMMENT '预计出发',
  `plan_end` DATETIME(3) NOT NULL COMMENT '预计返回',
  `departed_at` DATETIME(3) NULL COMMENT '出港',
  `arrived_at` DATETIME(3) NULL COMMENT '到港',
  `plan` JSON NOT NULL COMMENT '作业区类型与联系人',
  `state` VARCHAR(24) NOT NULL COMMENT '航次状态',
  active_vessel BIGINT GENERATED ALWAYS AS (IF(state IN ('CLOSED','CANCELLED'),NULL,vessel_id)) STORED COMMENT '每船单一未结束航次',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (vessel_id) REFERENCES vessel(id),
  FOREIGN KEY (port_id) REFERENCES port(id),
  FOREIGN KEY (depart_port_id) REFERENCES port(id),
  FOREIGN KEY (return_port_id) REFERENCES port(id),
  FOREIGN KEY (actual_port_id) REFERENCES port(id),
  FOREIGN KEY (applicant_id) REFERENCES account(id),
  UNIQUE KEY (voyage_no),
  KEY (port_id,state),
  KEY (vessel_id,plan_start),
  UNIQUE KEY (active_vessel),
  CHECK (plan_end>plan_start AND (arrived_at IS NULL OR (departed_at IS NOT NULL AND arrived_at>=departed_at)) AND state IN ('DRAFT','CORRECTION','PENDING','APPROVED','AT_SEA','RETURNED','CLOSED','CANCELLED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='航次';

CREATE TABLE voyage_crew (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `voyage_id` BIGINT NOT NULL COMMENT '航次 → voyage',
  `crew_id` BIGINT NOT NULL COMMENT '人员 → crew',
  `duty` VARCHAR(48) NOT NULL COMMENT '岗位',
  `snapshot` JSON NOT NULL COMMENT '资格快照',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (voyage_id) REFERENCES voyage(id),
  FOREIGN KEY (crew_id) REFERENCES crew(id),
  UNIQUE KEY (voyage_id,crew_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='出航名单';

CREATE TABLE declaration (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `voyage_id` BIGINT NOT NULL COMMENT '航次 → voyage',
  `revision` INT NOT NULL COMMENT '修订号',
  `form_json` JSON NOT NULL COMMENT '提交快照',
  `submitted_at` DATETIME(3) NOT NULL COMMENT '提交时间',
  `status` VARCHAR(24) NOT NULL COMMENT '状态',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (voyage_id) REFERENCES voyage(id),
  UNIQUE KEY (voyage_id,revision),
  KEY (submitted_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='报备修订';

CREATE TABLE audit_run (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `voyage_id` BIGINT NOT NULL COMMENT '航次 → voyage',
  `declaration_id` BIGINT NULL COMMENT '预检可空 → declaration',
  `stage` VARCHAR(24) NOT NULL COMMENT '预检提交审批出港',
  `rule_set` VARCHAR(64) NOT NULL COMMENT '规则集版本',
  `checked_at` DATETIME(3) NOT NULL COMMENT '核验时刻',
  `facts` JSON NOT NULL COMMENT '输入快照',
  `decision` VARCHAR(12) NOT NULL COMMENT '最终结论',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (voyage_id) REFERENCES voyage(id),
  FOREIGN KEY (declaration_id) REFERENCES declaration(id),
  KEY (voyage_id,checked_at),
  KEY (declaration_id,stage),
  CHECK (decision IN ('ALLOW','LIMIT','DENY','ERROR'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='审核记录';

CREATE TABLE audit_hit (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `audit_id` BIGINT NOT NULL COMMENT '审核 → audit_run',
  `rule_id` BIGINT NOT NULL COMMENT '规则 → rule_version',
  `outcome` VARCHAR(24) NOT NULL COMMENT '通过命中跳过或失败',
  `evidence` JSON NOT NULL COMMENT '要求实测与说明',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (audit_id) REFERENCES audit_run(id),
  FOREIGN KEY (rule_id) REFERENCES rule_version(id),
  UNIQUE KEY (audit_id,rule_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='逐条核验';

CREATE TABLE voyage_event (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `voyage_id` BIGINT NOT NULL COMMENT '航次 → voyage',
  `actor_id` BIGINT NOT NULL COMMENT '操作人 → account',
  `action` VARCHAR(32) NOT NULL COMMENT '动作',
  `old_state` VARCHAR(24) NOT NULL COMMENT '原状态',
  `new_state` VARCHAR(24) NOT NULL COMMENT '新状态',
  `reason` VARCHAR(255) NULL COMMENT '原因',
  `audit_id` BIGINT NULL COMMENT '对应核验 → audit_run',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (voyage_id) REFERENCES voyage(id),
  FOREIGN KEY (actor_id) REFERENCES account(id),
  FOREIGN KEY (audit_id) REFERENCES audit_run(id),
  KEY (voyage_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='航次流水';

CREATE TABLE device_binding (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `device_no` VARCHAR(64) NOT NULL COMMENT '终端',
  `vessel_id` BIGINT NOT NULL COMMENT '船 → vessel',
  `start_at` DATETIME(3) NOT NULL COMMENT '开始',
  `end_at` DATETIME(3) NULL COMMENT '结束',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (vessel_id) REFERENCES vessel(id),
  UNIQUE KEY (device_no,start_at),
  CHECK (end_at IS NULL OR end_at>start_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='设备绑定';

CREATE TABLE track_point (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `source` VARCHAR(32) NOT NULL COMMENT '来源',
  `msg_no` VARCHAR(96) NOT NULL COMMENT '消息号',
  `voyage_id` BIGINT NOT NULL COMMENT '航次 → voyage',
  `binding_id` BIGINT NOT NULL COMMENT '设备采样绑定 → device_binding',
  `sampled_at` DATETIME(3) NOT NULL COMMENT '采样时间',
  `lon` DECIMAL(10,7) NOT NULL COMMENT '经度',
  `lat` DECIMAL(10,7) NOT NULL COMMENT '纬度',
  `speed_kn` DECIMAL(13,2) NULL COMMENT '航速节',
  `heading` DECIMAL(13,2) NULL COMMENT '航向度',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (voyage_id) REFERENCES voyage(id),
  FOREIGN KEY (binding_id) REFERENCES device_binding(id),
  UNIQUE KEY (source,msg_no),
  KEY (voyage_id,sampled_at),
  CHECK (lon BETWEEN -180 AND 180 AND lat BETWEEN -90 AND 90 AND (heading IS NULL OR (heading>=0 AND heading<360)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='船位点';

CREATE TABLE point_error (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `raw_json` JSON NOT NULL COMMENT '原始报文',
  `reason` VARCHAR(255) NOT NULL COMMENT '异常原因',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='异常点';

CREATE TABLE alert (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `voyage_id` BIGINT NOT NULL COMMENT '航次 → voyage',
  `kind` VARCHAR(32) NOT NULL COMMENT '类型',
  `fence_id` BIGINT NULL COMMENT '区域 → fence',
  `first_at` DATETIME(3) NOT NULL COMMENT '首发',
  `last_at` DATETIME(3) NOT NULL COMMENT '末次',
  `occurrences` INT NOT NULL COMMENT '次数',
  `recovered_at` DATETIME(3) NULL COMMENT '恢复时间',
  `status` VARCHAR(24) NOT NULL COMMENT '处置状态',
  `evidence` JSON NOT NULL COMMENT '首末点及阈值',
  `handler_id` BIGINT NULL COMMENT '处理人 → account',
  `finding` TEXT NULL COMMENT '核实结论',
  active_area BIGINT GENERATED ALWAYS AS (IF(recovered_at IS NULL,COALESCE(fence_id,0),NULL)) STORED COMMENT '区域为空按零去重',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (voyage_id) REFERENCES voyage(id),
  FOREIGN KEY (fence_id) REFERENCES fence(id),
  FOREIGN KEY (handler_id) REFERENCES account(id),
  KEY (voyage_id,first_at),
  KEY (kind,first_at),
  UNIQUE KEY (voyage_id,kind,active_area),
  CHECK (last_at>=first_at AND occurrences>0 AND (recovered_at IS NULL OR recovered_at>=last_at))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='风险告警';

CREATE TABLE weather (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `source_no` VARCHAR(64) NOT NULL COMMENT '来源号',
  `revision` INT NOT NULL COMMENT '版本',
  `kind` VARCHAR(32) NOT NULL COMMENT '类型',
  `severity` INT NOT NULL COMMENT '级别',
  `area` JSON NOT NULL COMMENT '范围或渔场',
  `start_at` DATETIME(3) NOT NULL COMMENT '起始',
  `end_at` DATETIME(3) NOT NULL COMMENT '截止',
  `body` TEXT NOT NULL COMMENT '通知正文',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  UNIQUE KEY (source_no,revision),
  CHECK (end_at>start_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='气象事件';

CREATE TABLE weather_target (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `weather_id` BIGINT NOT NULL COMMENT '事件 → weather',
  `vessel_id` BIGINT NOT NULL COMMENT '船 → vessel',
  `voyage_id` BIGINT NULL COMMENT '关联航次 → voyage',
  `reason` VARCHAR(128) NOT NULL COMMENT '匹配原因',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (weather_id) REFERENCES weather(id),
  FOREIGN KEY (vessel_id) REFERENCES vessel(id),
  FOREIGN KEY (voyage_id) REFERENCES voyage(id),
  UNIQUE KEY (weather_id,vessel_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='影响对象';

CREATE TABLE incident (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `vessel_id` BIGINT NOT NULL COMMENT '船 → vessel',
  `alert_id` BIGINT NULL COMMENT '告警 → alert',
  `weather_id` BIGINT NULL COMMENT '气象 → weather',
  `summary` TEXT NOT NULL COMMENT '位置及概要',
  `severity` INT NOT NULL COMMENT '等级',
  `handler_id` BIGINT NOT NULL COMMENT '责任人 → account',
  `reported_at` DATETIME(3) NOT NULL COMMENT '上报',
  `deadline` DATETIME(3) NOT NULL COMMENT '首响截止',
  `responded_at` DATETIME(3) NULL COMMENT '首响',
  `status` VARCHAR(24) NOT NULL COMMENT '状态',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (vessel_id) REFERENCES vessel(id),
  FOREIGN KEY (alert_id) REFERENCES alert(id),
  FOREIGN KEY (weather_id) REFERENCES weather(id),
  FOREIGN KEY (handler_id) REFERENCES account(id),
  KEY (status,deadline),
  CHECK (deadline>reported_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='应急工单';

CREATE TABLE incident_step (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `incident_id` BIGINT NOT NULL COMMENT '工单 → incident',
  `actor_id` BIGINT NULL COMMENT '经办人 → account',
  `action` VARCHAR(32) NOT NULL COMMENT '动作',
  `detail` TEXT NOT NULL COMMENT '经过与结果',
  `file_id` BIGINT NULL COMMENT '附件 → attachment',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (incident_id) REFERENCES incident(id),
  FOREIGN KEY (actor_id) REFERENCES account(id),
  FOREIGN KEY (file_id) REFERENCES attachment(id),
  KEY (incident_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='应急处置';

CREATE TABLE violation (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `vessel_id` BIGINT NOT NULL COMMENT '船 → vessel',
  `voyage_id` BIGINT NULL COMMENT '航次 → voyage',
  `alert_id` BIGINT NULL COMMENT '来源告警 → alert',
  `kind` VARCHAR(48) NOT NULL COMMENT '违规类型',
  `happened_at` DATETIME(3) NOT NULL COMMENT '发生时间',
  `facts` TEXT NOT NULL COMMENT '事实',
  `chunk_id` BIGINT NOT NULL COMMENT '依据 → chunk',
  `file_id` BIGINT NOT NULL COMMENT '证据 → attachment',
  `actor_id` BIGINT NOT NULL COMMENT '经办人 → account',
  `status` VARCHAR(24) NOT NULL COMMENT '状态',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (vessel_id) REFERENCES vessel(id),
  FOREIGN KEY (voyage_id) REFERENCES voyage(id),
  FOREIGN KEY (alert_id) REFERENCES alert(id),
  FOREIGN KEY (chunk_id) REFERENCES chunk(id),
  FOREIGN KEY (file_id) REFERENCES attachment(id),
  FOREIGN KEY (actor_id) REFERENCES account(id),
  UNIQUE KEY (alert_id),
  KEY (vessel_id,happened_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='违规登记';

CREATE TABLE score_log (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `violation_id` BIGINT NOT NULL COMMENT '违规 → violation',
  `period_year` INT NOT NULL COMMENT '所属年度',
  `delta` INT NOT NULL COMMENT '分值变化',
  `reversal_id` BIGINT NULL COMMENT '原流水 → score_log',
  `reason` VARCHAR(200) NOT NULL COMMENT '原因',
  entry_type BIGINT GENERATED ALWAYS AS (IF(reversal_id IS NULL,1,2)) STORED COMMENT '原记分与冲销各一条',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (violation_id) REFERENCES violation(id),
  FOREIGN KEY (reversal_id) REFERENCES score_log(id),
  UNIQUE KEY (reversal_id),
  UNIQUE KEY (violation_id,delta),
  KEY (period_year),
  UNIQUE KEY (violation_id,entry_type),
  CHECK ((delta>0 AND reversal_id IS NULL) OR (delta<0 AND reversal_id IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='记分流水';

CREATE TABLE rectification (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `vessel_id` BIGINT NOT NULL COMMENT '船 → vessel',
  `violation_id` BIGINT NULL COMMENT '可独立发起 → violation',
  `assignee_id` BIGINT NOT NULL COMMENT '责任人 → account',
  `requirement` TEXT NOT NULL COMMENT '隐患与要求',
  `deadline` DATETIME(3) NOT NULL COMMENT '截止',
  `status` VARCHAR(24) NOT NULL COMMENT '状态',
  `closed_at` DATETIME(3) NULL COMMENT '销号',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (vessel_id) REFERENCES vessel(id),
  FOREIGN KEY (violation_id) REFERENCES violation(id),
  FOREIGN KEY (assignee_id) REFERENCES account(id),
  KEY (vessel_id,status),
  KEY (status,deadline)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='整改任务';

CREATE TABLE rect_step (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `task_id` BIGINT NOT NULL COMMENT '任务 → rectification',
  `actor_id` BIGINT NOT NULL COMMENT '操作人 → account',
  `action` VARCHAR(32) NOT NULL COMMENT '操作',
  `detail` TEXT NOT NULL COMMENT '措施或复查意见',
  `file_id` BIGINT NULL COMMENT '证明 → attachment',
  `completed_at` DATETIME(3) NULL COMMENT '完成时间',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (task_id) REFERENCES rectification(id),
  FOREIGN KEY (actor_id) REFERENCES account(id),
  FOREIGN KEY (file_id) REFERENCES attachment(id),
  KEY (task_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='整改与复查记录';

CREATE TABLE export_job (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
  `user_id` BIGINT NOT NULL COMMENT '发起人 → account',
  `kind` VARCHAR(48) NOT NULL COMMENT '报表类型',
  `filters` JSON NOT NULL COMMENT '权限及筛选快照',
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
  `metrics` JSON NOT NULL COMMENT '指标分子分母',
  `job_id` BIGINT NOT NULL COMMENT '导出任务 → export_job',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  FOREIGN KEY (port_id) REFERENCES port(id),
  FOREIGN KEY (job_id) REFERENCES export_job(id),
  UNIQUE KEY (port_id,year_no,quarter_no,revision),
  CHECK (quarter_no BETWEEN 1 AND 4)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='季报快照';
