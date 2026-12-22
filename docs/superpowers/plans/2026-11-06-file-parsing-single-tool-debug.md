# 文件解析单工具在线调试 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** 在工具目录完成独立单工具调试的文件/JSON 输入、参数、真实执行、输出和错误闭环。

**Architecture:** 独立技术 Session/Run/Artifact 与真实 AsyncJob、File 和原生能力协作；新增的调试工具精确版本通过独立可信端口执行，不伪造生产或 Golden 身份。前端复用目录、Schema 编辑器和标准传输，原型采用明确 fixture 适配器。

**Tech Stack:** Java 21、Spring Boot 4、PostgreSQL/Flyway、MyBatis/JDBC、React/TypeScript strict、Ant Design 5、Vitest。

**Spec:** [已批准设计](../specs/2026-11-06-file-parsing-single-tool-debug-design.md)

## Global Constraints

- 当前 17 个内置工具代码均纳入适配与验收范围。
- 不伪造生产 request、unit、artifact、Golden Case 或评估目标；需要协议变化时增加明确新精确版本。
- 所有入口只允许 SYS_USER/Bearer；新增 execute/read 权限；仅请求者本人可访问。
- 所有 Repository 显式带 tenant/sourceApp/requestedBy；未知 SYSTEM 主体 ID 为空并有真实执行引用。
- 追加 migration、零物理外键、ASSIGN_ID、Long JSON 字符串、输出/输入无损数值、固定预算和 deadline。
- UNKNOWN 不自动重发；派发、返回、接受各有持久事实；外部调用在事务外。
- 先可运行原型，接着实现，无需再次确认已授权范围；不推送、合并、部署或重启已有服务。

## Review Focus

- 双击和受理响应丢失后，以同一 key 查回同一 run，正文不同必须冲突。
- 同租户双 App 与同 App 双租户、跨请求者引用一律不可见；不能从 File 自身可读推断调试 owner 授权。
- 外部返回后本地接受丢失与 Worker 重启不再次派发；UNKNOWN 到期也不自动重发。
- JSON 大整数、小数及字符串在表单、冻结、持久化、输出中保持精度。
- 关闭、工具与会话切换后，旧成功/失败/finally/轮询不能更新当前状态。

## Shared HTTP interface

统一前缀 `/api/v1/file-parsing/tool-debug`；前端传输省略 `/api/v1`。

- `GET /capabilities?toolCode&toolVersion` → `{toolCode,toolVersion,implementationDigest,supported,unavailableReason,inputKind,contentTypes,maximumInputBytes,inputSchema,parameterSchema,requiresOutputSchema,targetKinds}`。
- `POST /sessions` ← `{toolCode,toolVersion,implementationDigest}` → `{sessionId,toolCode,toolVersion,implementationDigest,expiresAt,upload:{filePurpose,bizType,bizId,bizRole}}`。
- `POST /sessions/{sessionId}/files` ← multipart `file`，专用 owner 上传，不通过通用 File 入口。
- `POST /sessions/{sessionId}/runs` ← `{idempotencyKey,fileCode:null|string,inputArtifactId:null|string,input:object,parameters:object,execution:object}`；fileCode 与 inputArtifactId 互斥，复用来源需要 read 权限和原 owner 校验。 → Run view。
- `GET /runs/{runId}` → `{runId,sessionId,asyncJobId,toolCode,toolVersion,state,createdAt,startedAt,finishedAt,elapsedMillis,resultAvailable,errorCode,errorMessage,artifacts}`；可空时间/错误必须显式 null。
- `GET /runs/{runId}/output` → JSON 正文；`GET /runs/{runId}/artifacts/{artifactId}/content` → 有界字节。
- Input kind 为 `FILE|JSON|EXPRESSION`；state 为 `PENDING|WAITING_RESOURCE|RUNNING|SUCCEEDED|FAILED|UNKNOWN`。内部 ID、sizeBytes 和 maximumInputBytes（Java long）是字符串；elapsedMillis 固定有界 int 数字。
- Artifact view `{artifactId,role,filename,contentType,sizeBytes,checksumSha256}`；输入和正文 Schema 保留源 JSON token。具体 OCR/AI/expression 的 `execution` 使用所属能力的类型化命令快照，不接受安全上下文或凭据。

### Task 1: 交互原型和前端契约

**Files:** 新增 `packages/platform-console/src/features/file-parsing/tool-debug/`，`shared/api/fileParsingToolDebugApi.ts`，`admin-web/preview/file-parsing-tool-debug.{html,tsx}`；修改 tool-catalog 入口。

**Interfaces:** 消费 Shared HTTP interface；生产 UI 使用同一 Drawer 与 API/Schema 编辑器，原型通过显式 transport 适配 fixture。

- [x] 先写能力不可用、参数错误保留、成功输出、UNKNOWN、幂等重提、迟到响应和权限分离的交互/API 测试；运行观察 RED。
- [x] 做可运行原型，覆盖 FILE/JSON/EXPRESSION、成功/失败/等待/UNKNOWN，明确样例数据。
- [x] 实现严格 API 解析、无损编辑与目录/详情入口，执行与读取分别按权限，完成真实 transport。
- [x] 运行 `corepack pnpm --dir admin-web test packages/platform-console/src/features/file-parsing/tool-debug packages/platform-console/src/shared/api/fileParsingToolDebugApi.test.ts packages/platform-console/src/features/file-parsing/tool-catalog`，Expected: all pass。

### Task 2: 独立技术记录、文件与受理

**Files:** 新增 `core/tooldebug/`、`port/tooldebug/`、`application/tooldebug/`、`adapter/persistence/mybatis/tooldebug/`、`adapter/file/ToolDebug*`，app Web controller/权限 migration。

**Interfaces:** `ToolDebugScope(tenantId,sourceAppId,requestedBy)`；Repository scoped session/run/artifact reads、锁及 CAS；`ToolDebugFilePort` 提供真实 owner 文件描述、读取、reserve/write/complete 和 cleanup。

- [x] 为作用域、同键并发/冲突、过期 session、文件绑定与伪造主体编写真实领域/数据库测试，观察 RED。
- [x] 新增持久 Session/Run/Artifact/native-call 技术表及权限；不可变内容/状态字段分开，唯一键和清理索引完整。
- [x] 实现当前 SYS_USER/Bearer/权限校验、上传 purpose/binding guard、文件摘要/状态验证、事务性幂等受理与 AsyncJob。
- [x] 实现 scoped 输出/产物正文读取、no-store/nosniff、严格 ID DTO；新增 context runner 与 app smoke test。
- [x] 运行对应 `ToolDebug*Test`、Flyway/Repository 测试，Expected: all pass；未启动数据库时明确说明实际 skipped，不冒充通过。

### Task 3: 精确工具和真实执行

**Files:** 新增 `adapter/tooldebug/`、`adapter/asynctask/ToolDebug*` 和独立自动配置；按需要最小修改现有原生公共机制。

**Interfaces:** `ToolDebugExecutor` 消费持久 run/job；独立 adapter registry 描述准确支持条件、输入准备和执行；真实 call identity 与 native reference 由持久 owner 派生。

- [x] 先为全部 17 代码、引用/输出 Schema、原实现摘要漂移和不支持扩展测试，观察 RED。
- [x] 注册具备独立调试输入/输出协议的新工具版本，旧版本保持明确选择；构造独立测试来源和 candidate projection，不接受客户端原生产引用。
- [x] 六个本地文件操作复用实际注册原子操作；抽取工具复用本地/NativeOCR/NativeAI 与投影；纯候选复用原 transform engine；expression 走实际共享表达式引擎。
- [x] 实现 reserve/dispatch/returned/accept 与 Job 围栏、资源准入、目标快照、原始结果复用；测试重启、返回后接受失败、UNKNOWN 与迟到任务。
- [x] 运行对应 tooldebug/原生回归及装配测试，Expected: all pass。

### Task 4: 清理、联调、全量验证和审阅

**Files:** 同 owner 的 retention/guard；更新数据库表目录、AUDIT-ACTOR-001、能力契约和 `docs/scope/file-parsing-single-tool-debug-20261106-report.md`。

**Interfaces:** 清理和提交共用 owner 锁与 File lifecycle/Hold；UNKNOWN 与活动运行保留原始事实。

- [x] 覆盖未用上传过期、终态清理重试、Hold、并发完成/清理和 UNKNOWN 保护。
- [x] 浏览器运行原型及真实后端闭环，覆盖桌面/320px/键盘/reduced-motion；供应商 fixture 与真实外部环境边界分开记录。
- [x] 运行 Java21 Maven `clean test`；前端 lint/typecheck/test/build 和 design/selftest；零外键/基线校验、文档链接与 diff check。原后端完整运行exit1保留；7类25项断言校准复验、原样容器类1项均exit0，组合覆盖14443项/0未闭合失败错误/4外部跳过；前端3730项通过。真实失败、跳过和组合边界逐项见验收记录（历史资料已从开源副本移除），不声称一次自然全量exit0。
- [x] 独立整体验证审阅，修复重要问题后重复受影响验证；记录完成证据，不自动提交/推送/部署。
