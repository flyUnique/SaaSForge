# OAuth2 原生操作通过现有异步任务立即执行

日期：2026-11-07。状态：用户已于 2026-11-07 批准，按现有 AsyncJob 提交后立即触发方案实施，并在完成后恢复 30 秒扫描及重新验收。

## 1. 明确方向

用户明确：复用已有异步任务，提交一个任务统一管理，并在提交后立即触发。

据此，每个 OAuth 原生 operation 对应一个现有 `AsyncJob`，四种操作继续使用同一 `credential-oauth-operation` job type。创建、提交后触发、排队、Worker 领取、任务超时、结果及恢复均使用 async-task；不增加 OAuth 调度器、任务排空器、唤醒循环或另一份任务队列。

`oauth_token_operation` 仍有必要：它保存是否可能已经调用提供方、返回密文及轮换围栏，用于阻止一次性 code/Refresh Token 重放；它不是第二套任务生命周期。

## 2. 源码依据与修正范围

基点 `8a71d0e40c02b851462d58492ca89addc8da2667`：

- [OAuthNativeJobScheduler](../../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/oauth/OAuthNativeJobScheduler.java) 已经调用 `AsyncJobService.submitOrGet()`，但指定 `SCHEDULED`，因此授权码交换等后台路径要等扫描。
- [SpringTransactionAwareAsyncJobTrigger](../../../backend/saasforge-modules/async-task/src/main/java/io/saasforge/asynctask/adapter/trigger/SpringTransactionAwareAsyncJobTrigger.java) 已有提交后触发机制；[ThreadPoolAsyncJobTrigger](../../../backend/saasforge-modules/async-task/src/main/java/io/saasforge/asynctask/adapter/trigger/ThreadPoolAsyncJobTrigger.java) 支持 `THREAD`。
- [OAuthTokenService](../../../backend/saasforge-modules/credential/src/main/java/io/saasforge/credential/core/service/OAuthTokenService.java) 还有创建需求的调用线程直接发请求的路径，需要收敛到原生 Job Handler。
- 原生请求期限目前在创建 operation 时就按 Token 超时启动；Job 又独立使用固定 60 秒，两个期限语义不一致。

原草案的独立排空器、按 job type 新增派发查询、OAuth queue-timeout、queue_deadline 和 EXECUTING 状态均删除。任务排队/运行状态直接使用已有 AsyncJob，不为 OAuth 重做。

## 3. 统一执行链路

```mermaid
sequenceDiagram
  participant C as 业务调用或浏览器 completion
  participant O as OAuth 应用服务
  participant J as AsyncJobService
  participant T as 现有提交后 THREAD 触发器
  participant W as AsyncJobWorker / OAuth Handler
  participant P as 提供方
  C->>O: 创建或复用 Token 需求
  O->>O: 短事务登记原生 operation
  O->>J: submitOrGetWithDeadline(THREAD)
  O->>O: 提交 operation 和 AsyncJob
  J-->>T: afterCommit 立即触发
  T->>W: 现有执行路由与数据库 claim
  W->>O: 核验当前 Job 并执行原生操作
  O->>P: 有界协议请求
  P-->>O: 返回
  O->>O: 保存 RETURNED 并按围栏发布
  W->>J: 回写任务结果
```

具体规则：

1. 原生 operation 与 AsyncJob 在同一事务提交。payload 仍只包含规范字符串 operationId，不包含密钥、Token 或授权码。
2. 使用已有 `credential-oauth:<operationId>` 幂等键，一条 operation 只对应一个原生 Job；多个等待者复用该任务，不各自重复提交外部操作。
3. `triggerMode` 改为 `THREAD`。事务内提交使用现有 afterCommit，回滚不触发；无外层事务则保存成功后立即触发。
4. 四类 CLIENT_CREDENTIALS、CODE_EXCHANGE、REFRESH、REVOKE 均由已有 `OAuthNativeJobHandler` 调用所属服务完成。Controller、调用线程和普通业务 Worker 不再直接发送 Token 请求。
5. `acquire()` 命中有效缓存时直接返回；否则创建/复用原生 Job 并在当前调用期限内等待，取得 Token 后重新核验当前授权和使用许可。
6. 浏览器 completion 仍只完成校验和任务登记，快速返回固定结果页；页面查询 attempt 状态，Servlet 不等待提供方。
7. 同一缓存键保持 single-flight；同一 connection 不同 scope/audience 的刷新仍受同一 Refresh Grant 串行保护。

“立即触发”是提交后马上交给现有异步执行器，不代表任意负载下保证立即开始运行；执行器排队仍受任务固定总期限约束。

## 4. 超时统一归属

只保留两层执行预算及调用方自身等待预算：

| 契约 | 归属与起点 |
| --- | --- |
| 任务固定总期限 | 由已有 `AsyncJob.timeoutAt` 管理；创建时固定，含排队和执行 |
| Token 实际执行超时 | Worker 成功 claim 并开始原生操作时启动；默认 10 秒，范围 1..30 秒 |
| 调用方等待期限 | 原业务 HTTP 总预算等现有调用方约束，不因子任务存在而延长 |

原生 operation 的现有 `deadline` 保存同一个固定总期限，作为协议授权的硬上限；通过已有 `submitOrGetWithDeadline()` 使 Job timeoutAt 精确相等，不再另给 Job 一个不相关的 60 秒。

```text
executionDeadline = min(executionStartedAt + tokenTimeoutSnapshot, job.timeoutAt)
```

- 业务 Token 获取/刷新：任务总期限不晚于创建该 operation 的可信业务调用期限；后续等待者不能续长它。
- 授权码交换：总期限不晚于原 attempt 的有效期限及回调后的最长 60 秒交换窗口；不从 Worker 开始时重算窗口。
- 远端撤销：本地立即 REVOKED，远端任务使用明确固定的 60 秒总期限；不继承已经返回的浏览器请求预算，也不能续期。
- Token 超时快照在创建时保存，但计时从 Worker 实际开始执行时启动，包含该次 DNS、材料/TLS 准备及提供方请求。
- 材料许可、原生执行上下文、客户端 JWT 断言、传输和返回有效性均使用 executionDeadline，不把整个任务剩余期限误作一次 Token 请求超时。

例如授权交换总窗口 60 秒、Token 超时 10 秒，排队 20 秒后执行，仍可执行最多 10 秒；排队到第 57 秒才执行则只剩 3 秒。排队不提前耗尽 10 秒请求预算，但也不能突破固定外层期限。

## 5. 原生协议状态与执行权

不新增 EXECUTING。继续使用现有协议状态：

```text
PREPARED -> DISPATCHED -> RETURNED -> PUBLISHED
    |           |
    |           +-> UNKNOWN（可能已发出，无可信返回）
    +-> CANCELLED/FAILED（明确未发送）
```

任务是否排队/运行由 AsyncJob 表示。Worker 开始原生操作时，在短事务中核验 App/租户、唯一 Job 关联、当前 RUNNING 物理 attempt、凭据/连接/绑定/TLS 代次；仅首次写入实际执行 Job/attempt、executionStartedAt、executionDeadline，原生状态仍为 PREPARED。

执行开始字段一旦写入就不可重置或续期。只有与记录匹配且当前仍有效的 Job/物理 attempt 可以解密和准备请求；其他 Worker 不能因为状态仍是 PREPARED 再次开始执行。持有者失效时走原生恢复，不让新 attempt 接管旧的一次性材料派发。

发送前再次核验当前持有者和 executionDeadline，并以 CAS 推进 DISPATCHED，事务提交成功后才发送。准备和网络调用均在数据库事务外。重复触发、扫描恢复或过期 Worker 都不能绕过同一派发围栏。

## 6. 任务结束与原生事实协调

任务生命周期由 AsyncJobWorker 管理；OAuth Handler/Hook 只调用所属原生服务协调协议事实，不直接改核心表。复用现有 `AsyncJobHook.onFailed/onCancelled` 和 `OAuthPlatformRecovery`。

| 情况 | 原生事实与材料处理 |
| --- | --- |
| Job 排队到总期限、未开始原生执行 | 明确 NOT_SENT；operation CANCELLED，未消费 Refresh Token 可恢复 READY |
| 已准备但尚未 DISPATCHED，准备失败或执行期限到达 | 明确 NOT_SENT，关闭旧执行权；不能误标提供方结果未知 |
| DISPATCHED 后断连/超时/进程退出，无可信返回 | UNKNOWN；code/Refresh Token 禁止自动重发，刷新家族 REAUTH_REQUIRED |
| 传输层严格证明未发送 | 可按 NOT_SENT 处理；不能仅凭普通异常或 Job FAILED 推断 |
| RETURNED 已加密保存，Job/发布暂时失败 | 仅恢复同一返回事实的本地发布，不再请求提供方 |

Hook 应根据原生状态、实际 executionDeadline 和可信任务终态做幂等协调；Job TIMEOUT/FAILED 本身既不能把 RETURNED 抹成 UNKNOWN，也不能把 DISPATCHED 当作未发送。准备阶段超时只在旧持有者失去执行权后解除材料占用。

`maxAttempts=1`，不启用通用 timeout 自动重试。任务的失败、取消和人工重试入口均不得绕过原生账本；UNKNOWN 不因重新运行 AsyncJob 而重放。CLIENT_CREDENTIALS 保留现有冷却和配置错误阻断，不在一个等待循环里连建新操作延长期限。

未发送时释放 Refresh Grant 必须匹配 operationId、generation、refreshVersion；不能解锁新代次或恢复 REVOKED。入队时 Grant 的 IN_FLIGHT deadline 对齐任务总期限，实际执行时在同一围栏内改为 executionDeadline。

CODE_EXCHANGE 因未发送终止时关闭该 attempt 并销毁 code/PKCE，由用户重新授权，不移动交换窗口。业务 HTTP 尚未发送时始终是 NOT_SENT，Token 原生 UNKNOWN 不冒充业务 HTTP UNKNOWN。

RETURNED 的恢复保留现有规则：只接受在原生 executionDeadline 内取得的返回，可在之后恢复本地发布；迟到结果不能恢复旧授权、覆盖新 Token 或激活已撤销连接。

## 7. 执行隔离与恢复均使用现有机制

为了避免普通业务任务占满公共线程池并等待 Token，而 Token 子任务也在同一个池中等待，复用已有 `AsyncJobExecutionLane` 注册原生 job type 的执行隔离。它只是现有 AsyncJob 执行器的路由策略，不拥有任务状态、入队接口或独立调度循环。

使用有界执行器：已接受的待执行 Runnable 由执行器现有队列自动推进，无需新增任务排空器。执行器队列只持有执行引用，不解密材料；数据库 AsyncJob 才是持久事实源。明确拒绝时保留 Job 为可运行，由现有扫描恢复；不能回退到等待 Token 的公共池或 CallerRuns。名额只在物理执行真正退出后释放。

提交后触发失败、进程重启或丢失本地 Runnable 时，由现有统一扫描和原生恢复协调兜底；不改成高频 OAuth 定时器。原 30 秒扫描周期不是正常执行入口，但在容量耗尽或进程故障下仍允许有界恢复延迟，不能承诺所有任务永不排队或超时。

本轮不修改 async-task 的 Repository、扫描分页、任务状态机或增加排空 API；只使用其既有提交、执行路由、Worker、Hook 和恢复契约。正常装配 THREAD 能力必须通过测试验证。

## 8. 模块、持久化及切换

- `credential/core`：删除调用方直接网络派发；统一 Handler 执行；固定总期限与实际执行期限分离，保留协议状态和 Refresh Grant 围栏。
- `credential/adapter`：原生时间/Job attempt 字段映射，按实际阶段调整恢复、保留扫描及传输 deadline。
- `saasforge-app/credential/oauth`：现有原生 Job 改 THREAD，精确任务 deadline，Handler/Hook 与执行隔离装配；不新建调度器。
- 不增加 credential 对 app、独立业务模块或 file-parsing 应用实现的反向依赖。App/租户来自持久 operation/Job，requestedBy 与实际 Worker 来源分开。

`oauth_token_operation` 仍是技术过程，建议追加 `execution_timeout_seconds`、`execution_started_at`、`execution_deadline`、`execution_job_id`、`execution_job_attempt`。不新增 queue_deadline，不增加协议状态；原 deadline 明确为与 Job 一致的固定总期限。

创建快照与执行字段满足一次写入/CAS/阶段约束；历史终态不补造从未发生或未记录的执行事实。追加正常 Flyway migration，禁止修改已交付的 54 份 SQL 和基线；无新表、权限或物理外键。按 AUDIT-ACTOR-001 登记技术执行来源，不伪造 SYSTEM ID。

切换前暂停新原生受理，按原协议排空活动 operation 及对应有效 IN_FLIGHT；活动执行未排空时禁止切换。历史终态 UNKNOWN 原样保留，新程序不提供旧缺字段操作的可执行兼容路径。

本地主干临时 1 秒扫描在实施并用原 30 秒周期验收后恢复；本轮设计修订不改运行配置。

## 9. 验收标准

1. 四类原生操作使用同一个 AsyncJob 类型、每个 operation 一个幂等任务。提交后 THREAD 自动执行，回滚不执行；测试不能靠直接调用 worker.runById 代替正常触发链。
2. 保持扫描 30 秒、Token 超时 10 秒，正常提交不等待扫描。明确排队 20 秒且总期限 60 秒后仍可执行最多 10 秒；总期限剩余 3 秒时只给 3 秒。
3. 验证执行器已接收排队任务随工作线程释放自然运行，以及队列拒绝时任务留库并由原恢复机制处理；普通业务线程池饱和不饿死 Token 子任务。
4. 多请求、重复触发、多 Worker 及多实例竞争，同缓存键复用任务，同 connection 的旧 Refresh Token 仅消费一次；不再有调用线程与 Worker 双重派发。
5. Job 排队/准备超时、取消与恢复保留 NOT_SENT；未消费 Refresh Token 可用于后续独立需求，旧超时不能解除新代次占用。
6. 在 PREPARED、派发提交后、RETURNED 保存后分别模拟退出；派发后 UNKNOWN 不重放，已知返回只做本地发布，Job 终态不抹除原生返回。
7. 双 App/双租户、当前 Job attempt、会话失效、凭据/连接/TLS 代次与撤销竞争均有确定性验证；任务 payload 不成为授权来源。
8. 真实 PostgreSQL、HTTPS 受控提供方和浏览器验证 query/form_post、自动获取/刷新/轮换、远端撤销、UNKNOWN 与重新授权恢复。原 30 秒扫描周期通过后才能撤回临时配置。

实现涉及基础能力、装配、迁移时按仓库要求执行完整后端 clean test、ApplicationContextRunner、应用 smoke、零外键/基线、精确迁移清单和双 App 门禁；修改前端才扩展对应前端验证。本轮只验证文档链接和空白，不声称这些实现测试已运行。

指标区分任务排队、原生执行、发布恢复和 NOT_SENT/UNKNOWN；日志只保存安全的作用域、operation/Job/attempt 引用，不记录 code、state、Token、Cookie、秘密或原始响应。

## 10. 设计修订记录

2026-11-07，初稿经过独立可实施性检查。用户随后明确复用现有异步任务并提交后立即触发，本版据此删除额外调度/排空和重复任务阶段管理，改用 AsyncJob 既有能力；保留必要的协议事实与实际执行期限。修订后检查确认与现有 THREAD、执行路由、有界执行器、Worker claim、Hook 和扫描恢复兼容，未发现妨碍实施的重要问题。本版随后获得用户明确实施授权；实现和运行验收结果另行记录。
