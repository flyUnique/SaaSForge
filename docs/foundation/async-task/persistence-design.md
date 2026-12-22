# SaaSForge 异步任务持久化方案

版本：scaffold-v1.0
日期：2026-10-01
范围：`backend/saasforge-modules/async-task` 的任务持久化、数据库原子领取、执行触发、重试、幂等、多步骤 JSON 记录、进度和结果更新接口、测试适配器边界

## 背景

当前异步任务框架已经有核心模型和端口：

- `AsyncJob`：任务聚合，包含任务类型、业务引用、状态、尝试次数、结果、下次执行时间。
- `AsyncJobStep`：多步骤执行结果。
- `AsyncJobRepository`：任务仓储端口。
- `AsyncJobHandler`：任务执行器契约。
- `AsyncJobWorker`：原子领取任务、执行 Handler、回写状态。
- `AsyncJobScheduler`：循环触发 Worker；周期触发由 `scheduled-task` 的通用代码注册任务承载。

持久化约束：

- 内存仓储只适合单元测试，不放在主代码适配器区域。
- 多步骤记录不需要单独建表，直接作为 `async_job.steps_payload` JSON 字段保存。
- 分布式互斥使用 PostgreSQL `FOR UPDATE SKIP LOCKED` claim，不再依赖 Redis 任务锁作为执行排他手段。
- 不建立 `async_job_event` 表；任务生命周期、结果与请求来源由 `async_job` 本身承载。中央审计当前没有业务生产方，后续按[明确用例](../audit/integration-design.md)接入。
- 不建立任务类型配置表；任务类型配置由代码注册表或 Spring 配置管理。
- 创建异步任务是普通业务写入行为：如果调用方存在事务，任务记录就在该事务内提交；这点不同于领域事件投递。

本方案只设计异步任务持久化和调度边界，不改变“Handler 调用业务服务完成业务动作”的核心原则。

## 核心定位

异步任务不是领域事件。它是一个可持久化、可查询、可重试的任务记录。

| 概念 | 作用 | 事务语义 |
|---|---|---|
| 领域事件 | 描述已经发生的业务事实，交给 Listener 响应 | 可事务内、提交后或 MQ 异步派发 |
| 异步任务 | 记录一个待执行或执行中的后台任务 | 创建任务本身参与调用方当前事务 |

创建任务时：

- 如果调用方已有事务，`async_job` 插入和业务表写入在同一事务中提交或回滚。
- 如果调用方没有事务，`async_job` 插入按仓储实现的默认事务提交。
- 任务触发应在事务提交后执行，避免 Handler 读取未提交数据。
- 如果没有事务，可在任务保存成功后立即触发执行。

任务可以由业务服务直接创建，也可以由事件 Listener 创建，但一旦创建成功，它就是独立的任务记录，不再等同于事件。

## 总体方案

推荐采用“PostgreSQL 单任务表 + steps JSON + 原子 claim/CAS + 显式触发模式能力”的模式。

```mermaid
flowchart LR
  Biz["业务服务 / Listener"] --> Submit["AsyncJobService.submit"]
  Submit --> Job[("async_job")]
  Submit --> Trigger["AsyncJobTrigger"]

  Trigger --> Router["执行路由"]
  Router --> Thread["默认线程池"]
  Router --> Lane["任务类型专用执行通道"]
  Trigger --> MQ["MQ 任务消息"]
  Trigger --> Scheduler["定时扫描"]

  Thread --> Worker["AsyncJobWorker"]
  MQ --> Router
  Scheduler --> Worker

  Worker --> Claim["PostgreSQL 原子 claim / version CAS"]
  Claim --> Handler["AsyncJobHandler"]
  Handler --> BizService["业务应用服务"]
  Handler --> Update["更新 async_job 状态 / steps_payload / result_payload"]
  Update --> Job
```

核心原则：

- `async_job` 是任务事实源。
- 多步骤结果保存到 `async_job.steps_payload`，不拆步骤表。
- 执行排他通过 PostgreSQL 行锁领取和版本 CAS，不建立独立数据库锁表。
- 任务类型配置使用代码注册表或 Spring 配置，不建配置表。
- 任务生命周期不建事件表；需要中央审计时先按显式用例设计接入，需要通知业务时由业务服务发布领域事件。
- Handler 可以由立即异步线程、MQ 消息或定时扫描触发。

当前实现状态：

- `async-task` 模块已提供 `adapter.persistence.mybatis`，使用 MyBatis-Plus `Entity / Mapper / Wrapper` 实现 `AsyncJobRepository`。
- `AsyncJobTrigger.supports(mode)` 是必需能力声明。提交、等待输入创建、重试及恢复在持久化前校验模式；没有匹配触发器时返回 `ASYNC_JOB_TRIGGER_MODE_UNAVAILABLE`，不留下无法执行的任务。组合触发器只调用支持任务模式的实际实现。
- `scheduled()` 只接受 `SCHEDULED`，由轮询 Worker 领取；`manual()` 只接受 `MANUAL`，由明确的 Worker 调用执行。`THREAD` 必须有线程执行适配器，`MQ` 必须有实际消息桥。服务构造器必须提供当前触发器；没有全模式的空触发器。
- Spring 事务提交后触发适配器保留被包装触发器的真实模式能力。回调 continuation 使用必需触发器，并在状态事务提交前检查能力。
- `AsyncJobExecutionLane` 允许模块按任务类型提供独立执行策略；通用框架只负责路由和持久化兜底，不感知文件解析等具体业务规则。专用通道拒绝接收时，任务保持可运行状态，由后续扫描再次投递。
- `MQ` trigger 由 `messaging-async-task` bridge 实现。消息只携带 `jobId`；消费端读取持久化任务后，命中专用通道的任务先执行该通道的准入控制，其他任务保持原有的 Worker 同步执行语义。
  `async_job` 仍是任务事实源，`scheduled-task` 内置的 `async-job-due-job-scanner` 任务保留兜底扫描能力。
- `saasforge-app` 已提供后台异步任务详情查询、进度更新和结果 JSON 更新接口，统一使用当前登录态租户过滤。

## 执行作用域（2026-09-20）

`execution_scope` 显式区分 APP 与 PLATFORM。APP 任务必须保存可信的非空 source_app_id；PLATFORM 任务只允许平台租户，来源 App 必须为空。作用域与触发模式分别验证，平台任务可以使用已装配的 MQ 或其他模式。命令必须声明 APP/PLATFORM，不以空 App 推断作用域。

Worker 从持久化记录恢复作用域，Handler 默认只接受 APP；平台 Handler 必须明确声明支持 PLATFORM。平台查询使用独立 `findPlatformById`，后台列表仅在当前租户为平台租户时合并平台任务；原 APP 查询继续严格过滤来源 App。MQ 消息 Envelope 必须声明 APP/PLATFORM，并与持久化任务作用域一致；外部 scoped writeback 使用明确 APP 授权契约。

新 SYSTEM 请求的主体 ID 为空，技术来源由 job、触发记录与业务引用记录。APP 任务显式保存来源 App；PLATFORM 任务使用独立执行契约。

## 表结构设计

### `async_job`

任务主表，保存任务生命周期、输入、结果和步骤记录。

```text
async_job
  job_id              bigint primary key
  tenant_id           bigint not null
  execution_scope     varchar(16) not null  -- APP / PLATFORM
  source_app_id       bigint                -- APP 必填，PLATFORM 必须为空
  job_type            varchar(128) not null
  biz_type            varchar(128) not null
  biz_id              varchar(128) not null
  idempotency_key     varchar(192)

  trigger_mode        varchar(32) not null  -- THREAD / MQ / SCHEDULED / MANUAL
  priority            integer not null default 0
  status              varchar(32) not null

  payload             jsonb not null default '{}'
  result_payload      jsonb not null default '{}'
  steps_payload       jsonb not null default '[]'

  max_attempts        integer not null
  attempts            integer not null default 0
  progress_percent    integer not null default 0
  progress_description text not null default ''
  last_error          text
  next_run_at         timestamptz not null
  timeout_at          timestamptz
  started_at          timestamptz
  finished_at         timestamptz

  trace_id            varchar(128)
  version_no          bigint not null default 0
  created_at          timestamptz not null
  updated_at          timestamptz not null
```

ID 口径：

- `job_id`、`tenant_id`、`source_app_id`、`version_no` 在数据库和后端内部使用 `bigint` / `Long` 或 `long`。
- 后台 API 和 OpenAPI 中的 `jobId`、`tenantId`、`sourceAppId`、`versionNo` 按字符串暴露给前端，避免 JavaScript 数字精度丢失。
- `biz_id`、`idempotency_key`、`trace_id` 是业务引用、幂等键和链路键，保持字符串，不使用内部主键发号策略。

约束和索引：

```text
check trigger_mode in ('THREAD', 'MQ', 'SCHEDULED', 'MANUAL')
check status in ('PENDING', 'RUNNING', 'WAITING_RETRY', 'WAITING_INPUT', 'SUCCEEDED', 'FAILED', 'CANCELLED', 'TIMEOUT')
check priority >= 0
check max_attempts >= 1
check attempts >= 0
check progress_percent between 0 and 100
unique index uk_async_job_scoped_idempotency_key(execution_scope, tenant_id, source_app_id, idempotency_key) nulls not distinct where idempotency_key is not null
index idx_async_job_runnable(tenant_id, status, next_run_at, priority desc, created_at) where status in ('PENDING', 'WAITING_RETRY')
index idx_async_job_biz(tenant_id, biz_type, biz_id, created_at desc)
index idx_async_job_trace(tenant_id, trace_id) where trace_id is not null
index idx_async_job_source_app(tenant_id, source_app_id, created_at desc)
```

`progress_percent` 和 `progress_description` 记录当前进度摘要，适合列表页、宿主进度条和任务详情直接读取。多步骤明细仍保存在 `steps_payload`，不为步骤单独建表。`progress_percent` 必须在 0 到 100 之间，`progress_description` 不能为空；任务成功时框架会将进度标记为 100，执行中的阶段性进度由 Handler 或业务服务通过进度服务更新。

`result_payload` 只保存任务结果摘要或结果引用，例如 `fileId`、`objectKey`、外部任务号、统计数量等。业务事实数据必须落业务表，敏感原文、大型外部响应和文件内容不得放入 `result_payload`。

`tenant_id` 是任务数据隔离边界。任务提交入口必须从可信租户上下文写入 `tenant_id`，后台任务列表、业务引用查询和租户内进度更新都必须带租户过滤；Worker 可按全局 runnable 队列扫描任务，但执行 Handler 时必须携带 `AsyncJob.tenantId()`。

`source_app_id` 是任务来源业务 App，来自可信 App 上下文。它用于恢复系统任务上下文、审计和后续多 App 溯源，不替代 `tenant_id` 做数据隔离。Handler 构建 `SecurityContext` 时必须显式携带 `AppContext`，缺少 App 的旧任务不做隐式默认兼容。

状态沿用当前枚举：

| 状态 | 说明 |
|---|---|
| `PENDING` | 已创建，等待触发或扫描 |
| `RUNNING` | 执行中 |
| `WAITING_RETRY` | 等待重试 |
| `WAITING_INPUT` | 已持久化的人工、客户或受控系统输入等待；不可被 Worker 扫描执行 |
| `SUCCEEDED` | 执行成功 |
| `FAILED` | 达到最大次数后失败 |
| `CANCELLED` | 人工或业务取消 |
| `TIMEOUT` | 超时终止 |

### `steps_payload`

多步骤结果作为 JSON 数组保存在主表。

示例：

```json
[
  {
    "stepName": "prepare",
    "status": "SUCCEEDED",
    "startedAt": "2026-07-07T02:00:00Z",
    "finishedAt": "2026-07-07T02:00:01Z",
    "resultPayload": {
      "prepared": true
    },
    "errorMessage": null
  },
  {
    "stepName": "submit",
    "status": "FAILED",
    "startedAt": "2026-07-07T02:00:02Z",
    "finishedAt": "2026-07-07T02:00:04Z",
    "resultPayload": {},
    "errorMessage": "remote rejected"
  }
]
```

规则：

- 步骤数量较少，且只按任务详情查看，因此不单独建表。
- 后台任务详情直接读取 `steps_payload` 展示。
- 查询列表只依赖 `async_job.status`、`job_type`、`biz_type`、`biz_id`，不按步骤字段过滤。
- 如果未来需要按步骤状态大规模检索，再评估拆表，不在 MVP 中提前设计。

## 适配器分包

主代码只保留生产方向适配器，不放内存实现。

```text
backend/saasforge-modules/async-task/src/main/java/io/saasforge/asynctask/
  autoconfigure/
    AsyncTaskPersistenceAutoConfiguration
  core/
  port/
  adapter/
    persistence/
      mybatis/
        job/
          AsyncJobEntity
          AsyncJobMapper
          AsyncJobEntityConverter
          MybatisPlusAsyncJobRepository
    trigger/
      CompositeAsyncJobTrigger
      MqAsyncJobTrigger
      SpringTransactionAwareAsyncJobTrigger
      ThreadPoolAsyncJobTrigger

backend/saasforge-common/src/main/java/io/saasforge/common/persistence/mybatis/
  JsonbStringTypeHandler
  MybatisPlusRepositorySupport
```

内存实现只放测试源码：

```text
backend/saasforge-modules/async-task/src/test/java/io/saasforge/asynctask/adapter/memory/
  InMemoryAsyncJobRepository
```

目的：

- 单元测试可以继续使用内存仓储。
- 主代码不会暴露不可用于生产的适配器。
- 生产代码通过 MyBatis-Plus 仓储对接 PostgreSQL。

## 提交任务流程

### 普通提交

```mermaid
sequenceDiagram
  participant B as 业务服务
  participant S as AsyncJobService
  participant R as AsyncJobRepository
  participant T as AsyncJobTrigger
  participant DB as PostgreSQL

  B->>S: submit(command)
  S->>R: save(AsyncJob)
  R->>DB: insert async_job
  S->>T: afterCommitOrNow(jobId)
  S-->>B: jobId
```

提交规则：

- `payload` 保存任务执行所需最小输入，不保存业务主数据和敏感原文。
- 大对象只保存 `fileId`、`bizId`、`objectKey` 等引用。
- `biz_type + biz_id` 指向业务事实源。
- `idempotency_key` 用于避免同一业务重复提交。
- `trigger_mode` 决定任务保存后如何触发执行。

### 与事务的关系

异步任务创建不同于事件投递。它是当前业务用例的一部分。

```text
业务服务开启事务
写业务表
插入 async_job
注册 afterCommit 触发动作
提交事务
afterCommit 后触发线程 / MQ / 调度信号
```

如果事务回滚，任务记录也回滚，不应触发 Handler。

如果没有事务：

```text
插入 async_job
提交成功
立即触发线程 / MQ / 调度信号
```

实现建议：

- `AsyncJobService.submit` 负责保存任务。
- `AsyncJobTrigger` 负责触发执行。
- 如果存在 Spring 事务同步，则 `AsyncJobTrigger` 在 `afterCommit` 执行。
- 如果不存在事务，则保存成功后立即触发。

## 触发模式

### `THREAD`

保存任务后立即提交到本地执行路由。没有专用通道的任务进入通用线程池；命中专用通道的任务使用该模块声明的线程与并发策略。

未来到期的 THREAD 提交，以及 Handler 正常 `RESCHEDULE` 持久化后的 `onRescheduled` 通知，通过事务提交后适配器登记一次性到期唤醒。`AsyncJobWakeupTimer` 封装私有定时器，只投递既有路由，不执行 Handler；不暴露 ScheduledExecutorService Bean，因此不参与 Spring 全局调度器选型。登记按 Job/版本去重，旧通知不能覆盖新登记；完成、失败、取消或等待输入会清除已过时的登记。容量以现有触发队列容量为上限（最小 1），关闭时清理登记和定时器。

唤醒是尽力投递的内存提示：事务回滚不登记，定时器或执行器拒绝、容量满、进程退出、专用通道饱和时，持久化状态仍由扫描器恢复。到期提示仍经 Worker 重新 claim，不绕过 not-before、取消、App/租户及版本校验。它不保证饱和场景也能脱离扫描器续跑。

适用：

- 轻量后台任务。
- 对实时性要求高但可重试的任务。
- 单体应用内的短耗时异步处理。

约束：

- 线程池只负责触发 Worker，不直接绕过任务状态。
- 专用执行通道只能决定是否接收以及在哪个执行器运行，仍必须调用 Worker 通过数据库 claim 推进任务状态。
- 专用通道达到并发阈值时必须拒绝本次投递并保留任务的可运行状态，不能在内存中无限排队，也不能回退到通用线程池绕过阈值。
- Worker 读取 `async_job` 后使用原子 claim 和版本条件保证执行权。
- 应用重启后未执行任务由定时扫描兜底。

### `MQ`

保存任务后由 `messaging-async-task` bridge 发送 MQ 消息，消息只携带 `jobId`。消费端以 `async_job` 中的任务类型选择执行通道：命中专用通道时先做准入，再由通道调用 `AsyncJobWorker.runById`；其他任务直接调用 Worker。专用通道暂时饱和时消息可以完成消费，任务仍保持可运行并由扫描器重新投递。

适用：

- 需要削峰。
- 任务耗时较长。
- 未来可能拆分消费者。

约束：

- MQ 不是任务事实源，`async_job` 才是，`scheduled-task` 通用扫描任务保留兜底扫描能力。
- MQ 重复投递时，Worker 通过原子领取、状态和当前版本保证幂等。
- MQ 消息发送应在事务提交后执行。

### `SCHEDULED`

只保存任务，不立即触发，由 `scheduled-task` 内置的通用 `async-job-due-job-scanner` 扫描 `next_run_at` 到期任务。
该通用扫描任务的 `scheduled_task_trigger_record.result_summary` 必须记录本次处理数量和分类统计，至少包含
`processedJobs`、`timedOutWaitingInputJobs`、`timedOutWaitingCallbackJobs`、`timedOutRunningJobs`、
`timedOutQueuedJobs`、`dispatchedRunnableJobs` 和 `executedRunnableJobs`，用于运维区分本轮异步投递与扫描线程内完成的任务。
`maxJobsPerRun` 缺省时使用明确部署配置；显式传入必须为正整数，拒绝字符串、浮点数、截断及无效值回退。不提供 `executedJobs` 汇总别名，处理、投递和同步执行是不同事实。

适用：

- 延迟任务。
- 重试任务。
- 低优先级批处理任务。

### `MANUAL`

只保存任务，等待后台人工触发。

适用：

- 风险较高的补偿任务。
- 需要人工确认的重跑任务。

## Worker 领取与执行

推荐执行流程：

1. 按 `jobId`（`claimById`）或扫描（`claimRunnable`）用 `FOR UPDATE SKIP LOCKED` 领取任务。
2. 领取条件：状态为 `PENDING` / `WAITING_RETRY`，且 `next_run_at <= now`。
3. 原子更新为 `RUNNING` 并 `attempts + 1`；未领到则跳过（已被其他 worker 领取）。
4. 执行匹配的 `AsyncJobHandler`。
5. 更新 `steps_payload`、`result_payload` 和最终状态（乐观锁 / 版本条件）。

等待、执行和排队超时同样走 DB claim（`claimWaitingTimedOut` / `claimRunningTimedOut` / `claimQueuedTimedOut`）。默认推进到 `TIMEOUT`；显式启用 retryOnTimeout 的排队/运行任务可以在同一次 claim 中转为 WAITING_RETRY，详见超时与恢复。排队超时不增加 attempts，也不伪造 startedAt。
需要业务侧补偿时，不新增业务专用定时任务；由对应 job type 的 `AsyncJobHook.onFailed` 判断 `TIMEOUT`
并执行幂等的专用处理，例如关闭等待客户输入的外部认证挑战。

状态领取必须带条件（示意）：

```sql
WITH claimed AS (
  SELECT job_id
  FROM async_job
  WHERE status IN ('PENDING', 'WAITING_RETRY')
    AND next_run_at <= :now
  ORDER BY priority DESC, next_run_at ASC, created_at ASC
  LIMIT :limit
  FOR UPDATE SKIP LOCKED
)
UPDATE async_job AS job
SET status = 'RUNNING',
    attempts = job.attempts + 1,
    started_at = COALESCE(job.started_at, :now),
    updated_at = :now,
    version_no = job.version_no + 1
FROM claimed
WHERE job.job_id = claimed.job_id
RETURNING job.*;
```

排他性由数据库行锁领取、状态推进和版本 CAS 保证。

## 人工/客户输入暂停

`WAITING_INPUT` 用于任务已执行到需要一次性外部输入、但输入不能由 Worker 自行生成的场景，例如客户本人手机收到的 MFA 验证码。它不是重试、不是 HTTP 回调，也不应被定时扫描重新执行。

```mermaid
stateDiagram-v2
  [*] --> PENDING
  PENDING --> RUNNING
  RUNNING --> WAITING_INPUT: Handler 请求受控输入
  WAITING_INPUT --> PENDING: 租户校验后恢复
  RUNNING --> WAITING_RETRY: 可重试失败
  WAITING_RETRY --> RUNNING
  RUNNING --> SUCCEEDED
  RUNNING --> FAILED
```

规则：

- Worker 将 Handler 的 `WAITING_INPUT` 结果持久化时不额外增加尝试次数，也不进入重试队列。
- `AsyncJobControlService.resumeWaitingInput(tenantId, jobId)` 是唯一恢复入口：必须先以租户过滤读取任务，校验当前状态，再转回 `PENDING` 并在提交后触发。
- MFA 响应、浏览器检查点、Cookie 和凭证不得进入 `payload`、`result_payload`、步骤结果或普通日志；其中认证凭据由所属能力模块短期加密，普通检查点元数据直接保存，消费、取消或过期后按契约删除。
- CAPTCHA 不属于可恢复的客户输入；Handler 必须返回人工处理结果，不能将其作为重试或自动解答任务。

## 原子领取与执行权

Repository 用 PostgreSQL `FOR UPDATE SKIP LOCKED` 在领取事务内选择并推进任务状态。任务 ID、当前尝试轮次和版本决定执行权，进度与最终结果通过当前版本 CAS 回写。并发 Worker 不会领取同一可运行状态；过期恢复遵循持久化的超时与重试规则。

业务 Hook 是可选注册的业务扩展，空注册列表表示没有业务订阅者。Managed Function 的本地异步执行只调用所属 `AsyncJobLocalExecutionUseCase`，由其复用现有状态转换服务和 Hook 链，不能直接写任务 Repository，也不能自行构造空 Hook 链的替代服务。

## 重试策略

MVP：

```text
attempts < max_attempts -> WAITING_RETRY
next_run_at = now + retry_delay
attempts >= max_attempts -> FAILED
```

增强：

```text
next_run_at = now + min(base_delay * 2^(attempts - 1), max_delay) + random_jitter
```

失败记录：

- `last_error` 保存最后一次失败摘要。
- `steps_payload` 保存步骤级失败。
- `result_payload` 可以保存可展示的技术结果摘要。
- 原始外部响应如果较大或敏感，应落业务结果表或文件资产，不放任务表。

## 超时与恢复

`SubmitAsyncJobCommand.nextRunAt` 可指定未来执行时间；省略或早于当前时刻则立即可执行。THREAD 的一次性提示等待到期再投递，MQ 提前唤起不会绕过到期条件；丢失或拒绝的投递继续由已有通用扫描器领取。`timeout_at = next_run_at + timeout`，延迟等待不消耗执行超时窗口；自动或人工重试以及正常续调度同步平移窗口。

Handler 可返回 `AsyncJobResult.rescheduleAt(nextRunAt, resultPayload)`，通过 Worker CAS 将当前 RUNNING 任务改为 PENDING，保留同一 job_id、请求来源和结果摘要，不派发成功/失败 Hook。此契约用于正常分批或等待下一处理时间；原有 CONTINUE 仍只负责回调继续执行。提交命令和结果只提供完整现行契约。

统一扫描器先处理等待输入、等待回调与运行超时，再处理排队超时，最后处理可执行任务，共享本轮批量预算。命中专用执行通道的任务由扫描器投递后异步 claim 和执行，避免扫描线程被文件 I/O、外部模型调用等长耗时操作阻塞；其他任务保持原有的同步 claim 执行语义。可执行任务使用稳定的优先级 keyset 游标分页，每轮最多检查 256 个候选；每轮固定复查队首后再从持久游标续扫，既让新到的高优先级任务有界可见，也避免饱和租户的队首任务长期遮挡更深位置的任务。饱和任务不消耗处理预算。

文件解析的 PDF 并发名额在页面渲染计时前阻塞取得，等待容量不计入单页渲染超时。名额和独立 PDF 文档实例由实际渲染任务持有；即使超时取消没有立即终止底层渲染，也只能在渲染任务真正退出后释放名额和关闭文档，避免超卖并发或在仍使用时关闭文档。

专用执行器停机时先停止接收新任务并等待已准入任务排空；超过宽限期才中断剩余任务。基础设施中断必须按可重试阶段失败处理，不能转成文件内容不合法等业务拒绝。

- 默认 `retryOnTimeout=false`：RUNNING 或排队 PENDING/WAITING_RETRY 过期进入 TIMEOUT，沿用原有终止语义；等待输入/回调超时也保持终止语义。
- 显式 `retryOnTimeout=true` 必须有正超时窗口。RUNNING 或排队超时且预算未耗尽时，在同一次数据库领取内转为 WAITING_RETRY 并设置新窗口；不依赖失败 Hook 的第二次写入，进程退出不会留下“已关闭但未补任务”的间隙。恢复后派发 onRetryScheduled，最终终止才派发 onFailed。
- `attempts` 始终单调记录实际领取次数，作为迟到回写 fencing。失败预算使用 `attempts - retry_baseline_attempt + queued_timeout_count`；成功 RESCHEDULE 将基线推进到当前 attempts 并清除排队超时计数，正常分批不耗尽 max_attempts。排队过期单独累计 queued_timeout_count，避免伪造执行次数。
- 取消请求优先关闭任务，重试耗尽转 TIMEOUT，不自动复活。调用方只应为能安全恢复或能识别不确定副作用的 Handler 启用超时恢复。
- DB 领取使用行锁并跳过其他执行者已锁定的记录；排队超时先固定本批 ID，保证 UPDATE 不因重新计算子查询而超过批量上限。带写入的 MyBatis claim SELECT 刷新缓存并禁止缓存结果，保证同一会话重复扫描领取最新记录。

`async_job` 属于技术过程表。系统补偿允许 `SYSTEM` 与空 requester ID，来源通过 `job_id` 和调用方的结构化执行引用保存；非 SYSTEM 主体必须具有可信注册 ID。领域构造、任务恢复与数据库约束共同拒绝伪造主体和缺失的执行来源。

## 受控本地函数完成

`AsyncJobLocalExecutionUseCase` 复用远程写回的处理器、执行身份校验和结果迁移；Managed Function 不直接修改 `async_job`。准入从持久 RUNNING 记录捕获 App / 租户、当前 attempt、invocationCode 与超时租约，完成时重新校验，拒绝已取消、过期、终态或新 attempt 的迟到结果。Worker 已转为 WAITING_CALLBACK 时，同一有效本地执行仍可完成。

APP 授权谓词必须进入行锁 SQL，不能先按租户和任务 ID 锁住记录后才比较 App。LOCAL 受理、LOCAL 完成、远程写回校验与回调 Token 签发统一复用 `findByIdForUpdate(tenantId, sourceAppId, jobId)`，错误 App 在取得行锁前拒绝；PLATFORM 不接受缺省 App 补齐，Worker 从已领取持久记录恢复执行上下文的独立内部契约仍按其明确作用域处理。真实 PostgreSQL 锁屏障、事务 Hook 与重试证据见重启与真实流程验证（历史资料已从开源副本移除）。

本地与远程完成都先执行领域迁移，再 CAS 保存，最后在同一完成事务内派发 Hook。Hook 的业务写入与任务结果共同提交；CAS 失败不调用 Hook，Hook 异常或外层回滚会一起撤销任务和 Hook 的数据库写入。远程调用方可使用原 digest 重试；提交成功后相同 digest 不重复处理。LOCAL 后台完成发生 Hook 异常时，在原事务回滚后复用 Worker 的失败迁移与重试预算进入 WAITING_RETRY / FAILED；若完成加入调用方事务，则向外抛错，由调用方回滚并决定重试。禁止把 Hook 延迟到 afterCommit 后再忽略异常，否则会留下成功任务与未推进业务状态。

现有 Hook 包含实际状态推进，例如 `ScheduledTaskAsyncJobHook` 更新调度触发记录，`AgentWorkflowRunSignalHook` 提交工作流信号并安排后继执行。Hook 仍需遵守所属应用服务的事务与幂等契约；此完成边界不为外部不可回滚副作用提供跨进程 exactly-once 保证。

## 幂等设计

### 提交幂等

提交任务时使用 `idempotency_key`。

示例：

| 任务 | 幂等键 |
|---|---|
| 外部目录查询 | `catalog_lookup:{searchTaskId}` |
| PDF 生成 | `pdf_generate:{bizType}:{bizId}:{templateVersion}` |
| 消息发送 | `notification:{messageId}:{channel}` |
| 工作流图节点调度 | 由图运行应用服务绑定 runId 与执行代次的持久任务键 |

数据库使用：

```text
unique index uk_async_job_scoped_idempotency_key(execution_scope, tenant_id, source_app_id, idempotency_key) nulls not distinct where idempotency_key is not null
```

当前幂等域为 `(executionScope, tenantId, sourceAppId, idempotencyKey)`，两个 App 与平台空 App 域互不冲突。`submitOrGet` 在唯一键并发冲突后仅回读同一作用域的记录，并校验完整业务引用与执行参数。

### 执行幂等

Handler 必须按业务主键幂等：

- 调外部接口前检查业务结果是否已存在。
- 写业务结果使用唯一约束。
- 状态流转使用当前状态校验。
- 文件生成使用业务引用和模板版本去重。
- 消息发送使用 `message_delivery` 唯一约束去重。

任务框架不替业务模块兜底幂等，只提供任务级防重、状态锁和执行记录。

## 多步骤记录

步骤状态统一保存到 `async_job.steps_payload`，不单独建步骤表。两种执行器具有不同的恢复契约：

| 执行器 | 适用场景 | 步骤记录与恢复 |
|---|---|---|
| `MultiStepExecutor` | 依赖当前 Handler 内存状态的连续步骤 | 追加到本次 `AsyncJob.steps()`；Worker 在处理 Handler 结果时合并保存，不跳过已完成步骤，不承诺进程重启后的步骤恢复 |
| `ResumableStepExecutor` | 输入可由持久化任务、已发布配置、文件绑定和前序步骤结果完整重建的步骤 | 每步重新读取同作用域任务，通过 `AsyncJobProgressService` 保存结果；重试跳过已保存的成功步骤，复用其结果 |

数据交换导入、导出使用 `ResumableStepExecutor`。自动配置注册该执行器和 `AsyncJobProgressService`；需要内存执行的 Handler 可以显式创建 `MultiStepExecutor`。执行器只负责任务步骤，不能绕过所属应用服务修改业务聚合。

- Handler 按需要通过 `AsyncJobProgressService` 更新 `progress_percent` 和 `progress_description`；成功终态将进度标记为 100。
- 任务产物通过该服务写入 `result_payload`，只保存结果摘要或受授权的结果引用。
- Handler、系统任务适配器或受控外部执行环境通过该服务按 `stepName` 更新步骤结果；APP 与 PLATFORM 使用各自明确的作用域契约。
- 列表展示进度和说明，详情读取 `steps_payload`。步骤执行成功不替代所属业务结果的确认。

## 与事件框架的关系

异步任务可以由事件 Listener 创建，但异步任务本身不是事件。

合理关系：

```text
业务服务提交事务
发布领域事件
Listener 在事务内或提交后创建 async_job
async_job 提交后触发线程 / MQ / Scheduler
Worker 执行 Handler
Handler 调用业务服务写结果
业务服务按需要发布领域事件
```

注意：

- 事件框架负责事实通知。
- 异步任务框架负责任务记录、触发、重试和状态查询。
- Handler 结果要回到业务服务，由业务服务决定是否推进业务状态、工作流或消息。

## 后台 API 与运维能力

后台需要提供任务运维能力。

当前已实现接口：

| 接口 | 用途 | 约束 |
|---|---|---|
| `POST /api/v1/async-jobs` | 新增异步任务 | 必须使用允许的 `SYS_USER` 凭证；租户取当前 `SecurityContext.tenantId`；请求体不得传入或覆盖 `tenantId`；只创建任务记录和触发任务执行，不推进业务状态 |
| `GET /api/v1/async-jobs/{jobId}` | 查询异步任务详情 | 必须使用允许的 `SYS_USER` 凭证；按当前 `SecurityContext.tenantId` 查询；不存在或跨租户不可见返回 `404 / NOT_FOUND` |
| `PATCH /api/v1/async-jobs/{jobId}/progress` | 更新 `progressPercent` 和 `progressDescription` | 必须使用允许的 `SYS_USER` 凭证；按当前租户更新；`progressPercent` 必须在 0 到 100；`progressDescription` 不能为空 |
| `PUT /api/v1/async-jobs/{jobId}/result` | 更新 `resultPayload` JSON | 必须使用允许的 `SYS_USER` 凭证；按当前租户更新；`resultPayload` 不能为空，只能保存结果摘要或引用 |
| `PUT /api/v1/async-jobs/{jobId}/steps/{stepName}/result` | 按步骤更新 `stepsPayload` JSON | 必须使用允许的 `SYS_USER` 凭证；按当前租户更新；`stepName` 不能为空；`status` 必须是合法步骤状态；`resultPayload` 不能为空；同名步骤重复更新时覆盖 |

接口响应统一使用 `WebResponse`：

```json
{
  "success": true,
  "code": "SUCCESS",
  "message": "success",
  "data": {
    "tenantId": "1",
    "jobId": "9001",
    "status": "PENDING",
    "progressPercent": 45,
    "progressDescription": "generating pdf",
    "resultPayload": {
      "fileId": "file-1"
    },
    "steps": [
      {
        "stepName": "invoke-cloud-function",
        "status": "SUCCEEDED",
        "resultPayload": {
          "externalTaskId": "cf-task-1"
        },
        "errorMessage": null
      }
    ]
  },
  "traceId": "trace-1"
}
```

新增异步任务请求示例：

```json
{
  "jobType": "cloud_function_job",
  "bizType": "document",
  "bizId": "doc-1",
  "payload": {
    "documentId": "doc-1"
  },
  "maxAttempts": 3,
  "idempotencyKey": "cloud_function:document:doc-1",
  "triggerMode": "THREAD",
  "priority": 5,
  "timeoutSeconds": 120
}
```

新增异步任务规则：

- `tenantId` 不允许由请求体传入或覆盖，后端只使用当前可信 `SecurityContext.tenantId`。
- `jobType`、`bizType`、`bizId`、`payload`、`maxAttempts` 必填，字符串字段不能为空白，`maxAttempts` 至少为 1。
- `idempotencyKey`、`triggerMode`、`priority`、`timeoutSeconds` 可选；`priority` 默认为 0 且不能为负数，`timeoutSeconds` 必须为正数。
- `payload` 只保存任务输入摘要和业务引用，不保存敏感原文、文件内容或大型外部响应。
- 该接口只创建异步任务并触发任务执行，不能通过 `payload` 让 Controller 直接修改业务聚合或工作流节点状态。

步骤结果更新请求示例：

```json
{
  "status": "SUCCEEDED",
  "resultPayload": {
    "externalTaskId": "cf-task-1",
    "providerRequestId": "req-1"
  },
  "errorMessage": null
}
```

失败步骤更新请求示例：

```json
{
  "status": "FAILED",
  "resultPayload": {},
  "errorMessage": "remote rejected"
}
```

步骤结果规则：

- `stepName` 使用稳定英文编码，例如 `prepare-payload`、`invoke-cloud-function`、`store-result-file`。
- 步骤状态使用 `AsyncJobStepStatus`，当前支持 `SUCCEEDED` 和 `FAILED`。
- `resultPayload` 只保存步骤级结果摘要或引用，不保存业务主数据、证件原文、文件原文或大型外部响应。
- 同一个 `jobId + stepName` 重复更新时按 upsert 处理，后一次覆盖同名步骤结果。
- 步骤结果只用于任务详情展示、排障和后续业务服务读取，不通过该接口推进业务聚合或工作流节点状态。

错误规则：

- 未登录或 Token 无效返回 `401 / AUTH_UNAUTHORIZED`。
- 已登录但无权限返回 `403 / AUTH_FORBIDDEN`。
- 任务不存在或当前租户不可见返回 `404 / NOT_FOUND`。
- 参数非法返回 `400 / BAD_REQUEST`。

后台后续建议查询和运维能力：

- 按 `jobId` 查询任务详情。
- 按 `bizType + bizId` 查询业务相关任务。
- 按 `jobType`、`status`、时间范围查询任务列表。
- 查看 `steps_payload` 和失败原因。
- 手工重试 `FAILED/TIMEOUT` 任务。
- 取消 `PENDING/WAITING_RETRY` 任务。

手工操作权限：

```text
async-task:job:create
async-task:job:read
async-task:job:update-progress
async-task:job:update-result
async-task:job:update-step-result
async-task:job:retry
async-task:job:cancel
async-task:job:force-fail
```

手工操作必须验证当前权限，并按任务契约保存真实操作主体、状态和执行来源；当前不默认写中央审计。

当前进度和结果更新接口主要服务于任务 Handler、系统任务适配器或受控后台运维场景。普通业务前端不得直接通过这些接口推进业务聚合或工作流节点状态；业务状态推进必须调用业务模块应用服务。

## 数据保留与清理

建议保留策略：

| 数据 | 保留策略 |
|---|---|
| 成功任务 | 默认保留 180 天，之后归档或清理 |
| 失败任务 | 默认保留 1 年，方便排查 |
| 合规相关任务 | 按业务合规要求保留，可能需要 7 年 |
| 数据库领取与行锁 | 行锁随领取事务释放，执行事实保存在任务状态、尝试轮次和版本中 |

清理规则：

- 只能清理终态任务。
- 不能清理未完成任务。
- 清理前确认业务模块不再需要任务详情。

## 可观测性

日志和指标应包含：

- `jobId`
- `jobType`
- `bizType`
- `bizId`
- `triggerMode`
- `attempts`
- `progressPercent`
- `workerId`
- `traceId`
- `duration`
- `status`

`traceId` 是任务提交时从 `TraceContext` / OpenTelemetry 上下文读取的快照，写入 `AsyncJob` 便于排障和跨线程恢复。`SubmitAsyncJobCommand`、Web API 和业务应用服务不接收显式 `traceId` 参数；Worker、MQ 消费者和 Hook 调用前必须用任务 trace 主动包装当前执行上下文。

建议指标：

```text
async_job_submitted_total{jobType,triggerMode}
async_job_triggered_total{jobType,triggerMode}
async_job_succeeded_total{jobType}
async_job_failed_total{jobType}
async_job_retry_total{jobType}
async_job_running{jobType}
async_job_pending{jobType}
async_job_duration_seconds{jobType}
async_job_lag_seconds{jobType}
```

告警：

- `FAILED` 数量超过阈值。
- `PENDING` 堆积时间过长。
- `RUNNING` 超时数量过多。
- 某 `jobType` 连续失败。
- 原子领取异常或版本 CAS 冲突率持续升高。

## 安全与敏感数据

任务 payload 和 result 可能包含敏感信息，需要约束：

- 不存证件原文、银行账号完整值、敏感身份字段。
- 文件内容只存 `fileId` 或对象存储引用。
- 外部接口原始响应如果含敏感数据，应进入授权的业务结果表或文件资产；只对其中实际凭据加密，正文继续受业务权限、文件 App/租户隔离、展示脱敏和保留期约束。
- 普通日志不打印完整 payload 和 result。
- 后台查看任务详情时按权限脱敏。

## 当前装配与持久化边界

`AsyncTaskPersistenceAutoConfiguration` 注册 Mapper、`MybatisPlusAsyncJobRepository` 及删除/留存适配器；`AsyncTaskRuntimeAutoConfiguration` 装配任务服务、Worker、线程执行器、事务提交后触发和结果回写。MQ 触发依赖实际 `AsyncJobMessagePublisher` 适配器；周期扫描由 `scheduled-task` 的通用 `async-job-due-job-scanner` 任务调用 `AsyncJobScheduler.runDueJobsWithSummary`，不在任务核心中另建定时器。

`AsyncJobService` 按执行作用域、租户、来源 App 和幂等键读取已存在任务，并在并发唯一键冲突后回读原任务。Repository 的 `updateIfVersionMatches` 显式限定身份与 `version_no`；Worker、进度和结果回写通过条件更新拒绝过期版本，不能用无条件覆盖代替并发保护。

任务结构直接包含于[当前数据库初始化基线](../../scope/database-initialization.md)，不执行单独创建或逐项补字段的旧实施步骤。多步骤和进度仍保存在 `async_job`，不增加独立步骤、事件或锁表。`core` 只表达任务生命周期和端口，数据库、Spring 事务及 MQ 由适配器负责。

装配、幂等、条件更新、事务触发与真实数据库场景分别由所属测试验证；这些契约不表示任一部署环境的 Broker 已通过联调。

## 验收标准

持久化和运行时变更应持续满足：

- 主代码不包含内存仓储和内存锁实现。
- 应用重启后未完成任务仍可继续执行。
- 多实例 Worker 通过 PostgreSQL 原子领取和数据库状态条件更新避免重复执行。
- 任务创建参与调用方当前事务；事务回滚时任务不应被触发。
- 事务提交后可通过线程、MQ 或 Scheduler 触发 Handler。
- 多步骤信息保存在 `async_job.steps_payload`。
- 当前进度摘要保存在 `async_job.progress_percent` 和 `async_job.progress_description`。
- 不存在 `async_job_step`、`async_job_event`、`async_job_lock`、`async_job_type_config` 表。
- 任务失败后按 `maxAttempts` 和 `nextRunAt` 重试。
- 显式启用 retryOnTimeout 的任务已支持 Worker 崩溃后的原子超时恢复，遵循取消和重试预算。
- 同一业务使用幂等键不会重复创建任务。
- Handler 只调用业务服务，不直接改核心业务表。
- 关键持久化行为有自动化测试覆盖。

## 所属模块任务的当前载荷

任务类型定义明确载荷，生产者与消费者共用同一契约。内部 ID 使用规范正数 bigint 字符串；解析复用 common 的 `LongValueContract`，拒绝数字 ID、符号、前导零、空值和越界。整数计数器使用其明确数字或字符串契约，不能用 `Number.longValue()` 截断或 `String.valueOf()` 宽松转换。业务引用只能用于核对显式载荷，不能补齐缺失字段；当前权限、App/租户与任务代次仍由所属应用服务验证。

| 类型 | 必需事实与执行边界 |
|---|---|
| AI invocation | 专属任务只有 invocationId，匹配 ai_invocation 业务引用；失败回调消费同一契约，不从 bizId 推断。外围 Agent 任务补偿使用实际持久 asyncJob 关联。 |
| OCR | recognitionId、fileCode、recognitionType 显式完整且类型正确，引用匹配 ocr_recognition；实际记录的来源 App、租户、任务、文件及识别类型全部一致后才取得受控文件 URL。 |
| Workflow graph | workflowInstanceId 与 workflow_run 引用相同；maxExecutions 为显式 1..100 Integer，在读取图或推进节点前验证；不从 bizId 或默认批量数补值。 |
| eSign | flowId 与 esign_flow 引用相同，记录与任务来源 App/租户一致；首次创建 Provider 流程前必需显式字符串 true/false 的 providerSmsNoticeEnabled。已有 Provider 引用的合法续调使用持久流事实，不重复创建或要求首次创建字段。归档先解析可信 App，再下载文件。 |
| External automation | Verification/Collection 使用各自类型化载荷；账户 ID 为规范字符串，凭据版本为精确正整数数字，credentialRequired 为实际 Boolean，参数/输入为明确 Map。无凭据采集可显式 false；有凭据任务核对账户状态和当前版本，MFA 续调保留原已答复挑战。 |
| Agent / Sandbox | runId / operationId 只接受各自 producer 的规范字符串；受理时核对任务业务引用，Sandbox 显式 reconcile=true 保留受控恢复语义。格式错误返回永久失败，在读取持久记录或调用 Provider 前拒绝。 |
| Report schedule | reportScheduleId / reportDefinitionId 为规范字符串，来源 App/租户从持久计划恢复；调度触发仍重新校验计划、执行身份和固定绑定。 |
| Data exchange | 导入/导出使用冻结 templateVersionId 等精确版本 ID 和摘要，并核对任务的 template-version 业务引用。导入 maxRows 是正 Integer；已完成批次的 succeeded/failed/skipped 必须为完整非负精确数字，不能缺失补零或截断，合法部分提交与重试继续跳过已提交批次。 |
| Notification | deliveryId 为显式规范字符串，不以 bizId 补缺；读取投递记录后验证任务与来源作用域。 |
| File parsing | pipeline 与 remote dispatch 共用当前类型化载荷；远程任务完整核对 receipt/source App/租户/代次，先校验后领取或授权。操作主体优先由可信持久 workspace 请求恢复，不接受另一 App 或冲突主体覆盖。 |
| Scheduled HTTP | profileId 为规范字符串，profile 来源 App/租户与持久任务一致；定时任务业务引用与 profile 引用语义独立，不能互相推断或强制相等。 |
