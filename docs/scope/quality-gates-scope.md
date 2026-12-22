# 质量与交付范围

2026-11-05 Exchange 多数据库（AUDIT-ACTOR-001）：`V20261105110127` 仅扩展既有可独立维护配置版本表的数据库类型 CHECK，并约束 MYSQL/CLICKHOUSE 为 SQL_GUARD；不新增表、审计字段、数据重写或主体来源。创建、编辑、提交、审批、配置修订和安装动作沿用原可信 SYS_USER 与不可变历史；凭据 AAD 继续绑定完整 App/租户/资源版本。无新增或扩大审计主体缺口，无物理外键。

版本：scaffold-v2
日期：2026-10-13

## 验证层级

交付分别记录静态检查、focused tests、完整测试、应用装配、本地集成和真实外部验收。测试命令未运行、容器跳过、Provider 未配置或旧仓库测试通过都不能记作当前验证成功。

后端普通验证：

```bash
JAVA_HOME=$(/usr/libexec/java_home -v 21) mvn -f backend/pom.xml test
```

涉及 common、基础能力、装配或迁移的完整验证：

```bash
JAVA_HOME=$(/usr/libexec/java_home -v 21) mvn -f backend/pom.xml clean test
```

Surefire 默认限制每个测试 JVM 的最大堆为 3 GiB，Spring 测试上下文缓存最多保留 4 项。`saasforge-app` 的完整装配、MVC 和双环境测试按测试类使用独立 JVM，`forkCount=1`、`reuseForks=false`，串行执行并在每类结束后释放进程资源，避免不同完整上下文及测试静态状态在整个模块中累积。其他模块继续复用各自的测试 JVM。测试范围和断言保持完整；内存耗尽立即使测试进程失败，不能继续等待或登记通过。需要调整机器资源时可显式覆盖 `test.jvm.maxHeap` 和 `spring.test.context.cache.maxSize`，验收记录须写明实际配置；标准全量命令使用仓库默认值。

前端在 admin-web 中执行：

```bash
corepack pnpm lint
corepack pnpm typecheck
corepack pnpm test
corepack pnpm build
```

`corepack pnpm lint` 默认使用宿主的显式 ESLint 配置覆盖两个工程。`corepack pnpm test` 默认同时扫描 `admin-web/src` 和 `packages/platform-console/src` 的单元与交互测试；Playwright 用例由 `test:e2e` 独立运行。

宿主 Vitest 默认最多使用 3 个 worker，避免同时挂载多个大型 JSDOM 工作台耗尽本机资源。可用 `VITEST_MAX_THREADS` 覆盖上限；并发调整不改变测试范围或单用例超时。

共享 platform-console 的 Vitest/TypeScript 通过 admin-web 配置解析，修改共享包时同时验证共享包测试并对修改文件显式 ESLint；不能只跑宿主 tests 后宣称共享包已验证。E2E 只按实际运行的 fixture、浏览器和宿主构建报告结果。

前端交付同时执行[前端设计与交互规范](./frontend-design-standards.md)：

- `corepack pnpm --dir admin-web check:design` 和 `node --test scripts/tests/check-frontend-design.test.mjs`；原生文件协议与专业选择卡的例外必须在 `scripts/frontend-design-exceptions.json` 按实际用途登记并限制源码控件数量，新增同文件控件不得自动继承例外；普通表单和工具栏不适用例外。

- 共享主题与反馈必须在真实 ConfigProvider / Ant Design App 上下文验证，两种布局复用机制而不重复认证初始化。
- 涉及写入、编辑与查询的变更验证同步重复提交保护、失败保留输入、dirty 退出、确认取消和迟到响应隔离；不能仅以 loading 属性或 toast 调用作为证据。
- 浏览器检查桌面和小屏、键盘焦点、可访问名称、弹窗关闭与 reduced-motion；320 CSS px 普通内容重排，二维表格/画布在自己的容器滚动。
- 全前端改造需交付真实源文件盘点和入口覆盖矩阵，登记已合规实现与二维例外。静态扫描、局部自动化和受控 API fixture 不代表完整 WCAG 符合性认证或真实服务验收。

文档变更可不运行 Maven，但必须检查真实文件的空白错误与相对链接。仓库尚无基线追踪的文件时，`git diff --check` 不覆盖 untracked 文件，应另做内容检查并说明。

Spring Boot 4 基线迁移还必须单独核对依赖解析与无旧 starter、全 reactor 编译和 `clean test`、自动配置与应用上下文、实际 MVC/HTTP/SSE 的 Jackson 3 契约、MyBatis-Plus/PostgreSQL、MQ 适配器、打包和本地重启。前端四项命令及浏览器闭环按实际结果记录；未运行或外部服务不可达不能登记为通过。命令、测试数、跳过与限制见升级报告（历史资料已从开源副本移除）。

## 本机 PostgreSQL 测试端口

`saasforge-test-support` 只作为 `test` 依赖使用，除初始化 fixture 外，通过 Testcontainers 的 `CreateContainerCmdModifier` SPI 统一处理本机 macOS PostgreSQL 测试端口。Docker Desktop 的默认 wildcard 随机发布可能与已有 IPv4 loopback 固定发布重叠，使 `localhost:端口` 命中另一数据库；日志就绪不能证明 JDBC 连接的数据库身份。

仅在 macOS、Unix Docker socket、Testcontainers 发布地址为 `localhost`／`127.0.0.1`、镜像名称为 `postgres`（允许 registry 前缀）、5432/TCP 使用未指定地址的随机端口时，将发布地址设为 `127.0.0.1`，宿主端口仍由 Docker 分配。远程 daemon、其他宿主地址、Linux／Windows、其他镜像及显式 IP／固定端口保持原契约；实例自己的 modifier 仍可显式覆盖。SPI 构造不发现或连接 Docker，schema fixture 的非容器使用不受影响。

有 PostgreSQL 容器测试的模块必须显式声明 `saasforge-test-support` 的 `test` 依赖，不能依赖其他模块的测试依赖传递。此规则不进入业务运行时，也不改变 JDBC 凭据、业务 SQL、测试重试或容器启动超时。数据库冲突回归同时覆盖不同凭据和相同凭据，通过容器内与宿主 JDBC 的真实 cluster ID 比对判断是否串库。macOS 本机 Docker 的冲突集成测试不作为远程 Docker／其他系统的真实运行证据；环境分支由独立单元测试覆盖。

若 Docker 直接拒绝重复端口发布，冲突夹具只接受 Docker 异常中对应本次精确 loopback 端口的明确占用诊断，并再次检查原目标数据库身份；其他启动异常仍使测试失败，不使用泛化忽略或跳过。

历史根因、红绿证据和本次验证范围见 JDBC 测试容器端口冲突排查（历史资料已从开源副本移除）。

使用本机 macOS Docker Desktop 且随机端口以 IPv4 回环地址发布时，可让 Testcontainers 测试进程直接连接同一个地址，避免 `localhost` 解析到 IPv6。复跑时记录实际配置：

```bash
JAVA_HOME=$(/usr/libexec/java_home -v 21) TESTCONTAINERS_HOST_OVERRIDE=127.0.0.1 mvn -f backend/pom.xml clean test
```

该设置只传入本次 Maven 进程及其测试进程。远程 Docker daemon 使用其实际可达的测试宿主地址。

## 本机 Poppler 测试

文件解析的真实 Poppler 用例优先从 `PATH` 查找 `pdftoppm`，其次查找当前用户的 Codex 运行时缓存，用 `pdftoppm -v` 的输出注册实际安装版本。可同时传入 `-Dfile.parsing.test.pdftoppm=/absolute/path/to/pdftoppm` 与 `-Dfile.parsing.test.poppler-version=<version>` 验证指定版本。显式配置不可用或版本不匹配会使测试失败。两项属性均未指定且本机没有可用可执行文件时，真实 Poppler 用例会按外部依赖跳过。部署仍按精确版本和二进制摘要验证 Poppler。

## 模块和数据门禁

- common/modules 不通过 POM、import、反射、Spring 扫描、配置规则或逻辑引用依赖 app/独立业务模块；业务能力通过所属端口装配。
- 所有模块禁止新增物理外键；运行 `python3 scripts/check_no_physical_foreign_keys.py` 检查生产/测试 SQL 和 Java/XML 内嵌 DDL，两份初始化基线同样扫描，不提供历史语句豁免，并独立校验已交付基线 hash。Git 工作区检查已跟踪文件和未被忽略的未跟踪源码，不扫描本地忽略的草稿或构建产物；已跟踪文件不会因后来新增的忽略规则而豁免。非 Git 源码目录仍扫描全树。完整迁移后的应用 schema 外键数必须为零。源码门禁自身回归使用 `python3 -m unittest discover -s scripts/tests -p 'test_no_physical_foreign_keys.py'`。
- `NoPhysicalForeignKeysSchemaPostgresTest` 覆盖结构/种子两阶段新库初始化、填充数据后的 Flyway 重入，以及非外键约束、索引、表/视图和种子保持。关系变更还必须验证所属服务的逻辑存在性/状态/作用域校验、事务回滚、并发和显式删除/解除引用，保留 Hold 与引用守卫；直接 SQL 不再报外键异常不表示业务入口应接受非法关联。
- 默认规则只注册通用机制和扩展点；行业用途、权限、事件映射和文案在业务模块注入。
- APP 元数据从应用入口贯穿 Domain、Command/Query、Repository、Entity、SQL、事件、任务和审计；双 App 同 code 证明无串读/串写/错误默认回退。
- GLOBAL 元数据有独立 scope、查询与唯一索引，空 App 不代表兼容默认值；PLATFORM 执行有白名单和平台租户约束。
- 租户运行表非空 tenant_id；写入和读取都从可信上下文过滤，客户端不能覆盖身份或作用域。
- 新增平台表必须同步租户删除用途的 `db/platform-owned-tables.txt`；`IamTenantDeletionPostgresTest` 强制它与完整迁移后的平台表集合相同（排除 Flyway history）。独立业务表通过自己的 `IamTenantDeletionGuard` 参与，不自动混入平台清单；明确租户语义列及并发边界见[租户删除设计](../architecture/app-tenant-data-scope.md#租户删除与平台引用)。
- 事件 context 使用标准 App/Tenant 键，payload 不用于恢复安全身份。
- 内部 ID 为 Long/bigint/ASSIGN_ID，对外 JSON/OpenAPI 为 string。
- 正常演进只追加 migration；增量约束和数据迁移需真实 PostgreSQL 验证。经明确授权重整空库基线时，历史脚本留在对应发行的 Git 历史，新发行不支持旧库原地升级。
- 自动配置/Mapper 扫描/条件变更有 ApplicationContextRunner；app 关键链路另有 context smoke。

当前 25 类统一发布的支持、真实双环境测试及外部验收边界见全量验收记录（历史资料已从开源副本移除）。

## 审计主体基线 AUDIT-ACTOR-001

2026-12-12 Agent 目录启停（`V20261212193800`）。`agent_directory_action` 是不可变动作历史，禁止 UPDATE、DELETE。仅接受 ADMIN 租户中通过 Bearer 认证的 SYS_USER。主体、操作租户与 App 来自可信上下文，资源所属租户独立记录。操作、原因、影响数量、修订、发生时间和请求摘要与目录更新同事务写入。MCP 连接仍属可变配置，状态词汇归一不伪造用户修改或提升修订号。新增 GLOBAL 权限由 SYSTEM 写入，主体 ID 为空，执行来源为 `migration:V20261212193800`。不新增或扩大主体缺口。

2026-12-12 版本退役、废弃、解绑与空资源删除（`V20261212212337`）。`agent_lifecycle_action` 是不可变动作历史，只允许追加。原操作租户、App、SYS_USER 与请求摘要、精确目标、修订、原因、影响快照及时间随状态变更原子写入。废弃保留原版本及操作记录，不写入退役主体。新增六项权限由 SYSTEM 写入，主体 ID 为空，执行来源为 `migration:V20261212212337`。MCP 工具暂存保留创建人，发布须重新核对发现依赖并写入原生发布选择。未新增主体缺口。

2026-12-12 手动启动（`V20261212212825`）。`workflow_run_execution_authority` 仍为执行授权技术过程记录。新字段仅与原始执行授权一起创建，保存 Bearer SYS_USER 的手动启动请求标识和摘要，作用域取自真实主体、App 和租户。不得把请求标识当作主体 ID，或在回执中复制业务输入。未新增主体缺口。

2026-12-12 Skill 废弃、草稿删除和策略约束（`V20261212220226`、`V20261212220454`、`V20261212220530`）。`agent_skill_release` 保留版本内容，废弃原因、SYS_USER 和动作时间记入只追加的 `agent_skill_lifecycle_action`。`agent_draft_deletion` 为不可变动作历史，保存操作租户、可信 SYS_USER、草稿 ID、原修订、请求摘要、原因、时间及追踪标识。草稿和其关联在同一事务中解除，重建不得使历史修订重新可写。`agent_policy` 仍是可独立维护的配置，新增修订直接激活，退役不得改写原激活人和时间。

2026-12-12 Skill 生命周期（`V20261212182358`）。`agent_skill_lifecycle_action` 为不可变动作历史，数据库禁止更新和删除。只允许管理租户的 SYS_USER，操作租户和主体来自已认证的 Bearer 上下文。元数据所属 App、可空的资源租户、操作租户与动作主体分别记录。动作原因、调用标识、版本、时间与退役影响在同一事务保存，不以动作历史替代版本本身的退役人。两项权限属于既有可维护配置目录，以 SYSTEM、空 ID 和 `migration:V20261212182358` 记录来源。仅加索引的技术过程与关联表保留原审计语义。无新增或扩大主体缺口。

2026-11-28 IM 平台渠道（`V20261128234111`）。`im_provider_channel` 是当前 App 和租户的独立配置，行级创建和最后维护人均为真实 SYS_USER。`im_provider_runtime` 是技术租约和续传过程，来源是经校验的渠道与实际运行租约。`im_provider_reply_address` 是不可变路由事实，使用真实入站消息作为执行引用。`im_provider_enrollment` 是有期限的接入技术过程，保留真实发起用户与会话，终止后清除临时凭据。`im_delivery.provider_dispatched_attempt` 记录真实投递尝试准入。无物理外键，无新增或扩大 AUDIT-ACTOR-001 主体缺口。

2026-11-29 IM 原生命令（`V20261129093226`）。`im_provider_route` 是按 App、租户、渠道和发送人话题隔离的技术代次记录，每次推进以同事务写入的命令回执为执行来源。`im_message` 的 SYSTEM 回执保留空发送人 ID，原 `im_inbox` 和仅用于投递的 `im_dispatch` 保留绑定会话验证出的真实 SYS_USER，Agent 取消继续通过既有 `CANCEL_REQUESTED` 历史记录真实动作人。无物理外键，无新增或扩大 AUDIT-ACTOR-001 主体缺口。

2026-11-29 IM 附件与钉钉卡片（`V20261129094547`、`V20261129093320`）。`im_provider_attachment_inbox` 是短期技术过程，保留已验证的外部事件、绑定、会话和租约引用。生成的文件及关联动作使用该绑定恢复的真实 SYS_USER。`im_provider_dingtalk_card` 是已验证派发及逻辑 Run 的技术投递过程，保留供应商操作代次及回执。无物理外键，无新增或扩大 AUDIT-ACTOR-001 主体缺口。

2026-11-29 IM 供应商托管凭据（`V20261129123750`）。可独立维护的 `im_provider_channel` 保留原 SYS_USER 创建和最后维护事实。离线采用以真实 SYSTEM 执行引用导入材料并建立关联，分别保留 `credential_action` 的不可变导入动作和 `credential_binding` 的绑定动作，SYSTEM 主体 ID 为空。来源和用途均按原 App、租户及渠道核对。无物理外键，无新增或扩大 AUDIT-ACTOR-001 主体缺口。

2026-11-28 AgentScope 升级。会话状态及 workspace 为技术过程记录，写入版本元数据沿用可信 App、租户、Run、任务与租约 fence。无表结构或操作主体变更。

2026-11-18 文件解析路由确认。结构基线在既有技术过程表 `file_parse_checkpoint` 中声明 ROUTE 专用检查点类型。ROUTE 等待保留真实 SYSTEM 执行引用和空主体 ID，人工选择保留当前可信 SYS_USER、动作时间和理由。继续执行沿用同一请求与任务的 App/租户作用域，未增加审计主体缺口。

2026-11-17 空库基线。`credential_import_entry` 是 PLATFORM 技术过程，每条导入事实必须归属具体批次与尝试；记录原来源坐标、目标绑定、授权摘要及真实导入/验证执行来源，不保留早期一次性账号迁移的源审计快照。`credential_adoption_batch` 是 PLATFORM 协调过程，空库就绪记录以 `credential-adoption:migration:V20261117102501` 溯源，不能作为供应商配置或个人操作的证明。目录种子的审计来源统一为 `migration:V20261117102501`。下面按日期记录的迁移编号与执行引用属于各自历史交付。

2026-11-14 入站 MCP Server 管理。`mcp_server` 为 TENANT 可变配置，允许持 Bearer 的已认证 SYS_USER 维护，应用服务从可信会话传递 App、租户和创建/修改主体。`mcp_server_tool` 为聚合内明细，与主表在同一事务替换，由聚合根记录维护主体。创建与修改使用租户守卫锁协议，工具选择以聚合版本防止陈旧覆盖。`mcp_server_action` 为创建、工具清单变更、启停和移除的不可变动作，保留可信 SYS_USER、时间、Server 标识、版本和当时生效的配置。Server 及工具明细阻止所属租户删除。Server 移除后的动作保留至显式删除租户，由删除事务在全部守卫通过后清理。新增权限目录事实使用 SYSTEM 空主体和迁移执行引用。无新增或扩大主体缺口。

2026-11-11 微信支付凭据接入。商户修订是不可变配置事实，平台选择是可独立维护的配置，选择事件是不可变动作，App 授权是关联动作。人工配置保留实际 SYS_USER，离线配置保留空主体 ID 和原维护执行引用。支付尝试固定关系与派发记录是技术过程，保留原租户、来源 App、支付、尝试、凭据绑定代次及适用的原迁移执行引用。存量原尝试不改业务状态；历史待核对按原尝试保留，供应商回执与原交易身份经过实际验证才推进。所有关联使用逻辑引用。

2026-11-10 外部 JDBC 凭据接入。配置修订保留不可变版本事实。人工修订沿用真实 SYS_USER 创建人，离线导入生成的修订记录空主体 ID 和实际维护执行引用。新增 `exchange_jdbc_credential_revision` 保存关联动作，其人工绑定主体由同一事务的凭据绑定事实提供，迁移主体由切换收据提供，安装继承主体来自精确安装候选及配置修订的真实创建人。所有关联使用 App/租户形状与逻辑引用，数据库保留零物理外键。

2026-11-08 通知目标驱动路由：`messaging_binding` 为既有可维护配置主表，仅允许可信 SYS_USER；`V20261108005109` 调整默认选择与可用性的 CHECK，不新增表或主体字段。取消默认沿用真实会话维护主体、CAS 和不可变 SET_DEFAULT 动作（before 为原修订、after 为空）；创建主体不变，幂等取消不伪造修改。双 App、GLOBAL 独立默认、越权拒绝、旧版本冲突及动作失败原子回滚以 `TargetDrivenDefaultPostgresTest` 验证；无新增或扩大主体缺口。

结构和种子两份基线从空库创建 395 张平台表、1 个视图和 389 行最小平台目录（含 368 项权限与 10 条菜单），物理外键为零。各表审计类型、允许主体子集和可信来源由结构及所属能力声明。主键、唯一性、CHECK、NOT NULL、不可变历史和领域保护继续验证。[数据库初始化](database-initialization.md)规定新库与旧校验值边界；历史验证记录（历史资料已从开源副本移除）只适用于记载的源码和环境。

`async_job.steps_payload` 是关联实际 job/attempt 的技术检查点，请求人和 SYSTEM 执行来源分别保存。`data_retention_hold` 的创建与释放为可信 SYS_USER 动作，变更不能覆盖原动作人、原因和时间；凭据秘密销毁不能冒充普通用户编辑，也不构成业务中央审计自动接入。

内部目录身份新增结构由 [当前结构基线](../../backend/saasforge-app/src/main/resources/db/migration/V20261117102500__initialize_platform.sql) 声明：`sys_user` / `sys_user_external_identity` 是 GLOBAL 可变聚合，创建与修改仅允许可信 SYS_USER 或空 ID、真实执行引用的 SYSTEM，并保持创建事实与版本约束；`iam_user_directory_sync_run` 为带真实 App/操作租户的技术过程，请求人与实际 SYSTEM 执行来源分开；`iam_user_directory_sync_item` 为不可变处理动作；`auth_external_login_attempt` 为租户选择前的 App 认证技术过程，保存匿名请求引用、验证后的本地身份及期限，不存 token。不得将员工外部 UUID 作为操作主体，不提供未知历史作者修补路径。用户写入口与会话来源的实施验证随对应任务记录，结构测试不代表扫码或真实同步已经验收。

每项能力按真实持久化和执行链路验证审计主体。主体 ID 必须表达已注册身份，技术执行来源使用独立引用。表级字段、中央日志和不可变动作分别验收，不能只凭静态字段目录宣称全库合规。

新增或修改持久化表，先声明审计类型：

| 类型 | 最小契约 |
|---|---|
| 可变聚合/可独立配置 | 创建人与最后修改人、时间；多主体使用 type/id |
| 不可变事件/日志 | 动作主体与发生时间；关键动作追加历史 |
| 技术过程 | 请求人、触发人、job/consumer/event 和真实执行引用 |
| 明细/关联动作 | 聚合审计或 bound/granted/revoked 等语义动作主体 |

可信主体由应用服务从 SecurityContext 或已验证的任务/事件恢复，并显式传递到 Domain/Repository/SQL。无稳定 SYSTEM 注册身份时 ID 为空且来源明确，禁止 0、默认用户、任务 ID 伪造主体。请求发起人和实际执行者分开；代表发起人执行必须声明代理契约。

创建主体不被覆盖，实际修改同步更新主体/时间/乐观锁；客户端主体字段拒绝。中央审计、行级主体和不可变动作事实不能互相替代。每次交付说明基线被消除、保持还是扩大，并提供实际证据；不扩大是准入条件，不能据此宣称全库合规。

审计类型与来源登记：

- e签宝凭据接入的 `esignbao_provider_revision` 保存不可变 GLOBAL 注册，`esignbao_provider_selection` 是带创建人、最后维护人及版本的 GLOBAL 配置。App 使用授权由 `esignbao_provider_app_grant` 保留真实授权动作。在线管理只接受当前可信 SYS_USER，离线采用保留 SYSTEM 空主体 ID 和实际执行引用。`esignbao_execution_pin` 和 `esignbao_provider_effect` 保留原租户、来源 App、供应商修订、绑定代次及技术执行事实。效果准入使用实际 Job 物理尝试，人工撤销记录请求人和真实会话，未确认结果保留原准入。两表进入平台租户删除守卫，材料取用与出站准入日志沿用现有机制。无新增或扩大 AUDIT-ACTOR-001 主体缺口。

- OCR 原生供应商的 `ocr_native_provider_effect_pin` 与 `ocr_native_provider_result` 是技术过程表。前者保存已验证的来源 App、租户、原始 Job 和效果绑定。后者通过同一作用域的发送记录关联真实 Job/attempt，在业务产物发布或所属 Job 清理时删除。两表沿用真实 Job 执行来源，SYSTEM 主体 ID 为空，无新增或扩大 `AUDIT-ACTOR-001` 缺口。

- `ocr_native_provider_registration` 记录不可变 GLOBAL 目标坐标。在线登记来自当前可信平台 SYS_USER，存量来源经采用批次核验。绑定、激活及 App 授权变更在 `ocr_native_provider_management_action` 追加真实维护动作。`ocr_native_provider_app_grant` 保存 App 关联的授予、撤销和来源。`ocr_huawei_historical_target_alias` 是精确到 App、发布版本和节点的技术关联，由真实 SYSTEM 切换回执建立，随后只追加一次替代目标资格。相关表纳入平台表清单。

- `file_parse_delivery_subscription` 是 TENANT 可独立维护配置主表。可信 SYS_USER 维护保存实际会话主体，存量导入保存空主体 ID 和真实 `credential-adoption` SYSTEM 执行引用。创建事实保留，修改推进版本 CAS。绑定和解绑主体由 `credential_binding` 关联动作保存。`credential_version` 的签名长度是不可变版本事实，继承实际写入主体，既有版本的未知长度保持为空。Worker 用量事实保存真实 App/租户和 AsyncJob/attempt，SYSTEM 主体 ID 为空。无新增或扩大 AUDIT-ACTOR-001 缺口。

- 通用凭据的版本/动作、关联准入、OAuth 技术过程以及显式 PLATFORM 根密钥排空/退役，按[凭据材料生命周期清单](../security/credential-material-lifecycle.md#审计分类)登记。重包仅更新独立 crypto CAS 与实际执行引用，不伪造维护人、不改变业务版本；无新增或扩大 AUDIT-ACTOR-001 主体缺口。此项为未合并功能迁移，不能改写上文已交付48份基线事实。

权限目录结构、审计类型及维护约束登记在[结构基线](../../backend/saasforge-app/src/main/resources/db/migration/V20261117102500__initialize_platform.sql)，最小权限目录登记在[平台种子](../../backend/saasforge-app/src/main/resources/db/migration/V20261117102501__seed_platform.sql)。`sys_permission` 初始化使用 SYSTEM、空主体 ID 与明确的 migration 执行来源，创建和修改时间一致、版本从 0 开始；不伪造历史作者。IAM 权限、文档和工作流维护共用 `MetadataMaintenanceActor`，不保存历史 provenance。正常维护来自可信上下文，创建事实不可改，编辑采用精确版本 CAS，无变化不推进版本。新库只接收现行审计契约。

2026-10-12 的新库聚合保持各表的审计类型、允许主体和可信来源约束，未新增或扩大 `AUDIT-ACTOR-001` 缺口。权限种子只记录本次初始化，所有条目从版本 0 开始；不继承旧迁移中的修改计数或执行引用。独立中央审计的不可变、留存脱敏与 payload 安全机制继续由其核心测试覆盖。

2026-10-16 已取消全部业务向中央审计的接入，不删除既有数据或原生事实，也不扩大行级主体缺口。后续接入须先声明具体用例并验证主体、作用域、摘要和事务边界；当前变更必须验证业务可用且中央零新增，实际结果按本次报告登记。见[按需接入设计](../foundation/audit/integration-design.md)与本次解除及验证（历史资料已从开源副本移除）。


| 表 / 能力 | 审计类型 | 当前契约 |
|---|---|---|
| metadata_version_route_policy | 可独立维护配置 | 完整 APP/TENANT/GLOBAL owner；SYS_USER 创建人非空真实 ID，修改允许 SYS_USER 或明确 SYSTEM 空 ID 与独立执行引用；同根锁、精确 CAS、创建事实不可改。 |
| metadata_version_route_revision | 不可变动作历史 | 关联真实 policy，保存精确策略/版本快照、可信操作主体、时间、理由；SYSTEM 观测记录独立执行来源，不能以请求者冒充实际执行者。 |
| metadata_version_route_binding | 不可变受理事实 | 同业务事务冻结首次选择、精确版本/摘要/依赖、幂等键/指纹与声明允许的已注册请求主体；无注册 SYSTEM 使用独立审计主体与来源，不得伪造绑定主体 ID；resource owner 与 runtime source_app_id/tenant_id 分开，报表执行及 FIXED 计划通过受理服务在同一事务校验同作用域逻辑引用。 |
| agent_policy / metadata_native_installation_action | 不可变策略发布及动作 | 已发布正文与 RETIRED 行受 SQL 保护；普通管理和安装共用作用域锁、保留历史的最大版本号及有效初始计数器。发布、撤回记录可信 SYS_USER、真实入口 App、操作租户与材料引用，放宽检查当前启用的独立权限。两个 App 的实际 PostgreSQL 及并发回归已验证；真实贡献者及双环境 APP/TENANT 发布、原生读取与恢复已接入，最终门禁见全量验收记录。 |
| agent_release / agent_skill_release 与原生依赖关联 | 不可变版本与关联事实 | 所属服务保留实际创建、发布、退役主体与时间，安装/恢复追加真实原生动作；明文版本导出保留当前授权与精确版本校验，当前不追加中央访问摘要，也不为此开启应用写事务。SQL 拒绝正文、依赖和已完成生命周期改写/删除，恢复产生新版本，序号递增。两个 App 的 APP/TENANT 原生 PostgreSQL 发布、历史导出、保留与恢复已通过；目标绑定、父定义继承、CURRENT/PINNED 头像、统一贡献者与当前会话校验均有真实双环境回归；外部 MCP/模型执行不属于本机验收，最终门禁见全量验收记录。 |
| sandbox_template / sandbox_profile / sandbox_provider_route | 独立配置的固定版本发布 | 冻结正文、归属、创建主体与首次发布时间；启停更新真实主体、时间和计数器，安装/撤回追加不可变原生动作。两个 App 与 GLOBAL 的真实 PostgreSQL 已验证三类完整定义、固定版本保护及真实撤回状态资格。目标凭据绑定、真实本地 HTTP 健康探测与跨模块最终发布已有双环境回归；真实 Sandbox 执行仍需部署环境验收。 |
| sys_role_data_scope_action | 不可变关联动作 | 当前差集与授予、撤销事实同事务写入。手工维护及删除从可信上下文读取 SYS_USER、来源 App 与追踪号。初始化使用空主体 ID 的 SYSTEM，由实际执行 ID 关联发起人和固定模板版本。未变绑定保留原 ID 和时间，不推定历史主体。 |
| sys_tenant_app_initialization_publication | 不可变原生发布动作 | 实际 SYS_USER 发布人与发生时间来自已验证的初始化管理入口，关联同 App/模板的真实发布版本；冻结完整定义及发布时展示信息，SQL 拒绝改写动作。安装复用统一 NativeInstallationJournal 保存安装/恢复来源，原创建主体保留，选择变更推进真实修改主体与 CAS。装配、双 App、历史保留和初始化不执行的原生与协议回归已通过；统一协调、真实会话及两 App 的非空配置发布与恢复已有双环境回归；不执行租户初始化授权。 |
| ai_prompt_installation_withdrawal / AI Prompt 发布历史 | 关联撤回选择 / 不可变发布内容 | 撤回标记精确关联实际 App/资源租户、UseCase ID/行版本与统一 NativeInstallationJournal 的真实 RESTORE 动作，操作主体和时间由该动作保存；普通禁用不冒充撤回。运行读取仅忽略版本仍匹配的撤回选择，租户覆盖撤回后恢复 App 共享选择。Prompt 与 UseCase 配置在所属服务内双 CAS 原子发布，原创建主体保留、真实修改主体推进；发布正文不可改写或删除，RETIRED 不重新激活，恢复生成新的实际发布版本。两个 App、App/租户作用域与撤回共享配置的原生数据库回归已通过；统一贡献者、真实 UseCase/Prompt 运行选择及两 App 多 owner 发布与恢复已有双环境回归；不宣称外部推理成功。 |
| metadata_installation_selection_action / message_rule_installation_status | 不可变安装选择动作 / 关联状态事实 | 统一动作保存真实 SYS_USER、入口 App/租户、安装/计划/材料、精确前后版本与时间；消息状态通过完整作用域逻辑引用关联该动作，所属发布服务校验动作及归属，原生规则创建主体保留、实际修改主体推进。SQL 验证真实 owner、发布头与原生行计数和合格撤回，禁止改写动作；两个 App、入口与资源租户不同的 PostgreSQL 基础链路已验证，逐类型真实 IAM 会话与不可变应用回执回归接入全量门禁，实际结果见全量验收记录。 |
| message_template_installation_publication / metadata_native_installation_action | 不可变安装发布 / 撤回动作 | 真实 SYS_USER 与原始入口 App/租户，关联原生模板、发布/归档计数、完整渠道/作者选择与安装材料；不复制正文历史。两 App 原生 PG 与当前应用装配、用户停用阻断已验证；真实 Contributor、目标静态资源授权、INBOX 投递和多渠道恢复已有双环境回归。 |
| metadata_environment_binding / metadata_environment_binding_revision | 可维护配置 / 不可变绑定动作 | 类型化资源引用；主表独立保存可信维护主体，修订保存实际绑定主体；明确 SYSTEM 使用空 ID 与独立执行来源。新库直接使用当前完整字段，不导入旧窄引用或补造原维护人。 |
| metadata_release_attachment / metadata_release_artifact.attachments_json | 技术过程 / 不可变内容描述 | 传输保存可信 SYS_USER 请求人、SYSTEM 空 ID 执行者及独立 transfer 引用，精确来源和目标文件归属分开；尝试、完成与撤回继续通过原生传输状态、计数与执行引用约束，当前不追加中央摘要。File 原生资产和绑定与接收回执在同一短事务登记或完成，存储 IO 在事务外；File 绑定保留实际 SYSTEM 执行引用。当前 PostgreSQL 接收与原生 File 测试已验证，跨环境各类型的目标 File 作用域/绑定校验和不可变应用回执纳入双环境验收。 |
| metadata_installation_material / metadata_installation_material_dependency / metadata_installation_material_file / metadata_installation_native_candidate / metadata_installation_gate_evidence | 技术材料及关联事实 / 不可变校验动作 | 材料保留可信 SYS_USER 请求人与实际 SYS_USER 或 SYSTEM 执行者，SYSTEM ID 为空且执行来源独立；候选与依赖按完整 App、操作租户、安装、计划版本、源版本和目标 owner 关联；审批仅允许真实 SYS_USER。证据精确绑定材料、目标、依赖、绑定和文件摘要及有效期。材料使用的原生附件禁止撤回或删除；各所属模块通过精确材料与当前动作证据消费；PREPARE 仅保留不可变事实，INSTALL/RESTORE 重新校验当前会话和动作授权。 |
| metadata_installation_preparation | 不可变技术准备尝试 | 每次准备保存完整门禁集合、目标候选关联、验证结果和实际执行者；原始请求人保留于材料，重试不覆盖它。SYSTEM ID 为空并记录独立执行引用。按 App、操作租户、安装和计划版本隔离；待审核、待预览状态重启后重新计算，不从任务成功状态推导 READY。 |
| bi_dataset_version_seal / bi_metric_version_seal / bi_dimension_version_seal / bi_chart_version_seal / bi_dashboard_version_seal | 不可变技术准备事实 | 完整父配置与原生内容快照绑定真实 App、安装、计划版本、材料摘要和 SEALED 候选；记录可信 SYS_USER 的实际准备动作，禁止改写操作者草稿。历史缺失快照不可执行。 |
| report_version_seal | 不可变技术准备事实 | 保存真实 App、安装、计划版本、完整材料摘要、step、父配置与 SEALED 候选及可信 SYS_USER；新增封存必须带完整引用，缺少引用的历史记录不能进入原生准备校验或执行。发布预览和 finalizer 使用相同精确引用。两个 App 的 PostgreSQL 测试已证明其他计划、其他材料和其他 App 无法消费候选；所属报表 PINNED、指定版本复用及不可变撤销动作已有两个 App 的 PostgreSQL 验证；完整九类 Reporting/BI/Exchange 闭包、真实运行和恢复已有双环境回归。 |
| bi_native_publication / bi_native_publication_withdrawal | 不可变发布与撤销动作 | 发布保存真实原生版本、候选、材料、CURRENT/PINNED 意图及可信 SYS_USER；撤销独立保存真实撤销人与时间、原因，保留原发布事实。所属发布服务校验真实版本与指针，既有领域保护继续生效，已撤销版本不可复活或删除。Dataset、Metric、DIM、Chart、Dashboard 的所属原生发布器均已有两个 App 的 PostgreSQL 发布、固定版本复用、撤销及不可变记录验证；跨环境适配器与完整图的原生运行、依赖选版及恢复已有真实双环境回归。 |
| report_native_publication / report_native_publication_withdrawal / report_native_dependency_selection | 不可变发布与撤销动作 | 精确关联原生 Report 版本、完整准备引用、候选、定义与编译计划摘要、CURRENT/PINNED 意图及可信 SYS_USER。不可变依赖选择表独立保存每个实际 Dataset/Metric 版本的 CURRENT/PINNED 选择；SQL 校验真实 App、版本、原生摘要和完整集合，恢复与最终校验读取原选择，撤销依赖仍阻断。撤销保留原发布人和不可变专门动作，版本推进为 WITHDRAWN，不能执行、删除或复活；两个 App 已验证固定版发布、指定版本复用、撤销和 SQL 历史保护。原生事务代理及回执计数按当前数据库事实校验。Dataset/Metric/Report 的统一回滚已用两个 App 验证：只撤销本次分配的新版本，复用既有版本保持发布；完整固定选版与九类闭包的统一协调已有双环境回归，最终门禁见全量验收记录。 |
| exchange_installation_candidate / exchange_installation_validation / exchange_installation_candidate_review | 不可变技术封存 / 目标验证 / 提交与审核动作 | 精确关联 App、owner、操作租户、安装、计划版本、材料、类型、原生父与版本、内容和完整绑定摘要；封存、真实目标验证、提交和审核记录实际 SYS_USER，原生创建/最后编辑人独立校验。校验证据不可变，最长有效期 600 秒；审核同时经过所属服务及数据库证据门槛，没有历史伪造回填。普通参与人不能审核，受控超管例外保存真实角色、动作人和理由；SQL 拒绝改写封存、终态审核和不匹配快照。两个 App 的真实 PostgreSQL 已验证三类候选归属、计划/材料隔离和不可变记录；所属最终发布及统一协调链路已有双环境 APP/TENANT 回归，不新增或扩大主体缺口。 |
| audit_log | 不可变日志 | 独立机制及既有 APP / PLATFORM 历史保留；动作主体和独立 execution_reference、完整作用域去重不变，当前没有业务生产方 |
| file_asset.upload_maximum_bytes / 内部上传预留 | 技术过程，复用现有文件生命周期 | 仅内部远程上传记录正数字节预算，实际 SYSTEM 主体 ID 为空；来源 App 和独立 execution reference 由同事务 file_binding 保存。完成/取消沿用资产状态与版本；取消后清理可重试，历史绑定/解绑事实保留。删除 grant 表，不伪造创建或修改主体，不新增或扩大 AUDIT-ACTOR-001 缺口。 |
| file_binding | 关联动作 | 来源 App、绑定与解绑主体、独立执行来源；本次移除文件授权仍保留该表及现有主体约束。 |
| todo_item | 可变聚合与关闭动作 | 来源 App、明确关闭主体；SYSTEM 关闭必须保留实际关闭来源 |
| file_parse_preprocess_unit | 技术过程 | 请求锁下从真实请求复制 SYS_USER/CUSTOMER 发起人正 ID 或 SYSTEM 空 ID；实际执行来源为独立 async-job/preprocess-unit 引用。每次写入校验 tenant/sourceApp/request、实际 receipt、generation、attempt 和随机 lease，不设置伪造创建/修改人。 |
| file_parse_preprocess_unit_output | 不可变关联动作 | 仅在产物、关系和单元成功同一事务内插入；保存真实 execution_ref/发生时间、角色/顺序与产物摘要。两表均纳入平台租户删除守卫，AUDIT-ACTOR-001 无新增或扩大缺口。 |
| file_parse_flow_run / file_parse_flow_node / file_parse_flow_attempt | 技术过程 / 技术尝试 | 完整 tenant/sourceApp 与真实 request、ROOT/REPAIR 或 Debug RunCase 归属；run 从所属对象复制真实 SYS_USER/CUSTOMER/SYSTEM 请求人，Debug 只允许 SYS_USER；无注册 SYSTEM ID 为空并保存独立 execution_ref。节点/尝试不补造创建人与修改人，实际子 Job、attempt/token、监督代次和固定窗口分别保存；首次计划/输入不可改，计数不重置，终止 attempt 不改写。 |
| file_parse_flow_decision / file_parse_flow_item / file_parse_flow_dependency | 不可变技术事实 / 不可变展开 / 关联动作 | scope、真实父过程、发生/冻结/绑定时间和独立 execution_ref 显式保存；不伪造创建/修改主体。普通 UPDATE/DELETE 被同一行不可变保护拒绝；所属留存路径使用真实 owner 锁、引用/未知效果守卫及事务内限定 Run 的清理标记，明确按依赖顺序删除，不模拟物理外键或级联。六表均纳入平台租户删除清单；原生准备和确认是追加的不可变决策类型，来源效果仍由原生能力保存，未新增或扩大 AUDIT-ACTOR-001 缺口。 |
| file_parse_stage_receipt / file_parse_execution_unit / file_parse_debug_run / file_parse_debug_run_case 的 Flow 等待字段 | 既有技术过程扩展 | WAITING_NODES、待完成标记、真实 FlowRun、监督 generation/attempt 与执行窗口不替代原请求人或 Job 来源；生产 receipt 与 Debug owner 分开，普通协调 tick 不提升业务执行代次，不通过 0 主体或默认 App 补齐。 |
| sandbox_execution | 技术执行过程 | 显式 APP/租户、真实 Job/attempt、可信 requested_by 与独立 SYSTEM execution_reference；一次派发和实际实例/进程/操作/分块读取来源分开。原始来源与已保存返回不可改写，取消后只细化原生事实；不伪造创建/修改主体，AUDIT-ACTOR-001 无新增或扩大缺口。 |
| managed_function_invocation | 技术执行过程 | APP/租户、真实物理 Job/attempt、冻结目标与输入、可信 requested_by 和独立 SYSTEM execution_reference 显式保存；原始身份与返回不可变，UNKNOWN 仅由所属能力明确返回细化，取消后不改调用方状态。不保存 URL、请求头或回调令牌；不伪造创建/修改主体，AUDIT-ACTOR-001 无新增或扩大缺口。 |
| notification_dingtalk_robot_credential | 所属账号配置及绑定关联 | 精确 App、租户及账号 CAS。配置创建人与最后修改人由 `message_channel_account` 保存，绑定与解绑由 `credential_binding` 记录实际动作主体。导入关联保存独立维护来源。 |
| message_delivery.dingtalk_effect_* | 技术执行事实 | 发包事实保留原投递、领取版本、当前策略、真实 Job 尝试或授权人工会话。SYSTEM 用量保留空主体 ID 和真实执行引用。 |
| file_parse_execution_unit | 技术过程 | tenant/sourceApp/request/group 精确逻辑引用；发起人复制已验证请求，SYS_USER/CUSTOMER 为真实正 ID，SYSTEM ID 为空；实际执行者为 SYSTEM 空 ID，独立 async-job/unit 引用。冻结计划、租约、attempt/generation 与结果摘要不替代动作主体。完成事件及投递复用统一 Outbox/AsyncJob，不新增伪造创建人或扩大 AUDIT-ACTOR-001 缺口。 |
| file_parse_execution_unit.failure_kind / failure_evidence / failure_digest | 既有技术过程扩展 | 只为终止 STRATEGY FAILED 保存有界类型化事实；关联可信 ROOT/子租约、来源 App/租户和实际制品，普通失败三列为空。沿用可信 requested_by、SYSTEM 空执行 ID 与独立执行引用，不新增主体类别、伪造作者或扩大 AUDIT-ACTOR-001 缺口。 |
| ocr_recognition.execution_profile_payload / file_parse_execution_unit.parent_unit_code、parent_attempt | 技术过程扩展 | 能力配置冻结同来源 App；策略父子限定同 tenant/App/request/group/Profile/Handler，父 attempt 与有效租约形成写回围栏。沿用可信 requested_by、SYSTEM 空执行 ID 和独立 async-job/unit 来源；未新增可维护主表或伪造主体，AUDIT-ACTOR-001 缺口保持。 |
| file_parse_profile / file_parse_profile_version | 可维护配置及独立发布动作 | SYS_USER 使用可信注册 ID；SYSTEM 使用空 ID 与独立 by_ref；实际 Clock 时间和主体组合由数据库约束验证 |
| workflow_template | 可维护配置 | 共用 `MetadataMaintenanceActor`；可信 SYS_USER 创建/修改主体、Clock 与 App/租户精确 CAS，创建事实不变，无变化不推进版本。明确 SYSTEM 维护使用空 ID 和非空执行来源，拒绝未知作者及不合法发布人。编译、发布、归档继续校验精确持久状态并保留实际更新者；原生安装/恢复另有不可变 journal，不依赖中央模板摘要。 |
| external_site_account | 可维护配置 | 通用 owner_type / owner_id 与维护主体分开 |
| sys_permission（凭据目录 9 项） | 平台目录配置 | 显式 GLOBAL / app_id NULL，SYSTEM / 主体 ID NULL，独立 migration:V20261106181947 执行来源；只登记动作、不创建角色授予。管理入口逐次验证实际 Bearer/session 与 IAM，不接受客户端主体；AUDIT-ACTOR-001 无新增或扩大缺口。 |
| credential | 可独立维护配置 | 显式 TENANT、APP 或 GLOBAL 归属。普通维护仅可信 SYS_USER/Bearer/session，App 与平台按相应管理角色及权限校验，受控导入使用 SYSTEM/NULL 与真实升级执行引用；创建事实不被轮换、改名或状态动作覆盖。 |
| credential_version / credential_action | 不可变版本事实 / 不可变动作 | 保存真实维护主体类型、正用户 ID 或 SYSTEM/NULL 执行引用及 Clock 时间；版本和动作的普通 UPDATE/DELETE 被拒绝，不捏造导入前版本。 |
| credential_secret | 密文封装技术过程 | 材料版本与密文封装 CAS 分开；重包/销毁保留独立执行引用，不冒充用户改名或轮换，不覆盖配置创建人。 |
| credential_binding | 绑定/解绑关联动作 | bound_by/unbound_by 与发生时间分别保存，允许可信 SYS_USER 或 SYSTEM/NULL+执行引用；保留解除的原绑定事实和代次，材料归属与消费者归属分别保存。 |
| credential_use_log | 不可变准入事实 | 分别保存材料归属、消费者归属、实际 APP/PLATFORM 执行坐标、材料/绑定版本和许可。SYS_USER 来自真实会话。显式接受 CUSTOMER 会话的已注册 scoped consumer 先验证活会话、当前权限和精确资源，记录真实 CUSTOMER ID 与会话引用。SYSTEM 主体 ID 为空，保留经验证的执行引用。准入阶段记录本地授权结果，字段仅含安全身份和摘要。 |
| oauth_client_registration / oauth_connection | 可独立维护配置 | 结构声明可信 SYS_USER 与受控 SYSTEM 的创建/最后维护主体及 CAS；授权、撤销与 Token 技术事实分开，不使用 updated_by 代替原生操作记录。 |
| oauth_refresh_grant / oauth_token_set / oauth_authorization_attempt / oauth_token_operation | OAuth 技术过程 | 保存真实 connection/operation/attempt、代次、期限与 execution_reference；授权请求人和真实会话与实际执行者分开，SYSTEM 不伪造用户 ID。 |
| external_site_account / 通用凭据引用切换 | 可变账号配置与验证事实 | 原创建人保持；人工维护来自可信 SYS_USER，验证/导入使用 SYSTEM/空 ID 与真实 async-job/upgrade 来源。当前引用与验证分别保存完整身份；源验证通过当前 CAS 证明迁移，不捏造历史。 |
| credential_import_entry | 受控升级技术过程 | 显式来源与目标归属、来源修订、授权绑定及非秘密清单摘要，分别保留实际导入和验证引用。历史行保留原始来源快照、源 CAS 和随机密文摘要。 |
| credential_adoption_batch | PLATFORM 切换技术过程 | 每次阶段使用真实 SYSTEM 维护执行引用、有效窗口与时间，保留最近失败的阶段、原因码及执行引用。恢复保留旧尝试及其取代关系、维护执行引用和时间。无来源 App、租户或伪造的操作主体 ID。 |
| external_auth_challenge | 技术过程与回答动作 | 请求/任务来源、完整凭据身份、回答主体和实际密钥版本分别保存；新活动行必须有完整身份，历史终态不补造字段；回答/消费与清理采用 job 优先的所属锁协议。 |
| messaging_outbox_message / messaging_consume_log | 技术过程 | APP / PLATFORM、来源 App、消息/消费者来源与版本。新消费回执只增加原帧摘要，沿用实际接收上下文及原消息来源，未新增或扩大 AUDIT-ACTOR-001 主体缺口。 |
| message_template / message_event_rule | 可维护配置 | 只允许真实 SYS_USER 创建/维护；创建人与最后修改人独立，模板发布保留专门事实 |
| ai_model_profile / ai_model_profile_revision | 可独立维护配置 / 不可变维护动作 | 精确匹配 APP 或 GLOBAL 归属。使用可信 SYS_USER 和 Clock 记录创建、更新及实际修订动作。创建事实受不可变约束，更新使用 CAS 版本并在同一事务写入完整修订。 |
| ai_use_case / ai_prompt_template | 可独立维护配置 | 六个维护入口强制可信 SYS_USER；创建人与最后修改人非空正 ID，创建事实不可更新；记录 ID、作用域与版本共同参与 CAS |
| verification_challenge / message_request | 技术过程 | 验证挑战与消息请求保留各自可信来源和状态；无注册主体时 ID 空且执行来源明确，当前不追加中央验证尝试摘要 |
| verification_grant | 技术凭据生命周期及签发动作 | 当前服务只由可信 SYS_USER 签发 ENTRY/DIRECT、可信 GRANT 派生 SESSION；保留 issued_by_type/id 和 used_at/revoked_at，来源 App 与租户显式传入；本次迁移仅补全类型与同作用域父关系，不伪造主体或扩大允许主体类型 |
| ocr_recognition | 技术过程 | App / 租户贯穿请求与处理；敏感读取继续校验当前授权，当前不追加中央访问摘要 |
| ai_invocation / Agent 运行记录 | 技术过程 | 可信作用域、保留期限、版本、规范 JSON/text 及内容摘要；请求与实际执行分别记录 |
| metadata_publication_head | 技术协调过程 | 精确 APP/TENANT/GLOBAL 身份、草稿/发布指针与 CAS；不伪造创建或发布人 |
| exchange_installation_input | 不可变技术准备投影 | 只保存所属模块的无凭据输入及摘要，精确关联已有封存动作、App、操作租户、安装和原生版本；动作主体来自封存记录，不新增伪造主体或历史输入。两个 App 的 APP/TENANT 原生准备验证精确重试、输入变化拒绝及数据库不可变约束。 |
| exchange_installation_publication | 不可变发布动作 | 保存实际可信 SYS_USER、原生同版本、完整审核对象、CURRENT/PINNED 意图和真实前后状态；维护及审批权限每次重新授权，重试仍核对撤销和依赖。真实 PostgreSQL 验证两 App、多 owner、Query 配置关联、作者基线变更与整组事务回滚；撤销与协调通过真实双环境九类闭包及 TENANT Exchange 运行回归。 |
| exchange_installation_restoration_validation / exchange_installation_restoration | 不可变技术恢复证据 / 独立恢复动作 | 恢复计划只来自实际发布的完整前后状态及合格原生版本；证据记录当前可信 SYS_USER、最长 600 秒数据库有效期，恢复动作保留真实 SYS_USER 与动作时间。旧原生审批人、审批时间和版本 ID 不改写。真实 PostgreSQL 已验证两个 App、APP/TENANT、空状态、三类旧版本恢复、PINNED 撤出、配置撤销、作者并发导致整组回滚及 SQL 不可变约束；统一控制面精确选版、审批、正式发布与恢复纳入全量门禁。 |
| agent_metadata_publication_selection | 技术选择过程 | 原生服务推进精确 App/owner/code 的 CURRENT 选择；可信 SYS_USER 及时间独立保存，初始化使用空主体与明确 migration 来源；PINNED 不移动 CURRENT 或 alias。 |
| agent_metadata_installation_publication | 不可变安装发布事实 | 精确原生版本、CURRENT/PINNED、材料摘要与真实 INSTALL 动作相连；操作主体继承实际原生动作，不重复保存内容历史。 |
| metadata_release_application_item | 不可变技术应用回执 | 完整 artifact/owner 与目标原生版本、发布前后精确 head；支持 ABSENT/EXISTING/SCOPED_ABSENT/NAMESPACE，整组回执继承真实应用请求主体。恢复仍新增动作，不改旧回执。 |
| metadata_publication_action | 不可变发布动作 | SYS_USER 可信发布主体、时间与精确版本；初始化既有指针不补造历史发布动作 |
| document_template_revision | 不可变原子内容版本 | 文件、设置与全部映射共用一个修订；编辑来自可信 SYS_USER，存量内容基线使用 SYSTEM、空主体与明确 migration 来源 |
| document_template / document_template_mapping | 可维护配置及明细 | 共用 `MetadataMaintenanceActor`；独立创建/修改主体、时间和精确版本 CAS，普通维护来自可信 SYS_USER，创建事实不可改，无变化不推进版本。明确 SYSTEM 维护使用空 ID 和非空执行来源。内容编辑、发布和原生选择保留独立不可变动作；真实 PostgreSQL 回归覆盖同事务编辑/发布、延迟约束隔离、双 App 和实际动作主体绑定。 |
| document_template_publication_action | 不可变发布动作 | 可信 SYS_USER 发布者、时间与精确文档修订；旧内容初始化不虚构过去发布者 |
| contract_installation_preview_proof | 不可变技术执行事实 | 实际 AsyncJob 与 attempt、私有 PDF/File 绑定、校验时间和短租约；SYSTEM 主体 ID 为空，执行引用为真实 async_job；成功读取必须核对该次任务实际 SUCCEEDED、输出摘要与当前文件绑定，不能用仅提交的任务代替验证 |
| contract_installation_preview_request | 不可变技术请求及单次任务关联 | 保存真实请求者、会话、操作租户、INSTALL/RESTORE_PUBLISHED 用途、实际目标版本与合格历史发布动作、完整候选/依赖输入摘要与最长 600 秒租约；只关联真实同 App/租户/请求主体的原生 AsyncJob；执行主体另记为 SYSTEM，不复制源预览证明 |
| contract_template_installation_candidate | 不可变技术准备事实 | 保存实际独立候选及预留原生版本身份、完整目标定义、原始 SYS_USER 会话与操作租户；普通作者及运行时查询不能选中；不复制源预览或发布证据 |
| document_template_installation_candidate | 不可变技术准备事实 | 关联实际原生原子修订及共享 PREPARE 动作，保留真实 SYS_USER、操作租户和准备前选择；不消费作者草稿，不伪造历史发布事实 |
| document_template_installation_validation | 不可变目标验证证据 | 内容、源文件及预览摘要关联精确候选或恢复修订；真实验证者、操作租户和最长 600 秒有效期；空恢复不虚构文件或版本 |
| document_template_installation_transition | 不可变当前选择动作 | 关联实际 INSTALL/RESTORE 动作、验证证据、真实主体、前后原生选择及行级 CAS；恢复保留作者内容、草稿和全部原生历史 |
| message_event_rule / 原生发布及安装历史 | 可维护配置及发布/安装动作 | 可信 SYS_USER、完整 App/租户归属和真实已发布修订校验；启停不覆盖尚未发布的草稿，当前不追加中央启停摘要 |
| agent_capability_version 发布与退役 | 版本配置及状态动作 | 可信 SYS_USER 和精确版本 CAS；发布与退役保留专门事实，本地能力通过真实执行器校验 |
| metadata_resource_head | 技术协调过程 | APP/TENANT/GLOBAL 完整身份、当前内容指针和协调修订；不伪造创建/修改主体 |
| metadata_resource_revision | 不可变内容动作历史 | 普通变更保存已认证 SYS_USER 的可信动作人、发生时间与入口 App/租户；系统迁移基线使用独立 BASELINE、SYSTEM、空主体/入口与明确 migration execution_reference，不能由正常编辑命令产生；数据库拒绝 UPDATE/DELETE 及跨链前驱/恢复引用 |
| BI 原生版本审计 | 可维护版本配置与独立发布事实 | Dataset、Metric、Dimension、Chart、Dashboard 作者版本保存可信 SYS_USER 最后修改人、时间和真实修改计数器；创建主体不可变，发布人仍是独立事实。新库拒绝空维护人及未知历史作者，不把创建人或当前操作者冒充修改人。 |
| Exchange CODE 版本审计 | 不可变代码注册、发布和退役事实 | 三个独立动作保存真实来源：未注册 SYSTEM 使用空 ID 和明确 executionRef，行政同步使用可信 SYS_USER。人工治理的 CODE 草稿仍须独立审核，不伪造审核人。统一原生读取与 DTO 公开真实事实；缓存修订包含完整动作内容，支持同一时间的退役失效。 |
| sys_tenant_app_initialization_template / sys_tenant_app_initialization_template_version | 可维护配置及不可变版本内容 | 创建/发布/激活/删除经可信管理主体与精确目标 App 授权；版本内容只 INSERT，父锁串行分配版本与切换指针，保留真实主体/时间及原生引用删除守卫 |

原生元数据版本接入只读已有权威版本，不额外写统一历史，也不补造缺失的维护事实。数据库已有真实主体/时间时所属查询端口必须提供；来源没有记录时展示为空。各所属模块必须独立完成行级审计；统一读取不代替这些持久化约束和真实维护事实。

初始化直接声明现行约束，不回填旧主体、不保留迁移兼容证据表、不自动重建授权。默认管理员初始为禁用状态，只能通过明确部署配置一次性激活，并记录 SYSTEM 初始化来源；重启不能重置密码或重新启用已停用账户。

## 核心行为与失败测试

领域/应用服务覆盖成功、拒绝、重试、幂等、并发和状态边界；Repository/Flyway 覆盖作用域、约束、回滚和审计组合。安全变更覆盖权限撤销、错误主体、未知 scope、缺 App/Tenant 和跨范围访问。

Controller 采用窄 MVC slice，仅 mock 直接依赖，验证状态码、错误码、DTO、分页和字符串 ID。完整 SpringBootTest 用于装配 smoke，不为单个 Controller mock 全系统。容器测试必须读取最终 Surefire 结果，跳过不算通过。

Agent/IM 与外部接入契约检查脚本按本次生成的报告验证运行内核、状态租约、来源授权、审批、完整应用装配和数据库；真实模型、Broker、沙箱和邮件等 opt-in 外部验收单独列出。详见现有 [检查脚本](../../scripts/check-im-agent-regressions.sh)。

## 交付检查

1. 范围与用户授权一致，没有覆盖其他人的变更。
2. 当前文档与目录一致，所有相对链接存在。
3. 无未完成占位、密钥、真实生产配置和敏感原文。
4. 无新增业务反向依赖、默认 App 回退或授权范围扩大。
5. 新/修改表审计类型明确，操作主体来自可信入口，AUDIT-ACTOR-001 影响有记录。
6. 实际命令、测试统计、跳过、失败和限制完整记录；只有最终结果支持完成结论。
7. 提交、推送、合入和部署分别按用户授权执行，验证通过不自动意味着可推送。

日志统一后 `usage_record` 为技术过程，`usage_measurement` 为计量明细，允许真实 SYS_USER/CUSTOMER/SYSTEM 请求来源；无注册 SYSTEM 使用空 ID 和独立执行引用。当前已取消全部业务中央摘要生产方；原生恢复资格仍归原生 journal，行级主体和用量事实保持，不新增或扩大 AUDIT-ACTOR-001 缺口。日志统一的当时证据见历史报告（历史资料已从开源副本移除），现行边界与本次验证见解除业务接入报告（历史资料已从开源副本移除）。

## 作用域与 AUDIT-ACTOR-001 验证

审计类型必须按实际持久化事实声明：外部账号为可变配置/聚合，挑战和任务为技术过程，审计为不可变日志，元数据根为配置/协调状态。账号 appId、挑战 sourceAppId 和审计 sourceAppId 是归属/来源，不冒充创建、修改或动作主体。挑战使用真实 owner 和 task 引用；SYSTEM 执行主体仍允许空 ID 并有明确执行来源。变更不得扩大既有主体缺口，也不得以默认用户或 0 填补。

作用域变更门禁覆盖同租户同 owner 双 App、同 App 双租户、精确/可见查找、当前与固定版本、发布/恢复/撤回、来源受理、租约 v2 和保留锁/删除。相关用例和该阶段外部环境限制见作用域契约统一报告（历史资料已从开源副本移除）。

## 权限目录与授权交互

权限主表仍属于可独立维护配置：追加治理迁移的 SYSTEM 主体 ID 为空，执行引用为真实 Flyway 版本；纠正字段不改创建事实，维护计数器必须递增。新增 MENU 聚合只登记目录，不创建角色授权。

门禁覆盖完整 Flyway 目录、三段编码/字段/分类约束、菜单的 APP 隔离、服务端注解对应 API 注册、普通角色的当前目录状态及更具体作用域停用、SUPER_ADMIN 原有放行、角色列表的 RBAC/数据范围，以及多资源/关联动作/部分选中/缺失聚合/保存失败和会话切换交互。已交付基线的校验值不得变化。

内部目录认证补充（AUDIT-ACTOR-001）：`sys_user_external_identity.authentication_version` 属于原可变身份聚合，沿用可信 SYS_USER/SYSTEM 维护主体、创建事实和 version_no；认证版本仅描述授权代次，不替代行维护审计。`auth_refresh_session` 为技术认证过程，外部来源和认证版本为不可变认证事实；主体字段表示真实已认证用户，撤销由独立实际 event 执行引用记录。`auth_external_login_attempt.verified_authentication_version` 与 verified_user_id 同属不可变校验事实，不来源于客户端或公司 token 的授权字段；源变更后不可重放旧凭据。上述补充没有使用默认 App、默认租户、0 主体或假 SYSTEM SecurityPrincipal。

当前两份初始化基线沿用各表审计类型和允许主体子集。最小目录使用 SYSTEM、空主体 ID 与实际种子执行引用，不继承旧库维护历史或补造创建/修改人。正常演进追加 migration，不通过 repair 或改写校验值绕过门禁。具体范围见[数据库初始化](./database-initialization.md)。

文件解析资源准入补充（AUDIT-ACTOR-001）：`file_parse_resource_pool_state` / `file_parse_resource_lease` 均为技术协调过程，使用明确 `execution_ref`（async job / request / call）记录 SYSTEM 执行来源，不伪造创建人、修改人或 0 主体；pool 的 APP/GLOBAL scope 与 lease 的 tenant/sourceApp 分别表示配额归属及调用来源。GLOBAL 的允许 App 由服务端注册显式提供，不以空 App 回退。WAITING_RESOURCE/DEFERRED 复用既有单元/阶段审计，不清空真实失败预算。

2026-10-31 原生 Tool 调用补充：资源租约的 native_ref_kind/id/slot/target 摘要仍是技术调用引用，REQUEST/DEBUG_RUN 保留真实 owner、子 Job 和执行来源；不是第二份效果账本或新操作主体。UNKNOWN 不随配额到期清除，原生已知返回使用原 token/作用域/调用/目标/固定期限确认；原生引用及 attempt 的首次复用来源绑定后不可改写。审计分类与允许主体子集保持，无新增或扩大 AUDIT-ACTOR-001 缺口。

Golden 调试持久化补充（AUDIT-ACTOR-001）：`file_parse_debug_case` 仅允许真实 SYS_USER 创建/维护；`file_parse_debug_case_revision` 为不可变动作，保存真实 SYS_USER 与时间，禁止 UPDATE/DELETE。`file_parse_debug_run` / `run_case` / `run_source` 为技术过程，区分请求者、真实 async job 执行引用与独立取消人/时间；`file_parse_debug_source_pin` 为绑定/解绑动作，SYS_USER ID 非空，SYSTEM ID 为空并要求 execution_ref。pin 不授予读取权限、不覆盖 Hold；原 request 清理在所属行锁后再次读取活动 pin。当前不新增或扩大审计主体缺口；完整应用授权、真实调试执行及 API 采用现行[Golden 调试契约](../foundation/file-parsing/golden-debug.md)，验证层级按实际报告记录。

DEBUG_RUN 资源 owner 补充（AUDIT-ACTOR-001）：资源租约的 owner_type/owner_id 是执行归属，不表示操作主体。REQUEST 保持原强校验；DEBUG_RUN 校验真实 run/job/case/generation/attempt/token/固定 deadline，独立 IAM resolver 重新解析调试请求者，worker 不伪造登录 session。AI 签名记录实际 debug job/case 执行引用；未知调用占用和成功结果复用沿用原契约。不新增或扩大主体缺口；来源闭包、Golden 文件事务与真实 Job 围栏共同保护调试执行。

2026-10-28 `V20261028001428` source verifier 变更核对 AUDIT-ACTOR-001：仅扩展既有 debug source/pin 关联表的依赖种类 CHECK，新增 AI_INVOCATION 逻辑引用；原审计分类、可信 bound/unbound 主体和 execution_ref 不变，无新增/扩大主体缺口。实际 source verifier 只读取原生产记录，不推进生产状态。

2026-10-28 Golden Case/File（AUDIT-ACTOR-001）：Case create/update 与不可变revision动作仅可信SYS_USER/Bearer；staged Golden File 使用实际Case owner，SYSTEM空ID及独立revision-upload执行引用，原生file_binding保留真实绑定/解绑事实。FILE pin引用真实file_asset ID，沿用原debug pin的bound/unbound主体约束；没有新增或扩大主体缺口。archive/retire 和 Run 引用释放保留独立动作，沿用下述 terminal retention 协议。

2026-10-28 Case 生命周期动作（AUDIT-ACTOR-001）：`file_parse_debug_case_action` 为不可变动作表，仅允许可信 SYS_USER/Bearer 的正 action_by，完整 tenant/sourceApp/Case/revision/CAS 前版本与 action_at；archive/retire 与自身 pin 解除同事务，正文 revision 不改写，不以 updated_by 代替动作事实。ordinary Run admission 从实际 pending Run/AsyncJob 与 revision 读取身份，expected FILE pin 记录真实 file_asset ID；不新增或扩大审计主体缺口。output/reuse 与崩溃 staging cleanup 使用下述原生 File 账本和技术保留协议。

2026-10-28 `AUDIT-ACTOR-001` staging 登记：`file_parse_debug_staging` 为技术过程，上传执行固定 SYSTEM/NULL 与真实 execution_reference；requested_by 为可信 Case 操作人或持久 Run requester；真实 retention cleanup_job_id 独立于 actor。无伪造 SYSTEM 0，无新增或扩大创建/修改主体缺口。后续技术产物 role 必须经本协议扩展，不能以普通上传绕过预算。

2026-10-28 `AUDIT-ACTOR-001` terminal retention 登记：`file_parse_debug_run`的retention_seconds/retention_expires_at/references_released_at/retention_cleanup_job_id均属原技术过程；策略来自服务端、expiry来自实际完成时间、清理来源为真实AsyncJob。pin解绑仍使用SYSTEM空主体与独立retention-job执行引用，File原始upload execution与cleanup job分开保留。原staging的OWNED_RECONCILING保存已发表文件的可重试删除意图；不删改Case/revision/action历史，不伪造创建或修改主体，无新增/扩大主体缺口。

2026-10-28 `V20261028060531`（AUDIT-ACTOR-001）：`file_parse_debug_technical_file` 是不可变技术过程事实，Run 请求者来自可信 SYS_USER，实际执行保留独立 async-job/debug-run/case execution_reference；File 上传沿用 staging 的 SYSTEM/NULL 和真实 requested_by。技术派生输入、raw 成功与原 source artifact 使用显式逻辑引用，几何用数值列；无伪造生产 request/unit/artifact、SYSTEM 0 或新增主体缺口。

2026-10-28 `V20261028065031`/`V20261028065320`（AUDIT-ACTOR-001）：既有 technical/staging 过程表扩展 JPEG、文本和 AI 原始结果；page_index、ai_invocation_id 分别是页位置与真实原生调用引用，不是操作主体。沿用 SYSTEM/NULL、持久 Run requester、真实 execution_reference 与独立绑定/解绑事实，AI_INVOCATION pin 不授予读取权限。无新增/扩大审计主体缺口；UNKNOWN 即使原生状态为 FAILED 仍保留其调试依赖。

2026-10-28 `V20261028081300`（AUDIT-ACTOR-001）：Run/RunCase 沿用技术过程分类；requested_by 为可信发起用户，用户取消保留 cancelled_by/cancelled_at，超时/失败单独保存真实所属 failure_job_id/failure_code（SYSTEM ID 为空），清理仍为独立真实 retention job。native_job_attempt 是执行代际，不是操作主体。三个权限目录项由 migration 来源 SYSTEM/NULL 注册，无自动角色授权。没有新增或扩大主体缺口。


2026-10-28 Task5 fix1（AUDIT-ACTOR-001）：`file_parse_debug_ocr_call` 为技术过程。非空 tenant/sourceApp/Run/RunCase/AsyncJob、真实 generation/Case attempt/native attempt 与 execution_reference 关联原始派发；Run 的可信 requested_by 与实际 SYSTEM 来源分开，不增加伪造 actor 字段。UNKNOWN/RETURNED/FAILED/SUCCEEDED 是独立调用事实，晚回执不改变业务 Run/Case 状态或发表 File。数据库变更仅新增 V20261028093753，无新增或扩大创建/修改主体缺口。原 Hold、活跃/UNKNOWN 引用与完整已发表 File 校验继续适用。

2026-10-28 G6（AUDIT-ACTOR-001）：`file_parse_failed_diagnostic_evidence` 为不可变技术关联事实，允许实际 SYSTEM 执行且无 actor_id/创建人伪造；真实执行来源独立保存为 `file-parse-unit:<unitId>:<generation>:<attempt>`。请求发起者沿原 request.requested_by_type/requested_by_id 溯源，与执行者分开。失败关联在原 scoped request/unit fence 内随 FAILED 原子记录，旧代际/失效 lease/取消禁止插入。按原 request 技术保留策略显式删除关联与诊断元数据，File 生命周期守卫仍生效。未新增或扩大创建/修改主体缺口，既有中央审计不被替代。

G6 RAW 复用补充：同一真实调用的已存 RAW 可以来自较早 EXTRACT receipt；`raw_stage_receipt_id` 单独保留原归属，`stage_receipt_id` 仍为本次 EVIDENCE/失败接受 receipt。两者同 App/租户/request，各自验证真实来源；新诊断 File 幂等身份包含当前 unit/generation/attempt/receipt，不能把旧诊断 owner 改写为新尝试。原生 RAW 复用校验和 G5 replay closure 不放宽，关联仍随原 request 保留清理。

2026-10-29 整体修复（AUDIT-ACTOR-001）：`file_asset` 既有运行聚合新增 object_deletion_source_app_id/object_deleted_at/object_deletion_job_id，属于墓碑后的技术委托与完成事实；SYSTEM 无 actor ID，实际清理 Job 与原 file_binding 解绑主体/执行引用分开，不改原创建者。委托 App 来自可信最后删除上下文并与 tenant 精确传入 Repository/SQL，不从历史绑定推断；空值保留原调用方清理协议，Golden 仍由原 owner 检查 Hold 后重试。全部活动绑定阻止物理清理，通用重试复用原 File Hold 目标及锁。`file_parse_resource_pool_state` 的 policy_generation/window_ends_at 属技术协调过程，沿用 APP/GLOBAL 独立契约和实际 execution_ref；不伪造维护人。`file_parse_candidate_item` 仍为可变候选聚合，沿用原可信创建/修改/审核主体；逻辑唯一性与内容摘要分离不改变审计。没有新增或扩大主体缺口，无新表、无新权限、无物理外键。

2026-10-30 文件解析恢复修复（AUDIT-ACTOR-001）：`file_parse_resource_lease.outcome_unknown` 属于原技术调用过程，独立于配额 ACTIVE/EXPIRED 保存未确认派发事实，沿用非空 tenant/sourceApp、真实 owner/job/call_identity/token/execution_ref；不新增创建人、修改人或伪造 SYSTEM 身份。正式 OCR 派发前持久标记，只有 token 绑定的明确完成才能解除；历史未确认 REQUEST 租约保守保留未知。专用 File 清理复用原墓碑与物理删除委托/回执，解绑主体和实际清理 Job 分开。候选汇总由原可信审核/删除事务推进，保留原 Review 和历史计数，不补造审核或采纳动作。无新增或扩大主体缺口。

2026-10-31 `V20261031023734`（AUDIT-ACTOR-001）：既有 `file_parse_preprocess_unit` 属技术过程；原始 Flow/node/attempt/call/算法、generation、receipt、requester 和创建时间绑定后不可改写。发起主体从可信 request 复制，实际 SYSTEM 执行以真实 child Job execution_ref 和发表 attempt 引用分别溯源，无伪造 actor ID。预算预留、存储返回和发表是独立技术事实；取消不抹除晚返回，发表仍必须通过当前 owner/Job/lease 事务校验。没有新增或扩大主体缺口，无新表或物理外键。

2026-10-31 `V20261031041336` / `V20261031042618`（AUDIT-ACTOR-001）：`ocr_recognition` / `ai_invocation` 继续属于技术过程，新增不可变原生调用快照、实际 caller Job/physical attempt/execution reference、原始请求者、单次派发及明确返回/未知事实。请求者来自可信 owner，不代替实际 SYSTEM/NULL 执行；无稳定注册身份时保持空 ID，非 SYSTEM 发起人须有非空正 ID。晚返回只追加所属原生返回事实，AI 已终止的 OUTCOME_UNKNOWN 尝试保持原历史。没有新增配置主表、作者补造或主体缺口，无新表、无物理外键；当前完整链 40 份 SQL、309 表。

2026-10-31 `V20261031101057`（AUDIT-ACTOR-001）：Golden staging 为技术过程，技术 File 为不可变技术事实；显式记录实际 Flow child attempt，父 Job、Case attempt 与原生产来源不混用。创建主体仍为真实请求者，实际无注册身份的 SYSTEM 执行保持空 ID，未新增或扩大主体缺口。旧同步租约契约与 File/pin/Hold 保护继续验证。

2026-10-31 `V20261031125434`（AUDIT-ACTOR-001）：既有 `file_parse_debug_technical_file` 不可变技术事实扩展有界媒体/坐标帧快照，既有 staging 技术过程扩展原生 PDF/WEBP/JSON/CSV 类型；实际 SYSTEM/NULL 子任务执行引用和可信持久 Run requester 保持独立。独立图片 File 坐标锚点不是操作主体；所属应用服务校验同 App/租户/Run/Case/side/root、原始字节来源、父文件、pin 与真实帧文件。无创建/修改人伪造，无新增或扩大主体缺口；完整迁移仍无物理外键。

2026-11-01 `V20261101081214`（AUDIT-ACTOR-001）：既有 `file_parse_flow_run` 继续按技术过程/不可变所属事实管理；新增 `projection_group_id` 是实际文档组逻辑引用，用于同一真实 request/Stage receipt 下的独立转换槽位。发起主体沿用可信 request，实际执行仍为 SYSTEM/NULL 与独立 child Job execution_ref；不新增创建/修改主体，不伪造 ROOT、分组、用户或 0。所属请求锁后验证同 App/租户/request 的 CONFIRMED 原生组与既有 ROOT 目标绑定，跨组不共享输入，仍共用原 request 累计预算。无新增或扩大主体缺口，无物理外键。

2026-11-10 Kafka 托管凭据（AUDIT-ACTOR-001）。`messaging_broker_credential_revision` 属于连接修订和材料的关联。绑定动作与时间由 `credential_binding` 保存。受控存量采用使用 PLATFORM 技术回执和实际 SYSTEM 维护引用。探测记真实 SYS_USER 会话，发布和消息处理记真实 App、租户与消息引用，订阅建连记注册节点、订阅修订和 PLATFORM 租户。SYSTEM 主体 ID 为空，来源 App 只在实际 PLATFORM 执行时为空。

2026-11-10 RocketMQ/RabbitMQ 托管凭据（AUDIT-ACTOR-001）。Broker 修订关联增加用途区分。RocketMQ ACL 与 RabbitMQ AMQP 使用各自认证方案，RabbitMQ 管理 HTTP 只读查询由单独关联授权。手工配置使用当前真实管理会话及原连接动作权限。只读拓扑查询按已注册订阅、节点和 PLATFORM 租户留痕。历史采用继续用 SYSTEM 空主体 ID 与实际维护引用。关联表和切换过程沿用原审计职责。

## Stage Tool Flow 验证门禁

装配使用 ApplicationContextRunner 及实际 FileParsingCapabilityContextSmokeTest，验证缺 owner/执行器/proof/原生目标时不能发布。生产闭环使用真实 PostgreSQL/HTTP/IAM、File 与 MQ：至少两个 App、两个租户，相同业务/Profile/幂等键分别提交、条件/页并行/质量备用、应用实例重启、候选、当前审核采纳和 Outbox；真实供应商另行验收。

必须验证原生返回后丢失本地接受、多次 REUSE、原上传 URL 过期、UNKNOWN 不重发、当前物理执行围栏、两侧/多根/修复轮次隔离、替换候选拒绝、NORMALIZE 边界、纯投影只读、取消/续跑、来源撤权、完整分页和迟到会话响应。后端完整 clean test、前端四项及设计门禁、真实后端浏览器桌面/小屏/键盘闭环、schema/表清单/基线 hash 与零物理外键分别记录。当前执行记录见本轮报告（历史资料已从开源副本移除），能力契约见[Stage Tool Flow](../foundation/file-parsing/stage-tool-flow.md)。

2026-11-05 通知发送 MQ（AUDIT-ACTOR-001）：既有 `inbox_message` 继续按可变通知聚合管理，仅追加一投递一站内信唯一索引及带 App/租户、当前投递版本和请求根锁的创建受理；不新增主体字段、不以收件人替代操作人、不改变既有已读/归档记录；既有 `message_delivery` 同属可变通知聚合，追加活动投递扫描索引和版本保护，终态恢复使用可信任务及请求根锁。通知任务仍属于技术过程，SYSTEM 请求者保持空 ID、真实执行以 job_id/任务引用溯源；测试执行引用使用实际进程 PID。没有新增或扩大主体基线缺口，初始化基线及历史迁移未修改。

2026-11-05 HTTP 通用能力（AUDIT-ACTOR-001）：`http_endpoint_profile` 是仅 SYS_USER Bearer 维护的独立配置。迁移前无维护人字段的既有行继续保留未知创建人与修改人，不伪造历史；新增配置及后续修改均在应用服务核对可信上下文、App/租户和真实主体。旧缺口没有扩大，新库经所属服务的写入不产生主体缺口。迁移/Repository 测试使用一行历史未知主体验证保留创建事实、修改写入真实用户；真实存量数量须按实际环境核查。技术调用本身不新增持久化过程表。

HTTP 能力增量对 4 条既有权限原位改名，保留种子创建主体与创建引用；最后修改记为 SYSTEM、空 ID、`migration:V20261105175852`，版本从 0 推进到 1，修改时间不早于创建时间。该事实属于真实目录演进，不改写两份历史基线或伪造维护主体。

MQ 多集群持久化（AUDIT-ACTOR-001）：三张配置根仅允许可信 SYS_USER，`created_by` 与 `updated_by` 由服务从 SecurityContext 显式传递；三张修订及 configuration_action 保存独立真实动作事实，数据库禁止改写/删除。async_job_target 属不可变技术受理绑定，不伪造作者；subscription_observation 属技术 PLATFORM 观察，保留真实租户和 node/boot 引用，不构造 SYSTEM principal 或 0。新表未新增或扩大历史主体缺口；本项不等于全库审计主体合规。

2026-11-06 MQ 任务固定目标（AUDIT-ACTOR-001）：`V20261107093248` 扩展技术过程表 `async_job` 的不可变逻辑引用，不增加可维护配置主表。`messaging_async_job_target` 记录任务执行 scope、租户、来源 App、精确修订及受理时间，沿用任务真实 requested_by 与独立 Worker 执行身份，不伪造 SYSTEM 主体。通知显式传递可信发起人，重试禁止给旧未知来源任务重新选目标；无新增或扩大审计缺口。

2026-11-06 MQ 管理与排空（AUDIT-ACTOR-001）：`V20261107093249` 为既有不可变配置动作增加 DRAIN，沿用真实 SYS_USER、操作 App/租户与时间；新增 GLOBAL 权限能力目录由 SYSTEM、空主体 ID、明确 migration 执行引用登记，不自动授权角色。配置根的维护主体继续来自可信 Bearer 上下文；ADMIN 管理租户与 PLATFORM 执行范围分开校验。无新增或扩大主体缺口，无物理外键。

2026-11-06 MQ 目标生命周期补充（AUDIT-ACTOR-001）：固定目标仍为不可变技术受理事实；追加迁移只允许所属终态任务在精确 scope/App/租户、触发已完成且消费已确认后按原删除事务释放，不更新内容、不伪造删除主体或历史维护人。未确认触发及其 Outbox/消费回执继续保留。新增索引与删除保护不增加表、权限或主体缺口。

2026-11-06 单工具调试（AUDIT-ACTOR-001）：file_parse_tool_debug_session/run/file_staging/native_call 均为技术过程，file_parse_tool_debug_artifact 为不可变技术事实；非空 tenant/sourceApp/requested_by 来自真实 SYS_USER 入口，实际执行是 SYSTEM/NULL 与独立 async-job/session-upload/cleanup 执行引用。原始 App/Tenant 描述仅恢复 File 技术来源，不恢复旧权限或登录；Worker 独立重新解析当前 IAM。File 的 OWNER_API 仅为传输限制，既有绑定/解绑仍是实际关联动作；资源租约的 TOOL_DEBUG_RUN 不冒充 REQUEST/DEBUG_RUN。两项 APP API 权限记录 migration:V20261106122000，空 SYSTEM ID，无自动角色授权。无新增或扩大审计主体缺口；历史基线未改写、无物理外键。

2026-11-07 OAuth AsyncJob 执行预算（AUDIT-ACTOR-001）：oauth_token_operation 仍为技术过程，新增 execution_job_id/execution_job_attempt/execution_started_at/execution_deadline/execution_timeout_seconds 表示真实物理执行来源和有界预算，requested_by/requested_execution_reference 继续表示原始发起人/来源。历史终态新增字段为空，不伪造执行人、SYSTEM ID 或执行时间。新执行必须从持久 AsyncJob 恢复 App/租户并验证唯一关联、RUNNING attempt 和固定总期限。无新增或扩大主体缺口，无物理外键。

2026-11-07 HTTP 独立异步回调（AUDIT-ACTOR-001）：不新增表或迁移，沿用 async_job 技术过程分类；非空 tenant/sourceApp、真实 SYS_USER requested_by 与持久会话引用均来自可信当前上下文。实际 HTTP 执行使用 SYSTEM/NULL 和 async-job 执行引用，重新复核持久 RUNNING 物理 attempt 与当前权限；不伪造创建/修改人或扩大历史主体缺口。定时入口的 Job/触发关联先原子提交再触发，不改变触发历史审计类型。

2026-11-07 通知 HTTP 回调（AUDIT-ACTOR-001）：`notification_http_delivery` 为技术受理绑定，原发起人沿父 `message_request`；`notification_http_attempt` 为物理发送技术事实，执行者 SYSTEM/空 ID 与真实 Job/attempt/generation 分开；`notification_http_reconciliation` 为不可变 SYS_USER 核对动作。`message_channel_account` 是仅 SYS_USER Bearer 可维护配置，新增 created_by/updated_by；历史作者保持 NULL，新建和后续修改由应用服务写入可信真实主体，不扩大未知历史。权限目录使用 SYSTEM/NULL 与 migration:V20261108135841，不自动授权角色。邮件设置的隐式账号创建/修改也显式写入可信维护主体；对应回归和 PostgreSQL 迁移门禁已通过。独立验收库全部凭据使用日志执行主体为 SYSTEM/NULL，无新增或扩大主体缺口。基线不变，新增 SQL 不含物理外键。

2026-11-07 通知 MQ 规则与受理来源（AUDIT-ACTOR-001）：`V20261107115229` 扩展可变配置 `message_event_rule.mq_binding_code`，继续仅允许可信 SYS_USER 维护并保留原创建/修改事实与不可变内容历史。技术过程 `message_request` 增加 `rule_revision_id`、`mq_binding_code`，只在首次受理写入，状态/留存更新不可改变来源；SYSTEM 主体 ID 为空并保留真实事件执行引用，既有未知来源不回填。无新增或扩大审计缺口，无物理外键。

2026-11-09 凭据材料归属（AUDIT-ACTOR-001）：配置 `credential` 维护 SYS_USER 的真实创建和修改主体及受控导入的 SYSTEM/空 ID 与执行引用。不可变 `credential_version`、`credential_action` 保留各次材料与操作事实。技术过程 `credential_secret` 保留重包、销毁的真实执行引用。归属与操作主体分别保存。存量行只登记已有 App/租户归属。

2026-11-09 原生 HMAC 与共享凭据清理（AUDIT-ACTOR-001）：签名算法属于不可变 `credential_version` 材料事实；`credential_secret` 的销毁沿用技术过程分类，写入真实 retention Job 执行引用，保留维护人、版本和动作历史。未新增表或扩大主体缺口。

2026-11-09 凭据消费者离线切换（AUDIT-ACTOR-001）：`credential_adoption_batch` 和扩展的 `credential_import_entry` 均为技术过程。实际 SYSTEM 维护执行引用与导入凭据的业务归属分别保存，SYSTEM 主体 ID 为空。历史导入主体字段原样保留，无新增或扩大主体缺口。

Agent MCP Header 关联属于技术过程关联，复用凭据绑定的 SYS_USER/SYSTEM 绑定和解绑审计。连接配置与发现快照保留原有真实主体。运行凭据用量区分交互会话和实际 Agent/Workflow 执行，后者保存 SYSTEM 空 ID 和对应尝试、围栏执行引用。


2026-11-09 SMTP 托管凭据（AUDIT-ACTOR-001）。`notification_smtp_credential_binding` 是连接修订与凭据绑定的关联，真实维护主体与绑定动作发生时间沿 `credential_binding`。既有 `message_delivery` 追加技术目标与 DATA 准入事实，引用实际 Job/物理尝试或会话，发起人沿原请求保存。SYSTEM 用量记录保存真实执行 App、租户和 Job，主体 ID 为空。存量终态没有补造 DATA 事实。

2026-11-09 阿里云包装短信（AUDIT-ACTOR-001）。`notification_wrapped_sms_credential_binding` 是精确路由策略与凭据绑定的关联，实际操作者和绑定动作时间记录于 `credential_binding`。投递的发包准入属于技术过程，保存实际 Job/物理尝试或真实会话。用量记录单独保存实际 App、租户及执行身份。历史投递保留原状态、正文及回执事实。


2026-11-09 HTTP AI 与 OCR 托管凭据（AUDIT-ACTOR-001）。`http_provider_registration` 记录不可变配置修订和实际创建主体，后台管理为 SYS_USER，离线导入为 SYSTEM 空 ID 加实际维护执行引用。`http_provider_credential_binding` 沿用凭据绑定的动作主体。`http_provider_dispatch` 为技术过程，记录实际来源 App、租户、调用尝试、Job、绑定和已确认返回时间。未取得确定结果的发包准入保留原身份，历史调用不补造发包事实。

2026-11-09 文件解析 OCR 重试结果（AUDIT-ACTOR-001）。既有技术过程表 `file_parse_resource_lease` 增加 `ocr_retry_attempt`。通过实际 REQUEST 租约 token、源 App、租户、Job 和调用标识确认已完成的可重试失败，成功页从受同一请求约束的原始证据恢复。沿用 SYSTEM 执行引用，未新增或扩大主体缺口。


2026-11-09 发布目标通用凭据（AUDIT-ACTOR-001）。`metadata_release_target` 沿用 APP 配置及真实维护主体。`metadata_release_target_credential` 保存候选验证过程和安全修订，来自实际 SYS_USER 会话或具有空主体 ID 的 SYSTEM 迁移执行。绑定和解绑动作记入 `credential_binding`。`metadata_release_credential_dispatch` 是技术过程，保存实际 App、执行租户、请求人、目标修订与发布。切换只关联原发布记录，保留历史发起人、执行者和收据。未补造历史派发事实。

2026-11-10 发布投递完成（AUDIT-ACTOR-001）。既有 `metadata_release_promotion` 技术过程追加可验证收据状态、原包摘要、投递结果和结算时间。原请求主体与首次收据的执行主体独立保留，后续对账不改写既有主体。旧绑定解除沿用 `credential_binding` 的关联动作，SYSTEM ID 为空，记录实际目标修订清理执行引用。历史收据与未知投递保持原事实，不补造完成或冲突状态。

2026-11-10 工作流 HTTP 节点（AUDIT-ACTOR-001）。`workflow_http_job` 是技术过程关联，按实际 App、租户、工作流节点尝试和原始 Job 保存发包围栏与信号结算时间。原发起人和会话沿工作流执行授权及 Job 保存，实际 SYSTEM 取用以原 Job 为执行引用，主体 ID 为空。

2026-11-10 工作流信号归属隔离（AUDIT-ACTOR-001）。`workflow_signal_subscription` 和 `workflow_signal_inbox` 为技术过程。内部回执通过实际订阅、App、租户和所属 Job 保存，沿用原执行证据，无新主体字段。旧行只有经过实际归属关联后才标记为内部记录，普通信号及其主体历史保持原样。

2026-11-10 工作流 HTTP 响应状态与时间（AUDIT-ACTOR-001）。`workflow_http_job` 继续属于技术过程。可信传输在读取响应体前记录实际状态和观察时间，沿用原 App、租户、派发围栏和 Job 来源。历史行保留空观察字段，未新增主体字段或扩大主体缺口。

2026-11-10 `V20261110034007`（AUDIT-ACTOR-001）扩展既有凭据配置、不可变材料版本事实和绑定关联动作。云厂商随材料版本保存。创建、轮换和绑定沿用可信 SYS_USER 及显式 SYSTEM 来源。准入日志沿用独立实际执行身份。迁移只追加约束与可空厂商字段，无历史主体重写或新增审计缺口。

2026-11-10 `V20261110092138`（AUDIT-ACTOR-001）。`sandbox_provider_credential` 属技术关联，人工绑定使用真实管理会话和绑定动作，离线采用使用 SYSTEM 空主体 ID 与实际 PLATFORM 维护引用。候选保留实际探测人、会话、租户和期限。既有 `sandbox_operation` 保存本次增量启用后的技术发包摘要，沿用原实例及操作身份，独立凭据用量记录实际 Job、App、租户与 SYSTEM 空主体 ID。历史操作保留原状态，无新增物理外键。

2026-11-10 文件存储写入义务（Task 7a1，未启用）。`file_storage_target_revision` 是不可变 GLOBAL 配置修订/登记动作，当前仅显式 PLATFORM SYSTEM、空主体 ID 与会话、真实平台租户及维护执行引用；`file_storage_write_obligation` 为独立技术过程，非空 `tenant_id/source_app_id`，真实 SYS_USER/CUSTOMER 请求 ID/会话或 SYSTEM 空 ID/执行引用，观察、排空、采纳动作与原清理 Job/实际完成 Job 分别保存。原身份和已知事实数据库不可改写；不补造旧配置或主体，不新增/扩大 AUDIT-ACTOR-001 缺口。只追加 `V20261110140417`，零物理外键；契约及下一片的实际 owner/凭据验证边界见[文件存储义务](../foundation/file/storage-write-obligation.md)。

2026-11-10 Task 7a2 显式 owner 接线沿用以上分类和 91 份迁移，不新增或修改持久表。实际文件/产物完成的观察与采纳传递当前已验证 Job、receipt 或 lease 来源；原绑定 execution reference 只保留 affinity，不冒充当前 actor。同步 discard 保留原文件 tombstone，现有 retention 使用实际当前 Job 保存完成凭据，原清理 claim Job 保持不变。跨 App Hold 使用既有同键锁与非阻塞额外作用域锁。受控 App/真实 PostgreSQL 夹具不等于生产凭据或真实供应商验收，默认生产接线等待 7b/7c；AUDIT-ACTOR-001 无新增或扩大缺口。

2026-11-10 平台对象存储管理（Task 7b3b）。`file_storage_target_revision` 仍为不可变 GLOBAL 登记动作，允许现行真实 PLATFORM SYSTEM 维护和真实 SYS_USER 操作员会话两种独立形状。`file_storage_target_selection` 是不可变 GLOBAL 选择动作，仅允许真实 SYS_USER，保留操作租户、来源 App、主体、会话、时间及前后精确修订。绑定和解绑由既有 `credential_binding` 动作事实记录。源与归属分开，空库无合成选择主体。无新增或扩大 AUDIT-ACTOR-001 缺口。

2026-11-10 文件存储存量准备（AUDIT-ACTOR-001）。`file_storage_legacy_pin` 是不可变技术关联，保存原物理租户、来源 App、绑定及目标修订。原文件、绑定、删除委托和 Hold 沿用各自表的动作主体。导入执行来自既有 PLATFORM 维护批次和绑定动作，SYSTEM 主体 ID 为空，保留实际执行引用。存量证明与现代写入义务分开，原上传窗口和状态只作技术快照。旧 MinIO 无有界读的事实仅由显式 PLATFORM SYSTEM 存量登记保存。无新增或扩大主体缺口，既有 93 份 SQL 保持原字节。

2026-11-11 文件存储存量完成（AUDIT-ACTOR-001）。`file_storage_legacy_completion` 是不可变动作事实，保存 `completed_by_type`、`completed_by_id` 和 `completed_at`。仅接受原 App 与租户中经当前会话验证的 SYS_USER 或 CUSTOMER，并在 File 完成事务写入。原暂存关联、文件创建主体和历史签名窗口分别保留。

2026-11-11 DataExchange 导出受理（Task 7b4b）。`exchange_export_acceptance` 是不可变的技术受理动作，按实际 App 和租户关联原 AsyncJob，保存专用入口的真实 SYS_USER ID、原模板版本和受理时间。受理记录与原 Job 同事务写入。历史任务保留原样，受理主体和来源没有补录。终态 Job 及其 File 写入完成对账后在既有删除事务清理。只追加 `V20261111020434`，无新增或扩大 AUDIT-ACTOR-001 缺口。

2026-11-11 e签宝写回恢复沿用 `esignbao_provider_effect` 的技术过程分类。分配、PUT 和签署链接回执各关联原 Job 物理尝试，敏感短时回执使用原 App、租户、效果 ID 及用途作为加密上下文，固定销毁期限与真实擦除执行引用分别保存。统一留存擦除材料时保留原效果与未知事实，根密钥退役通过所属计数端口检查尚存短期信封。无新增主体类型或伪造维护主体。

2026-11-18 AI 模型网关同步（AUDIT-ACTOR-001）。既有 `ai_model_profile` 和 `ai_model_profile_revision` 分别沿用配置及不可变维护动作分类。全局同步在同一事务创建 GLOBAL 配置和首次修订，两行的 `app_id` 均为空，并保存当前经验证的 SYS_USER 与同步时间。既有 `http_provider_registration` 支持独立目录读取修订，沿用真实 SYS_USER 创建主体。`http_provider_dispatch` 沿用技术过程分类，保留请求 App 和租户、同步执行引用、精确凭据绑定及返回时间。真实操作主体记录在凭据使用日志。同步属于前台会话执行，Job ID 为空。
