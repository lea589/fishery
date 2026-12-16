# 海渔通 · 渔船管理与渔业安全生产监管平台

每个阶段的开发、审查、复测、提交和双仓库推送流程见[项目开发与交付规范](AGENTS.md)。

已实现 M12 登录、角色授权、动态导航、用户管理、个人中心、机构、港口、数据字典、系统参数、登录与操作日志、消息中心、M01 渔船档案与设备台账、M02 船员与任职管理、M03 证照台账与到期提醒、M04 合规规则和 M10 监管统计。原型和需求文档位于上级目录。当前工程使用示范船舶数据，不执行真实行政审批。

## 在 IDEA 直接启动

JDK 17、Maven 3.9、Node 24。打开 fishery 目录，导入 server/pom.xml，使用 fishery 模块。主类是 cn.fishery.FisheryApplication。运行已有 FisheryApplication 默认使用 dev，也可从 .run 加载 Fishery-dev。IDEA 的运行配置应继承系统环境变量，不把密码填入共享 XML。设置 Windows 用户环境变量后，完全退出并重开 IDEA，必要时重启其启动器。数据库工具连接与 Spring 数据源相互独立。

|环境|激活方式|数据库与初始化|
|---|---|---|
|dev|直接运行主类或 SPRING_PROFILES_ACTIVE=dev|localhost:3306/fishery_dev，默认用户 root，必须提供 FISH_DB_PASSWORD。只读检查连接，不建表、不填充样例|
|prod|SPRING_PROFILES_ACTIVE=prod|显式提供 FISH_DB_URL、FISH_DB_USER、FISH_DB_PASSWORD。关闭自动初始化，要求通过 HTTPS 使用安全 Cookie|

每次只选一种环境。旧 mysql 名称作为 dev 的兼容别名。配置位于 server/src/main/resources/application.yml 与 application-{dev,prod}.yml。dev 和 prod 正常启动后应看到 MySQL ready 及数据库名称。未提供必填项时启动失败并提示变量名。默认监听 127.0.0.1:18080，可通过 FISH_BIND_ADDRESS、SERVER_PORT 调整。

公共配置预留 REDIS_HOST、REDIS_PORT、REDIS_PASSWORD、MINIO_ENDPOINT、MINIO_ACCESS_KEY、MINIO_SECRET_KEY、MILVUS_HOST、MILVUS_PORT、AI_BASE_URL、AI_API_KEY、AI_MODEL。当前未集成相应 SDK，不填写也能启动。密钥只在后端环境中提供，不放进前端、共享配置或版本库。

## 命令行启动

新终端继承用户环境变量后，在项目根目录分别运行：

~~~powershell
Set-Location server
mvn spring-boot:run
~~~
~~~powershell
Set-Location web
npm ci
npm run dev
~~~

访问 http://127.0.0.1:5173/ 。Vite 代理 /api 到 127.0.0.1:18080。每个终端用 Ctrl+C 停止。启动前确认两个端口未占用。开发环境下使用同一主机名以保持 Cookie 一致。

本地开发统一使用 dev，登录账号和密码以当前 MySQL 库为准。admin 使用初始化时设置的密码。下表对应初始数据和管理员配置，实际可见范围取决于当前授权。

|账号|身份|预期可见|
|---|---|---|
|staff|湛江监管员|10 艘，分两页|
|west|阳江监管员|3 艘|
|owner|船东|自有 3 艘|
|admin|系统管理员（单独初始化）|系统管理、系统审计和消息中心|

## 目录与接口

- server 使用 Spring Boot 3.5、Spring Security、MyBatis-Plus 与 JdbcTemplate。modules/platform 处理会话与权限，modules/fleet 中的 Mapper 在分页、计数、详情复用同一授权范围。shared 维护统一响应。
- web 使用 Vue 3、TypeScript、Element Plus、Pinia 与 Vue Router。src/session.ts 处理会话，Fleet.vue 负责查询和抽屉，fishery.css 来自专属技能。
- GET /api/v1/csrf 返回 token。POST /api/v1/sessions 用 application/x-www-form-urlencoded 提交 username、password，附 X-CSRF-TOKEN。登录后重新取得令牌用于 POST /api/v1/logout。GET /api/v1/me 读取角色与权限码。
- GET /api/v1/vessels 支持 keyword（船名、船号、监管港）、port、type、operation、status、page、size。GET /api/v1/vessels/{id} 获取档案，越界返回 404。GET /api/v1/vessels/{id}/dossier 返回六个页签的授权资料。

## MySQL 辅助启动与初始化

IDEA 日常启动不需要脚本。如需在没有环境变量的终端临时输入密码，可以在根目录运行 .\start-mysql.ps1。该脚本使用 dev 环境。启动前确保端口空闲。
仅全新开发空库按顺序执行 deploy/01_schema.sql 和 deploy/02_dev_seed.sql。已有库不要重复导入这两个文件。新库和旧库均在目标库运行 deploy/03_account_profile.sql，新增个人联系方式和最近登录时间表。随后执行 deploy/04_role_permissions.sql 补齐详情权限，再执行 deploy/05_directory_permissions.sql 初始化机构和港口权限，执行 deploy/06_dictionaries.sql 创建数据字典并补齐权限，执行 deploy/07_platform.sql 补齐系统参数与登录日志权限，再执行 deploy/08_analytics.sql 授予监管统计权限，接着执行 deploy/09_fleet.sql、deploy/10_crew.sql、deploy/11_license.sql 和 deploy/12_compliance.sql。MySQL 配置不自动执行任何建表或种子脚本。启动时只读检查数据库名、账号、个人资料、船舶和字典表结构。初始数据包含 staff、west、owner，不包含 admin。

## 前端开发与验收范围

仅面向 PC 浏览器开发和验收，重点检查 1366×768 和 1440×900 窗口下的布局与操作。保留已有响应式样式，后续不再安排手机端适配或移动端回归测试。

## 回归

在 server 运行 mvn test，在 web 运行 npm run build。手工验证三个账号切换、关键词南海、状态筛选、分页、详情抽屉和 PC 浏览器布局。正式部署前需另外配置 HTTPS、会话、生产静态文件服务与数据库账号。本阶段未接入 AI、地图、证照和审批。



## 开启独立管理员（仅本地开发库）

已运行 deploy/01_schema.sql 和 deploy/02_dev_seed.sql 的库不要重新导入。由库维护者在项目根目录用 PowerShell 手动执行一次：

~~~powershell
.\deploy\init-admin.ps1 --check
.\deploy\init-admin.ps1
~~~

第一条仅检查 Java 与 Maven 本地缓存中的依赖。第二条连接固定的 localhost:3306/fishery_dev，先输入 YES，设置两遍应用账号 admin 的新密码（至少 12 个字符，最多 72 个 UTF-8 字节），最后输入本机 MySQL 口令。默认数据库用户 root，可通过 FISH_DB_USER 改用获授权的用户。不要把密码放进命令参数。该脚本依赖 JDK 17 和默认 Maven 仓库，在独立终端中使用。

脚本在一个事务里新增 ADMIN 角色、iam:manage、iam:audit 和 iam:audit:detail 三个权限、admin 账号和关联。账号沿用 staff 所属机构，无管辖港和查船权限。已有重名记录时回滚，不覆盖旧账号。随后在原后端终端按 Ctrl+C，在 IDEA 中重新运行 FisheryApplication，浏览器刷新后以 admin 登录。

- 用户管理支持创建普通账号、编辑姓名和机构、配置角色与管辖港、启停及重置密码。登录名保存后不可修改。预留账号先重置密码再启用。不能在此修改本人或内置管理员。
- 所有已登录用户可从右上角个人中心查看账号信息、维护本人电话和邮箱，验证原密码后修改密码。新密码至少 12 个字符，最多 72 个 UTF-8 字节。重置或修改密码后，当前服务中的旧会话失效。
- 角色权限页可新建、编辑、删除未关联用户的自定义角色。ADMIN 只读，STAFF、OWNER 可编辑、不可删除。编码保存后不可变更。iam:manage 仅分配给内置管理员。操作日志页可按操作人、动作和日期分页筛选，详情展示可公开的变更字段。修改带版本校验，冲突需刷新。
- 导航按 /me 返回的权限过滤，窗口重新获得焦点时刷新。后端每次请求独立检查授权。账号删除尚未实现。

## M12 角色与权限树

在目标库运行 deploy/04_role_permissions.sql。新库先执行基础建表和开发数据初始化。脚本只在首次创建详情权限时为已有父权限持有者补齐授权，重复执行不会覆盖后续选择。独立管理员初始化也会为新建的 ADMIN 配置操作日志详情。

|菜单权限|关联操作|适用范围|
|---|---|---|
|fleet:read|fleet:detail|概览、渔船列表与详情，仍按用户数据范围过滤|
|iam:audit|iam:audit:detail|操作日志列表与变更详情|
|iam:login|只读|登录成功、失败与退出|
|settings:read|settings:write|系统参数、版本记录与发布|
|登录用户|本人已读与确认|消息中心、个人中心|
|iam:manage|管理员专属|用户与角色管理|
|dict:read|dict:write|数据字典查看与维护|
|directory:org|directory:org:write|机构树查询、机构维护|
|directory:port|directory:port:write|港口列表查询、港口维护|

在角色权限页新增角色，选中详情时自动勾选对应菜单，取消菜单同时取消详情。在用户管理页分配角色。角色变更按版本校验并记录变更前后内容。停用账号的角色关联也会计入关联人数。删除自定义角色前需解除全部关联。

## M12 机构与港口

已有库执行 deploy/05_directory_permissions.sql 即可，重复执行只补齐管理员授权。默认只有 ADMIN 拥有这四个权限。角色权限页可单独勾选查看权限，维护权限需要对应的查看权限。机构和港口的增删改均写入操作日志。

- 机构管理显示直属下级、账号和港口数量，点击港口数进入对应主管机构的港口列表。同一上级下机构名不能重复，禁止循环挂靠。有下级、账号或港口的机构不能删除。
- 港口编码保存后固定。监管船舶与船籍登记按不同字段分别计数。同一艘船可能同时计入两列。港口关联授权、档案、航次或其他业务记录时不能删除。
- 用户管理按主管机构分组展示港口。用户所属机构、港口主管机构和账号管辖港分别维护，调整机构层级或港口归属不自动变更账号授权。

## M12 数据字典

在目标库运行 deploy/06_dictionaries.sql，创建 dict_type 和 dict_item，初始化 4 类、14 个字典项。迁移保留已有编码对应的名称、排序和启用状态。setting 表保存带生效时间和范围的系统参数。默认仅 ADMIN 具有字典管理权限。

- 系统管理 → 数据字典可检索、添加、编辑、排序、停用和恢复类型及字典项。类型编码和同类型下的项编码保存后固定。同一类型下不允许重复名称。删除前须清空自定义类型。内置类型和内置项保留。
- 引用数按 vessel.status、vessel_history.status、vessel.vessel_type、vessel.operation_type、certificate.kind 对应列统计。被引用的字典项只允许切换启停状态。后续模块使用新字典时，同时补充引用统计和写入校验。
- 渔船页面按 fleet:read 获取状态、船型和作业方式。历史查询包含标记为已停用的选项，保留原始编码与中文旧值。概览按当前账号可见的渔船汇总，包含已停用但有记录的状态。待核验列表仍以业务编码 PENDING 判定。
- 字典停用不改写业务数据。渔船新增和编辑使用启用选项，历史停用编码可原样保留。证照录入待 M03 接入。字典按页面加载直接读取 MySQL，未启用 Redis。

## M12 日志、参数与消息

已有 01 至 06 的开发库只需在目标库执行一次 deploy/07_platform.sql。该增量复用 operation_log、setting、notice，新增三项权限并授予 ADMIN。重启后端后刷新浏览器。登录日志和操作日志从功能上线后开始积累，不回填历史。

- 系统审计下的登录日志显示脱敏来源。操作日志支持按操作者、动作、结果、日期或请求编号筛选。详情需要 iam:audit:detail。业务操作失败记录类别和请求编号，不保存请求正文。
- 系统参数支持全局和指定港口。ADMIN 可管理全部港口，其他获授权角色仅能选择本人管辖港。settings:write 允许发布全局参数，分配时需注意影响范围。调整时填写原因，可指定北京时间。到达生效时间的版本中，以版本号最高者为准。恢复历史值会发布新版本。港口继承全局后会跟随全局值变化。
- fleet.page_size 和 notice.page_size 控制列表默认条数。证照提醒、船位失联和应急响应参数可配置，待对应业务模块接入。参数版本历史保留后，关联港口不能删除。
- 个人服务下的消息中心对登录用户开放。账号、授权和管理员重置密码通知发给受影响用户，参数发布回执发给发布人。点击标题标记已读，授权消息另需点击“确认知悉”。消息页支持按已读状态、类型、日期筛选。顶部铃铛在切换页面时刷新，当前列表可手动刷新。
- 日志、参数和消息接口分别位于 /api/v1/access/logs、/api/v1/access/settings 和 /api/v1/access/notices。验收范围与回归结论见 [M12 代码审查](M12-代码审查.md)。

## M10 监管统计

已有 01 至 07 的开发库只需执行 deploy/08_analytics.sql。首次创建 analytics:read 权限时授予 STAFF。重复执行不会恢复已撤销的授权。使用有管辖港的监管员账号进入工作台 → 监管统计。管理员可以在角色权限中管理此项。按 account_port 统计，船东关系或单船委托不自动授予整港统计权限。

- GET /api/v1/dashboard/options 返回授权港口和可选筛选值。GET /api/v1/dashboard 接受 start、end、port、type、operation。默认北京时间本月初至今天。附加 metric、page 时返回相同条件的明细，每页 10 条。明细用上次响应的 refresh 作为 cutoff，限制事件时间。统计查询只读，刷新后按最新业务记录重算。
- FLEET 按截止时点的 vessel_history 取最新状态和港口。没有任何快照时用当时已建档的当前船舶。船型和作业方式使用现有船舶主表，历史快照尚无这两项标准字段。
- CERT 按在册船和截止时在船人员计算。当前以登记、检验、捕捞许可作为船舶基准，适任、保险作为人员基准。已录入其他类型同时统计。按主体和类型优先按核验时间选择版本，同一核验时间再按修订号和记录 ID 排序。最近已核验证照撤销后不回退至旧证。缺证统计表示未录入相应记录，不代表行政认定。证照撤销未设独立时间列，历史查询以状态更新时间估算，后续 M03 需补充状态流水。
- PASS 按航次监管港归属，先取首次 SUBMIT，忽略 ERROR，再按日期筛选。ALLOW 为通过。BOUNDARY、OFFLINE 以 alert.first_at 计事件。RESPONSE 按上报时间取已到期工单，首响不晚于截止时间为按时。VIOLATION 按发生时间统计，排除 REVOKED、CANCELLED 和 VOID。后续业务模块落地时需统一事件编码。
- dev 默认标注教学数据。页面不填充模拟结果。明细显示业务记录 ID，导出属于 M11。当前聚合在后端按授权查询后进行内存分组与分页，大数据量场景尚未压测。

## M01 渔船档案及设备

已有 01 至 08 的库执行 deploy/09_fleet.sql 一次。补充非机动渔船、设备凭证内容表和 7 项操作权限。增量重复执行保留后续授权调整。权限挂在 fleet:detail 下，初次授予已拥有详情的 STAFF。默认 ADMIN 维护权限，OWNER 可查看自己的船舶。

|权限|含义|
|---|---|
|fleet:create、fleet:edit|本港新增、编辑，船号去除首尾空格并统一大写。双港分别选取，船东从启用的 OWNER 账号选择|
|fleet:verify|核验入册、停用、恢复待核验、注销。注销后仅可查阅，在海不可注销|
|fleet:transfer|从本人管辖港转出。历史航次监管港保持不变|
|fleet:equipment|登记和编辑设备。过期设备有效可用量为 0，核验人取本人|
|fleet:delegate|按船授予有详情权限的账号限时代办，支持提前撤销。代办范围不授予监管维护权限|
|fleet:export|导出最后一次查询条件下的授权档案列表 CSV，导出记录写入操作日志|

新船默认待核验。在册档案实际修改后重新核验，原样保存不写入。每次变更同步写入 vessel_history 和 operation_log。作业区关联有效 fence 版本，未配置时提示不可自动核验。M06 负责边界发布。核验入册只表示档案状态。

设备凭证在本地 dev 使用 attachment 及 equipment_document 事务存储，每份不超过 3 MB。当前没有接入 MinIO，正式部署前需要切换对象存储。船员信息由 M02 维护，M03、M05、M08 的业务录入在各自模块开发，档案页已按现有表读取。导出为当前档案列表，M11 独立处理报表任务。

## M02 船员档案与任职管理

已执行 01 至 09 的库只需运行 deploy/10_crew.sql。增量创建 crew_register 登记港关联、crew_document 凭证内容表及六项权限。已有船员数据的其他库需要先确认原有加密格式和登记港。当前开发库上线前没有船员记录。

1. 监管员进入基础档案 → 船员管理。新增时选择登记港，姓名和手机号可编辑。证件类型与证件号作为唯一身份，建档后固定。完整证件号精确搜索使用 POST 请求，默认列表和 CSV 脱敏。
2. 在详情中分别登记适任证书和保险凭证，核对原件后确认。每次登记使用 certificate 新版本，上传凭证每份最多 3 MB。开发环境暂存 MySQL。统一证照台账和到期提醒由 M03 提供。
3. 选择管辖港内在册渔船，填写职务和北京时间。上船日要求有已核验且有效的两类证照。按项目原型教学阈值，职务船员在总吨位低于 80、80 至不足 150、150 及以上分别要求四等、三等、二等及以上。普通船员单独匹配。另核对岗位、证书吨位及功率上限和允许作业方式。这些条件只用于教学演示。
4. 任职采用左闭右开区间，允许在下船时刻开始新任职。下船只关闭原区间，已出港名单保留原快照。M05 在报备时仍须重验实际出航人员。
5. 登记港主管理档案。跨港后接收港监管员可查看当前在船人员并办理下船，历史任职按船舶管辖范围过滤。

STAFF 默认持有 crew:read、crew:write、crew:assign、crew:certify、crew:export。crew:sensitive 需额外授权，查看完整证件号和电话必须填写原因。下载原件另需登记港的核验权限并记审计日志。ADMIN 负责分配权限，OWNER 不增加船员管理菜单。

### 船员数据密钥

dev 未设置 FISH_CREW_KEY 时首次启动在当前用户主目录 .fishery/crew-dev.key 创建 32 字节随机密钥，后续启动复用。数据库迁移或更换账号时应单独备份并保留相同密钥，切勿提交到仓库。丢失或直接替换密钥会使原有数据无法解密和匹配。其他正式环境必须通过 FISH_CREW_KEY 提供 Base64 编码的 32 字节密钥。测试环境使用独立临时密钥。

## M03 证照管理与到期提醒

已完成 01 至 10 的开发库执行一次 `deploy/11_license.sql`，重启后端并重新登录。增量首次给 STAFF 分配 license:read（台账）、license:write（录入与换证）、license:verify（核验与撤销）、license:file（原件下载）。再次执行保留管理员后续的授权调整。

1. 在「基础档案 → 证照台账」点「查看缺证项」。船舶按管辖港显示登记、检验、捕捞证书，船员按登记港显示适任证书和保险凭证。可按主体、编号、类型、到期区间和状态筛选。
2. 点击「录入」或「换证」，填写证照信息并上传不超过 3 MB 的原件。开发环境在 MySQL 中复用 attachment 和 crew_document。核验时填写原因，已核验且到生效日的新版替代旧版。提前撤销未生效版本不影响当前证照。M02 可按原权限直接核验登记，同类已有待核验版本时须先在台账处理。
3. 北京时间每日 08:00 及证照变更后重算。到期日当天仍有效。剩余 0 至 7 天为紧急，8 至 30 天为临期，超过 30 天为正常，负数为过期。临期上限按 M12 港口设置覆盖，紧急区间优先。
4. 管辖港内启用且有台账查阅权限的账号在消息中心接收站内提醒，可跳转对应版本。每人每版本每等级只发一次。等级变化或换证生效后关闭原提醒，保留历史。提醒等级不直接决定出海合规。

## M04 合规规则与船舶预检

已执行 01 至 11 的 dev 库运行一次 `deploy/12_compliance.sql`，重启后端并重新登录。入口为「出海审核 → 合规规则」。内置 R-001 至 R-011 和独立模拟条款，供教学验证，不代表真实法规或出港许可。模拟原文保存在 chunk，附件记录为教学来源标识，没有外部原文文件。

| 权限 | 默认角色 | 用途 |
| --- | --- | --- |
| rule:read | STAFF、ADMIN | 查看规则、历史版本、正反例试跑 |
| rule:check | STAFF | 在管辖港范围内预检、查看历史和对比 |
| rule:edit | ADMIN | 创建或修改草稿、基于旧版本编制新版本 |
| rule:publish | 单独授权 | 复核发布、停用，均填写原因 |

在角色管理中为指定人员另建角色并授予规则查阅和发布权限。草稿经条款生效范围校验及正反例试跑后才可发布。适用船型多选，留空即全部。每个字段在同组只出现一次，条件支持任一满足或全部满足。优先级数字越小越优先。日期按北京时间，含生效日、不含失效日。同编号已发布版本不得重叠。回滚时从旧版点「新版本」生成新草稿，调整生效区间并复核发布。停用即时生效，请留意规则覆盖空档。

船舶预检按预计出港时间读取任职名单、证照、设备和已登记业务记录。教学设定要求至少 5 人，含船长和轮机长，救生、消防、通信、导航各至少 1 件可用。记分按自然年度汇总含冲销，12 分及以上命中。气象采用已匹配船舶的最新有效事件，0 至 4 分别为无预警、蓝、黄、橙、红。当前气象、记分、整改仅接入已有表，无匹配记录按零计算，尚无实时数据源。

独立预检写入 compliance_preview，可对比该船最近 30 条记录。M05 需在事务中传入锁定的航次、申请修订和实际名单事实，调用 ComplianceService.record 写入 audit_run 和 audit_hit，提交、审批和实际出港均需重算。ERROR 或异常必须阻止流转。M04 不会创建航次或放行。
