# 受控 HTTP 客户端

`saasforge-http-client` 是独立可复用能力。Profile 管理与单次请求执行由此模块拥有；定时任务是首个调用方。通知回调、工作流节点和文件解析工具可通过同一应用服务接入，各自保留业务状态、调度、重试和结果解释。

## Profile 与入口

控制台入口为 `/platform/http-endpoint-profiles`，管理 API 为 `/api/v1/http-endpoint-profiles`。列表支持状态、关键词和分页，维护接口支持创建、更新、启用及停用，不提供任意请求执行入口。权限为 `http-client:profile:read`、`http-client:profile:write` 和独立的 `http-client:profile:private-network`，仅 SYS_USER Bearer 会话可维护。

Profile 以 `(appId, tenantId, profileId)` 精确隔离。App、租户及维护主体来自可信上下文；客户端不能指定创建人或修改人。ID 和 CAS `versionNo` 均使用规范十进制字符串；更新、启停必须匹配版本，语义无变化时不增加版本。停用保留已有计划引用，执行时拒绝使用。

## 复用契约

调用 `HttpInvocationService.invoke(HttpCallContext, HttpCallRequest)`：

- context 提供经过验证的 App、租户和真实执行引用；调用方负责入口授权。
- request 提供 Profile ID、站内绝对路径（可带查询参数）、GET/POST/PUT/PATCH/DELETE、允许的普通 Header、请求字节及响应预算。
- 返回有界原始状态码、按调用方选择的安全响应 Header、字节和耗时，非 2xx 也返回原始结果。
- 请求最多 2 MiB，响应默认 1 MiB、硬上限 16 MiB；Profile 总超时 1..300 秒，DNS 使用剩余预算且最多 2 秒。

Profile 决定 origin、base path、路径模式、方法、Header、私网许可、认证和超时。运行时验证 ACTIVE 状态，拒绝跨 origin、路径穿越、编码分隔符、重复 Header 和认证覆盖。网络层固定经校验的 DNS 地址，保留原主机 TLS 校验；禁止重定向、自动重试、代理和 Cookie。

`HttpCallException` 区分 `NOT_SENT`、`RESPONSE_RECEIVED` 和 `OUTCOME_UNKNOWN`。已接收但超预算或无法表示的响应保留状态码；已发出后超时或传输中断报告 UNKNOWN。调用方不得因 UNKNOWN 自动重发。模块自身不持久化调用日志、不承诺进程崩溃后的恰好一次执行。

## 凭据绑定

Profile 使用通用凭据保存的用途绑定，不从环境变量或请求参数注入秘密；认证材料只在当前授权、固定 App/租户/Profile/版本及规范 origin 校验后短期打开。OAuth2 获取、刷新、撤销由独立 credential-oauth-operation AsyncJob 管理，提交后立即触发，未知远端效果不得自动重放。部署与协议边界见 [OAuth 部署](../../security/credential-oauth-deployment.md)。

## 独立 HTTP 异步调用

`HttpCallbackService.submit(SecurityContext, HttpCallRequest, idempotencyKey)` 不依赖定时计划或触发记录。它通过应用提供的 `HttpCallbackExecutionContextResolver` 复核当前调用人权限，固定来源 App、租户、发起人、会话及有界请求快照，提交 `http-callback` / `http_endpoint_profile` AsyncJob。使用 THREAD，在事务提交后立即触发；通用 async-job-due-job-scanner 保持 30 秒做重启和漏触发兜底，不新增定时器。

管理页面的“异步调用”通过 `POST /api/v1/http-endpoint-profiles/{profileId}/async-invocations` 提交，当前仅允许有效 SYS_USER Bearer、Profile 维护及材料使用权限，返回字符串 jobId。任务执行前复核持久 RUNNING job/attempt、请求和当前会话权限；不恢复过期会话、不信任客户端主体。凭据仍通过原绑定注入，不进入 Job payload。

同一 App/租户的幂等键固定请求与发起人，重复提交返回同一个 Job，内容变化拒绝；前端结果未确认时保留相同快照和键。独立调用最多一次 attempt，UNKNOWN 永久失败。公共通用任务接口禁止伪造、修改、人工重放和远程回写该类型；任务状态和脱敏结果在统一异步任务页查看。

`HttpCallbackExecutor` 统一执行有界 HTTP 并返回状态码、耗时和摘要，不保存响应原文。AsyncJob 是唯一技术执行事实源，不新增 HTTP 调用表；SYSTEM 执行与真实 requested_by 分开保留。

## 定时任务接入

计划编辑器选择 Profile 后由服务端写入规范字符串 `payload.profileId`，JSON 参数不能覆盖选择。新建或改变绑定需要读取 Profile 权限，并验证当前 App/租户与 ACTIVE 状态。保留原引用的编辑不要求额外读取权限；停用 Profile 后调用仍会失败。

`scheduled-http-callback` 只能由调度入口创建，并在执行前核对真实触发记录与 job、计划、App、租户的绑定。通用异步任务入口不能提交或人工重试此专用类型。定时 HTTP 任务也以 THREAD 提交，Job 与触发记录关联在同一事务内完成，再触发 Worker；HTTP 发送复用 HttpCallbackExecutor。成功只保存状态、耗时及响应摘要；UNKNOWN 和发送前拒绝永久失败，已知非 2xx 沿用调用方重试策略。

Worker 先于生产者写回绑定时，在发送前每秒等待一次，不消耗重试次数、不延长原截止时间；绑定未建立时不会获取凭据或发出 HTTP 请求。绑定出现后仍要求唯一且与执行上下文完全匹配。

## 数据演进与审计

[结构基线](../../../backend/saasforge-app/src/main/resources/db/migration/V20261222223000__complete_platform_schema.sql)直接声明 `http_endpoint_profile`。该表为仅 SYS_USER 维护的独立配置，`created_by` 和 `updated_by` 记录实际的创建人与最后修改人。登记见 [AUDIT-ACTOR-001](../../scope/quality-gates-scope.md#审计主体基线-audit-actor-001)。

## 所属调用的持久发送围栏

`HttpInvocationService.invoke(context, request, callerDeadline, HttpInvocationLifecycle)` 支持显式的所属生命周期。实际预算取 Profile 超时和调用方绝对期限的较早者，包含 DNS、凭据/OAuth 准备及传输。

认证及当前准入通过后，transport 调用前执行 `beforeDispatch`；所属实现须先提交持久 DISPATCHED 围栏。已知状态码（包括响应体超限的 RESPONSE_RECEIVED）先调用 `responseReceived`。响应观察持久化失败按 OUTCOME_UNKNOWN 处理，不能降格为 NOT_SENT。原两参数同步调用使用无持久观察者，现有语义不变。HTTP 模块只提供机制，不读取通知记录或推进通知状态。

通知的 HTTP_CALLBACK 渠道在原通知 Job 中调用此入口，凭据授权由 app 的 execution owner policy 校验当前 RUNNING Job、attempt、generation 与 Profile 绑定；不再提交嵌套 HTTP Job，不恢复原通知创建人的会话。详见[通知交付](../notification/delivery.md#http_callback-通知渠道)。
