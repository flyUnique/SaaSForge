# SaaSForge 后端编码范围

版本：scaffold-v2
日期：2026-10-14
技术范围：Java 21、Spring Boot 4.1.1、Spring Framework 7、Jackson 3、Maven、多模块、JUnit Jupiter 6

## 后端工程结构

当前 Maven reactor 为 common、modules、app。common 保存公共契约与 `io.saasforge.event` 事件运行时；modules 保存可复用能力；app 保存启动、Web API 和跨能力桥接。完整模块目录见 [系统架构](../architecture/system-architecture.md#能力边界)。

新增业务使用 `backend/<business-module>`，与三者并列；内部按 domain/application/adapter/config 组织，领域模型和行业策略由业务模块拥有。基础能力按 core/port/adapter 组织；现有采用 domain/application 的能力模块遵循其原有稳定结构，不为清理命名而批量重排。

模块边界覆盖 Maven、Java/FQCN、Spring 扫描、反射、逻辑引用和运行时默认规则。common/modules 不依赖 app 或业务模块。全部模块禁止物理外键，关联使用明确 ID 或 biz_type/biz_id，由所属应用服务校验存在性、状态、App/租户归属与授权；跨层业务能力只能通过自身端口调用。需要原子一致性的写入、引用变更与删除使用应用事务和所属锁协议，子记录删除或引用解除显式执行。

| 能力层提供 | 接入业务负责 |
|---|---|
| verification 的 Challenge/Grant、期限与生命周期 | 用途、授权 scope、消费规则、业务主体关联 |
| todo 的规则注册与生命周期 | 事件映射、分派策略、关闭条件和文案 |
| workflow 的版本、实例、节点、草稿与引用 | 表单事实、归属、业务状态推进 |
| file-parsing 的 Profile、阶段、制品和候选 | 行业字段、匹配、质量规则、采纳入库 |
| notification 的渲染、解析端口与投递 | 业务触发、变量、具体主体地址解析 |
| Agent 的模型、能力、审批、预算与来源治理 | 场景提示词、业务工具与业务验收 |
| Sandbox 的隔离执行与技术结果 | 业务输入映射、结果验证与最终状态 |

自动配置只注册通用机制和扩展点。示例规则放测试或显式示例配置，不能成为生产默认规则。公共 TypeHandler/helper 放 common，模块私有适配器按聚合组织。

## Java 编码范围

允许使用：

- Java 21 语言能力。
- `record` 表示不可变命令、结果、值对象。
- `enum` 表示有限状态。
- `Optional` 表示可能不存在的查询结果，不用于字段和集合元素。
- `Clock` 注入时间，避免业务代码直接调用 `Instant.now()`。
- 明确构造函数依赖，避免隐式全局状态。

不建议使用：

- 过早引入 Lombok。当前基础框架用显式代码保持行为清晰。
- 在领域模型里注入 Spring Bean。
- 在基础框架模块中写业务硬编码。
- 在测试里只验证 mock 调用，不验证真实行为。

## Spring Boot 范围

`saasforge-app` 负责：

- `@SpringBootApplication` 启动入口。
- 后续统一配置、Profile、Bean 装配。
- 对外暴露 API 所需的 Controller 装配。
- `/api/v1/**` 统一认证拦截、端点主体策略、`SecurityContext` 传递、`WebResponse` 包装和全局异常映射。
- 登录接口接受账号、密码和注册 clientCode；全局用户只有一个有效租户成员关系时直接签发 Token，存在多个时返回短期选择令牌和租户列表。
- 不提供公开注册接口；受保护的用户创建接口从 `SecurityContext` 取得租户，请求体不接受 `tenantId`。
- `sys_user` 全局唯一，租户成员关系由 `sys_user_tenant` 维护；租户选择和切换必须实时校验有效成员关系。
- `sys_app` 是共享元数据命名空间；初始化基线显式注册 `platform` 管理 App，注册客户端 `platform-admin-web` 绑定该 App。
- `SecurityContext` 必须显式携带 `AppContext` 和 `TenantContext`；新代码不得依赖缺省 App 兼容构造。
- Access Token 和 Refresh Session 必须保存 App 信息；缺少 App 或会话 ID 的旧 Bearer Token 直接拒绝。
- 已登录请求的租户只取自 Token 中的 `SecurityContext`；普通业务 Header、参数和请求体不能覆盖，切换租户必须换发 Token。
- 已登录请求的 App 只取自 Token、Refresh Session 或服务端可信上下文；普通业务 Header、参数和请求体不能覆盖。
- `GlobalExceptionHandler` 只依赖 `common` 的统一异常契约，不感知 IAM、异步任务、工作流或后续业务模块的具体异常类。

业务模块负责：

- 领域模型。
- 应用服务。
- 仓储端口。
- 事件 Listener。
- 自定义业务异常。模块异常必须继承 `ApplicationException` 并携带稳定 `errorCode`，不能依赖 Spring Web 类型。
- 模块内测试。

基础框架模块默认保持少 Spring 依赖。只有需要事务同步、配置装配或适配基础设施时再引入 Spring 组件。

依赖使用 Boot 4 的专用技术 starter 与自动配置 API；MyBatis-Plus 使用 Boot 4 starter，OpenAPI 使用 Springdoc 3。模块自动配置以 Boot 4 原生包、自动配置导入清单和真实装配顺序为准。代码与测试使用 Boot 4 对应的技术包及测试注解，不以旧 starter、旧包别名或反射回退维持自有路径。自有 Jackson 3 代码仍可使用其发布的 `com.fasterxml.jackson.annotation` 注解包；这不意味着保留 Jackson 2 mapper。供应商 SDK 若内部依赖 Jackson 2，依赖由其适配器封闭管理，不能使应用 HTTP 转换器或自有 JSON 契约退回 Jackson 2。

## Controller 与 MVC 测试范围

`saasforge-app` 中的 Controller 测试用于约束 HTTP 契约，不用于替代应用服务测试或集成测试。新增 Controller 或调整 API 契约时，测试分层必须先明确。

优先采用窄切片：

- 普通 Controller 测试使用 `@WebMvcTest(controllers = XxxController.class)` 或等价的 MVC slice。
- 只 mock Controller 构造函数或字段注入中的直接依赖，例如 `*ApplicationService`、`*QueryService`、`AuthorizationPort`、`AuthTokenService`、`Clock`。
- 共享测试配置只放 Web 层需要的基础设施，例如 Jackson 3 Long 字符串化、`GlobalExceptionHandler`、认证 Principal 解析、测试 Token 工具和允许/拒绝授权的 fake。
- 断言以 HTTP 结果为中心：状态码、错误码、响应 JSON、分页结构、字符串化 ID、安全声明和参数校验。

谨慎使用完整上下文：

- 只有在验证应用级 Web 装配、OpenAPI 文档、安全过滤器链、全局异常映射组合行为或跨模块 Controller 可见性时，才使用 `@SpringBootTest + @AutoConfigureMockMvc`。
- 完整上下文测试应作为 smoke test 控制数量，不作为每个 Controller 的默认测试方式。
- 如果完整上下文测试需要 mock 很多 Bean，应优先考虑是否拆成 MVC slice、应用服务测试或专门的装配测试，而不是继续增加 `@MockBean`。

禁止：

- 为了让某个 Controller 测试启动而 mock 全系统无关模块。
- 在 Web 测试基类中集中声明 File、Notification、Workflow、Todo、PDF 等大量无关 Bean。
- 让 Controller 测试承担数据库、事务、领域状态机、异步任务执行或外部接口适配器验证。
- 只验证 mock 被调用，不验证 HTTP 契约。

既有 `@SpringBootTest + MockMvc` 测试迁移时不要求一次性全部改完。后续触碰相关 Controller 时，应顺手把该类测试瘦身为窄切片；确实保留完整上下文的测试，需要在类名或注释中说明它验证的是应用级装配而不是单个 Controller。

ID 策略：

- 内部主键统一使用 MyBatis-Plus `IdType.ASSIGN_ID`，Java 类型使用 `Long`，数据库字段使用 `bigint`；该策略趋势递增但不保证连续递增。
- 对外 HTTP JSON 和 OpenAPI 契约中的 `Long` / `long` 值统一表达为 `string`，包括响应 DTO、请求 DTO、路径参数和集合项；后端 Controller、应用服务和领域模型内部仍使用 `Long`。
- 前端或外部调用方按字符串传递内部 ID，后端由 Spring/Jackson 转换为 `Long`；不得把内部 ID 暴露为 JavaScript `number` 契约。
- Jackson 3 的 Web、事件、任务和持久化编解码必须共同维持 Long 字符串、精确十进制与时间契约；可变 mapper 配置在构建时完成，共享 mapper 保持不可变，局部 Web mapper 从构建器派生并注册 Spring 管理的有序模块。
- 需要在保存前拿到 ID 的应用服务必须调用 `saasforge-common` 的统一 ID 能力，不在模块内直接使用 `UUID.randomUUID()`。
- MyBatis-Plus 实体必须显式声明 `@TableId(..., type = IdType.ASSIGN_ID)`，新增实体要纳入 ID 策略测试。
- `biz_id`、`file_code`、`trace_id`、`idempotency_key`、外部系统单号等不是内部主键，按字符串业务键建模和存储，不套用 `ASSIGN_ID`。

App 与租户字段策略：

- 共享元数据默认使用 `APP` scope 并具有非空 `app_id`，例如权限目录、菜单模板、服务目录、流程模板、消息规则、文档模板、AI 配置和数据交换配置。
- 确需跨 App 共享的元数据使用显式 `GLOBAL` scope，`app_id is null`，并提供独立的 Repository 查询与唯一索引；空 App 不能触发 SaaSForge 回退。当前 managed-function 全局路由属于此类显式例外。
- App 级元数据的领域模型、Command/Query、Repository 方法、Entity、Mapper 查询与写入必须显式传递 `appId`；不得在持久化实现或转换器内固定 SaaSForge。
- 共享元数据表保留 `tenant_id` 时，`tenant_id is null` 表示 App 级共享行，非空只表示显式租户覆盖或租户私有配置；不得作为默认每租户复制机制。
- 租户运行时业务表必须有非空 `tenant_id`，例如订单、支付、文件、客户、公司、工作流实例、异步任务、消息请求、审计和待办。
- 运行时表需要记录来源应用时使用 `source_app_id`，查询隔离仍以 `tenant_id` 为准。
- 带 `source_app_id` 的运行时领域模型、事件、任务和审计记录必须保留来源 App；Worker/Listener 恢复此类上下文时缺少 App 必须失败，不得回退默认 App。平台全局或跨 App 操作使用显式全局执行契约，不伪造来源 App。
- 初始化入口显式注册和选择 App；生产链路及测试均使用明确的 App 上下文，不提供业务 App 默认常量或缺省构造器。
- 微信小程序平台 AppID、支付 AppID 等外部平台字段必须使用 `wechat_app_id` 等带平台语义的名称，不能占用业务 `app_id`。

操作主体与数据审计策略：

- 新增或修改持久化表时，先声明它是可变业务聚合/配置、不可变事件/日志、技术过程还是聚合内明细/关联动作，并遵循[编码规范 · 数据审计主体规范](./coding-standards.md#数据审计主体规范)。
- 可变业务聚合和可独立维护的配置主表必须保存创建主体和最后修改主体。存在多主体时使用 `*_by_type + *_by_id`，只允许后台用户维护时才可简化为 `created_by + updated_by`。
- 同步认证请求由应用服务把可信 `SecurityContext.principal()` 转换为领域可识别的审计主体，并与 App、Tenant 一起显式传入下游；`SecurityPrincipal` 只表示 ID 非空的已认证或已注册身份，无注册身份的系统执行使用独立的审计主体与执行来源值对象。领域模型决定何时更新最后修改主体，Repository 只持久化已验证结果。
- Controller 不接收审计主体字段；Converter、Mapper、数据库默认值和 MyBatis ThreadLocal 自动填充器不得构造默认用户。自动填充器若存在，只能写入上游已验证且显式携带的主体。
- Listener、Worker、Scheduler 和外部回调只能从任务、事件、受信系统配置或外部事件契约恢复主体与执行来源。`SYSTEM` 无稳定注册主体时 ID 为空，并保留 `jobId`、`consumerId`、`eventId`、migration 版本或专门执行引用；禁止使用 `0L`。事件未携带受控主体契约时必须从可信持久化记录恢复，不能读取 payload 同名字段或自造上下文键。
- `requestedBy` / `triggeredBy` 保存因果发起人；自主 Worker/Listener 修改业务数据时，`updatedBy` 保存实际执行者并附执行引用。代表发起人执行必须由用例显式声明代理语义，不能默认复用发起人。
- 不可变事件/日志保留 `actor_type + actor_id + occurred_at/created_at`，技术过程保留 `requested_by`、`triggered_by` 或消息/外部事件引用；没有更新语义时不增加 `updated_by`。
- 聚合内明细不能独立维护且所有写入受聚合根控制时，可以由聚合根审计覆盖；独立绑定、解绑、授权、撤销必须分别保存动作主体和时间。
- 审核、发布、取消、结算等关键行为保留专门动作字段和追加式历史。当前行 `updated_by`、不可变领域历史与中央摘要各有独立用途，不得互相代替。中央 `audit_log` 当前没有业务生产方，未来按[显式用例](../foundation/audit/integration-design.md)接入；不能因此取消行级主体或原生事实。
- 审计缺口登记为 `AUDIT-ACTOR-001`；已交付 migration 不回改，整改使用新 migration、领域模型和应用服务同步演进。新库只接收完整现行主体，未知主体直接拒绝，不保留历史作者类型、补造作者或用 `0L` 代替身份。明确的无注册身份 SYSTEM 操作保存空 ID 与真实执行来源。

## 分页查询与批量响应范围

面向前端或外部调用方的批量查询接口必须先判断结果集是否有明确上限。没有明确上限、会随业务增长持续变大的列表，必须使用分页响应，不得直接返回全量 `List<T>`。

### 分页请求

推荐请求参数：

```text
pageNo=1
pageSize=20
```

约束：

- `pageNo` 从 1 开始，缺省为 1；小于 1 时按参数错误处理。
- `pageSize` 缺省为 20；最大值为 100；小于 1 或超过最大值时按参数错误处理。
- 排序参数必须走白名单字段或稳定枚举，例如 `sortBy=createdAt&sortDirection=DESC`；禁止把前端传入的字段名直接拼 SQL、Wrapper 或 `orderBy`。
- 筛选参数必须明确 DTO 类型和业务语义，不使用长期传播的 `Map<String, Object>` 承载查询条件。
- 分页查询必须带当前可信租户条件；后台接口不得接受前端传入 `tenantId` 覆盖当前租户。
- 走 MyBatis-Plus 分页拦截器的查询 SQL 禁止 CTE `WITH` 与 `WITH ORDINALITY`；能用子查询 / `DISTINCT ON` 表达时不得写 `WITH`。原因是自动 COUNT 依赖 JSQLParser，部分 PostgreSQL 方言会在解析阶段失败。已有「`WITH` + 分页」SQL 必须改写。

### 分页响应

分页接口统一返回：

```text
WebResponse<PageResult<T>>
```

推荐字段：

```java
public record PageResult<T>(
        List<T> items,
        long total,
        int pageNo,
        int pageSize,
        long totalPages,
        boolean hasNext
) {
}
```

字段语义：

- `items`：当前页数据，只包含当前页记录。
- `total`：满足查询条件的总记录数；当前全局 `Long` JSON 序列化策略会把 Java `long` 输出为字符串，前端类型必须按生成契约处理。
- `pageNo`：当前页码，从 1 开始。
- `pageSize`：当前页大小。
- `totalPages`：总页数；无记录时为 0。
- `hasNext`：是否存在下一页，便于前端分页控件和小程序继续加载。

### 适用边界

必须分页：

- 异步任务、消息、审计日志、文件搜索、配置版本和业务记录等会持续增长的列表。
- 后台表格、筛选页、搜索页、导出预览页和小程序列表流。
- 任何预计单租户超过 100 条记录的查询。

可以全量返回，但必须保持有界：

- 字典、状态枚举、菜单树、当前用户可见的少量配置。
- 单个业务对象下的附件、节点、交付物等子集合，前提是业务上有明确数量上限。
- 角色、权限点、组织树等配置集合在 MVP 可全量返回；一旦用于后台表格搜索或规模不可控，必须迁移到分页接口。

迁移已有 `List<T>` 接口时，不在原路径上静默改变响应结构；应新增分页接口或在前后端同一变更中明确升级契约，并同步更新 OpenAPI、前端 API 类型和测试。

## Maven 多模块范围

根 `backend/pom.xml` 统一管理：

- Java 版本。
- Spring Boot parent。
- 测试插件配置。
- 内部模块、MyBatis-Plus、Redisson 等依赖版本管理。

Boot 4 专用 starter、Jackson 3、MyBatis-Plus Boot 4 starter 与 Springdoc 3 是当前依赖基线；引入某项能力的模块仅声明实际需要的 starter。自有模块不引入 Boot 3 classic starter 或 Jackson 2 兼容桥。

业务模块自己的 `pom.xml` 只声明该模块真实需要的依赖。禁止为了方便把所有依赖集中塞到所有模块里。

依赖方向：

```text
saasforge-app
  -> saasforge-modules/*
  -> saasforge-common

business module
  -> common / async-task / workflow

foundation module
  -> common
```

基础框架模块之间默认不互相依赖。如确实需要组合，应在业务模块或应用装配层完成。

元数据能力统一由 `saasforge-modules/metadata`（`saasforge-metadata`）提供；历史记录、发布与灰度通过包组织，不再拆分 Maven 模块。缓存模块通过该模块的历史记录与读取端口协作；元数据模块不反向依赖缓存或业务模块。详见[元数据版本管理规则](../foundation/metadata-change/contract.md#统一模块边界)。

已有原生内容版本的资源，通过应用装配层 `metadatachange/adapter` 的语义子包接入 `MetadataVersionProvider`，只调用资源所属查询端口，不复制版本表或在 app 编写 SQL。统一查询覆盖 APP、TENANT、GLOBAL 的精确归属，并在应用服务事务内组合页面、详情与历史 head；资源管理与发布继续沿用所属应用服务。

数据留存是受控的跨模块组合：具体模块可以依赖 `data-retention-core`，并在自身 `adapter/retention` 下实现数据所有者贡献者；`data-retention-runtime` 只依赖核心契约，通过应用装配聚合贡献者，不得反向依赖具体平台模块或任何业务模块。调度和异步任务桥接只属于 runtime。

## 事件通知框架范围

现有代码位置：`backend/saasforge-common/src/main/java/io/saasforge/event`

职责：

- 定义 `DomainEvent`、`EventEnvelope`、`EventContext`。
- 定义 `DomainEventListener`。
- 支持 `SYNC_IN_TX`、`SYNC_AFTER_COMMIT`、`ASYNC_JOB`、`MQ_ASYNC` 四种派发模式。
- 通过 `AsyncEventDispatcher` 和 `OutboxEventPublisher` 端口对接异步任务或 MQ。
- 通过 `EventDispatchFailureHandler` 记录非事务内派发失败。

边界：

- 事件表示“已经发生的事实”，不表示命令。
- 发布方只发布事件事实和上下文，不知道具体 Listener。
- Listener 处理具体逻辑。
- `SYNC_IN_TX` 失败可以让发布方事务失败。
- `SYNC_AFTER_COMMIT`、`ASYNC_JOB`、`MQ_ASYNC` 失败应进入失败处理端口，不应回滚发布方事务。
- MQ、Outbox 表、消费日志、幂等记录由统一 `messaging` 基础设施适配器处理，不写在事件核心框架里。

**当前实现：** `EventPublisher` 支持同进程派发、`ASYNC_JOB` → `AsyncJobService`，以及通过统一 `messaging` 模块的 `MQ_ASYNC`。消息模块支持 `DIRECT` 和 `RELIABLE_OUTBOX` 投递模式，并提供 RocketMQ、Kafka、RabbitMQ 适配器；默认关闭，按 `saasforge.messaging` 配置启用。可靠 Outbox channel 必须同时启用 outbox scanner 和对应 broker sender。详见 [事件驱动设计](../foundation/event/event-design.md)。

## 数据留存与清理范围

所有会持续增长的数据库技术记录、审计记录和敏感临时数据必须有显式留存策略。每个清理目标必须声明数据所有者、动作（仅 DELETE）、默认与最短留存期、终态条件、截止时间字段、稳定索引以及法律保留和引用保护；领域主数据不因体量增长自动成为清理目标。

实现约束：

- 统一接口不得接受任意表名、SQL、租户或截止日期；调用方只能选择代码注册的目标，且只能在合规下限之上调整策略。
- 候选查询和执行 SQL 都必须重复校验租户、终态和截止时间，使用“截止时间 + ID”的稳定游标；禁止使用 `OFFSET`，MyBatis 中空游标条件使用动态 SQL，不写依赖 PostgreSQL 推断无类型空参数的 `? IS NULL`。
- 每批使用独立事务并设置批量、总行数和运行时长预算。失败回滚当前批，不回滚其他目标已经完成的批次。
- 执行前在所属事务与锁协议内重新校验记录级/目标级法律保留与引用 Guard；被保护记录计入汇总。数据库没有物理外键兜底，关联子记录清理或引用解除必须由所属模块显式执行，不能绕过守卫或以通用触发器模拟外键。
- 受监管记录没有显式合规截止时间时不得删除；普通正文随资源保留，不单独清空，也不在删除前设置正文擦除阶段。验证码、Token、密码和会话认证凭据继续执行原生失效与秘密销毁。
- 新增目标必须补策略边界、租户隔离、终态、截止边界、二次校验、Dry Run、法律保留、引用保护、批量上限、删除前正文保留与删除后兼容测试。

策略与贡献者以 [data-retention 核心契约](../../backend/saasforge-modules/data-retention/core/src/main/java/io/saasforge/retention) 和实际注册目标为准；新增目标须声明动作、保留期和保护规则。

## 统一异常契约范围

现有代码位置：`backend/saasforge-common/src/main/java/io/saasforge/error`

职责：

- 定义跨模块业务错误语义 `ErrorType`。
- 定义跨模块业务异常基类 `ApplicationException`。
- 让 IAM、异步任务、工作流和后续业务模块可以保留模块内异常命名，同时通过统一契约输出稳定错误码。

`ErrorType` 当前取值：

```text
BAD_REQUEST
UNAUTHORIZED
FORBIDDEN
NOT_FOUND
CONFLICT
BUSINESS
INTERNAL
```

`ApplicationException` 必须包含：

- `errorType`：由 Web 层映射为 HTTP 状态。
- `errorCode`：稳定、可被前端和调用方识别的错误码。
- `message`：可展示的错误摘要，不包含敏感字段原文和异常栈。

边界：

- `common` 异常契约不依赖 Spring、Servlet、HTTP、Controller 或 `WebResponse`。
- 业务模块自定义异常必须继承 `ApplicationException`，并在模块内定义稳定错误码。
- Web 层统一把 `ApplicationException` 转换为 `WebResponse`，并按 `ErrorType` 映射 HTTP 状态。
- 全局异常处理器不得按业务模块逐个增加 `@ExceptionHandler` 分支。
- 参数解析、JSON 反序列化、类型转换等 Web 技术异常统一映射为 `BAD_REQUEST`。
- 未预期异常统一映射为 `INTERNAL_ERROR`，只记录服务端日志，不向前端暴露异常栈。

## 异步任务框架范围

现有模块：`backend/saasforge-modules/async-task`

职责：

- 定义 `AsyncJob`、状态、提交命令、结果。
- 定义 `AsyncJobRepository` 端口。
- 定义 `AsyncJobHandler`。
- 支持 Worker 执行、失败重试、多步骤执行、Hook、任务锁、Scheduler。
- 支持任务执行过程更新 `progressPercent` 和 `progressDescription`，用于后台和小程序展示当前进度。
- 支持任务执行过程更新 `resultPayload` JSON，用于保存任务结果摘要或结果引用。
- 主代码不提供内存仓储和内存锁；测试源码可以提供内存实现用于单元测试。

边界：

- 任务表、线程池、MQ 消费、Redis/Redisson 分布式锁是适配层实现，不写死在核心模型里。
- 数据库适配层使用 MyBatis-Plus Entity/Mapper/Wrapper，不使用手写 JDBC 仓储。
- `AsyncJobRepository` 由 `async-task` 模块自动配置装配；`saasforge-app` 不直接 new 模块内部 Repository 实现。
- Handler 只能调用业务服务完成业务动作，不能绕过业务服务直接改核心表。
- Handler 可以通过 `AsyncJobProgressService` 更新异步任务进度摘要，不能把业务表单事实数据塞进任务进度字段。
- Handler 可以通过 `AsyncJobProgressService` 更新任务 `resultPayload`，但只能写结果摘要、外部任务号、文件 ID、对象存储 Key 等引用，不保存业务主数据和敏感原文。
- 任务完成后应通过业务服务或领域事件同步结果。
- 多步骤执行器只表达执行顺序和结果记录，结果可作为任务主表 JSON 字段保存，不承担业务编排语义。

当前应用层暴露的异步任务接口均要求 `SYS_USER`：

```text
GET   /api/v1/async-jobs/{jobId}
PATCH /api/v1/async-jobs/{jobId}/progress
PUT   /api/v1/async-jobs/{jobId}/result
```

接口约束：

- 必须从后台 Token 构建的 `SecurityContext` 读取当前租户，不接受前端传入 `tenantId` 覆盖。
- 当前租户只从认证后的 `SecurityContext` 读取，业务 Controller 不接收任何客户端租户覆盖字段。
- 查询和更新都必须带租户条件，任务不存在或当前租户不可见统一返回 `404 / NOT_FOUND`。
- Controller 只做参数解析、上下文传递和 DTO 返回，不直接写 ORM 或业务状态机。
- API 响应统一返回 `WebResponse`，不直接暴露数据库 Entity。

## 工作流框架范围

现有模块：`backend/saasforge-modules/workflow`

职责：

- 定义版本化 `WorkflowTemplate`。
- 从已发布模板创建 `WorkflowInstance`。
- 管理 `WorkflowNodeRun` 和 Attempt 的图运行状态。
- 只接受显式 `GRAPH`；顺序流程使用线性图，缺失 flowMode、graphDefinition 或顶层 nodeType 拒绝。
- 模板节点定义通过模板 JSON 持久化，不单独设计节点模板表。
- 在节点实例中保存未提交草稿缓存。
- 在节点提交时记录主业务 `BizRef`，扩展业务引用通过节点 JSON 字段承载。
- `viewCode` 只选择前端渲染器，模板 `config.form.formCode` 选择服务端 `WorkflowFormHandler`。
- 表单 Schema 随模板版本管理，并固定于图节点运行上下文；模板表单动作固定于发布快照，历史实例不跟随模板变更。
- 成功提交的 `idempotencyKey` 和最小结果摘要保存在 `extension_payload.form`，已提交表单事实只保存在业务模块的明确业务表。
- `GRAPH` ready 节点推进通过 `workflow_graph_execute_ready` AsyncJob 调度，任务只调用 `GraphWorkflowEngine` 恢复到期重试和执行 ready 节点。
- `GRAPH` 外部执行结果通过受保护的 attempt result 回写入口进入运行时，统一校验已发布端口、实例租户和 App 作用域。
- `GRAPH` JOIN 支持 `ALL`、`ANY`、`N_OF` 三种收敛模式，默认 `ALL`；`N_OF` 必须声明 `requiredArrivals`。LOOP 必须声明 `maxIterations`，可选声明 `maxNodeExecutions` 和 `maxElapsedTimeSeconds` 防止循环爆炸。
- `GRAPH` 运行态查询只返回 NodeRun、Attempt、Token、Signal subscription、Event 和状态汇总；手动 dispatch 只提交 `workflow_graph_execute_ready` AsyncJob，不直接修改运行事实或业务主表。

边界：

- 不引入 BPMN 或重型工作流运行引擎。
- 不在流程实例中保存业务表单主数据。
- 不为每个服务商品单独写一套流程引擎。
- 模板可以存数据库并版本化，当前核心框架只定义模型和端口。
- 节点视图由 `viewCode` 决定，表单事实数据由业务模块落表。
- 草稿只保存在真实 NodeRun，提交成功必须清空；外部请求不得通过 `bizType + bizId` 直接推进节点。
- 生产 `WorkflowFormHandler` 必须证明客户/业务归属，并调用自身业务模块的应用服务；业务写入与工作流推进加入同一个默认 `REQUIRED` 事务。
- 草稿编辑、发布和归档必须在事务内锁定精确模板版本后校验状态，禁止并发读后覆盖；表单动作必须同时通过节点动作快照和 Handler 授权。
- 不单独建立 `workflow_node_template`、`workflow_node_draft`、`workflow_node_ref` 表。
- 主代码不提供内存模板仓储和内存实例仓储；测试源码可以提供内存实现用于单元测试。
- `AgentWorkflowNodeExecutorResolver` 和 `AgentWorkflowRunSignalHook` 位于 `saasforge-app` 桥接层，负责把 `GRAPH` Agent 节点映射为 Agent run 并以 Signal 恢复 workflow；Tool / Sandbox 的 executor 通过 `WorkflowNodeExecutorResolver` 扩展；现有 Sandbox 桥接位于 app。不得在 workflow 基础模块中固化具体工具、模型、沙箱策略或 SaaSForge 业务规则。

公开工作流入口：

```text
GET  /api/v1/workflow/templates/{flowCode}/versions/{version}
POST /api/v1/workflow/templates/{flowCode}/drafts
PUT  /api/v1/workflow/templates/{flowCode}/versions/{version}
POST /api/v1/workflow/templates/{flowCode}/versions/{version}/publish
POST /api/v1/workflow/templates/{flowCode}/versions/{version}/archive

POST /api/v1/workflows/definitions
POST /api/v1/workflows/runs
GET  /api/v1/workflows/runs/{runId}
GET  /api/v1/workflows/runs/{runId}/nodes
GET  /api/v1/workflows/runs/{runId}/runtime
GET  /api/v1/workflows/runs/{runId}/nodes/{nodeRunId}/form
PUT  /api/v1/workflows/runs/{runId}/nodes/{nodeRunId}/draft
POST /api/v1/workflows/runs/{runId}/nodes/{nodeRunId}/submit
GET  /api/v1/workflows/runs/{runId}/events
POST /api/v1/workflows/runs/{runId}/signals
POST /api/v1/workflows/runs/{runId}/attempts/{attemptId}/result
POST /api/v1/workflows/runs/{runId}/nodes/{nodeRunId}/approval/decision
POST /api/v1/workflows/runs/{runId}/dispatch
POST /api/v1/workflows/runs/{runId}/cancel
```

模板入口和后台表单入口要求 `SYS_USER`、RBAC 与数据范围，默认仅 Bearer；Handler 必须执行业务归属校验。所有请求 DTO 都不接受租户、客户、用户、业务引用、表名或 Handler 名等客户端身份/持久化覆盖字段。`GRAPH` attempt result 入口要求 `workflow:run:attempt-result`，仅用于后台或系统执行链路回写执行结果，不替代小程序/前端表单提交接口；运行态快照要求 `workflow:run:runtime-read`，Approval 决策要求 `workflow:run:approval-decide`，手动重新调度要求 `workflow:run:dispatch`。

## Agent Runtime 与 Sandbox 范围

现有 Agent 模块：`backend/saasforge-modules/agent`

职责：

- 管理 Agent Definition、Draft、Release、Alias、Capability Catalog、Skill Definition/Release、MCP Connection/Discovery、Model Profile 和 Policy。
- 持久化 Thread、Message、Run、RunStep 观察、ToolCall、RunEvent、Approval、BudgetReservation、UsageLedger，以及原生 SDK session、state 和 workspace；RunStep 只记录观察事实。
- `AgentRunAsyncJobHandler` 通过 `AgentExecutionPort` 调用 `AgentScopeRuntimeAdapter`，在应用进程内执行 AgentScope `HarnessAgent` / `ReActAgent`；`async-task` 负责任务投递与重调度，`AgentRunHostService` 负责运行准入、租约和终态协调，`AgentRunResultAcceptanceService` 在完整状态保存后接受结果。
- 通过 `CapabilityGateway` 统一执行 target 匹配、权限、主体类型、认证方式、输入/输出大小、digest、审批和结果落库。
- 通过 `LocalTrustedCapabilityExecutor` 执行可信平台内 handler；具体业务 Handler 由业务模块提供，框架不内置场景工具。
- Agent 到 Sandbox 的 capability bridge 位于 `saasforge-app` 装配层：`AgentSandboxCapabilityExecutor` 只调用通用 `SandboxExecutionFacade`，执行配置随 capability version 的 `inputSchema.x-saasforge-sandbox` 固定，提交给模型前必须过滤 `x-saasforge-*` 内部 schema 扩展。
- 通过查询服务、事件页和 SSE stream 支持运行态重连与审计追踪。
- `ReleasedAgentSkillRepository` 按固定 Release 加载只读 Skill 及精确依赖，`ScopedAgentSkillContext` 按需读取显式 MCP Resource/Resource Template/Prompt 并保存受控会话快照；适用规则和来源在使用与恢复前重新校验。

生命周期状态、发布/停用/退役/删除的操作要求、依赖影响与待验收项统一见[Agent 资源生命周期设计](../foundation/agent/resource-lifecycle-design.md)。该设计中待实现的管理动作不得作为当前 API 或已交付能力对外声明。

边界：

- Agent 模块不得依赖 任何业务模块、`workflow` 或 `sandbox`。
- 原生运行适配不直接写业务表；具体外部能力通过 Capability executor 或受控 Skill 上下文端口接入，Provider SDK 细节限制在所属适配器内。
- 原生 Agent 执行发生在应用进程内；需要进程隔离的能力通过 Sandbox 端口执行。
- 多轮会话连续性必须来自 `agent_thread`、`agent_message`、`agent_run`、`agent_run_event` 及完整 SDK state/workspace manifest 等持久事实，不能依赖 JVM 内存或按观察记录重新猜测推理控制流。
- Capability execution target 的枚举存在不代表执行器可用；发布准入与实际执行都必须核对真实 executor 及精确绑定，缺少适配时稳定拒绝，不得回退到本地 trusted 执行。`MCP` 通过受控客户端，`SANDBOX` 通过 app 层 `SandboxExecutionFacade` 桥接。

公开 Agent 入口：

```text
GET  /api/v1/agents
GET  /api/v1/agents/{definitionId}
POST /api/v1/agents
POST /api/v1/agents/{definitionId}/releases
POST /api/v1/agents/{definitionId}/releases/{releaseId}/publish
PUT  /api/v1/agents/{definitionId}/aliases/{aliasCode}

GET  /api/v1/agent-model-profiles
GET  /api/v1/agent-capabilities
GET  /api/v1/agent-policies/**
PUT  /api/v1/agent-policies/**

POST /api/v1/agent-threads
GET  /api/v1/agent-threads/{threadId}
GET  /api/v1/agent-threads/{threadId}/messages
GET  /api/v1/agent-threads/{threadId}/messages/{messageId}
GET  /api/v1/agent-threads/{threadId}/conversation
GET  /api/v1/agent-threads/{threadId}/conversation/stream
POST /api/v1/agent-threads/{threadId}/runs
GET  /api/v1/agent-threads/{threadId}/runs/receipt

GET  /api/v1/agent-runs
GET  /api/v1/agent-runs/{runId}
POST /api/v1/agent-runs/{runId}/cancel
GET  /api/v1/agent-runs/{runId}/events
GET  /api/v1/agent-runs/{runId}/stream

GET  /api/v1/agent-approvals
GET  /api/v1/agent-approvals/{approvalId}
POST /api/v1/agent-approvals/{approvalId}/approve
POST /api/v1/agent-approvals/{approvalId}/reject

GET  /api/v1/agent-usage
```

现有 Sandbox 能力组：`backend/saasforge-modules/sandbox/{core,runtime,session-runtime-client,e2b,opensandbox,cloud-function}`

职责：

- `core` 定义厂商无关模型、Provider SPI、Profile、Template、Route、错误和一致性测试基线。
- `runtime` 提供 `SandboxGateway`、Operation 工厂、Provider event 接受、AsyncJob handler、File artifact 适配、执行 facade、管理查询、指标、Secret 和留存。
- `e2b` / `opensandbox` 适配各自 Provider，wire/SDK 细节不得进入核心模型；session-runtime-client 提供受控会话运行时客户端。
- `cloud-function` 通过 `sandbox-function-v1` 和 `managed-function` 传输适配云函数载体，不建设 E2B-compatible 服务端。

边界：

- Sandbox 不依赖 Agent、Workflow 或业务模块；Agent/Workflow 只能作为调用方通过端口或 executor 接入。
- Provider 只报告外部结果，不能写 Sandbox 表、AsyncJob 表、Agent/Workflow 表或业务表。
- 真实 E2B/云函数调用默认不在普通测试中启用；默认验证使用 fake provider、fixture 和 conformance suite。
- `saasforge-app` 可提供管理 API 和具体场景适配，例如 file-parsing sandbox stage executor；这些适配不得改变 sandbox core/runtime 的通用语义。

公开 Sandbox 管理入口：

```text
GET  /api/v1/sandboxes
GET  /api/v1/sandboxes/{sandboxId}
GET  /api/v1/sandboxes/{sandboxId}/processes
GET  /api/v1/sandboxes/{sandboxId}/events
POST /api/v1/sandboxes/{sandboxId}/terminate
POST /api/v1/sandboxes/{sandboxId}/reconcile
```

## 后续业务模块包结构建议

```text
io.saasforge.<module>/
  domain/
    model/
    event/
    service/
  application/
    command/
    query/
    service/
  adapter/
    web/
    persistence/
    messaging/
  config/
```

规则：

- `domain` 不依赖 Spring Web、数据库 Mapper、HTTP 客户端。
- `application` 负责事务边界、用例编排和端口调用。
- `adapter` 负责外部接口、数据库、MQ、Controller。
- `adapter.persistence.mybatis` 按聚合分包，不按全局 `entity/mapper/repository` 技术层分包。
- 模块级 Repository、Mapper 扫描由模块自动配置完成，app 层只保留跨模块全局基础设施配置。
- 跨模块公共 MyBatis TypeHandler、Repository helper 放 `saasforge-common`。
- `config` 或 `autoconfigure` 只做模块装配。

## 后端测试范围

每个模块至少包含：

- 领域模型单元测试。
- 应用服务测试。
- 关键状态流转测试。
- 失败和重试测试。

涉及下列能力或变更面时，必须增加对应专项测试：

- App 级共享元数据模块必须用两个 App、相同业务编码和 `tenant_id is null` 的共享行做隔离测试；支持租户覆盖时再补同租户双 App 覆盖测试。
- 显式 `GLOBAL` 元数据必须验证独立 scope 查询、空 `app_id` 和 APP 查询不回退。
- 声明 App 归属的事件、任务和审计恢复系统上下文时，必须有非默认 App 传播与缺失 App 拒绝测试；全局链路必须验证显式全局契约。
- 跨模块规则必须有发布方事件目录/常量契约测试，避免消费者自造事件字符串。
- 生产/测试 SQL、内嵌 DDL 与初始化基线均必须通过无物理外键源码门禁，不设历史基线豁免；初始化及完整 Flyway schema 的外键数必须为零。已交付的两份初始化基线原文和校验值保持不变，历史验证记录中的固定目标与时点事实不改写。
- 逻辑关联变更必须验证缺失/失效/错误 App 或租户的拒绝、事务回滚、并发与显式子记录删除/引用解除；Hold 与业务引用守卫保持有效。
- 新增或修改持久化表时必须有审计类型检查；可变聚合/配置验证创建主体不被覆盖、实际修改同步更新主体和版本、客户端输入不能伪造主体。
- 多主体写入链路必须声明并只覆盖该表允许的主体类型子集；异步与回调链路还必须验证发起人、实际执行者和执行引用的恢复，禁止 `SYSTEM + 0L` 或隐式代理。
- 不可变事件/日志及绑定、授权类关系验证使用语义动作主体，且关键历史不会被普通 UPDATE 覆盖。

框架模块当前测试覆盖：

- 事件框架：同步事务内、提交后、异步任务、MQ 端口派发。
- 异步任务：提交、执行成功、失败重试、多步骤、Hook、锁。
- 工作流：版本化模板实例化、节点推进、节点内草稿缓存和业务引用。

全量验证命令：

```bash
JAVA_HOME=$(/usr/libexec/java_home -v 21) mvn -f backend/pom.xml clean test
```

## 文件解析 Stage Tool Flow 边界

图定义、编译、持久控制及证明由 file-parsing 拥有，表达式由既有 expression 能力提供；原生 OCR/AI/受控函数/Sandbox/File/AsyncJob 继续各自拥有事实。基础机制默认装配，完整实际依赖才开放对应 Host；不增加通用图模块、专用扫描器、线程池或总 enabled 开关。可替换扩展点须保留原生 StageContract、可信 App/租户与当前执行围栏，不将框架反向依赖业务模块。

Tool 扩展必须声明精确软件版本、真实实现闭包、类型化 Schema、effect/端口、资源/重试/重放及产物契约；EVAL 复用已封装表达式引擎并明确类型，不能绕过原生授权执行脚本或业务写入。远程 Tool-v1 与原 Stage-v3 软件分别验资格。六张 Flow 表与原生调用表按技术过程/不可变事实审计，SYSTEM ID 为空且保存真实执行来源。详情见[现行契约](../foundation/file-parsing/stage-tool-flow.md)。
