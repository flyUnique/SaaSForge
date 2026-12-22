# SaaSForge Agent 指南

版本：scaffold
日期：2026-10-13
适用对象：Codex、代码生成 Agent、审查 Agent、协作开发者

## 项目定位

这是 SaaSForge 的业务中立 SaaS 能力平台脚手架。新业务作为独立模块接入，不把领域模型写回 `saasforge-modules`。

Java 和 Maven groupId 使用 `io.saasforge`，共享前端包使用 `@saasforge/platform-console`，Python 包使用 `saasforge_*`。`saasforge-*` 模块目录、artifactId 和 `saasforge` Spring 配置前缀属于兼容性标识，继续保留。

核心技术栈：

- 后端：Java 21、Spring Boot 4、Maven 多模块、MyBatis-Plus、PostgreSQL、Flyway。
- 管理后台：React + TypeScript。
- 平台控制台：`packages/platform-console`。
- 基础设施：Redis、统一 MQ（RocketMQ/Kafka/RabbitMQ）、对象存储、OpenAPI。

## 进入仓库先读

开始任何设计或编码前，先阅读：

- [文档索引](./docs/README.md)
- [系统架构设计](./docs/architecture/system-architecture.md)
- [应用与租户数据作用域设计](./docs/architecture/app-tenant-data-scope.md)
- [编码规范与约束](./docs/scope/coding-standards.md)
- [工程范围总览](./docs/scope/engineering-scope.md)
- [后端编码范围](./docs/scope/backend-coding-scope.md)
- [前端编码范围](./docs/scope/frontend-coding-scope.md)
- [前端设计与交互规范](./docs/scope/frontend-design-standards.md)
- [质量与交付范围](./docs/scope/quality-gates-scope.md)

按任务需要再读：

- [权限设计](./docs/security/permission-design.md)
- [异步任务持久化方案](./docs/foundation/async-task/persistence-design.md)
- [工作流持久化方案](./docs/foundation/workflow/persistence-design.md)

## 当前工程结构

```text
backend/
  pom.xml
  saasforge-common/          # 公共契约、事件运行时、ID、错误和持久化工具
  saasforge-modules/         # 可复用能力，完整目录见系统架构
  saasforge-app/             # 启动、Web API、Flyway 和跨能力装配
admin-web/                  # 登录、IAM、权限和平台控制台宿主
packages/platform-console/  # 平台页面、feature、API、菜单、路由权限和布局
config/                     # 环境与可观测配置
deploy/                     # 已保存的部署配置和说明
functions/                  # 受控函数载体
scripts/                    # 本地启动、验证与运维
```

新业务使用与 common/modules/app 并列的独立模块，内部按 domain/application/adapter/config 组织。当前不存在行业业务聚合模块或独立客户前端。packages/api-client、shared-types、ui 尚未创建；API 类型暂由应用和平台包 shared/api 统一维护。

脚手架只支持当前完整契约，不保留旧调用方适配、默认 App 或旧数据库修补路径。空库使用 `V20261117102500__initialize_platform.sql` 直接创建 395 张平台表、1 个视图和零物理外键，`V20261117102501__seed_platform.sql` 建立 389 行最小平台目录（含 368 项权限和 10 条菜单）及 20 条空库就绪记录。旧发行的迁移仅从 Git 历史追溯；旧库不能原地套用当前基线，不使用 repair、改写历史校验值或兼容路径。正常演进只追加 migration，基线重整必须有明确授权。新库、旧库与构建边界见[数据库初始化](./docs/scope/database-initialization.md)。

## 工作原则

必须：

- 保持变更范围与用户请求一致。
- 优先遵循现有文档和代码结构。
- 后端业务模块按 `domain / application / adapter / config` 组织。
- 基础框架按 `core / port / adapter` 组织。
- 核心业务状态只能由领域模型或应用服务推进。
- 新增核心行为必须补测试。
- 文档移动后必须同步修正相对链接。
- 共享元数据默认按 App 隔离，运行时数据按租户隔离；初始化 App 必须显式注册并从可信上下文选择。确需跨 App 共享的元数据必须声明显式 `GLOBAL` scope，`app_id` 为空，不能把空 App 自动补为任一注册 App。
- 凡数据或执行契约声明 `app_id` / `source_app_id`，App 作用域必须从可信入口贯穿命令、查询、领域模型、Repository、Entity、事件、异步任务和审计记录；`APP` scope 元数据 Repository 必须显式接收 `appId` 或 `AppContext`，`GLOBAL` scope 必须使用独立查询契约。
- 新增或修改持久化表前必须声明其审计类型：可变业务聚合/配置、不可变事件/日志、技术过程或关联动作；只有可变业务聚合和可独立维护的配置主表默认要求创建人与最后修改人。
- 业务归属字段与操作主体必须分开保存；中央 `audit_log`、状态日志和行级创建/修改主体相互补充，不能彼此替代。
- 工具方法要抽象到工具类中，已有工具方法要复用，不要重复造轮子。
- 类似语义模块注意分层，不要无脑平铺。

禁止：

- 一次性实现所有业务。
- 在基础框架模块中写具体业务规则。
- 在 `saasforge-common` 或 `saasforge-modules` 中固化具体业务用途、权限码、事件规则、指派规则、业务文案或特定业务状态；这些策略必须由独立业务模块提供，通过端口、注册表或配置由 app 装配。
- 在正常 Repository、Listener、Worker、事件、审计或路由路径中使用默认 App 常量、默认 App 工厂或数据库默认值代替可信 App 上下文。
- 从请求体、路径、Header 或其他客户端输入直接接受 `createdBy`、`updatedBy`、`actorId`、`reviewedBy` 等操作主体字段。
- 使用 `0`、默认后台用户或任意业务对象 ID 伪造 `SYSTEM` 操作主体，或把任务、消费者、外部事件 ID 混入未声明语义的 `actor_id`。
- Controller、页面、Listener、Worker 直接改核心业务表状态。
- 工作流实例保存业务表单主数据。
- 异步任务 Worker 绕过业务服务直接改业务聚合或流程节点。
- 前端传入 `userId`、`customerId`、`channelId`、`supplierId` 后端直接信任。
- 提交密钥、Token、真实生产配置、证件原文、银行账号等敏感数据。

## 后端约束

Java 代码：

- 使用 Java 21。
- 缩进 4 空格。
- 不使用通配符 import。
- `record` 用于不可变命令、查询、结果和值对象。
- `enum` 用于有限状态。
- 时间依赖使用 `Clock` 注入。
- 金额使用 `BigDecimal`，不使用浮点数。
- 内部主键和租户、用户、角色、任务、流程等内部引用使用 `Long`，数据库使用 `bigint`。

Spring Boot：

- `saasforge-app` 只负责启动、配置、Bean 装配和 API 暴露。
- 事务边界放在应用服务层。
- Controller 只做参数解析、上下文传递和响应包装。
- 对外 JSON 响应和 OpenAPI 契约中的 `Long` / `long` 使用字符串表示；前端按字符串传递和保存内部 ID，避免 JavaScript 数字精度丢失。
- `SecurityContext` 必须显式携带 `AppContext` 和 `TenantContext`；缺少 App 或会话 ID 的旧 Bearer Token 不做兼容补齐。
- 声明 App 归属的系统任务、事件、审计和运行时记录，必须从持久化记录或事件上下文恢复 App；缺少 `app_id` / `source_app_id` 时必须拒绝处理，不得隐式回退 SaaSForge。平台全局或跨 App 操作必须使用显式 `GLOBAL` / `PLATFORM` 语义和独立契约。
- 租户/App 作用域事件以 `EventContext -> EventEnvelope.context` 为可信上下文载体，固定使用 `tenantId`、`sourceAppId`、`sourceAppCode`、`sourceAppName`、`sourceAppVersion`；payload 中同名字段不能用于恢复安全上下文。
- 应用服务必须从可信 `SecurityContext` 或已验证的任务/事件上下文解析操作主体，并显式传入命令、领域模型和 Repository；不得只依赖 Controller 填充、数据库默认值或 ThreadLocal 型 MyBatis 自动填充器。每张表必须声明允许的主体类型子集。
- `SecurityPrincipal` 只表示带非空 ID 的已认证或已注册主体；无稳定注册身份的 `SYSTEM` 执行不得伪造 `SecurityPrincipal`，必须使用独立的审计主体与执行来源契约。
- `SYSTEM` 操作没有稳定注册主体时，审计主体 ID 保持为空，并使用 `job_id`、`consumer_id`、`event_id`、migration 版本或明确的执行引用字段记录来源；禁止以 `0` 代替未知主体。异步发起人和实际执行者必须分别保存，不能默认把 `requested_by` 当作 Worker 的执行主体。
- 领域模型不依赖 Spring Bean。
- 自动配置类中，本配置类自己声明的核心 Bean 不能再用同一配置类方法级 `@ConditionalOnBean` 作为注册前置条件；依赖本类 Bean 时通过方法参数注入，或拆分为明确有序的多个 `@AutoConfiguration` 类。
- 新增或修改模块自动配置、Mapper 扫描、`@ConditionalOnBean` 条件时，必须补 `ApplicationContextRunner` 装配测试；被 `saasforge-app` 关键链路使用的能力还必须有应用级 context smoke test。

基础框架：

- 事件运行时位于 `saasforge-common`（`io.saasforge.event`），只处理事件发布、Listener 契约、派发模式和端口；MQ、Outbox、消费日志和具体 Broker 接入位于 `saasforge-modules/messaging`，不写入事件核心。
- `messaging` 为统一 MQ 能力组：`core` 提供统一接口、消费分发、Outbox 和调度；`async-task`、`rocketmq`、`kafka`、`rabbitmq` 分别做具体桥接或适配，消费默认按配置启用。
- `async-task` 只处理任务生命周期、重试、多步骤、锁和调度端口。
- `workflow` 只处理模板、实例、节点、草稿和业务引用。
- `saasforge-modules` 放可复用基础设施/平台能力（如 `iam`、`payment`、`workflow`）；禁止依赖任何独立业务模块或 app。
- 新业务使用独立 Maven 模块，与 common/modules/app 并列；业务领域模型、策略、迁移和测试由该模块拥有。
- 持久化、MQ、对象存储、外部接口都属于 `adapter`。
- 基础模块自动配置只注册机制和扩展点，不自动注册行业用途、主体绑定、业务状态等具体规则或示例规则。
- 不依赖额外连接或凭据的基础能力默认装配，不设计模块 `enabled` 开关或禁用路径；资源策略与执行授权仍显式校验，详见编码规范的基础能力默认装配约束。
- 基础模块需要访问业务能力时只能依赖自身 `port`，实现由业务模块提供并由 app 装配；不得通过业务表、业务类名、反射字符串或上层业务权限码形成隐式反向依赖。基础模块仍可拥有自身稳定的 capability scope、领域事实事件和通用协议校验。

## 前端约束

当前前端工程：

- 使用 TypeScript strict。
- 当前 API 类型来自应用/平台包 shared/api；规划生成共享包落地后优先使用生成契约。
- 前端注册入口显式绑定 App；前端不发送业务 appId/tenantId 覆盖服务端上下文。
- 页面只负责路由、布局和组合。
- 业务交互放 `features/`。
- 稳定业务对象展示放 `entities/`。
- 基础 UI 和工具放 `shared/`。
- 不在页面中手写业务请求 URL。

## 数据和权限约束

必须：

- `/api/v1/**` 是唯一业务 API 前缀。
- `SYS_USER` 端点校验 RBAC 和数据范围，并且只能通过显式声明允许 API Key。
- `CUSTOMER` 端点校验客户业务归属，且不从客户端请求解析租户覆盖值。
- `ANONYMOUS` 端点必须使用 `@PublicApi`，并纳入明确的公开能力白名单。
- `APP` scope 共享元数据表使用非空 `app_id`；显式 `GLOBAL` 元数据使用 scope 和空 `app_id`；租户运行时表使用非空 `tenant_id`，需要来源应用溯源时使用 `source_app_id`。
- `APP` scope 元数据的查询、写入、版本选择和唯一性判断都必须显式带 `app_id`；只在表上增加字段、但 Repository 固定查询 SaaSForge，不算完成 App 隔离。
- 显式 `GLOBAL` 元数据必须有 scope 字段、独立的 Repository 查询和唯一索引；`app_id is null` 表示全局资源，不表示缺失 App 或默认应用。
- 文件下载、预览、替换、删除的外部入口必须登录；所有文件操作须使用可信 App/租户并校验实际文件状态和业务绑定，内部执行保留真实 SYSTEM 来源；不再执行文件权限码或 FileBusinessAccessPolicy 授权。Hold、已发布引用和业务删除守卫继续生效。
- 身份材料、地址证明、银行信息等普通内容按授权与保留策略直接存储，展示和日志继续脱敏；仅密钥、密码、Token、验证码及会话认证凭据使用加密或不可逆校验值。

禁止：

- 用 URL 可猜测 ID 直接下载文件。
- 把敏感字段写进普通日志。
- 把权限判断只做在前端。

## 数据库与迁移约束

数据库与迁移：

- 表名、字段名使用 snake_case。
- Migration 使用 Flyway。
- Migration 合并后不得修改，只能新增。
- 所有平台表和独立业务表均禁止物理外键；生产/测试 SQL、内嵌 DDL 及初始化基线均不得声明 `FOREIGN KEY` 或 `REFERENCES`。源码扫描不设基线豁免，初始化及完整迁移后的 schema 均必须为零外键；已交付基线另以校验值门禁保护。
- 跨表关系使用明确 ID 或 `biz_type + biz_id` 逻辑引用；所属应用服务校验引用存在性、状态、App/租户归属与授权。原子写入、引用变更和删除使用应用事务及所属锁协议，显式删除子记录或解除引用，不依赖数据库级联，不用通用触发器模拟外键。基础模块只能通过自身端口访问业务能力。
- 保留主键、唯一约束、CHECK、NOT NULL、索引及既有领域保护；Hold 和业务引用删除守卫继续生效。
- 内部主键统一使用 MyBatis-Plus `ASSIGN_ID`，Java 类型使用 `Long`，数据库字段使用 `bigint`；业务引用码、外部单号、`trace_id`、`idempotency_key` 等保持字符串。
- 新增 `APP` scope 共享元数据表必须有 `app_id` 并纳入唯一索引；显式 `GLOBAL` 元数据使用独立 scope 与全局唯一索引；新增运行时隔离表必须有非空 `tenant_id`。
- 新增或修改带 `app_id` / `source_app_id` 的持久化模型时，Domain、Command/Query、Repository、Entity 和 INSERT/UPDATE 必须完整传递该字段；不得依赖数据库默认值补来源 App。
- 可变业务聚合和可独立维护的配置主表存在多类操作主体时，使用 `created_by_type + created_by_id + created_at`、`updated_by_type + updated_by_id + updated_at`；契约明确只允许后台用户维护时才可使用 `created_by + updated_by`。
- 不可变事件/日志使用动作主体与发生时间，技术过程表使用 `requested_by`、`triggered_by`、消息/外部事件引用等语义字段，关联动作使用 `bound_by`、`unbound_by`、`granted_by`、`revoked_by` 等字段；不得为满足字段模板伪造创建人或修改人。
- 审核、发布、撤销、结算、取消等关键状态推进必须保留专门动作人和不可变历史；`updated_by` 只表示当前行最后修改人，不能替代业务动作事实。
- 初始化和系统执行使用明确的执行来源；来源未知时不得伪造真实用户或 `0` 哨兵。
- 高频查询必须设计索引。
- JSONB 只用于扩展配置、展示快照、payload、草稿和外部响应边界。
- 不用 JSONB 替代明确业务表结构。
- 运行时查询能不用 `WITH` 就不用（优先子查询 / `DISTINCT ON`）；MyBatis-Plus 分页查询禁止 CTE `WITH` 与 `WITH ORDINALITY`，已有此类 SQL 必须改写。
- 新增 Flyway migration 使用 `VYYYYMMDDHHmmss__description.sql`（`Asia/Shanghai`）；已交付的迁移不得改名。细则见 [编码规范 · SQL 与 Flyway](./docs/scope/coding-standards.md#sql-与-flyway-规范)。

## 验证命令

后端全量验证：

```bash
JAVA_HOME=$(/usr/libexec/java_home -v 21) mvn -f backend/pom.xml clean test
```

后端普通验证：

```bash
JAVA_HOME=$(/usr/libexec/java_home -v 21) mvn -f backend/pom.xml test
```

文档和空白检查：

```bash
git diff --check
```

前端在 admin-web 目录至少运行：

```bash
corepack pnpm lint
corepack pnpm typecheck
corepack pnpm test
corepack pnpm build
```

## 提交前检查

提交前必须确认：

- 变更范围没有超出用户请求。
- 没有误改用户已有变更。
- 没有未完成标记。
- 没有密钥和敏感数据。
- 文档链接未断。
- 没有新增基础模块到业务模块的 Maven、Java 或业务策略反向依赖；没有新增任何物理外键。
- `python3 scripts/check_no_physical_foreign_keys.py` 通过；涉及关系变更时验证逻辑引用、App/租户隔离、并发与删除/解除引用行为，完整迁移后外键数为零。
- 涉及 App 级元数据或运行时来源 App 时，已使用至少两个不同 App 的测试证明不会串读、串写或错误回退 SaaSForge。
- 新增或修改持久化表时，已声明审计类型并验证操作主体来自可信上下文；按 `AUDIT-ACTOR-001` 登记基线确认没有新增或扩大缺口。
- 对应验证命令已运行并记录结果。

如果只是文档变更，可以不运行 Maven 测试，但必须运行 `git diff --check`。
