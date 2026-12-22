# 外部自动化多云云函数运维手册

版本：v0.5
日期：2026-08-25
范围：`external-automation` Python 云函数镜像（含 `ai.chat-completion` 实现）、文件解析远程阶段、Java 多云同步/异步调用配置、权重分流、回写、监控、回滚和故障处理。

## 核心原则

- 业务代码只选择受控逻辑函数；**运行时路由以 PostgreSQL 为事实源**（`managed_function_route` / `managed_function_route_target`），支持 `GLOBAL` 全局共享或 `APP` 级共享；`external.site-operation` 是通用站点自动化路由，使用全局共享，不按 App 区分。首期函数码包括 `external.site-operation`（外部站点自动化）与 `ai.chat-completion`（AI 结构化推理，挂在同一 Python runtime）。
- `saasforge.managed-function.logical-functions`（YAML/env）**仅冷启动 bootstrap**：库中尚无 `GLOBAL + functionCode` 路由时校验并灌库一次；**库中已有路由时，修改 env 并重启不会覆盖 DB**。
- 路由不绑定任务类型；同一个逻辑函数可以把相同任务按权重分流到不同厂商或不同版本。
- 同步和异步目标共用同一套路由配置：`transport + invocation-mode + weight + target`。
- `async_job` 是任务状态、进度、步骤和结果的事实源。
- 异步结果只通过既有 async-job 写回 API 更新，不新增独立回调 API、回调日志表或调用记录表。
- 函数镜像不保存业务凭证明文、请求体原文、完整外部响应、写回凭证或客户敏感数据。

## 厂商运行时入口

Python 函数容器暴露统一调用信封入口，由同一个 handler 处理：

| 场景 | 端口 | HTTP 入口 | 说明 |
|---|---:|---|---|
| 直接 HTTP 同步或异步 | `9000` | `POST /invoke` | `DIRECT_HTTP.endpoint` 必须配置完整调用 URL；请求体统一是 v1 调用信封。 |
| 阿里云 Function Compute | `9000` | `POST /invoke`、`POST /initialize` | 事件执行走 `/invoke`，初始化走 `/initialize`；Java SDK 调用 `InvokeFunction`。 |
| 腾讯云 SCF WebServer 事件函数 | `9000` | `POST /event-invoke` | 事件函数固定使用 `/event-invoke`；运行时会从腾讯云包装事件的 `body` 字段提取 v1 调用信封。 |
| 华为云 FunctionGraph 自定义镜像事件函数 | `8000` | `POST /invoke`、`POST /init` | 事件执行走 `/invoke`，初始化走 `/init`。 |

构建默认镜像，用于阿里云、腾讯云、直接 HTTP 和本地测试：

```bash
docker build --platform linux/amd64 \
  -t registry.example.invalid/saasforge/external-automation:20260715 \
  functions/external-automation
```

构建华为云镜像：

```bash
docker build --platform linux/amd64 \
  --build-arg FUNCTION_PORT=8000 \
  -t registry.example.invalid/saasforge/external-automation:huawei-20260715 \
  functions/external-automation
```

华为云部署还必须设置 `PORT=8000`。其他厂商保持 `PORT=9000`。

### AI Chat Completions 函数实现

`ai.chat-completion` 挂在现有 `functions/external-automation` 容器上，与 `external.site-operation`共用 `/invoke`，按 managed 信封的 `functionCode` 分发。不要新建独立镜像，也不要复用 `EXTERNAL_AUTOMATION_LLM_*`。

该函数只接受 `invocation-mode: SYNC`。模型密钥注入同一函数环境：`AI_FUNCTION_LLM_BASE_URL`、`AI_FUNCTION_LLM_API_KEY`，可选 `AI_FUNCTION_LLM_TIMEOUT_SECONDS`（默认 `50`）与 `AI_FUNCTION_ALLOWED_MODELS`。未配置这些变量时，站点自动化仍可运行；调用 `ai.chat-completion` 会返回 `FAILED` / `AI_FUNCTION_LLM_UNAVAILABLE`。

Java 侧切换顺序：

1. 发布 `ai.chat-completion` 路由，目标指向已有 EA 函数的 `/invoke`，用受控探测确认 SYNC 调用返回 `COMPLETED`。
2. 设置 `AI_PROTOCOL=managed-function` 并重启应用。REMOTE 路由不要在 Java 进程保留模型 API Key。
3. 回滚时改回 `AI_PROTOCOL=openai-compatible`，并恢复 Java 侧 `AI_OPENAI_COMPATIBLE_BASE_URL`、`AI_OPENAI_COMPATIBLE_PROVIDER_ID` 和精确注册修订。 [凭据切换手册](../../security/credential-upgrade.md#openai-兼容与自定义-http-ocr)

路由示例（含点号的 `functionCode` 必须写成括号键）：

```yaml
saasforge:
  managed-function:
    logical-functions:
      "[ai.chat-completion]":
        route-config-version: v20260820-01
        targets:
          - code: direct-http-sync
            transport: DIRECT_HTTP
            invocation-mode: SYNC
            enabled: true
            weight: 1
            endpoint: https://external-automation.example.invalid/invoke
            timeout: 60s
```

生产也可把 `transport` 换成 `ALIYUN_FC`、`TENCENT_SCF` 或 `HUAWEI_FUNCTIONGRAPH`，endpoint / 函数名与站点自动化同一镜像；`LOCAL` 仅用于本机/测试，且 Java 仍需 OpenAI 兼容凭证。input / output 契约见 [ai-chat-completion](./contracts/ai-chat-completion/input-v1.schema.json)。

## Java 后端配置

### 路由 DB 事实源与管理发布

| 项 | 说明 |
|---|---|
| 事实源 | PostgreSQL；每次路由选择实时读取当前有效路由，不再读 `ManagedFunctionProperties.logicalFunctions` |
| 冷启动 | `bootstrap-from-config=true`（默认）且库无同作用域的 `functionCode` 行时，从 YAML/env 导入一次 |
| 在线变更 | `PUT /api/v1/managed-functions/routes/{functionCode}` 整单发布或新建；需 `managed-function:route:publish` |
| 删除 | `DELETE /api/v1/managed-functions/routes/{functionCode}?expectedVersionNo=`；需 `managed-function:route:delete` |
| 查询 | `GET /api/v1/managed-functions/routes`、`GET /api/v1/managed-functions/routes/{functionCode}`；需 `managed-function:route:read` |
| 管理后台 | `admin-web` 菜单「受控函数路由」→ `/managed-function-routes`；列表 + 新建 + 编辑发布 + 删除 |
| 路由一致性 | 每次选择读取数据库中的有效路由；提交、删除与撤销按数据库事务可见性生效，无节点 TTL 或轮询水位 |

发布规则：库无该 `functionCode` 且 `expectedVersionNo=0` 时新建（初始 `versionNo=0`）；库已有时 `routeConfigVersion` 必须与库中不同（否则 409），并整单替换全部 targets；校验失败 400 且 DB 不变。Long 字段 JSON 用字符串。详细契约见 [当前契约参考](../../../backend/saasforge-modules/managed-function)。

管理后台权限：进入菜单需 `managed-function:route:read`；新建/编辑发布需 `managed-function:route:publish`；删除需 `managed-function:route:delete`。`SUPER_ADMIN` 按角色全量放行，无需单独赋权；上述权限点供非超管角色授权使用。

生产推荐：`.env.prod` 留空 `logical-functions`，首次部署靠 bootstrap SQL 或管理后台新建；日常灰度只调 API / 管理后台，无需改 env 或重启。

### 必需密钥

启用模块前必须配置：

| 配置 | 用途 |
|---|---|
| `EXTERNAL_AUTOMATION_ENCRYPTION_KEY` | 后端保存外部账号凭证和 MFA checkpoint 的静态 AES-GCM 密钥。 |
| `EXTERNAL_AUTOMATION_FUNCTION_TRANSPORT_ENCRYPTION_KEY` | 后端和函数之间保护短期租约中 secrets 凭据字段的传输密钥；租约 metadata 为明文并纳入 AAD。 |
| `EXTERNAL_AUTOMATION_LOGIN_FINGERPRINT_SECRET` | 外部登录 ID 指纹密钥。 |

两个 AES-GCM 密钥都必须是 Base64 编码 32 字节随机值，且不能相同。

异步目标还必须配置：

| 配置 | 用途 |
|---|---|
| `MANAGED_FUNCTION_WRITEBACK_BASE_URL` | 函数写回 async-job API 的后端基地址。 |
| `EXTERNAL_AUTOMATION_CALLBACK_TIMEOUT` | 任务进入 `WAITING_CALLBACK` 后允许等待的最长时间。 |
| `ASYNC_TASK_WRITEBACK_TOKEN_ACTIVE_KEY_ID` | 当前签发任务级写回 Token 的 key id。 |
| `saasforge.async-task.writeback-token.keys.<key-id>` | 至少 256 bit 的 Base64URL 密钥；通过 Secret 或配置中心注入。 |
| `ASYNC_TASK_WRITEBACK_TOKEN_TTL` | 写回 Token 有效期，必须覆盖函数最长执行和写回重试窗口。 |

### Bootstrap 路由示例（仅库空时生效）

以下 YAML 仅用于**首次灌库**或本地开发 bootstrap；库中已有同名 GLOBAL 路由时会被忽略。含点号的 `functionCode` 必须写成 `"[external.site-operation]"` 或 `"[ai.chat-completion]"`。

```yaml
saasforge:
  managed-function:
    bootstrap-from-config: true
    allow-insecure-http: false
    trusted-internal-hosts: []
    logical-functions:
      "[external.site-operation]":
        route-config-version: v20260715-01
        targets:
          - code: aliyun-hk-prod
            transport: ALIYUN_FC
            invocation-mode: ASYNC
            enabled: true
            weight: 90
            region: cn-hongkong
            function-name: saasforge-external-automation
            qualifier: prod
            timeout: 30s
          - code: tencent-hk-canary
            transport: TENCENT_SCF
            invocation-mode: ASYNC
            enabled: true
            weight: 10
            region: ap-hongkong
            function-name: saasforge-external-automation
            qualifier: prod
            timeout: 30s
```

本地最小 DIRECT_HTTP bootstrap 可放在忽略的 `.env.local` 的 `SPRING_APPLICATION_JSON` 中；见 [多环境变量配置](../../scope/environment-variables.md#受控逻辑函数managed-function)。

已删除的旧键 `saasforge.external-automation.logical-functions` 若存在任意非空子键，应用会启动失败。

配置要点：

- `weight` 不要求合计 100，只要求至少有一个启用且正权重目标。
- `route-config-version` 每次调整权重、目标、别名或厂商时递增，方便排查历史任务。
- `code` 一旦上线不要复用给不同厂商或不同语义目标。
- `HUAWEI_FUNCTIONGRAPH` 的 `function-name` 使用完整 FunctionGraph function URN，地域必须与 `region` 一致。
- `DIRECT_HTTP` 目标使用 `endpoint` 作为完整调用 URL，通常直接配置到函数运行时的 `/invoke`，Java 适配器不会再按模式追加路径。
- 厂商 SDK 凭证由部署环境提供为受控 Bean 或 Secret，不进入任务 payload、日志和 `.env.*.example`。

### 文件解析远程阶段

文件解析框架可以把耗时阶段放到 managed-function 执行。框架只负责通用阶段信封、文件短链、上传预留、异步等待、回调写回和继续同一个 async-job；行业专用识别规则仍由后续业务侧 `FileParseBusinessHandler` 或专用 processor 接入。

当前通用函数码：

| 函数码 | 用途 | 入口 |
|---|---|---|
| `file-parse.document-preprocess-v1` | 文档预处理、拆页、标准化中间件产物 | `PREPROCESS` 阶段 |
| `file-parse.document-extract-v1` | OCR / 文本抽取 / 结构化抽取前的通用提取 | `EXTRACT` 阶段 |

阶段是否走云函数不写死在代码里，由解析 profile 的 stage `policyCode` 和 `stageParameters.invocationMode` 控制：

- `managed-function-auto-v1`：按文件类型和阶段决策是否远程执行。
- `managed-function-only-v1`：强制远程执行。
- `stageParameters.invocationMode=SYNC`：Java 请求函数并在同一处理链路内等待结果，适合短耗时阶段。
- `stageParameters.invocationMode=ASYNC`：async-job 先进入 `WAITING_CALLBACK`，后续由调度器派发云函数并等待函数写回，适合 OCR、大文件预处理等长耗时阶段。

异步远程阶段的运行链路：

```text
async-job handler
  -> pipeline 准备远程阶段 receipt、输入文件短链元数据、输出 artifact 上传预留
  -> async-job 事务性进入 WAITING_CALLBACK
  -> 为该 receipt 提交内部 async-job file-parsing.remote-stage-dispatch
  -> async-task 按 triggerMode 触发该 dispatch job；重启、延迟和重试由通用 async-job due scanner 兜底
  -> FileParseStageDispatcher 构造短期 StageInvocation 并 ASYNC 调用 managed-function
  -> 函数上传输出 artifact，并通过 async-job writeback 写回 StageCompletion
  -> FileParseRemoteStageCompletionService 校验 invocation/stage/attempt/fileCode 及上传槽位
  -> finalize artifact，receipt 置 SUCCEEDED，同一个 async-job 继续后续阶段
```

同步远程阶段不会生成异步写回材料，Java 进程直接构造短期 `StageInvocation`、调用 `ManagedFunctionService.invoke(SYNC)`、校验 `StageCompletion`、finalize 输出 artifact，并把结果交回 pipeline。

文件解析异步派发不再单独注册业务扫描任务。receipt 创建时会在同一事务链路内提交一个内部 `file-parsing.remote-stage-dispatch` async-job；该任务继承原解析任务的 `tenant_id`、`source_app_id` 和 requester，payload 只保存 receipt、阶段、尝试次数等安全引用，不保存短链 URL、token 或授权 header。框架必须使用可信上下文中的 App，不能从请求体推断租户或 App：

```yaml
saasforge:
  file-parsing:
    enabled: true
    remote-dispatch:
      enabled: true
      trigger-mode: THREAD
      max-attempts: 3
      timeout: 5m
```

`file-parsing` 不直接声明 Spring `@Scheduled`，也不再依赖 scheduled-task 为每个业务 profile 配置扫描计划。需要定时兜底时，只保留 async-task 模块已有的通用 `async-job-due-job-scanner`，由它扫描到期的 async-job 并重新触发。该通用任务的触发记录会写入 `processedJobs`、等待输入超时、等待回调超时、运行中超时和实际执行任务数，便于定位每次调度处理了多少数据。多租户 / 多 App 隔离来自 async-job 行上的 `tenant_id` 与 `source_app_id`，不是部署 YAML 中的默认 scope。

AI 结构化抽取能力也走配置，不接受解析 payload 覆盖 prompt、模型或 useCase：

```yaml
saasforge:
  file-parsing:
    ai:
      structured-text-enabled: true
      structured-text-use-case-code: file-parse.structured-text-v1
      maximum-text-chars: 32000
```

实际 AI 执行上下文必须由业务应用提供 `FileParseAiExecutionContextResolver`，从可信安全上下文或任务上下文恢复主体，不能伪造 `SYSTEM` 用户。

## Python 函数配置

三个模板位于：

```text
functions/external-automation/config/env/.env.local.example
functions/external-automation/config/env/.env.test.example
functions/external-automation/config/env/.env.prod.example
```

异步模式关键变量：

| 变量 | 说明 |
|---|---|
| `EXTERNAL_AUTOMATION_ASYNC_ENABLED` | 必须设为 `true` 才处理事件式异步执行和写回。 |
| `EXTERNAL_AUTOMATION_RECEIPT_STORE` | receipt store 类型，默认 `redis`；本地单进程手工测试可显式设置 `inmemory`。 |
| `EXTERNAL_AUTOMATION_RECEIPT_REDIS_URL` | `RECEIPT_STORE=redis` 时用于同一事件去重、写回续传和防重复执行。 |
| `EXTERNAL_AUTOMATION_RECEIPT_TTL_SECONDS` | 可选覆盖，默认 `7200`；必须覆盖执行租约与所有写回重试。 |
| `EXTERNAL_AUTOMATION_RECEIPT_IN_PROGRESS_LEASE_SECONDS` | 可选覆盖，默认 `300`；单实例执行中的短租约。 |
| `EXTERNAL_AUTOMATION_WRITEBACK_CONNECT_TIMEOUT_SECONDS` | 可选覆盖，默认 `2`；写回连接超时。 |
| `EXTERNAL_AUTOMATION_WRITEBACK_TOTAL_TIMEOUT_SECONDS` | 可选覆盖，默认 `5`；单次写回总超时。 |
| `EXTERNAL_AUTOMATION_WRITEBACK_MAX_RETRIES` | 可选覆盖，默认 `2`；写回重试次数。 |

`EXTERNAL_AUTOMATION_REPLAY_REDIS_ENABLED` 和 `EXTERNAL_AUTOMATION_REPLAY_REDIS_URL` 用于同步执行请求中的 nonce 防重放；生产异步事件去重使用 receipt Redis，不要用进程内缓存替代。`RECEIPT_STORE=inmemory` 仅用于本地单进程手工测试，函数重启或多实例会丢失幂等状态。

Python 函数运行时支持 no-writeback 的 ASYNC 信封，主要用于本地手工测试或只依赖厂商日志排查的场景：信封不带 `writeback` 时，函数执行后直接向调用方返回 `COMPLETED_NO_WRITEBACK` 或 `FAILED_NO_WRITEBACK`，不会调用后端 async-job API。Java 后端发起真实 ASYNC 任务时仍强制要求 writeback 配置，避免任务没有状态回写路径。

`/invoke` 是标准 HTTP 入口，HTTP body 必须直接是 SaaSForge v1 调用信封。`/event-invoke` 是厂商事件入口，会先通过 vendor event extractor 解包：如果收到腾讯云 SCF 形态的事件对象，运行时读取顶层 `body` 字段作为真实调用信封，并合并顶层 `headers` 中的 `x-scf-request-id` 作为 `runtimeRequestId`；直接提交时仍必须符合当前托管调用信封。后续新增阿里云或华为云特殊事件形态时，只扩展 extractor，不让业务 handler 直接感知厂商包装。

## HTTP 安全策略

默认只允许 HTTPS。

如本地调试或私网环境必须使用 HTTP：

1. 后端显式设置 `EXTERNAL_AUTOMATION_ALLOW_INSECURE_HTTP=true`。
2. 目标域名必须解析到 loopback 或 RFC1918 私网地址，或被加入可信内网主机配置。
3. 生产环境中，HTTP 目标必须全部解析到私网地址；公网 HTTP 会被启动校验拒绝。
4. 直接 HTTP 目标必须在内网、VPC、专线或受控网关后，不允许公开暴露到互联网。

## 部署顺序

1. 生成或轮换后端静态凭证密钥、函数 secrets 传输密钥和 async-job 写回 Token 密钥。
2. 构建并推送 Python 函数镜像；华为云使用 `FUNCTION_PORT=8000` 单独构建。
3. 在目标云厂商创建或更新函数，注入 Python 函数环境变量。
4. 启用函数日志、错误告警、超时告警和冷启动/启动失败告警。
5. 在后端注入厂商 SDK 客户端凭证、async-job 写回 Token key；路由通过 DB bootstrap 或管理 API 发布（不必再维护巨型 `SPRING_APPLICATION_JSON`）。
6. 先将新目标设为 `enabled=false` 或 `weight=0`，通过管理 API 发布并递增 `route-config-version`。
7. 用受控测试任务验证同步目标返回或异步目标进入 `WAITING_CALLBACK` 并成功写回。
8. 小流量开启权重，例如 `1` 或 `5`，观察后再逐步提升。

## 权重灰度

推荐节奏：

| 阶段 | 权重 | 观察点 |
|---|---:|---|
| Shadow/预热 | `0` | 只验证配置、启动、手工探测和函数健康。 |
| 首次灰度 | `1` 到 `5` | 观察受理成功率、`ACCEPTANCE_UNKNOWN`、写回成功率和平均耗时。 |
| 扩大灰度 | `10` 到 `30` | 对比各厂商错误率、超时率、费用和冷启动。 |
| 稳定运行 | 按容量和成本配置 | 固定 `route-config-version`，只在变更窗口调整。 |

路由使用 `functionCode + invocationCode` 的稳定哈希。一次任务 attempt 的提交证据会保存到 `async_job.steps_payload`，故障重试不会在不明确受理后自动漂移到另一个厂商。

## 监控指标和日志

后端重点看：

- `async_job.status = WAITING_CALLBACK` 的数量和最长等待时间。
- `prepare-cloud-function-*` 与 `submit-cloud-function-*` 步骤中的 `targetCode`、`transport`、`submissionState`、`providerRequestId`。
- `ACCEPTED`、`ACCEPTANCE_UNKNOWN`、`REJECTED`、`COMPLETED` 的比例。
- `CALLBACK_NOT_READY`、`CONFLICT`、`GONE`、`UNAUTHORIZED` 等写回响应。
- `TIMEOUT` 任务数量和业务结果处理失败数量。

Python 函数重点看：

- `function_started` 中的 `port`、`async_enabled`、`replay_redis_enabled`。
- HTTP 入口路径、状态码、耗时和异常类型。
- receipt claim 结果：首次执行、重复事件、写回待重试。
- 写回重试次数、最终成功或重试耗尽。

日志禁止记录凭证、Cookie、Token、写回凭证、请求体原文、响应体原文、验证码图片或文本、证件和银行信息。

## 回写和幂等

异步函数只调用既有 async-job API：

- `PATCH /api/v1/async-jobs/{jobId}/progress`
- `PUT /api/v1/async-jobs/{jobId}/steps/{stepName}/result`
- `PUT /api/v1/async-jobs/{jobId}/result`

写回 Token 绑定 `tenantId + jobId + attempt + invocationCode + allowedOperations + expiresAt`，不能用于查询任务、创建任务或调用任何业务状态接口。

进度和步骤结果由函数端的 invocation progress reporter 封装，当前默认上报：

- `operation_started`
- `operation_completed`
- `writeback_started`
- `writeback_completed`

这些步骤上报是 best-effort：失败或超过默认 0.5 秒上限只记录函数日志，不改变主执行结果，也不阻断最终结果写回。最终 `PUT /result` 仍按严格写回处理，临时失败会重试，重试耗尽后保留 receipt 的 `WRITEBACK_PENDING` 状态等待云厂商重投；401、409、410 等终态拒绝会记录日志并把 receipt 标记完成，避免无限重复执行外部动作。

重复结果写回以 canonical digest 做幂等判断：

- 相同 digest：视为同一次结果重试，安全返回成功。
- 不同 digest：返回冲突，由任务和日志排查。
- 任务已超时或已终结：返回不可再写，由函数记录迟到写回。

`WRITE_SUBMIT` 类型 operation 不能依赖通用 receipt 实现绝对恰好一次。如果外部站点提交动作已经发生，但函数在保存 receipt 前崩溃，云厂商重试可能再次执行该外部动作。因此所有外部写操作必须满足至少一项：

- 使用外部系统支持的幂等键，幂等键由 SaaSForge 任务和 attempt 派生。
- 在写入前查询外部系统是否已有同一业务引用。
- 支持补偿或人工复核流程。

读取类 operation 可以依赖 receipt 减少重复执行，但也应保证重复读取不会改变外部状态。

## 超时和对账

当任务在 `WAITING_CALLBACK` 超过 `EXTERNAL_AUTOMATION_CALLBACK_TIMEOUT`：

1. Scheduler 将任务推进为 `TIMEOUT`。
2. 后续迟到写回不会重开任务，只记录为不可再写。
3. 运维按 `submit-cloud-function-*` 步骤中的厂商、函数名、版本和 `providerRequestId` 到厂商控制台排查。
4. 如果外部动作可能已经成功，交由业务应用服务或人工复核读取外部事实，再决定是否补录业务结果。

`ACCEPTANCE_UNKNOWN` 不自动跨厂商重提。它表示请求可能已经发送或厂商受理结果不确定，自动切换可能造成重复外部副作用。

## 回滚

### 日常路由回滚（推荐）

1. 通过管理 API `PUT` 将异常目标 `enabled=false` 或 `weight=0`，递增 `routeConfigVersion`。
2. 提交成功后，各实例的下一次路由选择直接读取数据库中的新路由；已有任务仍按其持久化的执行绑定处理。
3. 保留函数、别名和写回密钥直到所有旧 `WAITING_CALLBACK` 任务完成或超时。
4. 不删除旧函数版本和镜像摘要，避免厂商仍在重投递旧事件。
5. 观察没有旧目标写回后，再清理旧密钥、旧别名和镜像。

### 紧急回滚（DB 路由损坏或误发布）

1. **止血**：管理 API 发布 `weight=0` / `enabled=false`，或禁用新流量目标；保留 async-job 写回 Token key，避免已执行成功的函数无法写回。
2. **从 bootstrap 恢复**（仅限紧急、需变更窗口）：
   - 确认 `bootstrap-from-config=true`。
   - 通过所属路由应用服务按可信 App/GLOBAL scope 删除误发布路由，在同一事务显式清理 targets 与 route；禁止只删父行并期待数据库级联。没有可用受控删除入口时先使用正常路由更新停用目标，不直接写库绕过归属与生命周期检查。
   - 在 env/YAML 中准备正确的 `logical-functions` bootstrap 片段。
   - 滚动重启；库空路径会重新 bootstrap 灌库。
3. **禁止**指望「改 env 并重启」覆盖已有 DB 路由——bootstrap **不会**覆盖库中已有行。
4. 对疑似 `WRITE_SUBMIT` 任务进入人工复核，不批量自动重试。

如必须立即止血且无法等待 API：

- 禁用新流量目标权重。
- 保留 async-job 写回 Token key，避免已执行成功的函数无法写回。
- 对疑似 `WRITE_SUBMIT` 任务进入人工复核，不批量自动重试。

## 故障处理速查

| 现象 | 优先检查 |
|---|---|
| 路由变更未生效 | 检查变更是否提交、实际连接的数据库/App、GLOBAL 优先规则以及已有任务的持久化绑定 |
| 改 env 重启后路由未变 | 预期行为：bootstrap 不覆盖已有 DB 行；应使用管理 API 发布 |
| 后端启动失败：缺少 invocation client | 已配置的 transport 是否有对应厂商 SDK client Bean。 |
| 后端启动失败：HTTP endpoint 被拒绝 | `saasforge.managed-function.allow-insecure-http`、DNS 解析、生产环境是否公网 HTTP。 |
| 异步目标启动失败 | `saasforge.managed-function.writeback.base-url`、active writeback key、key map 是否齐全。 |
| 阿里云不受理或返回非 202 | `x-fc-invocation-type` 是否为 `Async`，函数名、版本/别名和权限是否正确。 |
| 腾讯云同步等待过长 | 目标是否误配置为 `RequestResponse`；异步应使用 `Event`。 |
| 华为云函数没有收到事件 | 镜像是否使用 `PORT=8000`，入口是否为 `/invoke`。 |
| 函数重复执行 | receipt Redis 是否共享、TTL 是否足够、key prefix 是否按环境隔离。 |
| 写回 401/403 | 写回 Token key、过期时间、时钟偏差和 allowed operations。 |
| 写回冲突 | 同一任务 attempt 是否产生了不同结果 digest；检查重复外部副作用。 |
| 大量任务超时 | 函数执行超时、厂商队列积压、写回网络或后端 API 可达性。 |

## 官方参考

- 阿里云 InvokeFunction API：<https://help.aliyun.com/zh/functioncompute/fc/developer-reference/api-fc-2023-03-30-invokefunction>
- 阿里云自定义容器函数：<https://help.aliyun.com/en/functioncompute/fc/create-a-custom-container-function-in-a-container-runtime>
- 腾讯云 SCF WebServer 镜像函数：<https://intl.cloud.tencent.com/zh/document/product/583/41076>
- 腾讯云 Invoke API：<https://cloud.tencent.com/document/product/583/17243>
- 华为云 FunctionGraph 自定义镜像事件函数：<https://support.huaweicloud.com/intl/en-us/qs-functiongraph/functiongraph_04_0104.html>
- 华为云 AsyncInvokeFunction API：<https://support.huaweicloud.com/api-functiongraph/functiongraph_06_0126.html>

### 调用准入与本地异步完成

普通调用先按请求的 `invocationMode` 筛选路由目标，再进行权重选版；绑定调用固定使用已绑定目标并核对相同的模式约束，当前绑定入口只支持 SYNC。输入和成功输出统一按协议 JSON 的实际 UTF-8 字节校验大小，包含转义、Unicode 和远程 ASYNC 直接返回 COMPLETED 的结果；计数流在序列化超限时停止，不用 Map 的字符串表示估算。

LOCAL ASYNC 先由 async-task 的 `AsyncJobLocalExecutionUseCase` 从持久任务捕获 App、租户、attempt、invocationCode 和超时租约；任务必须处于 RUNNING 且具有当前轮次的准备/提交证据。完成时重新核对同一身份，只接受当前 RUNNING / WAITING_CALLBACK 任务，拒绝取消、过期、终态、旧 attempt 和已更换的租约。本地执行适配器只负责排程和结果校验，不直接写任务仓储。

路由以持久化 Repository 为权威。缺少数据库仓储或显式提供的 Repository 时装配失败；生产不会自动启用内存路由仓储，内存实现只存在于 managed-function 的测试源码。

已在调用前持久化 prepare 证据的编排方使用 `ManagedFunctionService.invokeSelected(command, expectedTarget)`，当前 App 的目标必须与已选快照完全一致且仍可用，仍校验函数模式、transport 和输入输出。匹配后精确执行，不按缩小后的模式候选重新加权；配置变化在网络调用前返回 `TARGET_CHANGED`。普通未受理调用继续按请求模式选路。
