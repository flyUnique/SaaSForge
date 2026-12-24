# SaaSForge

SaaSForge 是业务中立的 SaaS 能力平台。当前仓库以模块化单体承载通用平台能力，新增行业业务使用独立模块接入。能力模块只提供机制、持久化契约和扩展端口，业务模块拥有自己的领域模型、规则、权限和迁移。

## 架构概览

```text
admin-web + packages/platform-console
                │
                ▼
        saasforge-app /api/v1
                │
   ┌────────────┼────────────┐
   ▼            ▼            ▼
common     saasforge-modules  独立业务模块
公共契约    通用平台能力        领域规则与业务数据
                │
                ▼
 PostgreSQL / Redis / 对象存储 / MQ / 外部 Provider
```

- `saasforge-common` 提供错误、ID、安全上下文、事件运行时和持久化支撑。
- `saasforge-modules` 提供可复用能力，模块之间通过公开端口、事件和受控桥接协作。
- `saasforge-app` 负责启动、配置、Flyway、跨模块装配和 `/api/v1/**` Web API。
- `admin-web` 是管理后台宿主，`packages/platform-console` 提供平台页面、菜单、路由权限、API 和共享组件。
- 新业务与 `common/modules/app` 并列，按 `domain / application / adapter / config` 组织，由 app 负责装配。

## 当前架构具备的能力

平台能力按职责拆分如下。模块已经提供通用机制，具体行业策略仍由接入业务提供。

### 平台治理与安全

- IAM 支持用户、组织、成员关系、App、租户、角色、权限和数据范围。
- Auth Session 支持 Bearer、API Key、Grant、外部登录尝试和认证会话生命周期。
- Credential 提供类型化凭据、加密材料、租户/App/平台归属、OAuth2 获取刷新、授权回调和原生凭据操作。
- Audit、Verification 和 Share Link 提供独立审计、受控验证和分享凭证能力。
- App、Tenant、`source_app_id` 和操作主体贯穿命令、查询、Repository、事件、任务和审计记录。

### 异步任务、调度与消息

- Async Task 提供持久化任务、重试、步骤、锁、恢复和调度端口。
- Scheduled Task 提供任务定义、触发记录和执行作用域。
- Messaging 提供统一消息接口、Outbox、消费分发和消费日志，并桥接 Kafka、RabbitMQ、RocketMQ。
- Notification 提供消息请求、投递状态、去重、可靠受理和恢复机制。
- Workflow 和 Todo 提供模板、实例、节点、编排状态、业务引用和待办生命周期。

### 文件、文档与签署

- File 提供对象存储抽象、文件状态、业务绑定、预览、替换、删除和留存守卫。
- File Parsing 提供来源管理、文档路由、预处理、OCR/AI 抽取、候选结果、质量修复、采纳和投递。
- Document、PDF 和 OCR 提供文档处理、版面、坐标、字段来源及多厂商路由契约。
- Contract 和 E-sign 提供合同结构、签署执行、回调和签署状态管理。

### AI、Agent 与隔离执行

- AI 提供模型目录、模型版本、路由选择、调用边界和执行证据。
- Agent 提供 Agent、Tool、Skill、MCP、会话、工作区、发布和运行治理。
- IM 提供标准消息、HTTP 接入、流式输出和 Agent 集成。
- Sandbox 提供隔离执行、运行时客户端、E2B/OpenSandbox 适配和操作结果契约。
- Managed Function 与 External Automation 提供受控云函数、异步回写和外部自动化桥接。
- 知识库、长期记忆和评测通过外部服务端口接入，当前仓库不内置对应业务数据库。

### 数据、元数据与分析

- Data Exchange 提供外部数据库连接、数据源、导入导出、候选隔离和独立审核。
- Metadata 提供版本化资源、草稿、发布、恢复和通用选版路由。
- BI 和 Reporting 提供查询、校验、预览、报表计划、执行和结果快照。
- Ledger 提供快照、钻取和当前授权下的事实溯源。
- Expression 提供表达式解析与执行，Cache 提供统一缓存入口。
- Apollo Config 提供配置接入与运行时配置装配。

### 支付、用量与留存

- Payment 提供支付单、通道尝试、回调处理和幂等去重。
- Usage 记录类型化请求、计量事实、真实请求主体和独立执行引用，不负责定价与结算策略。
- Data Retention 提供资源目标、保留策略、法律保留、清理编排和任务恢复。

### 外部 HTTP 与基础接入

- HTTP Client 提供受控端点、凭据授权、独立 mTLS 和单次有界 HTTP 调用。
- Verification、外部目录和 SSO 接入使用可信 App、租户和会话上下文。
- 对象存储、Redis、PostgreSQL 和统一 MQ 是平台基础依赖。模型、沙箱、云函数和外部服务 Provider 是否可用取决于部署配置、凭据和实际授权。

## 当前不包含的内容

- 当前仓库不包含具体行业业务聚合、交易流程或独立客户前端。
- `packages/api-client`、`packages/shared-types` 和 `packages/ui` 尚未抽取为独立共享包。
- 外部 Provider 的生产凭据、真实业务数据切换和旧格式恢复工具不随脚手架提供。
- 平台只提供通用机制，不在 `common` 或 `modules` 中固化行业权限码、业务文案、指派规则或业务状态。

数据库使用单一完整 Flyway migration 初始化空库，创建 406 张平台表、1 个视图、零物理外键、405 行平台目录和 19 条空库就绪记录。已有数据库的边界见[数据库初始化](./docs/scope/database-initialization.md)。验证结果以当前版本的实际执行记录为准。

## 原型与交互

在 `admin-web` 运行 `corepack pnpm preview:prototype`，打开[交互原型](http://127.0.0.1:15173/preview/prototype-hub.html)。使用 `admin` 和 `demo` 登录，或通过本地模拟的钉钉确认页登录。选择租户进入首页后，从右上角用户菜单切换工作区。

- 选择“演示租户”或“研发租户”，从“平台配置”管理资源。两个租户的模拟数据相互独立，可切换后再返回核对。
- 选择“协作组织”，从“运行中心”查看合同实例、通知投递记录等运行数据。

原型使用生产路由和页面组件，认证、业务请求和外部服务结果由浏览器本地模拟。退出登录或整页刷新会重置演示数据和密码。请勿输入真实凭据或业务资料。

[交互原型说明](./docs/prototypes/README.md)列出生产路由映射、各工作区的模拟范围和浏览器验收命令。新增交互先交付可操作原型，再进入正式实现。

## 接入业务

1. 在 backend 下新增与 common/modules/app 并列的独立业务模块，内部按 domain/application/adapter/config 组织。
2. 使用能力公开端口，自己拥有领域模型、规则、权限、业务表和迁移；common/modules 不反向依赖业务。
3. app 装配所选模块和 Web API，前端接入注册 clientCode 和可信会话；不通过客户端覆盖 App/Tenant。
4. 追加 Flyway migration，补充双 App/租户、审计主体和关键行为测试。

## 本地运行与验证

```bash
scripts/local-test-service.sh start
scripts/start-admin-web.sh
```

前后端共同读取 `config/env/.env.local`（可用 `APP_ENV_FILE` 显式选择），命令前环境变量优先。默认后端为 `http://127.0.0.1:19080`，前端为 `http://127.0.0.1:15173/`。启动参数与环境来源见 [环境配置](./docs/scope/environment-variables.md)，验证要求见 [质量门禁](./docs/scope/quality-gates-scope.md)。上述地址和命令是启动约定，实际运行结果以本次日志和健康检查为准。

[许可证](LICENSE) · [第三方声明](THIRD_PARTY_NOTICES.md) · [贡献指南](CONTRIBUTING.md) · [安全报告](SECURITY.md)

后端 Java 和 Maven 命名空间为 `io.saasforge`，共享控制台包为 `@saasforge/platform-console`，Python 函数包使用 `saasforge_*`。模块目录和 Spring 配置前缀仍保留 `saasforge`，以兼容现有构建与部署配置。

先阅读 [文档索引](./docs/README.md)、[系统架构](./docs/architecture/system-architecture.md) 和 [AGENTS 指南](./AGENTS.md)。
