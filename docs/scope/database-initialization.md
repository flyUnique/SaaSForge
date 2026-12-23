# 数据库初始化

日期：2026-12-22

当前发行将平台结构、最小目录种子和全部历史增量合并为一个 Flyway migration。空库只执行这一份脚本，脚本按原始版本顺序保留所有 DDL、索引、约束、函数、种子和清理逻辑。

[完整平台迁移](../../backend/saasforge-app/src/main/resources/db/migration/V20261222223000__complete_platform_schema.sql)直接创建 **406 张平台表、1 个视图、零物理外键**，并写入当前目录和空库就绪记录。Flyway 历史表单独管理，不计入平台表数。脚本中的历史分段注释用于追溯原迁移来源，当前空库只产生一个版本 `20261222223000`。

完整迁移保留原有的 IM 渠道、命令路由、钉钉卡片、附件收件暂存、角色数据范围、Agent 生命周期、工作流回执、文件解析保留设置、外部身份租户绑定和调度类型清理等变更。所有段落按时间顺序执行，后续新增 migration 仍须使用更晚的时间戳。

完整迁移后共有 **406 张平台表、1 个视图、零物理外键**。权限合计 384 项，含 322 项 API 动作和 62 项菜单权限。目录 405 行，加上 19 条就绪记录共 424 行。追加权限均未写入角色关联。上线前核对 [Agent 资源通配授权](../security/permission-design.md)和 ALL 数据范围。

MCP 连接启用状态从 `ENABLED` 一次性转换为 `ACTIVE`，停用值不变。配置更新不再接受状态，改由独立启停接口控制。切换前应暂停相关读写与派发，备份数据库，协调迁移与前后端切换。核对原启用和停用数量、权限及新操作回执后再恢复流量。旧服务不能与新状态混跑，回退须恢复匹配的应用与数据快照。

[Skill 退役检查索引](../../backend/saasforge-app/src/main/resources/db/migration/V20261222223000__complete_platform_schema.sql)用于跨租户反查同一应用内的共享版本引用、未结束运行及安装恢复点。仅追加索引，保留关联动作和技术过程记录的审计语义。普通建索引期间可能等待或阻塞写入，已有大表的环境应预留维护窗口。

结构基线直接声明文件解析的 `ROUTE_CONFIRMATION` 检查点、AI 模型与修订的 `APP` / `GLOBAL` 作用域，以及模型目录读取的 HTTP 服务商与派发约束。全局网关目录初始为空。

## 旧库与构建边界

当前脚本是经明确授权重写的完整初始化基线。曾使用旧迁移链或合并前脚本的数据库不能直接套用当前版本，应按环境数据处置方案重建空库或先完成独立迁移评估。Flyway 校验保持开启，`baseline-on-migrate` 和 `out-of-order` 保持关闭。

本地开发改用当前发行时，从源码 clean 构建，并指向新建空库。需要放弃已有本地数据库时，先确认将要删除的库、连接环境及数据处置范围。当前应用资源和 `saasforge-test-schema` 测试夹具共用同一组 SQL；构建产物不应带入旧版 `target` 缓存中的迁移。正常演进只追加版本更晚的 migration；已交付的基线受校验值门禁保护。

合并前的脚本仍可从 Git 历史追溯，当前源码目录只保留上述完整迁移文件。历次验证记录适用于各自记载的源码、时间和环境。

## 最小平台目录

下表统计完整迁移后的平台目录。

| 内容 | 数量与用途 |
| --- | --- |
| App 与客户端 | `sys_app`、`sys_app_client` 各 1 行，显式注册 `platform` 与 `platform-admin-web` |
| 租户及 App 关联 | `sys_tenant`、`sys_tenant_app` 各 1 行，内置 ADMIN 租户显式启用管理 App |
| 管理员、登录标识及关联 | `sys_user`、`sys_user_login_identifier`、`sys_user_tenant`、`sys_user_role` 各 1 行；登录标识由身份触发器创建 |
| 组织及成员关系 | `sys_org_unit`、`sys_org_member` 各 1 行 |
| 超管角色 | `sys_role` 1 行，仅 `SUPER_ADMIN`；不插入重复的超管权限与数据范围 |
| 权限目录 | `sys_permission` 384 行：322 项 API 动作及 62 项菜单权限 |
| 菜单目录 | `sys_menu` 10 行，包含身份同步和 AI 模型管理入口 |

初始目录的 13 张表共 389 行，历史增量再加入 16 行目录项；历史种子段落曾登记 20 条 `credential_adoption_batch` 就绪记录，完整迁移末段已清理废弃的 `NOTIFICATION_WRAPPED_SMS` 记录，最终保留 19 条当前空库就绪记录，合计 424 行。其余批次覆盖发布目标、外部 JDBC（含拒绝版本）、文件解析完成订阅、Agent MCP、签名 IM HTTP、SMTP、钉钉机器人、HTTP 服务商、Kafka、RocketMQ/RabbitMQ、沙箱控制面、托管函数、文件存储、电子签章、两类原生 OCR、微信支付及腾讯云短信；见[通用凭据离线采用](../security/credential-upgrade.md)。这些记录不包含供应商凭据，也不会启用外部连接。目录登记不会自动授予普通用户或租户角色权限。

管理员初始为 `DISABLED`，密码字段为 `!INITIALIZATION_REQUIRED`。应用仅用显式部署凭据激活，并记录 SYSTEM 初始化来源。SQL 没有可登录的通用密码。`sys_user` 和 `sys_permission` 的种子使用 SYSTEM、空主体 ID、`migration:V20261117102501` 执行来源与初始版本 0。空库就绪记录的执行来源是 `credential-adoption:migration:V20261117102501`。

## 作用域、逻辑引用与审计

APP/TENANT/GLOBAL 作用域、唯一性、不可变历史和状态约束由现行结构和所属能力共同维护。逻辑引用由应用服务校验存在性、状态、归属和授权；写入、变更与删除使用所属事务和锁协议，并显式清理子记录或解除引用。Hold 与业务引用删除守卫继续生效。租户删除只串行化删除入口；具体并发边界见[租户删除与平台引用](../architecture/app-tenant-data-scope.md#租户删除与平台引用)。

正常维护使用可信 SYS_USER，或允许的空 ID SYSTEM 主体与独立执行引用。关键动作、行级最后修改和技术执行事实分别保存，参见 [AUDIT-ACTOR-001](quality-gates-scope.md#审计主体基线-audit-actor-001)。

## 配置与验收

初始化不创建 Capability、Skill、Release、模型、Sandbox 模板/Profile/Route、AI 用例/Prompt、工作流模板、文档模板或运行样例。知识库、长期记忆和评测从外部服务接入。模型、对象存储、MQ、MCP 和 Sandbox 等能力仍需真实配置、凭据及授权。

数据库门禁验证空库 Flyway 初始化、平台表和种子目录、零物理外键、Flyway 校验及无新增迁移时的重跑。运行 `python3 scripts/check_no_physical_foreign_keys.py` 检查 SQL 和内嵌 DDL，并校验完整迁移文件。集成和部署结果须分别记录实际运行证据。
