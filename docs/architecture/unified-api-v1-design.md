# 统一 API v1 契约

版本：scaffold-v2
日期：2026-09-30
范围：HTTP 安全声明、上下文、响应、ID、分页与客户端接入

## 路径与承载

业务和平台 HTTP API 统一使用 `/api/v1/**`。路径表达资源和动作，不按前端种类另建 API。健康检查、静态资源和 OpenAPI 文档采用各自基础设施路径。

Controller 位于 app 的 Web 适配层，只解析输入、传递可信上下文并包装响应。事务、状态推进、归属校验和业务幂等在应用服务完成；不暴露持久化 Entity。

## 显式安全声明

| 入口 | 必需约束 |
|---|---|
| SYS_USER | `@RequirePrincipal`、RBAC、数据范围和资源归属；API Key 需显式允许 |
| CUSTOMER | 已验证客户身份和调用方业务归属；由接入模块提供认证 |
| GRANT | 已验证的用途、scope、期限和消费契约，不能等同后台登录 |
| ANONYMOUS | `@PublicApi`、公开能力白名单、必要的限流与防刷 |
| SYSTEM | 显式系统执行入口和来源契约，不接受客户端伪造主体 |

API Key 继续使用 SYS_USER 主体，认证方式为 API_KEY；不自动允许访问 Bearer-only 端点。缺失安全声明的受保护资源不得默认公开。

## 登录协议

当前认证资源位于 `/api/v1/auth`，包括 bootstrap、login、login-verifications、otp-login、tenant-selection、refresh、logout、me，以及受保护的密码和租户切换能力，实际动作以 Controller/OpenAPI 为准。

bootstrap 使用注册 clientCode，其他客户端认证动作携带同一 clientCode。账号凭证认证通过后，单租户直接建立会话，多租户返回短期选择令牌和可选租户。客户端选择租户只在专用认证动作中允许，服务端再次校验成员关系、App 启用状态和 client 绑定。

普通已登录 API 不发送可覆盖的 App/Tenant Header。当前 App 和 Tenant 来自 Token、Refresh Session 和 `SecurityContext`。缺少 app/sessionId 的旧 Token、未知 clientCode 或 client mismatch 明确拒绝。

## JSON 与错误

统一响应使用 `WebResponse`：成功标记、错误码、错误摘要、data 与 traceId 由 Web 层契约统一提供。业务异常继承公共 `ApplicationException`，使用 ErrorType、稳定 errorCode 和安全摘要；全局处理器不逐个依赖业务异常类。

内部 Long/long，包括 ID、引用和计数，按现行序列化契约对外使用字符串。前端内部 ID 始终是 string，不转 Number。金额使用明确币种和 BigDecimal 契约，时间使用带明确时区的格式。

错误信息不泄露异常栈、凭据、文件正文或敏感字段。跨租户/跨 App 不可见资源按该资源约定返回不存在或无权限，禁止因客户端传入另一个 ID 而放宽上下文。

## 分页与写入

增长型列表使用 `WebResponse<PageResult<T>>`，分页参数为 pageNo/pageSize，默认 1/20，最大 100；排序字段经过白名单。菜单树、字典和有明确数量上限的子集合可全量返回。

写入幂等由所属应用用例声明。相同键和相同请求摘要重放原结果，相同键不同摘要冲突；任务和外部调用还需处理重试、未知回执与超时。不能把进度更新、结果回写或 workflow dispatch 当作任意业务状态修改入口。

## 客户端组织

当前 API 类型与请求实现位于 admin-web 和 platform-console 的 `shared/api`，宿主通过公开包接口接入平台控制台。未来 OpenAPI 生成包稳定后再提取 `packages/api-client` / `packages/shared-types`；当前这些目录尚未创建。

页面和 feature 不手写请求 URL。认证基础层附加凭据、处理失效和会话版本；切换租户期间暂停新请求并丢弃旧会话在途响应。菜单与按钮权限控制交互，服务端仍执行最终授权。

## 验证要求

MVC slice 验证 HTTP 状态、错误码、字符串 ID、参数校验、响应分页与安全声明。应用级 smoke 验证装配和认证链。Repository/数据库测试验证 App、Tenant、版本、审计和幂等，真实外部 Provider 另行验收。

详细约束见 [权限设计](../security/permission-design.md)、[API Key](../security/api-key-access-design.md)、[App 与租户](./app-tenant-data-scope.md) 和 [质量门禁](../scope/quality-gates-scope.md)。

### 外部登录公开能力

以下三个 provider-neutral 入口逐个声明 `@PublicApi`，不会建立默认 App/租户上下文。`{provider}` 当前可配置为 `dingtalk` 或 `wecom`，新的外部身份源复用同一契约：

| 方法与路径 | 上下文与凭据边界 |
|---|---|
| POST `/api/v1/auth/external/{provider}/start` | 已注册 SYS_USER Web client + 受控 Origin；challengeDigest 为浏览器 verifier 的 SHA-256 hex，不接受 returnUrl/appId/tenantId/actor |
| GET `/api/v1/auth/external/{provider}/callback/{attemptCode}` | provider 声明并校验回调参数，服务端恢复持久 App/client/来源，303 仅返回一次性换码 |
| POST `/api/v1/auth/external/{provider}/exchange` | 相同 App/client/Origin、一次性 code 与同标签页 verifier；消费后复核本地来源认证版本、账号及租户授权，失败须重新登录 |

入口不扩大为 `/auth/external/**` 通配公开策略。成功与失败均发送 no-store/no-referrer；浏览器只接收一次性 code，不收到 provider token。callback query 不写入应用日志；网关必须使用排除 query 的日志格式，示例见 [钉钉回调网关模板](../../deploy/nginx/dingtalk-callback.conf.example) 和 [企业微信回调网关模板](../../deploy/nginx/wecom-callback.conf.example)。模板须按实际 http/server/upstream 配置合入，不表示真实网关已验收。
