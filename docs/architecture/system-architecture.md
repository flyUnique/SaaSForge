# SaaS 能力平台系统架构

版本：scaffold-v2
日期：2026-10-13
范围：当前仓库的能力模块、管理后台、应用装配与新业务接入边界

## 平台定位

SaaSForge 提供身份、权限、文件、异步任务、工作流、消息、AI/Agent、外部上下文接入、数据交换、报表和元数据治理能力。当前仓库不包含具体行业的业务聚合或交易流程。新增业务使用独立 Maven 模块接入，领域模型、业务权限、规则、表单处理和业务表迁移由该模块拥有。

知识库、长期记忆和评测由外部服务提供，框架只保留上下文、来源、结果接受、引用和评测端口，见[外部服务契约](../foundation/agent/external-services-contract.md)。

安全、查询、执行和持久化仅使用显式 App / 租户上下文。框架不会自动补齐缺失的 App。

## 总体架构

当前后端采用 Java 21、Spring Boot 4.1.1、Spring Framework 7、Maven 多模块和模块化单体。自有 HTTP 与持久化 JSON 采用 Jackson 3；MyBatis-Plus 使用 Boot 4 starter，OpenAPI 使用 Springdoc 3。业务状态由所属领域模型或应用服务推进，跨模块通过端口、事件和受控桥接协作；异步投递由统一 MQ/Outbox 和持久化任务承担。升级范围与验证状态见 Spring Boot 4 升级报告（历史资料已从开源副本移除）。

```mermaid
flowchart TB
    UI[管理后台 admin-web] --> API[saasforge-app /api/v1]
    Console[packages/platform-console] --> UI
    API --> IAM[身份 / App / 租户 / 权限]
    API --> Platform[文件 / 工作流 / 任务 / 消息]
    API --> Intelligence[AI / Agent / IM / Sandbox]
    API --> Data[数据交换 / BI / 报表 / 台账 / 元数据]
    Business[独立业务模块] --> Platform
    Business --> Intelligence
    Business --> Data
    API --> Business
    IAM --> Common[common 公共契约与事件运行时]
    Platform --> Common
    Intelligence --> Common
    Data --> Common
    Platform --> Storage[PostgreSQL / Redis / 对象存储 / MQ]
    Intelligence --> Providers[模型 / 沙箱 / 外部服务适配器]
```

图中的独立业务模块是接入位置，当前仓库尚未包含该模块。可选 Provider 是否可用取决于部署配置和实际授权，不因模块存在而视为已完成外部验收。

## 当前工程结构

```text
backend/
  pom.xml
  saasforge-common/       公共安全、错误、ID、事件与持久化支撑
  saasforge-modules/      可复用能力，按模块公开端口
  saasforge-app/          启动、配置、跨模块装配、Web API、Flyway
admin-web/               登录、IAM、权限与平台控制台宿主
packages/platform-console/  平台页面、菜单、路由权限、API 和共享组件
config/                  环境配置模板与可观测配置
deploy/                  当前已保存的部署说明和配置
functions/               受控函数载体
scripts/                 本地启动、检查和运维脚本
docs/                    架构、能力、安全与工程规范
```

`packages/api-client`、`packages/shared-types`、`packages/ui` 尚未创建。当前 API 类型和基础 UI 位于宿主或平台控制台包内，后续稳定后可再抽取，不能把规划目录写成已实现能力。

## 能力边界

| 能力组 | 当前模块 | 事实源和边界 |
|---|---|---|
| 身份与治理 | iam、auth-session、audit、verification、share-link | 用户、成员关系、App Client、权限、会话、审计、受控验证与分享凭证；不固化行业身份 |
| 通用凭据 | credential | 类型化加密材料支持租户、App、平台三类精确归属。当前租户用途绑定、短期使用许可和 OAuth2 获取、刷新、授权回调及原生操作由独立凭据模块负责。 |
| 外部 HTTP | http-client | 受控端点配置、已授权凭据与独立 mTLS、单次有界 HTTP 调用；消费者授权与 IAM 通过 app 桥接，业务重试由调用方拥有 |
| 运行与通知 | async-task、scheduled-task、messaging、workflow、todo、notification | 任务、触发、投递、流程和待办生命周期；具体业务规则通过端口注入 |
| 文件与文档 | file、file-parsing、document、pdf、ocr、contract、esign | 文件存储与业务绑定、解析候选、模板与签署执行；候选采纳和行业字段归业务模块 |
| 智能与隔离执行 | ai、agent、im、sandbox、managed-function、external-automation | 模型调用、受治理能力、会话、来源授权和外部执行；Runner 不直接修改业务表 |
| 数据与配置 | data-exchange、bi、reporting、ledger、metadata、cache、expression、apollo-config | 数据源、版本化资源、查询、计算、快照、发布选版和缓存；不内置行业数据源 |
| 支付 | payment | 支付单、通道尝试、回调与去重；业务应收与确认规则由调用方应用服务维护 |
| 通用用量 | usage | 类型化请求/计量事实，保留真实 requester 与独立执行引用；不负责定价和结算 |
| 留存 | data-retention | 注册目标、策略、法律保留与清理编排；主数据不自动成为清理目标 |

文件解析的候选生命周期、行业 Handler 和业务落库边界见[完整流程](../foundation/file-parsing/implementation-contract.md)；自动视觉建议见[区域检测](../foundation/file-parsing/region-detection.md)，当前组合版面及质量机制见[版面提取](../foundation/file-parsing/advanced-extraction.md)与[后置质量修复](../foundation/file-parsing/post-quality-repair.md)。后置修复按冻结轮次重新识别选中的持久来源，再重算纯转换；业务评估保持只读，正式业务校验、人工审核和当前授权仍独立生效。

文件解析的纯 CLEAN/MAP/AGGREGATE 扩展由服务器注册精确实现并使用统一执行/重放证明；预处理按真实请求/receipt 持久冻结和逐页恢复。独立 Golden Run 复用既有 AsyncJob、资源配额和 File，保存自己的技术输出与来源 pin，不写正式候选/审核/采纳事实；失败诊断保持真实执行历史。现行权限、取消后新 Run 续跑与留存见[Golden 调试契约](../foundation/file-parsing/golden-debug.md)。

完整 Maven 子模块以 [模块 POM](../../backend/saasforge-modules/pom.xml) 为准。`messaging` 拆为 core、async-task 与 Broker 适配器；`sandbox` 拆为 core、runtime、session-runtime-client、e2b、opensandbox、cloud-function；`data-retention` 拆为 core/runtime；`expression` 拆为 core/aviator。

## 依赖方向与扩展

- `saasforge-common` 不依赖具体能力或业务；事件运行时位于 `io.saasforge.event`。
- `saasforge-modules` 不依赖应用入口和任何独立业务模块。Maven、Java、反射配置、逻辑引用和自动配置规则都遵守此边界；所有模块禁止物理外键。
- 新业务模块与 common/modules/app 并列，内部按 `domain / application / adapter / config` 组织，依赖需要的公开能力契约。
- app 负责装配所选业务模块和跨能力桥接，不成为业务规则的容器。
- 能力模块只定义自身最小 `port`、注册表或 SPI；用途、文案、业务事件映射、责任分派和行业模型由业务模块注入。
- 中央审计保留独立写入、查询、不可变保护与留存机制，当前所有业务生产方已解除接入；后续按明确用例设计动作、摘要、事务和留存分类，不预注册空端口或适配器。见[中央审计按需接入设计](../foundation/audit/integration-design.md)。

## 数据与安全边界

App 是共享元数据命名空间，Tenant 是运行时数据隔离边界，`source_app_id` 是来源溯源。APP 元数据显式携带 `app_id`；租户私有内容历史使用 TENANT，携带可信 App 与租户；GLOBAL 元数据有独立 scope 和查询契约。版本历史按精确归属读取，不使用运行时租户覆盖优先级合并历史链。事件、任务、审计恢复上下文时缺少必需 App 必须失败。详细规则见 [App 与租户设计](./app-tenant-data-scope.md)。

业务 API 统一为 `/api/v1/**`。SYS_USER 端点校验 RBAC 和数据范围，CUSTOMER 是通用客户主体契约，其认证与业务归属由接入模块提供；公开 API 必须显式声明。Bearer、API Key、Grant 和系统执行不互相替代。详见 [权限设计](../security/permission-design.md) 和 [统一 API](./unified-api-v1-design.md)。

所有跨表关联使用逻辑引用。所属应用服务在可信 App/租户范围内校验引用存在性、当前状态与授权，使用事务和现有锁协议维护需要原子一致性的写入与删除；子记录清理和引用解除显式执行。Hold、业务引用守卫、主键、唯一性、CHECK、NOT NULL 和既有领域保护继续保留，不用通用触发器重建外键。

所有内部 ID 在 Java/数据库中为 Long/bigint，对外 JSON/OpenAPI 为字符串。可变配置、不可变日志、技术过程和关联动作分别声明审计类型，可信操作主体与业务归属分开；中央审计不能替代行级主体或业务动作历史。

元数据正文历史、运行时选版和正文缓存职责独立且各有唯一权威：原生版本提供内容，通用路由维护策略与首次受理绑定，统一 CacheGateway 只缓存精确内容。APP/TENANT/GLOBAL 是资源归属，执行来源 App 和操作租户单独校验。已受理任务通过原绑定复核权限、撤销与精确依赖，不能重新分流。平台包同时拥有唯一前端认证传输和共享 BI 查看功能，宿主只组合入口。

## 异步执行与恢复

状态写入与后续任务入库在同一应用事务提交；任务 Handler 幂等并只调用应用服务。任务成功是执行生命周期结果，业务结果还应验证所属事实源。流程实例只保存编排状态、版本、草稿和业务引用，不保存已提交业务主数据。

Agent 控制模型和能力调用，Workflow 保存编排事实，Sandbox 负责隔离执行。跨能力桥接位于 app；模型、MCP、云函数、对象存储和 Broker 的真实可用性单独验收。

Stage 内部可用[Tool Flow](../foundation/file-parsing/stage-tool-flow.md) 配置条件、按页并行、失败备用和类型化 EVAL。控制、原生调用及业务采纳各有事实源；调度沿用 AsyncJob 和共享资源池，UNKNOWN 不自动重发，构建与审核独立验证来源和实际选择。

## 验证与迁移

Flyway 位于 app 的 `src/main/resources/db/migration`。当前发行分为结构和种子两份 SQL，从空库创建 395 张平台表、1 个视图、零物理外键和 389 行最小平台目录（含 368 项权限与 10 条菜单），另登记 20 条空库就绪记录。历史数据库仅使用匹配的旧发行；当前两份基线不提供原地升级。后续已交付迁移只追加演进。初始化与构建要求见[数据库初始化](../scope/database-initialization.md)，运行验收按独立记录（历史资料已从开源副本移除）注明的源码和环境解释。

以 [质量门禁](../scope/quality-gates-scope.md) 记录本次实际运行结果。部署环境和外部服务必须单独验收，模块单测不替代实际环境验证。
