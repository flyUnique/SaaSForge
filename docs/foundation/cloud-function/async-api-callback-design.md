# 云函数异步任务调用与任务回写设计

版本：v0.5
日期：2026-07-15
范围：云函数 API 调用、现有异步任务复用、进度回写、结果回写、步骤结果回写、业务结果接入和安全边界

## 背景

平台通过云函数执行耗时或临时自动化任务，例如外部目录查询、OCR、PDF 生成、表格填充、文件转换和临时批处理。

项目当前已经有 `async-task` 基础框架，负责：

- 创建和持久化 `async_job`。
- 记录任务状态、重试、进度、结果摘要和多步骤结果。
- 暴露后台任务查询、进度更新和结果更新接口。
- 通过 Handler、Worker、Scheduler、锁和触发器执行任务。

本方案按“方案一”收敛：不新增独立云函数回调体系，不新增 `cloud_function_invocation` 或 `cloud_function_callback_log` 表，不新增 `/system-api/cloud-functions/callbacks/**`。云函数调用和回写都复用现有异步任务模型，云函数只通过异步任务暴露的受控接口更新进度、结果和步骤结果。

阿里云、腾讯云和华为云的同步/异步统一调用、加权分流、`WAITING_CALLBACK`、任务级写回认证和 Python 多入口设计，以 [当前契约参考](./multi-cloud-operations.md) 与 [外部自动化多云云函数运维手册](./multi-cloud-operations.md) 为准。

## 设计目标

必须满足：

- 前端、小程序和后台不直接等待耗时云函数执行完成。
- 所有云函数调用都先创建 `async_job`，`async_job` 是任务状态事实源。
- 云函数输出通过异步任务进度、任务结果和步骤结果接口回写。
- 支持按步骤更新 `steps_payload`，用于展示云函数执行阶段、外部任务号、步骤产物和失败原因。
- 云函数回写接口不直接推进业务聚合和工作流节点状态。
- 业务模块只通过业务应用服务读取任务结果或监听任务完成后的业务事件，再决定是否写业务事实表。
- 任务 payload、result payload 和 step result payload 只保存结果摘要或引用，不保存敏感原文、文件内容或大型外部响应。
- 回写请求必须有可信认证、租户边界、权限控制和原生任务/执行来源事实；中央审计当前不默认接入，后续按[明确用例](../audit/integration-design.md)设计。

暂不实现：

- 独立开放平台或 `/open-api/**`。
- 独立云函数调用记录表。
- 独立云函数回调日志表。
- 允许前端传任意 URL、任意函数名或任意 payload 直接执行。
- 让云函数或回写接口成为业务状态机。

## 外部站点自动化的受控函数路径

`external-automation` 是本方案的一个通用基础框架实例：Java Handler 通过 HTTPS 将仅当前调用所需的最小请求同步发送给 Python 3.12 云函数，函数先以 HMAC-SHA-256 校验时间戳、nonce 和请求字节，再校验 nonce 一次性消费。请求携带与任务、账号和凭证版本绑定的一分钟凭据租约：metadata 以普通 JSON 保存并纳入 AAD，secrets 中的凭据、OTP 和认证检查点使用 AES-GCM。Mock 站点适配器用于验证签名、浏览器运行时、MFA 暂停和结果映射；真实站点由业务模块提供适配器并独立验收。

函数环境必须提供 `EXTERNAL_AUTOMATION_REPLAY_REDIS_URL`。函数以 Redis `SET key value NX EX` 原子消费 nonce，并将 TTL 设置为租约剩余有效期；不得用进程内缓存替代该共享存储，否则多实例、冷启动或重启后会允许重放。

```mermaid
sequenceDiagram
  participant W as AsyncJobWorker
  participant H as ExternalAccountVerifyJobHandler
  participant F as Python Function
  participant C as Customer Portal/Miniapp

  W->>H: external-account-verify
  H->>F: HTTPS + timestamp/HMAC
  alt MFA required
    F-->>H: MFA_REQUIRED + short checkpoint
    H-->>W: WAITING_INPUT
    C->>C: 客户输入本人手机验证码并确认
    C->>W: tenant-scoped resume
    W->>H: resume job
  else CAPTCHA required
    F-->>H: CAPTCHA_REQUIRED
    H-->>W: MANUAL_REQUIRED (terminal)
  else verified
    F-->>H: VERIFIED
    H-->>W: SUCCEEDED
  end
```

额外约束：

- 函数请求中的凭证和 MFA 代码只存在于函数解密后的进程内存，不写日志、响应、任务 payload 或镜像层；HTTP 传输体包含明文租约 metadata、加密 secrets 和 nonce；普通任务信息及结果回执直接使用 JSON。
- 函数响应只返回受限 outcome 和脱敏摘要。平台将短期 MFA 检查点加密后保存，客户 API 永不返回密文。
- `CAPTCHA_REQUIRED` 一律转 `MANUAL_REQUIRED`。不能使用大模型、OCR 或重试来生成、尝试或提交 CAPTCHA 答案。
- 函数没有业务数据库权限，也不直接推进业务聚合、工作流或外部写操作状态。

## 总体方案

推荐采用“业务服务创建异步任务，Worker 调用云函数，云函数通过 async-task API 回写”的模式。

```mermaid
flowchart LR
  Biz["业务应用服务 / Listener"] --> Submit["AsyncJobService.submit"]
  Submit --> Job[("async_job")]
  Job --> Worker["AsyncJobWorker"]
  Worker --> Handler["CloudFunctionJobHandler"]
  Handler --> Client["CloudFunctionClient"]
  Client --> CF["云函数 API"]

  CF --> Progress["PATCH /api/v1/async-jobs/{jobId}/progress"]
  CF --> Step["PUT /api/v1/async-jobs/{jobId}/steps/{stepName}/result"]
  CF --> Result["PUT /api/v1/async-jobs/{jobId}/result"]

  Progress --> Job
  Step --> Job
  Result --> Job

  Job --> BizResult["业务应用服务读取结果 / 监听任务事件"]
  BizResult --> BizTable[("业务表 / 文件资产 / 工作流引用")]
```

核心原则：

- `async_job` 是任务生命周期、进度、步骤和结果的唯一任务事实源。
- 云函数不获得业务表写权限，只能写回当前任务的进度、步骤结果和任务结果摘要。
- Handler 仍由业务模块或后续轻量集成适配器实现，但 Handler 只负责调用云函数和整理任务结果，不直接改业务状态。
- 任务结果被业务模块应用服务消费后，业务模块自己校验状态、权限白名单和幂等条件，再写业务事实表。

## 模块边界

本方案优先不新增 `integration` 模块。云函数调用适配可以先放在实际业务模块的 `adapter` 或后续统一的轻量基础适配包中。

建议边界：

```text
业务模块
  application/
    service/     创建 async_job，消费任务结果，推进业务状态
  adapter/
    cloudfunction/  具体云函数 HTTP 客户端和请求响应转换
    messaging/       需要时监听异步任务完成事件

async-task
  core/          任务生命周期、进度、结果、步骤结果
  adapter/web    查询、进度更新、结果更新、步骤结果更新 API
  adapter/persistence  async_job 持久化
```

约束：

- 基础框架 `async-task` 不写任何具体云函数或业务规则。
- 业务模块可以定义自己的 `AsyncJobHandler`，Handler 调用云函数客户端。
- 云函数客户端只把外部响应转成任务摘要、步骤摘要或文件引用。
- 回写接口只更新 `async_job`，不写业务表。

## 异步任务 API

复用并扩展异步任务 API：

| 接口 | 用途 | 说明 |
|---|---|---|
| `GET /api/v1/async-jobs/{jobId}` | 查询任务详情 | 返回进度、结果和 `steps` |
| `PATCH /api/v1/async-jobs/{jobId}/progress` | 更新当前进度 | 写 `progressPercent` 和 `progressDescription` |
| `PUT /api/v1/async-jobs/{jobId}/result` | 回写任务结果摘要 | 写 `resultPayload` |
| `PUT /api/v1/async-jobs/{jobId}/steps/{stepName}/result` | 回写指定步骤结果 | 按 `stepName` upsert `steps_payload` 中的步骤结果 |

### 更新进度

```http
PATCH /api/v1/async-jobs/9001/progress
Content-Type: application/json
```

```json
{
  "progressPercent": 45,
  "progressDescription": "calling cloud function"
}
```

规则：

- `progressPercent` 必须在 0 到 100。
- `progressDescription` 不能为空。
- 只表示任务进度，不表示业务状态。

### 回写任务结果

```http
PUT /api/v1/async-jobs/9001/result
Content-Type: application/json
```

```json
{
  "resultPayload": {
    "fileCode": "file-202607090001",
    "externalTaskId": "cf-task-1",
    "summary": "3 matches found"
  }
}
```

规则：

- `resultPayload` 不能为空。
- 只保存结果摘要和引用，例如 `fileCode`、`objectKey`、外部任务号、统计数量。
- 不保存证件原文、文件内容、大型原始响应、完整 OCR JSON 或银行账号。

### 回写步骤结果

新增通用接口：

```http
PUT /api/v1/async-jobs/9001/steps/invoke-cloud-function/result
Content-Type: application/json
```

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

失败步骤示例：

```json
{
  "status": "FAILED",
  "resultPayload": {},
  "errorMessage": "cloud function rejected payload"
}
```

规则：

- `stepName` 使用稳定英文编码，例如 `prepare-payload`、`invoke-cloud-function`、`store-result-file`。
- `status` 使用 `AsyncJobStepStatus`，当前为 `SUCCEEDED` 或 `FAILED`。
- `resultPayload` 不能为空；失败时使用 `{}`。
- 同一 `jobId + stepName` 重复回写时采用 upsert，后一次覆盖同名步骤结果。
- 步骤结果只用于任务详情展示和排障，不推进业务状态。

## 云函数调用流程

### 同步云函数

```mermaid
sequenceDiagram
  participant B as 业务应用服务
  participant A as AsyncJobService
  participant W as AsyncJobWorker
  participant H as CloudFunctionJobHandler
  participant F as 云函数
  participant P as AsyncJobProgressService

  B->>A: submit(jobType, bizRef, payload)
  A-->>B: jobId
  W->>H: handle(job)
  H->>P: updateStepResult(prepare-payload)
  H->>P: updateProgress(30, calling cloud function)
  H->>F: HTTP request
  F-->>H: result
  H->>P: updateStepResult(invoke-cloud-function)
  H->>P: updateResultPayload(summary/ref)
  H-->>W: AsyncJobResult.success(summary/ref)
```

规则：

- 云函数能在本地超时时间内返回时，Handler 直接等待结果。
- Worker 最终仍负责把任务标记为 `SUCCEEDED` 或 `FAILED`。
- Handler 可在执行过程中多次调用进度和步骤结果服务。

### 异步云函数

如果云函数自身是异步接口，仍不新增独立回调模型。推荐两种实现，按任务耗时和云函数能力选择。

#### 方式 A：Handler 提交后轮询或等待

```mermaid
sequenceDiagram
  participant H as CloudFunctionJobHandler
  participant F as 云函数
  participant P as AsyncJobProgressService

  H->>F: submit async cloud function
  F-->>H: accepted(externalTaskId)
  H->>P: updateStepResult(submit-cloud-function)
  loop until final or timeout
    H->>F: query externalTaskId
    F-->>H: running/progress/result
    H->>P: updateProgress(...)
  end
  H->>P: updateResultPayload(summary/ref)
  H-->>H: return AsyncJobResult.success/failure
```

适用：

- 云函数提供查询接口。
- 单次任务耗时可接受本地 Worker 等待或短轮询。
- 任务量不大，暂不需要释放 Worker 线程。

#### 方式 B：云函数主动调用 async-task 回写接口

```mermaid
sequenceDiagram
  participant H as CloudFunctionJobHandler
  participant F as 云函数
  participant A as Async-task API

  H->>F: submit async cloud function with jobId and writeback endpoints
  F-->>H: accepted(externalTaskId)
  F->>A: PATCH progress
  F->>A: PUT step result
  F->>A: PUT result
```

适用：

- 云函数支持配置回调 URL 或执行完成后主动调用平台 API。
- 云函数调用方是受控内部自动化环境。
- 只需要回写任务进度和结果摘要。

约束：

- async-task Web 层不直接写业务表；多云异步结果由按 `jobType` 注册的结果 Handler 调用业务应用服务处理，再推进任务状态。
- 多云异步目标新增 `WAITING_CALLBACK`。厂商受理后 Worker 释放，函数通过现有 async-task 回写 API 提交结果，由按 `jobType` 注册的结果 Handler 推进任务终态。
- 受理不明确时不自动重提或切换厂商；任务保持 `WAITING_CALLBACK`，直到结果写回或任务超时。
- 云函数写回仍只使用现有三个 async-job API：进度、步骤结果、任务结果。不要新增独立云函数回调 API 或独立调用记录表。
- 外部自动化路由由 `logicalFunctionCode + invocationCode` 和受控权重配置决定，不由任务类型直接绑定厂商或 URL。
- `WRITE_SUBMIT` 等外部写操作必须使用外部幂等键、查询确认或补偿/人工复核；通用 receipt 只能降低重复执行概率，不能在进程崩溃边界保证绝对恰好一次。

## 回写认证与权限

云函数回写复用现有 async-task API，但必须收窄认证范围。

推荐策略：

- 多云异步调用使用绑定 `tenantId + jobId + attempt + invocationCode + allowedOperations + expiresAt` 的任务级写回 Token，具体以 [当前契约参考](./multi-cloud-operations.md) 为准。
- 任务级 Token 只能访问当前任务被授权的进度、步骤和结果回写操作，不授予查询、创建任务或业务聚合、工作流、文件等资源权限。
- 仍使用专用系统账号或受限 API Key 的旧调用方必须绑定可信租户并执行现有 RBAC；普通回写请求不能覆盖租户。
- 云函数请求体中的 `tenantId`、`userId`、`customerId`、`channelId`、`supplierId` 不能作为授权依据。
- 回写操作必须按当前可信租户过滤任务，任务不存在或跨租户不可见统一返回 `NOT_FOUND`。

建议权限点：

```text
async-task:job:read
async-task:job:update-progress
async-task:job:update-result
async-task:job:update-step-result
```

任务级写回 Token 不是通用用户认证或开放 API 凭证，只能映射为当前任务、当前 attempt 的写回能力。

## 云函数请求参数

Handler 调云函数时，建议只传最小必要上下文：

```json
{
  "jobId": "9001",
  "bizType": "catalog_lookup",
  "bizId": "catalog-query-1",
  "traceId": "trace-1",
  "payload": {
    "keyword": "SAMPLE",
    "language": "en"
  },
  "writeback": {
    "progressUrl": "https://api.example.com/api/v1/async-jobs/9001/progress",
    "resultUrl": "https://api.example.com/api/v1/async-jobs/9001/result",
    "stepResultUrlTemplate": "https://api.example.com/api/v1/async-jobs/9001/steps/{stepName}/result"
  }
}
```

规则：

- `jobId` 对外 JSON 按字符串传递。
- `bizId` 是业务引用字符串，不要求是内部主键。
- 不传租户敏感判断依据；租户由回写凭证或服务端上下文决定。
- 不传文件内容；文件输入使用 `fileCode`、`objectKey` 或业务引用。
- 不把密钥、Token、证件原文、银行账号放入 payload。

## 结果消费

云函数回写到 `async_job` 后，业务结果仍必须由业务模块应用服务消费。

推荐流程：

1. 业务服务创建 `async_job`，记录 `biz_type + biz_id`。
2. 云函数或 Handler 更新进度、步骤和结果摘要。
3. Worker 完成任务后，任务 Hook 或业务 Listener 收到任务完成事实。
4. 业务模块按 `biz_type + biz_id` 查询任务 `resultPayload` 和必要步骤结果。
5. 业务模块校验当前业务状态、幂等条件和数据归属。
6. 业务模块写业务结果表、绑定文件资产或推进工作流节点。

禁止：

- 云函数直接调用业务聚合或工作流节点状态推进接口。
- 异步任务回写接口直接修改业务表。
- 把业务主数据、表单事实数据或敏感原文塞进 `resultPayload` 或 `steps_payload`。

## 错误处理

| 阶段 | 失败 | 处理 |
|---|---|---|
| 创建任务 | 幂等冲突 | 返回已有任务或稳定业务错误 |
| 调用云函数 | 网络失败、5xx | Handler 抛出异常，任务进入重试 |
| 调用云函数 | 4xx 参数错误 | Handler 返回失败，记录步骤失败 |
| 云函数回写进度 | 任务不存在或跨租户 | 返回 `NOT_FOUND`，云函数侧记录失败 |
| 云函数回写步骤 | 同名步骤重复 | upsert 覆盖同名步骤 |
| 云函数回写结果 | payload 不合法 | 返回 `BAD_REQUEST` |
| 业务结果消费 | 业务状态不满足 | 业务服务拒绝并记录可人工处理结果 |

任务重试时，Handler 必须先检查业务结果或任务结果是否已经存在，避免云函数重复执行导致重复产物。

## 典型场景

### 外部目录查询

1. 接入方创建查询记录。
2. 业务服务提交 `catalog_lookup` 异步任务，`biz_type = catalog_lookup`。
3. Worker 调用云函数。
4. Handler 或云函数回写：
   - `prepare-payload` 步骤。
   - `invoke-cloud-function` 步骤，保存外部任务号或请求号。
   - 当前进度。
   - 查询摘要和结果文件引用。
5. Worker 完成任务。
6. 接入方读取结果，由自身应用服务保存查询结果及复核状态。
7. 如需发布，由接入方按自身权限和状态规则执行。

### PDF 表格生成

1. 业务服务提交 `document_artifact_generate` 异步任务。
2. Handler 调用 PDF 云函数。
3. 步骤结果记录 `render-template`、`generate-pdf`、`store-file`。
4. `resultPayload` 保存 `fileCode`、模板版本、页数和生成时间。
5. 文件模块负责下载、预览和替换，保留登录、App/租户隔离、业务绑定及生命周期保护；业务操作权限由所属业务服务校验。
6. 工作流节点只记录交付物业务引用，不保存 PDF 内容。

### 临时批处理任务

1. 后台用户触发受控异步任务。
2. Handler 调用云函数执行临时批处理。
3. 云函数按步骤回写统计信息和失败摘要。
4. 最终 `resultPayload` 保存统计摘要和结果文件引用。
5. 如需修复业务表，必须由专门业务服务读取结果后执行，不能让临时函数直接回写核心表。

## 接入步骤

1. 接入方注册任务 Handler，明确同步返回、轮询或主动回写的完成方式。
2. 复用现有进度、步骤及最终结果回写 API，按可信任务身份与授权绑定更新；步骤以 `jobId + stepName` 定位 `steps_payload`。
3. 配置实际函数 Provider、凭据和回写权限，并验证重复、乱序、失败及超时处理。
4. 业务结果由所属应用服务消费，框架只提供执行、回写、文件和授权机制。

## 质量门禁

后端实现至少运行：

```bash
JAVA_HOME=$(/usr/libexec/java_home -v 21) mvn -f backend/pom.xml test
git diff --check
```

涉及基础框架、公共模块或应用入口时运行：

```bash
JAVA_HOME=$(/usr/libexec/java_home -v 21) mvn -f backend/pom.xml clean test
```

测试必须覆盖：

- 进度更新成功和参数非法。
- 结果回写成功和参数非法。
- 步骤结果新增。
- 同名步骤结果覆盖。
- 跨租户任务不可见。
- 云函数任务 Handler 幂等执行。
- 业务模块消费任务结果时的幂等保护。

## 关键约束总结

- 复用现有异步任务，不建设独立云函数回调表和回调入口。
- `async_job` 是任务进度、结果和步骤结果事实源。
- 云函数只写异步任务回写接口，不写业务状态接口。
- 步骤结果进入 `steps_payload`，任务结果摘要进入 `result_payload`。
- 业务状态推进必须回到业务应用服务。
- 敏感数据默认不进入任务 payload、result payload、steps payload、普通日志和前端全局状态。
- 多云运行、灰度和回滚按 [外部自动化多云云函数运维手册](./multi-cloud-operations.md) 执行。
