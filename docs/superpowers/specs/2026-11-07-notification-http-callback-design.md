# 通知 HTTP 回调接入通用 HTTP、凭据与 AsyncJob 设计

日期：2026-11-07。状态：**已实施；验收结果见独立验收记录（历史资料已从开源副本移除）**。

用户要求通知回调接入通用 HTTP 和凭据能力，统一提交 AsyncJob 并立即触发，本轮先出设计。本文基于主干 `b360897e` 核对源码。用户已确认本轮范围为“新增通用 HTTP 回调通知渠道”；现有钉钉 Webhook 迁移不纳入本轮。

## 1. 目标与设计时事实

目标是让通知通过已登记、已授权的 HTTP Profile 发送，认证由通用凭据负责，任务由现有 AsyncJob 负责。通知继续拥有请求、模板、收件目标、投递结果和重试事实。

设计时源码事实（`b360897e`）：

- `MessageChannel` 只有 INBOX、EMAIL、SMS、DINGTALK，没有通用 HTTP 回调渠道。
- `AsyncJobMessageDeliveryDispatchPort` 已提交 `notification.send-delivery` Job，默认 THREAD，显式配置时可用 MQ；不是等待定时扫描才启动。
- `HttpCallbackService` 是 SYS_USER/Bearer 的独立调用入口，会恢复发起会话，不能直接用于无登录会话的通知 Worker。
- `HttpCredentialExecutionAuthority` 当前只接受已装配的 HTTP、定时 HTTP 及 OAuth 执行来源，还没有通知执行授权。
- 通知当前只有 RETRYABLE/PERMANENT 两类失败和常规投递状态，没有持久 HTTP 发送阶段或 UNKNOWN；当前任务允许超时重试，文档也明确外部已接受、结果未落库时可能重复发送。
- 通知 `/deliveries/{id}/dispatch` 与 `/deliveries/batch-dispatch` 当前会直接调用派发服务。新增 HTTP 渠道若照搬该路径，会绕过本次要求的统一异步受理。

不修改邮件、短信、站内信或钉钉的发送协议与既有重试策略。不新建通知专属扫描器或第二套任务队列，不从环境变量或渠道 configPayload 重新保存本次认证秘密。

## 2. 推荐架构与替代方案

**推荐：一个通知投递运行 Job，渠道内部复用通用 HTTP 单次执行。** 正常自动重试使用同一 Job 的 physical attempt；人工核对后重新开启的一轮由受控 generation 绑定一个新 Job。每一代只有一个当前 Job，HTTP 层不再创建子任务。

```mermaid
flowchart LR
    E[通知 API / 可信事件] --> T[同事务保存请求、投递、HTTP 绑定、AsyncJob]
    T --> A[事务提交后立即触发]
    A --> J[notification.send-delivery]
    J --> N[通知应用服务：领取与发送围栏]
    N --> H[HttpInvocationService]
    H --> C[通用凭据 / OAuth2 / mTLS]
    H --> R[登记的接收端]
    R --> F[持久发送事实与投递结果]
    S[统一 30 秒扫描] --> J
    S --> K[现有协调扩展：只恢复本地事实]
```

- 不选择“通知 Job 再提交一个 http-callback Job”：会增加两份队列、重试预算、完成回写和取消竞态，也会错误地依赖原登录会话。
- 不选择“只换 HTTP 客户端”：虽然能复用认证，但不能解决崩溃后的重复发送、UNKNOWN、伪造任务和直接派发旁路。
- 本方案保留一条统一 Job 链路，扩展通用 HTTP 的生命周期端口，让通知拥有自己的发送事实。HTTP 模块不认识通知表、通知权限码或业务状态。

## 3. 通知渠道与受理模型

### 3.1 HTTP_CALLBACK 渠道

新增 `MessageChannel.HTTP_CALLBACK`、`RecipientType.HTTP_CALLBACK_TARGET`。接收目标是本 App/租户登记的渠道账号 ID，不接受消息请求中临时传入 URL。渠道账号引用同 App、同租户的 ACTIVE HTTP Profile，配置固定回调路径和有限重试策略。

- 首版固定 HTTPS POST、JSON envelope v1。Profile 拥有 origin、路径/方法/Header 许可、私网许可、超时、认证和独立 mTLS。
- 账号的 `http_endpoint_profile_id` 和 `callback_path` 使用明确字段，正文仍来自通知模板；configPayload 只用于有限扩展配置。
- 一个 App/租户可以登记多个回调账号，多个账号可以引用同一个 Profile。一个逻辑 HTTP 投递固定一个目标，不参与其他账号/其他 Profile 的自动优先级回退，UNKNOWN 时也不能换目标重发。当前“同渠道 provider_code 唯一”的索引不能阻止这一点：保留其他渠道原唯一规则，对 HTTP_CALLBACK 不以 provider_code 充当账号身份，使用账号主键并增加作用域查询索引。
- 回调账号不再设置 secretRef、credentialCiphertext、credentialKeyVersion；新渠道 CHECK 禁止混入旧渠道的秘密保存方式。
- 模板、规则、测试发送与正式请求都复用现有账号/收件策略。HTTP 目标 recipientId 必须是规范字符串 ID，并与服务端确定的账号一致。

### 3.2 固定请求与幂等

首次受理固化账号 ID/版本、Profile ID/版本、路径、envelope 版本、稳定投递幂等键、内容摘要和原始投递引用。配置变化不能将已受理投递静默改投其他地址。

envelope v1 固定字段为 schemaVersion（字符串 `1`）、deliveryId（字符串）、templateCode、occurredAt 和 message（title 可为 null，content 为已渲染字符串，format 沿用 PLAIN_TEXT/MARKDOWN/HTML）。occurredAt 使用 message_request.created_at 的固定 UTC 表示，不使用每次重试的时间。不自动输出内部租户、用户会话、凭据 ID、Token 或完整事件 payload。首版不接收任意 JSON 映射脚本或附件；业务扩展内容通过模板的已声明变量渲染进 message.content。2xx 是 v1 接收确认，正文内业务码需后续独立版本协议。

受理时按固定字段顺序、UTF-8 和确定的空值/时间格式计算 envelope 字节摘要，先校验 2 MiB 通用请求上限，再进入持久受理。重构的字节必须匹配原摘要；Trace/签名等逐次变化只在 Header，不改变业务正文。冻结记录保留无秘密的规范 origin/base path/最终 path 摘要，供 Profile 后续变更后的原调用追溯。

普通正文使用既有通知快照。secret 通知沿用 `NotificationSecretCodec` 和原失效/擦除期限，仅在受控内存中生成请求字节；新增技术表与 Job 不复制秘密正文。已有 secret 擦除、Hold 规则不能被 UNKNOWN 或人工恢复延长。特别是当前实现会在非 RETRYING 终态立即擦除正文，因此 secret UNKNOWN 也立即擦除，不等待 expiresAt；之后只能做不依赖正文的本地接受核对或继续未知/放弃，不能恢复发送。普通自动 RETRYING 仍按现有规则在原有效期内保留密文。

固定 `Idempotency-Key: notification:<deliveryId>`、Content-Type、关联追踪 Header；Profile 必须许可这些普通 Header，调用方不能覆盖认证 Header。所有允许的重试使用相同目标、相同逻辑键和相同业务内容；时间戳采用原始发生时间，不在重试时改写正文。

幂等键只是协议身份，不构成接收端去重保证，也不是执行授权。

## 4. AsyncJob 立即触发与入口收口

- 通知受理事务原子保存请求、投递、HTTP 绑定及 AsyncJob。Job payload 仍只含 deliveryId；Job/投递关联先完成，事务提交后才触发。
- 默认 THREAD 立即进入统一执行器。保留已经显式选择的 MQ 与固定目标契约：提交后立即登记可靠 Outbox，提交后发布，不等待 30 秒扫描；不静默把 MQ 切成本地线程。
- 统一 `async-job-due-job-scanner` 保持 **30 秒**，负责漏触发、重启、延迟重试和本地事实协调；MQ 任务继续恢复到原 MQ 目标。
- HTTP_CALLBACK 的 `/dispatch`、batch-dispatch、测试发送、规则调试都改为“受理/返回已有 Job”，不能在 Controller 请求线程发送网络请求。其他渠道原契约不变。
- 每个 HTTP 投递 generation 保存当前受理 Job ID。HTTP Job 幂等身份为 `notification:delivery:<deliveryId>:http:<generation>`，非 HTTP 仍保留原身份。相同受理身份调用 `submitOrGet`，重复点击、事件去重和重启不会再创建一份当前任务。
- 普通派发不自动开启新 generation：明确 NOT_SENT 耗尽预算、普通永久失败和 CONFIG_CHANGED 都返回原终态 Job。UI 明示不可原地重试；重新发送需要由有权限的入口创建新的逻辑通知，使用新的请求/投递身份。原绑定不能重新选 Profile 或替换冻结正文。
- Job 成功只表明本轮技术执行完成；2xx 只推进通知为 SENT，不能把接收端已接受等同于 DELIVERED、READ 或业务已处理。

新 HTTP Job 初始 maxAttempts=3，沿用配置的执行窗口（默认 5m，含排队）；`retryOnTimeout=false`，避免任务期限自动打开新网络尝试。只有明确允许重试的发送结果进入现有 AsyncJob 退避。现有 AsyncJob 普通退避会移动自身 timeoutAt，不能将其当作不变的业务总期限。HTTP 绑定另存不可延长的 `generation_accepted_at / generation_deadline`，首次由可信 Clock 和受理时的执行窗口计算；所有尝试的实际期限取 Profile 超时、当前 Job 剩余期限、该 generation 固定期限以及 secret 原始期限的最小值，不因等待凭据或普通重试重新延长。达到固定期限后禁止新派发，现有协调扩展按已知发送阶段收敛，不改 AsyncJob 核心的其他任务行为。

## 5. SYSTEM 执行授权与凭据复用

不调用 `HttpCallbackService`、不伪造 Bearer 或 SecurityPrincipal、不借用通知创建人的登录会话。

Handler 验证真实 Job 后构建仅服务端可创建的 `NotificationDeliveryExecution`，显式携带 jobId、physical attempt、generation、Delivery 领取版本、固定期限及执行引用，经 DispatchMessageDeliveryCommand/SendMessageCommand 传到 HTTP Adapter。公开 DTO 不接收这些字段，不依靠 traceId 或 ThreadLocal 恢复权限；HTTP Adapter 缺少此契约时在获取凭据前拒绝。非 HTTP Adapter 可忽略该附加执行契约。

通知已经被业务入口受理，后台执行由绑定授权，不因发起用户退出登录而失败。

通知模块声明自身执行上下文/授权端口，app 装配通知 owner policy。发送与打开凭据前复核：

1. 从持久化 Job 恢复 APP scope、tenantId、sourceAppId，使用真实 IAM App/租户上下文；缺失值或禁用关系拒绝，不构造默认 App 或伪造 PLATFORM 租户。
2. Job 类型、bizType、deliveryId、当前 RUNNING attempt、所属 generation 与受理时绑定的 Job 完全一致。
3. MessageRequest、Delivery、账号、HTTP 绑定同 App/租户；Delivery 必须是当前可执行版本和领取状态。
4. 当前账号 ENABLED、Profile ACTIVE，且与被冻结目标和版本一致。Profile 改动则明确 CONFIG_CHANGED，不重新选账号或改投新 origin。
5. Profile 的认证/TLS 绑定、用途、目标 origin、授权代际和有效材料仍满足通用凭据规则。

执行者为 SYSTEM、主体 ID 为空，executionReference 使用真实 `async-job:<jobId>` 并绑定 attempt/generation。原始发起人沿 `message_request.created_by_type/id` 与 AsyncJob.requestedBy 保存，人工核对操作人独立记录。

`HttpCredentialExecutionAuthority` 通过 app 内注册的 execution owner policy 扩展；保留现有直接 HTTP、定时 HTTP、OAuth 的独立严格校验，不能放宽成“任意 RUNNING Job 都能用凭据”。HTTP 机制与 credential 核心不依赖 notification。

认证复用 Profile 当前支持的 NONE、Basic、Bearer、API Key Header、OAuth2 Client Credentials、OAuth2 Authorization Code、HTTP Message Signature、AWS SigV4，以及独立 mTLS。OAuth2 仍由既有原生 Job 和独立 `OAuthNativeExecutionLane` 获取/刷新 Token。通用 HTTP 本身是同步有界调用，通知 Worker 可以在有效剩余预算内等待 Token/HTTP；不要求挂起 Worker，不新增 WAITING_CALLBACK 编排，也不能在数据库事务中等待。OAuth Refresh UNKNOWN 时，资源 HTTP 若尚未派发，投递记录为凭据不可用/NOT_SENT；不能误记成资源已发送，也不能自动重新授权。

通用 AsyncJob API 禁止公开伪造 `notification.send-delivery`。对于已绑定 HTTP_CALLBACK 的通知 Job，禁止通用人工 retry、progress/result/steps 写入及远程 writeback；只能读取脱敏状态或经通知所属用例操作。其他通知渠道既有管理行为不随此项改变。

## 6. 发送事实与 UNKNOWN

### 6.1 三类持久化记录

| 记录 | 用途与审计分类 |
| --- | --- |
| `notification_http_delivery` | 一投递一技术受理绑定：非空 tenant/sourceApp、request/delivery/account/profile ID、冻结版本/规范目标/内容摘要、固定幂等键、generation、当前 Job ID、当代固定受理时刻与截止时间。技术过程，不伪造作者；原发起人来自父请求。 |
| `notification_http_attempt` | 每次物理发送事实：作用域、绑定 ID/generation、Job/attempt、不可复用调用 token、固定 deadline、发送阶段、HTTP 状态、结果摘要及时间。技术过程；SYSTEM/空 ID 与真实执行引用分开。 |
| `notification_http_reconciliation` | 不可变核对/恢复动作：原调用、结论、可信 SYS_USER 操作人、时间、依据引用和预期版本。不能用 updated_by 代替。 |

这些表不维护第二份 AsyncJob 的排队/进度/重试生命周期。绑定与 attempt 管理远端效果及授权事实，AsyncJob 管理执行生命周期，MessageDelivery 管理通知结果。

HTTP 运行中的当前绑定还须在每次凭据准入与真正发包前重读校验，不能仅相信受理时的缓存或 payload。账号/Profile 被更新或停用后，现有删除/解绑事务按同一逻辑引用锁协议检查该绑定，不能在校验后悄悄换绑。

唯一性：一投递一绑定；一绑定 generation 一当前 Job；一绑定/generation/物理 Job attempt 一发送记录；调用 token 全局唯一。Repository、Entity、命令和 SQL 全链路显式带 App/租户。索引覆盖 scoped delivery、Job/attempt、RETURNED/未决调用恢复；不得声明物理外键。

### 6.2 生命周期端口

通用 HTTP 增加可选 `HttpInvocationLifecycle` 端口，由所属调用方显式传入，无 ThreadLocal。原同步调用默认无持久观察者，不改变已有调用语义。

- 认证准备、SSRF/DNS、目标校验完成，当前凭据准入与剩余期限仍通过后，在 transport 真正调用前执行 `beforeDispatch`。
- `beforeDispatch` 在短事务内按当前 Job、generation、attempt、token 和 deadline 检查并原子记录 DISPATCHED；事务未明确提交成功绝不调用 transport。
- 已知 HTTP 返回或“已收到状态码但响应超限”等 `RESPONSE_RECEIVED`，先记录 RETURNED 安全事实，再解释通知结果；不保存认证 Header、响应正文、Cookie 或签名原文。
- 生命周期记录失败时不能把已派发请求降格为安全重试；必须按原发送阶段回读或保守保留 UNKNOWN。
- HTTP 模块只调用端口，不访问通知 Repository 或推进通知状态。

### 6.3 状态与恢复

物理调用为 `PREPARED → DISPATCHED → RETURNED → PUBLISHED`，另有明确 `NOT_SENT` 和 `UNKNOWN`。MessageDelivery 增加 UNKNOWN，`SendFailureDisposition` 增加 UNKNOWN；HTTP Adapter 显式映射，原渠道不被自动改写。AsyncJob 没有 UNKNOWN 状态：投递 UNKNOWN 返回 `AsyncJobResult.permanentFailure`，该 Job 记录 FAILED，而远端效果继续由通知的 UNKNOWN 事实表达；不能把 Job FAILED 等同于确定未发送。

- PREPARED 尚无派发标记：确定未发送，可以按原预算重试。
- DISPATCHED 后断连、超时、进程退出、Job 取消/终止且没有已知返回：UNKNOWN，立即停止自动与普通人工重试。
- DISPATCHED 已提交、进程却在真实发包前崩溃：也保守为 UNKNOWN。这种边界不能同时承诺不丢失且不重复。
- RETURNED 后应用崩溃：只恢复本地发表，绝不再次调用外部 HTTP。
- 旧 attempt/过期执行的晚返回只允许按原 token 追加原调用事实，不得覆盖新 generation、已取消状态或伪造当前 Worker。
- 通知终态 Hook 和现有 `AsyncJobReconciliationContributor` 依据调用阶段协调；不得把 UNKNOWN 强行改为 FAILED 或让普通异常 catch 分支重发。只协调本地状态，不建立新定时器。

HTTP 接受结果先发表本地事实，之后再完成 Job；即使任务先终止而通知尚未收敛，也只能根据原 RETURNED/PUBLISHED 事实补齐本地结果。固定记录和锁序为 Job → MessageRequest 根 → HTTP 绑定 → attempt；所有领取、终止、核对与删除遵守同一顺序，网络请求在数据库事务外。

## 7. 重试与人工核对默认策略

| 结果 | 默认行为 |
| --- | --- |
| 2xx | SENT，完成当前 Job；202 同样只表示接受。响应正文不决定业务完成。 |
| 明确 NOT_SENT 且暂时失败 | 原 Job/预算内退避重试。 |
| 账号/Profile 停用、配置变化、凭据撤销/拒绝、请求无效 | 永久失败，无网络重试。 |
| 已知非 2xx | 默认 FAILED，不自动重发；不能假设 5xx 一定没有效果。 |
| 远端声称幂等，但收到已知 429 或 5xx | 首版仍不自动重发；远端去重期限、证明及 Retry-After 策略作为后续独立扩展，本次不提供开关。 |
| 已派发而结果不确定 | UNKNOWN；即使远端声明幂等，仍不自动重发。 |

UNKNOWN 在通知列表独立展示，普通“派发/重试”、批量派发、通用 Job 控制和原 `/receipts` 入口不能解除保护。

新增 owner 受控核对接口（带 expectedVersion 和幂等 actionKey，重复确认不产生两代任务），要求 SYS_USER Bearer、当前 App/租户及独立 `notification:message:reconcile` 权限，保留不可变动作：

- 确认已接受：需要与原键/调用关联的依据，仅推进本地 SENT。
- 确认未接受并继续：仅限仍能重构原始普通正文的 UNKNOWN。必须有与原键绑定的终态未受理证明，且原物理执行已结束；单纯 Task FAILED、超时或操作人勾选不够。由 app 装配的回调核对证明端口验证接收方最终结果，普通证据文本/链接仅供审计，不能直接放行。首版默认端口不提供这种证明能力，界面不显示安全恢复发送；需要某接收方有实际可验证查询/回执协议时显式装配。原 UNKNOWN attempt 保持历史，新 generation 原子绑定一个新通知 Job，使用原目标/正文/幂等键，提交后立即触发。新的 generation 允许重新获得受理时配置的普通执行窗口（默认 5m），动作不可变记录旧/新 generation、Job 和截止时间；这不是延长旧轮期限。secret 已擦除的投递永不开放此入口，重新发送秘密必须由原业务能力创建全新合法通知。
- 无法确认：继续 UNKNOWN，可明确放弃后停止该投递；不改写未知远端事实。

新 generation 的绑定是当前唯一执行依据；旧 Job 的终态 Hook 不能终止新一代。HTTP 恢复查询使用绑定的当前 Job/generation，不再仅按旧固定 idempotency key 猜测 Job。普通自动重试不新建 generation。

## 8. 管理页面、权限与迁移

渠道账号页新增“HTTP 回调”，选择 Profile 和固定路径；显示认证方式摘要和授权状态。秘密与 OAuth2 管理继续在通用凭据/HTTP Profile 页面维护，不复制密钥输入框。模板/规则/测试发送页增加目标选择，结果返回 Job ID、投递状态和统一任务链接。

通知详情展示真实 Job/attempt、发送阶段、HTTP 状态/摘要、失败是否可重试、UNKNOWN 核对依据；SENT、DELIVERED、Job SUCCEEDED 分开表达。批量操作逐条返回受理或拒绝，UNKNOWN 不藏在普通失败统计里。

维护账号沿现有通知权限，选择 Profile 要求可读且同作用域，建立可供后台使用的关联还要求通知配置维护、HTTP Profile 维护及 credential:material:use。发送普通通知不临时继承配置维护人的会话。新增核对权限不自动授权角色；私网能力沿用 Profile 维护权限，不在通知入口绕过。

只追加 Flyway migration，按 Asia/Shanghai 生成版本号，不修改基线或历史 migration：

1. 扩展相关渠道、收件类型和 UNKNOWN CHECK，包括模板/规则配置、投递与实际目录契约。
2. 扩展账号的 Profile/路径字段与 HTTP 专用约束；保留其他渠道的 provider 唯一性，增加 HTTP 作用域索引。
3. 新增三张技术/动作表、唯一/CHECK/NOT NULL 及索引，纳入平台表清单、租户删除和留存守卫；零物理外键。
4. 修改的可维护账号主表补可信 created_by/updated_by。仅允许 SYS_USER Bearer 维护；历史无法证明的作者保留 NULL，不伪造。新建与后续维护必须写真实主体，并登记 AUDIT-ACTOR-001，不扩大历史缺口。
5. 新渠道首次上线没有存量投递可迁移，不生成示例账号、不自动绑定现有凭据；既有渠道秘密本轮不搬迁。UNKNOWN 和未发表返回阻止引用被悄悄解除或技术历史清理；认证秘密仍遵守原固定销毁期限。

## 9. 验收与实施顺序

先锁定现有邮件/短信/站内信/钉钉及 MQ 默认/显式选择的正常行为，再实现本渠道。新能力默认装配，配置未创建表示无接收目标，不增加模块 enabled 开关。

1. 领域、受理绑定、物理发送事实与恢复规则，覆盖状态和并发测试。
2. 通用 HTTP 生命周期扩展、通知 Adapter、SYSTEM owner 授权与自动装配；保留旧调用方式回归。
3. AsyncJob 受理、手动/批量/测试入口收口、超时/UNKNOWN/RETURNED 协调及通用控制防伪造。
4. 管理 API/页面、权限与只追加的迁移；两个 App、两个租户验证账号、Profile、凭据与任务不会串用。
5. 真实后端和受控 HTTPS 浏览器验收，扫描固定 30 秒；生产/真实厂家另列边界。

必测：事务回滚不发送、提交后立即触发、不创建验收定时计划；重复事件/点击只一当前 Job；用户退出登录后合法后台任务可继续，但账号/Profile/凭据撤销生效；OAuth2 四类客户端认证、自动获取/刷新与显式授权回调；OAuth UNKNOWN 资源未派发；HTTP 效果 UNKNOWN 不自动重试；DISPATCHED 前后 kill、RETURNED 后 kill、迟到响应、取消与核对并发；原代 Hook 不伤新代；非 2xx 默认不重发；secret 到期擦除而 UNKNOWN 事实保留；所有公开/批量/通用任务/receipt 旁路被拒绝；无真实 SYSTEM 主体时 ID 为空且来源可追踪。

自动配置必须有真实上游 `ApplicationContextRunner` 和应用 context smoke；数据库验证迁移、逻辑引用、索引、审计、基线 hash 和零外键。前端四项/设计门禁及完整后端回归分别记录；已有 MQ 环境阻塞不得冒充本轮全绿，也不因本设计自动扩大环境操作范围。

## 10. 已批准范围与设计选择

- **已确认范围**：新增通用 HTTP_CALLBACK 通知渠道，不同时迁移钉钉。
- 复用通知 Job 执行单次 HTTP，避免嵌套另一个 http-callback Job；默认 THREAD，保留明确的 MQ 配置。
- 首版固定 POST/JSON v1，非 2xx 默认不自动重发，UNKNOWN 必须经受控核对。
- 增加通知所属发送事实及通用 HTTP 生命周期端口，以覆盖真正的进程崩溃边界。
- 每代固定期限独立持久化；普通退避不延长；获准的新一代普通通知可重新受理一个窗口。
- secret UNKNOWN 立即擦除，不能原文恢复发送；没有接收方可验证的终态未受理协议就不开放安全恢复。
- 普通失败预算耗尽、配置变化不会因重复派发而新建一轮；需要新的逻辑通知。

用户于 2026-11-07 批准以上通知 HTTP 回调设计并要求继续实施；统一提交 AsyncJob 后立即触发，30 秒扫描只做兜底。实施计划见 [实施计划](../plans/2026-11-07-notification-http-callback.md)。

独立可实施性审阅提出的固定截止时间、secret 终态擦除及普通失败重开边界，已结合现有源码明确写入本稿；这些也是设计者提出、可在批准前调整的选择。

## 参考源码与契约

2026-11-08 主干整合补充：HTTP 回调与其他通知复用主干的持久化目标路由；显式目标或来源 App 默认目标走 MQ，无目标才走 THREAD，失效默认目标拒绝新受理，重放保留原 Job。立即触发、30秒兜底扫描、单代单Job与UNKNOWN保护不变。迁移顺序及分阶段验证见主干交付记录（历史资料已从开源副本移除）。

- [通知交付](../../foundation/notification/delivery.md)
- [通用 HTTP 能力](../../foundation/http-client/capability.md)
- [App/租户作用域](../../architecture/app-tenant-data-scope.md)
- [通知 Job 受理](../../../backend/saasforge-modules/notification/src/main/java/io/saasforge/notification/adapter/messaging/AsyncJobMessageDeliveryDispatchPort.java)
- [通知 Handler](../../../backend/saasforge-modules/notification/src/main/java/io/saasforge/notification/adapter/messaging/NotificationSendJobHandler.java)
- [通知应用服务](../../../backend/saasforge-modules/notification/src/main/java/io/saasforge/notification/application/NotificationApplicationService.java)
- [HTTP 凭据执行授权](../../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/http/HttpCredentialExecutionAuthority.java)
