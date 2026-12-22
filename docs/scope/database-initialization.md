# 数据库初始化

日期：2026-11-19

当前发行使用两份 Flyway 基线初始化空库。后续正常演进追加增量迁移。

1. [结构基线](../../backend/saasforge-app/src/main/resources/db/migration/V20261117102500__initialize_platform.sql)直接创建 **395 张平台表、1 个视图、零物理外键**，以及现行索引、约束、函数和领域触发器。Flyway 历史表单独管理，不计入平台表数。
2. [最小平台种子](../../backend/saasforge-app/src/main/resources/db/migration/V20261117102501__seed_platform.sql)写入 **389 行平台目录**（包括 368 项权限和 10 条菜单），另登记 20 条空库就绪记录。完整逐表用途见[数据表目录](database-table-inventory.md)。

[IM 平台渠道迁移](../../backend/saasforge-app/src/main/resources/db/migration/V20261128234111__im_provider_channels.sql)追加四张平台表。后续追加[命令路由](../../backend/saasforge-app/src/main/resources/db/migration/V20261129093226__im_provider_commands.sql)、[钉钉流式卡片](../../backend/saasforge-app/src/main/resources/db/migration/V20261129093320__im_provider_dingtalk_card.sql)和[附件收件暂存](../../backend/saasforge-app/src/main/resources/db/migration/V20261129094547__im_provider_attachment_inbox.sql)三张技术表。[角色数据范围动作迁移](../../backend/saasforge-app/src/main/resources/db/migration/V20261212160018__iam_role_data_scope_actions.sql)追加一张不可变关联动作表。

[Skill 生命周期迁移](../../backend/saasforge-app/src/main/resources/db/migration/V20261212182358__agent_skill_lifecycle_actions.sql)追加一张不可变动作表、两项 GLOBAL API 权限及运行、草稿与会话来源的反向索引。增量权限以 `migration:V20261212182358` 为 SYSTEM 执行来源。索引在既有表上创建，大表应预留维护窗口。

[Agent 目录启停迁移](../../backend/saasforge-app/src/main/resources/db/migration/V20261212193800__agent_directory_actions.sql)新增不可变操作表、依赖检查函数及八项 GLOBAL API 权限，执行来源为 `migration:V20261212193800`。
[版本和资源管理迁移](../../backend/saasforge-app/src/main/resources/db/migration/V20261212212337__agent_lifecycle_actions.sql)新增一张只追加的动作历史表、引用检查、版本保护与六项 GLOBAL API 权限。[工作流手动启动迁移](../../backend/saasforge-app/src/main/resources/db/migration/V20261212212825__workflow_manual_start_receipt.sql)为执行授权记录补充请求标识和摘要，按 App、租户和操作者唯一。

[Skill 废弃](../../backend/saasforge-app/src/main/resources/db/migration/V20261212220226__agent_skill_abandonment.sql)扩展既有版本状态和动作记录。[草稿删除](../../backend/saasforge-app/src/main/resources/db/migration/V20261212220454__agent_draft_deletion.sql)追加一张不可变历史表。两者均不自动授权。

[策略状态约束](../../backend/saasforge-app/src/main/resources/db/migration/V20261212220530__agent_policy_active_retired.sql)只允许启用和退役。升级已有环境前运行 `SELECT count(*) FROM agent_policy WHERE status = 'STAGED';`。结果必须为零。存在待发布的历史策略时迁移会拒绝继续，须先由数据负责人核实来源及后续处置，禁止补造激活人或批量改状态。

完整迁移后共有 **406 张平台表、1 个视图、零物理外键**。权限合计 384 项，含 322 项 API 动作和 62 项菜单权限。目录 405 行，加上 19 条就绪记录共 424 行。追加权限均未写入角色关联。上线前核对 [Agent 资源通配授权](../security/permission-design.md)和 ALL 数据范围。

MCP 连接启用状态从 `ENABLED` 一次性转换为 `ACTIVE`，停用值不变。配置更新不再接受状态，改由独立启停接口控制。切换前应暂停相关读写与派发，备份数据库，协调迁移与前后端切换。核对原启用和停用数量、权限及新操作回执后再恢复流量。旧服务不能与新状态混跑，回退须恢复匹配的应用与数据快照。

[Skill 退役检查索引](../../backend/saasforge-app/src/main/resources/db/migration/V20261212172822__index_agent_skill_retirement.sql)用于跨租户反查同一应用内的共享版本引用、未结束运行及安装恢复点。仅追加索引，保留关联动作和技术过程记录的审计语义。普通建索引期间可能等待或阻塞写入，已有大表的环境应预留维护窗口。

结构基线直接声明文件解析的 `ROUTE_CONFIRMATION` 检查点、AI 模型与修订的 `APP` / `GLOBAL` 作用域，以及模型目录读取的 HTTP 服务商与派发约束。全局网关目录初始为空。

## 旧库与构建边界

曾使用旧迁移链或合并前四份脚本的数据库应继续使用与 Flyway 历史匹配的旧发行。当前基线要求新建空库。Flyway 校验保持开启，`baseline-on-migrate` 和 `out-of-order` 保持关闭。

本地开发改用当前发行时，从源码 clean 构建，并指向新建空库。需要放弃已有本地数据库时，先确认将要删除的库、连接环境及数据处置范围。当前应用资源和 `saasforge-test-schema` 测试夹具共用同一组 SQL；构建产物不应带入旧版 `target` 缓存中的迁移。正常演进只追加版本更晚的 migration；已交付的基线受校验值门禁保护。

合并前的四份 SQL 可从 Git 提交 `5b0b63f39bd378fe73279efa1163e2f4f61c5213` 查看，更早的 107 份 SQL 可从 `911f9c9ae95fead308a3a0d3cadd0b1605ec6e9d` 查看。两者的目录均为 `backend/saasforge-app/src/main/resources/db/migration/`。历次验证记录（历史资料已从开源副本移除）适用于各自记载的源码、时间和环境。

## 最小平台目录

下表仅统计两份初始化基线，后续迁移的增量单列在上文。

| 内容 | 数量与用途 |
| --- | --- |
| App 与客户端 | `sys_app`、`sys_app_client` 各 1 行，显式注册 `platform` 与 `platform-admin-web` |
| 租户及 App 关联 | `sys_tenant`、`sys_tenant_app` 各 1 行，内置 ADMIN 租户显式启用管理 App |
| 管理员、登录标识及关联 | `sys_user`、`sys_user_login_identifier`、`sys_user_tenant`、`sys_user_role` 各 1 行；登录标识由身份触发器创建 |
| 组织及成员关系 | `sys_org_unit`、`sys_org_member` 各 1 行 |
| 超管角色 | `sys_role` 1 行，仅 `SUPER_ADMIN`；不插入重复的超管权限与数据范围 |
| 权限目录 | `sys_permission` 368 行：306 项 API 动作（304 GLOBAL、2 APP）及 62 项菜单权限（59 APP、3 GLOBAL） |
| 菜单目录 | `sys_menu` 10 行，包含身份同步和 AI 模型管理入口 |

上述 13 张目录表共 389 行；两份初始化基线中的 `credential_adoption_batch` 另有 20 条空库就绪记录，合计 409 行。后续迁移会清理已废弃的 `NOTIFICATION_WRAPPED_SMS` 记录，当前完整迁移保留 19 条就绪记录。其余批次覆盖发布目标、外部 JDBC（含拒绝版本）、文件解析完成订阅、Agent MCP、签名 IM HTTP、SMTP、钉钉机器人、HTTP 服务商、Kafka、RocketMQ/RabbitMQ、沙箱控制面、托管函数、文件存储、电子签章、两类原生 OCR、微信支付及腾讯云短信；见[通用凭据离线采用](../security/credential-upgrade.md)。这些记录不包含供应商凭据，也不会启用外部连接。目录登记不会自动授予普通用户或租户角色权限。

管理员初始为 `DISABLED`，密码字段为 `!INITIALIZATION_REQUIRED`。应用仅用显式部署凭据激活，并记录 SYSTEM 初始化来源。SQL 没有可登录的通用密码。`sys_user` 和 `sys_permission` 的种子使用 SYSTEM、空主体 ID、`migration:V20261117102501` 执行来源与初始版本 0。空库就绪记录的执行来源是 `credential-adoption:migration:V20261117102501`。

## 作用域、逻辑引用与审计

APP/TENANT/GLOBAL 作用域、唯一性、不可变历史和状态约束由现行结构和所属能力共同维护。逻辑引用由应用服务校验存在性、状态、归属和授权；写入、变更与删除使用所属事务和锁协议，并显式清理子记录或解除引用。Hold 与业务引用删除守卫继续生效。租户删除只串行化删除入口；具体并发边界见[租户删除与平台引用](../architecture/app-tenant-data-scope.md#租户删除与平台引用)。

正常维护使用可信 SYS_USER，或允许的空 ID SYSTEM 主体与独立执行引用。关键动作、行级最后修改和技术执行事实分别保存，参见 [AUDIT-ACTOR-001](quality-gates-scope.md#审计主体基线-audit-actor-001)。

## 配置与验收

初始化不创建 Capability、Skill、Release、模型、Sandbox 模板/Profile/Route、AI 用例/Prompt、工作流模板、文档模板或运行样例。知识库、长期记忆和评测从外部服务接入。模型、对象存储、MQ、MCP 和 Sandbox 等能力仍需真实配置、凭据及授权。

数据库门禁验证空库 Flyway 初始化、平台表和种子目录、零物理外键、Flyway 校验及无新增迁移时的重跑。运行 `python3 scripts/check_no_physical_foreign_keys.py` 检查 SQL 和内嵌 DDL，并校验基线。集成和部署结果须分别记录实际运行证据。
