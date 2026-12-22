# Agent Runtime 集成说明

版本：v0.5
日期：2026-10-14
范围：`backend/saasforge-modules/agent`、`backend/saasforge-modules/sandbox`、`backend/saasforge-modules/workflow` 与 `backend/saasforge-app` 的当前集成边界

## 定位

Agent Runtime 是通用平台能力，不属于 SaaSForge 具体业务模块。它负责 Agent 定义、版本发布、多轮会话、运行状态、模型轮次、能力调用、审批、预算、原生动作事实和查询；具体业务能力通过 Capability executor 或应用层 handler 注入。

当前使用 AgentScope Java **2.0.5** 的 `HarnessAgent` / `ReActAgent` 作为唯一推理循环。`AgentRunAsyncJobHandler` 通过 `AgentExecutionPort` 调用 `AgentScopeRuntimeAdapter`；平台宿主负责投递、租约、授权、预算与结果接受。共享 AI、Workflow、Sandbox 是独立平台能力。

本文记录当前集成事实。Tool / Capability、Skill、MCP Connection 与 Agent Release 的统一状态、动作和依赖影响要求见[资源生命周期设计](./resource-lifecycle-design.md)；其中标记为待实现或待验收的条目不属于本文的已实现范围。

## 已实现组件

| 能力 | 当前实现 | 边界 |
|---|---|---|
| Definition / Release / Alias / Draft | 平台发布服务和 Studio | 不可变版本、精确依赖、hash；运行不跟随草稿变化 |
| 推理、工具消息、压缩 | 原生 Harness / ReActAgent | SDK 自动调用同样经过治理，平台不选择下一推理动作 |
| Skill | `ReleasedAgentSkillRepository` | 只读冻结版本和依赖闭包；正文不授予工具权限 |
| State / Workspace | JSON `AgentStateStore` / 虚拟 filesystem | App/tenant/主体/Thread 隔离，CAS、fence、TTL、当前来源授权 |
| Run / Observation / Event | `AgentRunHostService`、模型/工具适配器 | MODEL、TOOL、CONTEXT 记录观察事实；推理控制流由 SDK 管理 |
| 最终结果 | `AgentRunResultAcceptanceService`、`agent_run_result` | 完整 SDK 状态保存后，规范消息、结果、运行事件及消费 hooks 原子提交 |
| 工具与审批 | Capability Gateway、原生 Toolkit、持久审批与回执 | 冻结参数、精确 SDK tool call ID、当前授权；未知副作用不重发 |
| 模型与用量 | 原生 Model adapter + 既有 AI invocation / 预算账本 | PRIMARY 与 COMPACTION 均受治理，未知用量保留占用 |
| MCP / Sandbox | 既有受控 executor | 只执行发布绑定能力；无任意 shell、路径、网络或动态工具安装 |
| Query / API | scoped query 与 `/api/v1/agent-*` | Long 字符串；不返回 SDK 状态正文、会话密钥或 workspace 明文 |

## 调度与恢复

`scheduled-task` 的 async-job scanner 统一触发到期、投递对账、审批唤醒和未知模型计量对账。审批决定先持久化，再由原 AsyncJob 恢复已保存的 SDK 暂停状态；唤醒丢失可由扫描补偿。浏览器/SSE 断线不会取消 Run。

宿主以 session root → Run → 子事实的锁序在短事务内取得排他执行权，租约 30 秒、每 5 秒续期，200 毫秒检查持久取消/期限。网络准备与 SDK subscription 都受取消监督。写入必须验证当前 owner、Run/job、fence 和期限；旧 Worker 即使晚返回也不能保存或接受结果。

状态恢复只接受完整 `turn:<runId>` / `suspension:<runId>` manifest 及其全部 revision。完整状态已保存但结果事务失败时只重试结果接受；结果已接受但任务尚未 ACK 时返回已有结果。部分状态、缺少历史、未知工具回执或未知已派发模型结果不能通过重建上下文再调用模型来掩盖。

## 多轮会话连续性

`agent_thread` / `agent_message` 保存产品会话，`agent_run` 保存原身份、任务及生命周期；SDK 历史、工具消息、压缩状态由JSON 状态存储保存。每次读取状态、workspace、工具回执、输出及派生来源时重新授权，撤权、forget、换版、TTL 会使相关 session 失效。

`agent_run_result` 固定规范最终消息、最后 PRIMARY 模型观察、状态 revision、摘要和接受时间。消息以 SYSTEM 类型和空 actor ID 记录实际执行主体，以 Run/job/原请求人记录来源，不伪造人工创建人。结果 API 返回安全元数据；正文通过受权消息 API 单独读取。

开始执行后失败、取消或过期会阻止这个 SDK session 继续执行，以免新 Run 绕过未知工具事实；需要新建 Thread。执行前取消允许原会话继续。已接受历史是否可读仍由来源授权独立决定。

`GET /api/v1/agent-threads` 仅列出当前 App、租户和创建主体的会话，按会话 ID 倒序分页。省略 `beforeThreadId` 或传 `0` 时从最新会话开始，负值无效。续读时将 `nextBeforeThreadId` 字符串原样传回，结果只包含 ID 严格小于该值的会话。Thread 详情提供 `latestRunId` 和 `continuationBlockCode`，用户消息的 `runId` 可为空。列表不读取正文；内部 ID 和游标始终为字符串。

`continuationBlockCode` 为 `AGENT_SESSION_EXECUTION_BLOCKED` 或 `AGENT_SESSION_SOURCE_UNAVAILABLE` 时需新建会话。正式对话与草稿预览在原键幂等核对后、写入新消息和异步任务前检查该状态。历史读取和原 Run 的受理回执各自沿用当前授权。

## 控制台会话与审批交互

正式对话和 Studio 预览共用会话快照和时间线。快照分页返回会话用途、受权消息、每条用户输入关联的 Run、已接受的最终消息引用和最新一轮的执行状态。相同预览草稿版本在 Studio 的原会话追加轮次。打开新草稿版本的预览会创建独立会话。每轮提供 Trace 入口，当前轮可显示持久化的排队、准备上下文、模型执行、工具执行、待审批和取消状态。有取消权限时可在对话中取消当前运行。取消后能否在原会话继续由服务端判定。有审批读取权限时，可直接打开该轮待处理审批。

- `GET /api/v1/agent-threads/{threadId}/messages` 只查询消息摘要所需的 12 个字段，跳过正文和正文摘要值（digest）。默认每页 20 条，最多 500 条。
- `GET /api/v1/agent-threads/{threadId}/conversation` 返回 `head`、消息页和对应 Run。默认每页 20 条，最多 50 条。服务端先按摘要确定本页范围和游标，再批量读取本页仍可查看的正文。用于判断是否还有更早记录的那条消息只读取摘要，翻到该条记录时仍需校验正文。
- 单条消息详情先按当前 App、租户和已授权的会话查询摘要。读取回答正文前必须完成来源核验。消息已清理或保留期已结束时不返回正文。

会话保留的输入来源按当前 App、租户、会话和创建主体批量核对。每个输入只需读取 ID、内容摘要值和保留截止时间，同一 ID 留下的不同来源版本都要逐条匹配。输入到期、已清理或版本不一致时，快照仍可返回有权查看的用户输入，回答正文保持不可见。

浏览器只在打开的会话组件内保存已读取的正文。打开对话时定位到最新回复。用户向上阅读时，收到新消息或加载更早记录都保留当前位置。“跳到最新消息”恢复自动跟随。按 Tab 可使用“跳到输入框”越过历史记录。旧页读取失败后，刷新当前对话仍保留失败提示，可选择“重新加载更早消息”重试同一页。

两种消息页都从最近的消息开始，页内按序号升序排列。省略 `beforeSequence` 或传 `0` 读取最新一页，负值无效。向前翻页时，将响应中的 `nextBeforeSequenceExclusive` 字符串原样作为 `beforeSequence` 传入。下一页只返回严格早于该序号的消息。游标为空表示没有更早的消息。以连续 501 条消息为例，摘要页取 500 条时先返回第 2 到 501 条，再传 `beforeSequence=2` 取得第 1 条。

- `GET /api/v1/agent-threads/{threadId}/conversation/stream` 支持从 `Last-Event-ID` 续接。每个 `conversation` 帧只公开最新会话状态、消息水位和不透明游标。快照和续读在同一次只读查询中核对会话执行阻断、来源失效和目录状态。执行阻断优先决定能否继续，来源失效独立决定是否隐藏已有回答。提交和执行仍按原事务加锁复核，读取状态不能替代正文授权。状态变化会合并，新增消息通过快照补读。已加载的早期消息按身份去重，断线重连后重新验证已读窗口。会话流每次读取重新检查当前 App、租户、权限、数据范围和创建主体。会话读取授权失效时终止流，浏览器清除会话内容。状态单独报告回答来源失效和审批读取授权，浏览器据此清除已读回答或关闭审批详情。

SSE 是当前状态的增量通知。详细执行历史通过每轮的 Trace 读取。消息正文和原生运行事件沿用各自的授权边界。建立或关闭会话连接没有运行副作用。`agent_run` 沿用技术过程分类，新增 App、租户、会话和输入消息索引支撑批量读取及状态检查。

正式对话和 Studio 预览把待确认的请求保存在当前登录会话隔离的标签页存储中。收到明确受理或拒绝后，界面只清除匹配的记录。提交被明确拒绝后可编辑并提交新请求。

首条消息分两步提交。先创建会话，再将会话 ID 写入地址的 `thread` 参数并提交消息。若创建响应丢失，刷新会恢复原输入。“查询提交结果”使用原定义、入口和请求键查询会话，只有存在匹配的消息记录时才继续查询消息回执。查到会话且没有消息记录时，用户可选择“按原请求重试”在该会话发送原消息。

正式对话的“核对消息结果”和 Studio 的“核对预览结果”只查询回执。查询失败或暂未查到回执时保留原记录。用户明确选择“重试原消息”后，界面先用原键核对，已有回执则恢复原 Run，未查到时才按原键提交。当前运行未结束、会话禁止继续或环境关闭真实预览时，只提供可用的查询操作。

发起运行时，修改普通文本会同步更新高级 JSON 的 `text` 字段，直到首次编辑 JSON。编辑后，展开面板会发送完整 JSON，收起面板会保留 JSON 草稿并只发送上方文本。移除全部字段后也使用上方文本。空白文本不能提交。

高级 JSON 与分叉输入在转成浏览器数值并序列化前检查精度。超出安全整数范围、舍入后变化或下溢的数字会留在编辑器内等待修改。长编号应作为字符串填写。分叉输入中的重复 JSON 字段会提示修正。调试快照沿用收到的数字原文，只调整缩进。

标签页中的核对记录损坏或无法读取时，界面暂停新提交。打开“检查核对记录”后，键盘焦点优先落在“保留并关闭”。只有用户明确选择清除，且记录仍与检查时一致，才清除损坏部分。清除本地记录不能撤销或确认服务端操作，请先核实执行状态。会话存储暂时不可读时可以重新读取。预览暂不可执行但仍有读取回执权限时，可用原键核对已提交的预览，不发起新运行。

已打开的审批详情可独立刷新当前票数和审批记录。审批提交结果待确认时保留原决定及其幂等键。

- `GET /api/v1/agent-threads/receipt?definitionId=…&aliasCode=…&idempotencyKey=…` 沿用创建会话的 `agent:thread:run` 权限和 `agent:thread` 的 `ALL` 数据范围。服务端按原请求校验定义、别名和身份，命中后只返回 `threadId` 和 `agentDefinitionId`。查询不解析当前别名指向，也不创建会话或启动运行。
- `GET /api/v1/agent-threads/{threadId}/runs/receipt?idempotencyKey=…` 沿用 `agent:thread:run` 权限，返回该 Thread 的正式运行受理结果。
- `GET /api/v1/agent-definitions/{definitionId}/studio/draft/preview-runs/receipt?idempotencyKey=…` 沿用 `agent:definition:preview` 权限。继续已有预览时提供原请求的 `threadId`，首次预览按创建主体和原键查找。

三种回执都校验当前 App、租户和创建主体，正式运行与预览还会校验运行用途。响应禁用缓存。未观察到原命令时 `data` 为 `null`。查询只读取受理记录。Studio 的草稿物化与 Run 受理共用事务，草稿锁持有到回执提交。同键重试遇到拒绝时再次核对原回执。审批决定的网络重试继续沿用原事件键。服务端确认成功后若列表刷新失败，界面保留提交结果。

审批组件展示冻结参数的受控预览、风险、申请人、审批进度与历史，要求填写决定原因。权限、自审、重复决定、终态或过期会禁用操作；打开期间到达审批截止时间也会及时禁用。原审批提交响应丢失时，截止后仍允许确认同一个决定事件，不允许产生新决定。前端提示不替代后端对当前状态和主体的最终校验。

创建 Agent 按 Definition → STAGED Release → 发布 → ACTIVE Alias 推进，发布权限独立于维护权限；无发布权限时可以保存 STAGED 版本。Alias 更新使用当前服务端版本，选项仅包含 ACTIVE Release。Definition 创建缺少服务端请求幂等键，响应结果不明时界面要求先核对已有记录，不自动重复创建。

列表按当前页签和读取权限加载，使用服务端游标继续读取；界面明确显示已加载数量，不把第一页当作总量。创建、审批和连接操作只失效相关列表，关闭窗口或切换查询后忽略迟到响应。管理页负责组合，创建、会话、审批、运行详情、Skill 与 MCP 交互分别由独立组件承担。

### 运行列表、调试与重放

`GET /api/v1/agent-runs` 在分页前按租户、来源 App 和会话创建主体筛选，单次查询只读取列表需要的 14 个字段。下一页使用原状态和时间范围，把响应中的 `nextRunId` 字符串作为 `beforeRunId` 传入。每页最多 500 条，服务端多取一条判断是否还有下一页。其他人的运行不会占用当前页的名额。

运行详情与重放历史要求 `agent:run:read` 和对应资源的 ALL 数据范围。对比始终按原运行、新运行的顺序展示。模型调用明细另需 `ai:invocation:read` 和 ALL 数据范围。授权不足时保留运行对比，不请求模型调用。调用未加载完整或用量字段缺失时，不把局部数据或未知值当作完整用量。

重放和修改输入后分叉均使用 `POST /api/v1/agent-runs/{runId}/replays`。结果不确定时，可用 `GET /api/v1/agent-runs/{runId}/replays/receipt?idempotencyKey=…` 核对原请求。两条路径均要求 `agent:run:replay` 和运行资源的 ALL 数据范围。回执还校验来源 App、租户、原运行的会话归属和请求主体，返回 `Cache-Control: no-store`。

浏览器按登录会话、App、租户、主体及原运行隔离重放核对记录，只保存请求键和模式。核对不会发起新运行。返回 `data: null` 仅表示暂未查到受理记录。用户可再次核对或显式使用原键重试。分叉输入不写入核对记录，关闭编辑器后重试需重新填写原输入。已受理的同键请求如与原模式或输入冲突，服务端拒绝复用。移除本地记录不会撤销已受理的运行。

## 当前策略与预算

模型准备和工具分派前重新收敛平台硬策略、固定 Release 及当前 ACTIVE 的 APP、TENANT、AGENT_RELEASE、CAPABILITY 策略。执行开关取交集，数量/时间/字节限额取最小值，风险和审批要求取最高级别。CAPABILITY 策略的引用是 Capability **Version ID**，与管理 API 的 `scopeRef` 一致。

预算检查在受 App/Tenant 约束的 Run 行锁内进行，外部模型和工具调用在锁外执行。已预占金额与已结算用量共同减少后续剩余额度；模型重试通过原预占记录的版本更新恢复额度，避免漏记或重复记账。写工具根据有效风险级别计入 WRITE_ACTION，不依赖 handler 自行声明用量。

工具分派提交后保守计入动作次数，即使调用结果不确定或随后取消，也不会恢复成可以再写一次的额度。崩溃发生在分派提交与外部动作之间时，可能计入一次最终未发生的动作，这是防止重复副作用的保守边界。模型输入使用授权上下文、工具 schema 和输出 schema 的 UTF-8 字节数作为 token 上界，可能早于供应商精确 tokenizer 拒绝超限请求。

并发重复分派会在 Run 行锁内重新检查 ToolCall 状态；已有成功回执可受权读取，正在执行或未知结果不得重复派发。如果原调用最终被遗弃，后续恢复仍以 `AGENT_TOOL_OUTCOME_UNKNOWN` 关闭执行路径，避免无限轮询或自动重复写入。

恢复会遍历稳定游标直到事件/工具记录完整，事件统计限制在所恢复 Run 的序号以内；目前仍按历史事实计算，没有引入额外可变计数表。上下文裁剪保护系统指令、必要 Skill/资源和最新用户消息；无法满足必要内容时明确失败。已经撤销权限的 Capability 结果在读取并进入模型前过滤。

## 审批参数预览

`GET /api/v1/agent-approvals/{approvalId}/preview` 返回审批历史、Capability、申请人、参数预览和当前是否可决策。服务先验证当前 App/Tenant、Run、Step、ToolCall 与 Capability 的精确关联，再读取冻结参数；接口返回 `Cache-Control: no-store`；当前不写中央访问摘要，也不依赖审计提交后才返回参数预览。后续按[明确用例](../audit/integration-design.md)接入中央审计，当前归属、关联与授权检查继续执行。

参数值默认隐藏。需要显示的字段由工具输入 schema 显式声明：

```json
{
  "type": "object",
  "properties": {
    "recordCode": {"type": "string", "x-saasforge-approval-preview": true},
    "credential": {"type": "string", "writeOnly": true}
  }
}
```

`writeOnly`、`format: password`、`x-saasforge-sensitive: true`、CONFIDENTIAL/RESTRICTED 的 `x-saasforge-data-classification` 以及常见敏感字段名优先于预览声明。未知参数字段名也不会原样复制，防止将敏感值藏在键名中。字段声明应按实际业务敏感性维护，名称识别只作为补充保护。

预览限制对象字段数、节点总数、深度、数组项数和字符串长度，所有长度裁剪均通过独立的 `previewTruncated` 标记反馈；有意脱敏与长度裁剪是两个状态。参数已因保留期删除时 `argumentsAvailable=false`。自批、过期、重复决策和已结束审批返回对应不可操作原因；最终决策仍由原审批应用服务校验。

## 发布与回归检查

Release 创建时冻结精确依赖；从 STAGED 发布前，再次校验模型能力、固定 Capability 版本及执行器、Skill 内容绑定和依赖闭包。不能以同 code 的其他版本替换原绑定；依赖失效会保留 STAGED 状态并返回可定位原因。

运行 `scripts/check-agent-regressions.sh` 执行确定性的后端、真实 PostgreSQL、控制台交互/API 与类型检查。测试使用受控模型/工具 fixture，不访问生产 MCP 或付费模型；需要 Java 21、Maven、pnpm 和可用 Docker。该门禁不替代发布环境的凭据配置和实际连通性验证。

## 原生宿主负责的边界

平台宿主只装配经过授权的固定 Release、模型、工具、Skill、状态和工作区，监督生命周期，接受原生完成结果。推理轮次、工具消息组织、历史恢复与压缩由 AgentScope 执行。业务状态仍由业务服务推进，宿主不替代 Workflow NodeRun/Attempt，也不承担 Sandbox 的进程隔离。

## 与 Sandbox 的关系

Sandbox 是独立通用能力组，位于 `backend/saasforge-modules/sandbox/{core,runtime,opensandbox,e2b,cloud-function,session-runtime-client}`。它不是 Agent 的子模块，也不依赖 `agent`、`workflow` 或任何业务模块。

当前沙箱实现吸收的关键设计包括：

- 厂商无关 `SandboxGateway` 和 Provider SPI。
- `sandbox_template`、`sandbox_profile`、`sandbox_provider_route` 等元数据。
- `sandbox_instance`、`sandbox_process`、`sandbox_operation`、`sandbox_event`、`sandbox_provider_inbox`、artifact、port lease、snapshot 和 usage 等运行事实。
- 创建前 Provider binding 固定、创建后 session material 独立保护。
- Operation + AsyncJob 投递、Provider event inbox 幂等接受、sequence/fence 校验。
- E2B 与 Cloud Function 作为平级 Provider；Cloud Function 使用仓库自有 `sandbox-function-v1` 协议，不模拟 E2B 服务端。
- 默认测试使用 fake provider、fixture 和 conformance suite，不访问真实 E2B 或生产云函数。

当前 `saasforge-app` 已提供 `AgentSandboxCapabilityExecutor`，在应用装配层把 `AgentCapabilityExecutionTarget.SANDBOX` 的 tool call 转换为 `SandboxExecutionFacade.executeAndWait` 调用，并将沙箱安全结果、artifact 引用和 usage 归一化为 capability result。Agent 原生适配通过 Capability Gateway 调用执行器，不直接持有 sandbox provider client。

Sandbox capability 的执行配置随 capability version 的 `inputSchema.x-saasforge-sandbox` 固定，包含 template/profile/provider route、process spec、request artifact 路径、output paths 和 wait timeout。该 `x-saasforge-*` 内部扩展在提交给模型的 tool schema 前会被过滤，避免模型看到模板、路由或 secret 引用。Executor 执行时使用可信 `SecurityContext` 构造 `SandboxExecutionAuthority.User`，把 tool arguments 封装为 canonical JSON request artifact，并用 `toolCallId + requestDigest` 生成沙箱幂等键。

`POST /api/v1/agent-capabilities/versions/stage` 使用统一 `metadataScope`，可暂存服务端已装配准入校验器的 `SANDBOX` Tool；发布仍通过原生版本发布服务，分别检查维护/发布权限、CAS 并保留原生发布/退役主体与事实。app 层校验器在暂存和发布时重新检查固定执行配置、启用的模板/Profile/路由、模板摘要绑定及 Provider 协议。每个资源引用必须显式声明 `scope=APP|GLOBAL`、`code`、`version`，执行时传入同一组作用域，APP 只查询可信来源 App。进程超时不得超过等待预算，等待预算不得超过能力超时；模型参数不能覆盖这些声明。MCP 继续走真实发现及其专用发布入口。

输入制品暂存在进程操作创建之前，文件系统操作主体使用 `SYSTEM` 和空主体 ID，以 `sandbox-input:<sandboxId>` 记录真实执行来源；输出制品以 `sandbox-operation:<operationId>` 关联读取操作。Sandbox 运行实例及操作继续保留实际发起人、来源 App 与租户，两类事实不互相替代。真实本地 OpenSandbox、模型、Skill/Tool、审批和取消证据见验证报告（历史资料已从开源副本移除）。

## 与 Workflow 的关系

Workflow 继续作为通用编排事实源，不迁入 Agent 模块。当前 `workflow` 模块只接受显式 `GRAPH`：

- 顺序人工流程与表单流程使用线性图，FORM 直接使用真实 NodeRun 上下文。
- `GRAPH` 使用 NodeRun、Attempt、Token、Join、Signal、Checkpoint 和 Event 承载通用图运行时。
- `GraphWorkflowEngine` 支持 START、END、FORM、CONDITION、FORK、JOIN、LOOP、WAIT、APPROVAL 等通用节点语义，并通过 `WorkflowNodeExecutorResolver` 承接 TOOL、AGENT、SANDBOX 等外部执行节点。
- `WorkflowNodeExecutorResolver` 是 Agent、Tool、Sandbox 等外部执行节点的 SPI；workflow core 不编译依赖 agent、sandbox 或业务模块。

当前已在 `saasforge-app` 侧提供 Workflow 外部节点桥接：

- `AgentWorkflowNodeExecutorResolver` 可从 workflow Agent 节点启动 Agent run。
- `AgentWorkflowRunSignalHook` 监听 Agent run 终态并回传 workflow signal。
- Agent standalone run 与 workflow-origin run 通过 metadata 区分。
- `AgentWorkflowToolNodeExecutorResolver` 可从 workflow TOOL 节点调用 Agent capability executor 体系。它使用 persisted `workflow_instance.source_app_id` 与 IAM App 仓库恢复可信 App 上下文，节点配置只声明 capability ref、执行身份快照、权限集合和 arguments 映射；节点配置中的 `sourceAppId/appCode/appName` 不参与安全上下文恢复。由于 Agent approval boundary 绑定 Agent ToolCall 生命周期，workflow TOOL 节点不伪造 Agent ToolCall；需要人工审批时应使用 workflow APPROVAL 节点前置，再调用无需 Agent approval boundary 的 capability。
- `WorkflowSandboxNodeExecutorResolver` 可从 workflow SANDBOX 节点直接调用 `SandboxExecutionFacade.executeAndWait`。它使用 `SandboxExecutionAuthority.System(scope=tenant/sourceApp, actorType=WORKFLOW, actorId=null, executionReference=...)` 表达 workflow 系统执行来源，不伪造 SYSTEM 主体 ID；sandbox 配置复用 template/profile/provider route/process/request/outputPaths/waitTimeout 结构，执行结果只以 safe output、artifact 引用、usage 和安全错误码返回 workflow。

这些 executor 必须保持同一边界：Workflow 只记录 NodeRun/Attempt 事实和端口选择，具体副作用仍通过 Capability、Sandbox 或业务应用服务执行。

## Skill 发布绑定与原生上下文加载

Agent Release、Skill Release 和 Capability 内容版本通过[统一元数据历史](../metadata-change/contract.md)浏览与比较，分别使用 AGENT_RELEASE、AGENT_SKILL_RELEASE、AGENT_CAPABILITY，按 APP/TENANT 精确所有者读取；前两类以定义 ID 定位，能力以 code 定位。历史视图复用管理摘要，不返回受保护指令或 Skill 正文。ADMIN 租户、资源读权限、数据范围和原生归属仍逐次校验。Alias、冻结依赖和运行绑定各有独立语义；没有唯一生效指针时不把 ACTIVE 目录标成当前执行。

Skill Definition/Release 的精确依赖进入平台发布校验与原生只读 Skill repository：

- `agent_skill_definition` 支持 APP 共享与 TENANT 私有 Skill 容器；APP 级 mutation 必须来自 ADMIN 租户的超级管理员。
- `agent_skill_release` 固定正文、资源引用、适用条件、`content_hash`、`request_hash`、幂等键和发布/退役审计主体。
- `agent_skill_release_skill` 与 `agent_skill_release_capability` 冻结发布时解析出的精确 Skill Release ID 与 Capability Version ID。
- Skill 依赖只能引用同 App 下 APP 共享或同租户的 ACTIVE release/capability；数据库 constraint trigger 会拒绝跨租户关联和 denormalized code/version 漂移。
- `agent_release_skill` 固定 Agent Release 引用的精确 Skill Release ID、`skill_code`、`release_no` 和 `content_hash`；数据库 constraint trigger 会拒绝跨租户关联和篡改后的冻结字段。
- Agent Release 创建时会递归校验 Skill closure，缺失、不可见、非 ACTIVE 或循环依赖会阻止发布，且发生在 release 序号分配前。
- `ReleasedAgentSkillRepository` 加载冻结正文和精确依赖，并由原生 Skill middleware 按需读取。每次加载校验当前状态、hash、作用域和来源期限，无本机文件 staging。
- `resourceRefs` 支持 `MCP_RESOURCE`、`MCP_RESOURCE_TEMPLATE` 和 `MCP_PROMPT`。`ScopedAgentSkillContext` 在正文首次加载时通过 `AgentMcpSkillContextService` 解析当前租户已授权连接，冻结连接与发现版本，并按需读取到受控 JSON workspace；同一会话与重启复用快照，新会话重新读取。
- `applicability` 按可信身份的主体类型、认证方式、租户类型和全部 requiredPermissions 过滤 Skill 及其依赖闭包。未知条件、无效字段和不支持的引用在发布依赖准入及加载时拒绝；运行时不执行任意条件表达式。
- Skill、MCP 上下文与媒体附件均进入来源治理；读取、模型/工具派发和恢复前重新校验。连接禁用、配置/发现变化、权限撤销或来源到期会阻止复用并清理失效会话的派生内容。图片、音频和不透明附件遵循[工具与 Skill 契约](./agentscope-tool-contract.md)及[多模态资源设计](./agentscope-multimodal-resources-design.md)的格式、大小与模型准入限制。
- Skill 不保存密钥、不包含任意可执行代码，也不会因为声明 Capability 依赖而授予 Agent 执行权。
- `/api/v1/agent-skills` 已提供 Skill Definition/Release 列表、详情、创建、发布和退役管理 API，并使用 `agent:skill:*` 权限点。
- Skill 列表可使用 `metadataScope=APP` 查询当前可信 App 的共享目录，避免租户同码覆盖遮住 APP 编辑器的依赖选项；省略 metadataScope 或使用 `TENANT` 保留租户有效目录和同码覆盖规则。目录缓存按编辑范围区分，App/Tenant ID 始终从服务端安全上下文解析。
- `GET /api/v1/agent-skills/{definitionId}/releases/{releaseId}/content` 独立读取精确版本的正文、资源和适用条件，校验可信 App/Tenant、定义和版本绑定，支持同 App 的 APP 共享版本。接口要求 `agent:skill:read`，返回 `no-store`；当前不追加中央访问摘要，普通列表继续只返回摘要。
- 统一版本查看器保留该专用正文入口，不能从历史快照或比较接口绕过当前读取授权。

Studio 的 `GET /api/v1/agent-definitions/{definitionId}/studio/resources` 先校验 `agent:definition:read` 与定义资源的 ALL 范围，再按当前 IAM 目录独立授权。模型和能力要求 `agent:capability:read` 与能力资源的 ALL 范围，Skill 候选和已绑定版本回显要求 `agent:skill:read` 与技能资源的 ALL 范围。无权访问的类别返回空列表且不返回下一页游标，不阻断其他已获授权的类别。

Studio 可选目录按可信 App、所属租户、目录 ID 和编码精确读取原生当前选择。未选中版本时不提供候选，单独安装的 PINNED 版本和历史 ACTIVE 版本不会自动升为当前版本。已绑定版本仍按精确 ID 查询，展示已退役版本的不可用状态。

### Skill 普通退役

普通退役、安全退役、暂存版本废弃和空目录删除使用独立入口。以下路径相对于 `/api/v1/agent-skills`。所有动作均要求 ADMIN 租户、SYS_USER、Bearer、`agent:skill:read`、表中对应动作和 `agent:skill` 的 ALL 范围，APP 共享资源另要求 SUPER_ADMIN。元数据范围必须显式选择 APP 或 TENANT，App、操作租户及操作人从安全上下文解析。仅按精确目录和版本操作，不回退到同码资源。

| 操作 | 预检 GET | 写入 POST | 动作权限 |
| --- | --- | --- | --- |
| 普通退役 | `/{definitionId}/releases/{releaseId}/retirement-impact` | `/{definitionId}/releases/{releaseId}/retire` | `agent:skill:publish` |
| 安全退役 | `/{definitionId}/releases/{releaseId}/security-retirement-impact` | `/{definitionId}/releases/{releaseId}/security-retire` | `agent:skill:security-retire` |
| 废弃暂存版本 | `/{definitionId}/releases/{releaseId}/abandonment-impact` | `/{definitionId}/releases/{releaseId}/abandon` | `agent:skill:manage` |
| 删除空目录 | 详情仅作提示，事务内校验 | `/{definitionId}/delete-empty` | `agent:skill:delete` |

三个预检请求均传 `metadataScope`、`pageNo` 和 `pageSize`。页码从 1 开始，默认每页 20 项，最大 100 项。响应禁止缓存，返回精确版本、修订、状态、`canRetire`、`canAbandon`、`hasOtherBlockers`、可见总数 `total`、其中阻断普通退役或废弃的 `blockingTotal` 和在途的 `inFlightTotal`、页码、每页条数、`hasNext` 和 `references`。内部 ID、修订和总数使用十进制字符串。每个引用列出资源类型、范围、编码、ID、状态、最短引用层级、是否阻断普通退役或废弃及是否在途。直接引用深度为 1。确认框按全部可见页面汇总影响，同一项可以既在途又阻断。

- 按当前 App 反向遍历依赖，覆盖 Skill、Agent 版本、别名、草稿、策略、执行、审批、工具调用、会话来源和安装恢复点。相同版本的多条路径按最短层级显示。递归、权限过滤、计数和分页共享一个 PostgreSQL 语句快照，直接用 LIMIT/OFFSET，不经过 MyBatis-Plus 分页拦截器。
- 权限校验在分页前完成。关联资源按对应读权限、ALL 范围、操作租户和运行归属过滤。隐藏的阻断项只置 `hasOtherBlockers`，不计入可见总数。普通退役判定使用全量阻断项，包括其他租户对 APP 资源的引用及后续页面的引用。
- 普通退役保护有效固定依赖、别名、策略、未结束执行及当前安装的前一选择。草稿、一般 STAGED 编辑与已结束运行只作影响提示。安全退役可越过引用阻断，保留依赖方与原生历史。后续使用重新准入，禁止自动替换版本。已经派发的外部操作无法撤回。
- 废弃只允许 STAGED 版本。任何引用（含草稿和未发布的依赖方）都阻止废弃。废弃预检始终返回 `canRetire=false`，两类退役预检始终返回 `canAbandon=false`。提交时状态不符返回 `AGENT_SKILL_RELEASE_NOT_STAGED`，存在引用返回 `AGENT_SKILL_RELEASE_IN_USE`。成功回执动作为 `ABANDON`，状态为 `ABANDONED`。冻结内容保留，不能重新发布。真实操作人、原因和时间记录在不可变的 `agent_skill_lifecycle_action`，发布人和退役人保持为空。
- 四个 POST 仅提交 `metadataScope`、`expectedVersionNo`、`reason` 和 `idempotencyKey`。原因去除首尾空白后须有 1 到 1000 个字符。退役和废弃使用版本修订，删除使用目录修订。请求标识为 1 到 128 位，首位为英文字母或数字，其余可含字母、数字、点、下划线、冒号和连字符。
- 预检不锁定资格。提交按操作人请求键、原生选择与精确历史加锁，随后从原会话重新加载当前授权，校验 App、操作租户、主体、会话、动作权限、状态、修订和引用。重复请求及单独核对回执也要重新取得授权。会话失效或相应授权已撤回时拒绝写入及回执读取。普通退役遇引用返回 `AGENT_SKILL_RELEASE_IN_USE`。仅删除从未产生版本、选择、安装及历史事实的目录，有引用时返回 `AGENT_SKILL_DEFINITION_NOT_EMPTY`。冲突后需核对最新状态并重新确认。新 Run 按精确 ID 锁定版本并复核依赖闭包，覆盖 STAGED 试运行。草稿保存按作用域和 ID 锁定绑定版本，已废弃的资源不能再成为草稿输入。
- 成功写入与原生动作历史同事务。回执提供操作 ID、请求标识、动作、归属、对象、结果修订、状态及动作时间，省略原因和内部快照。重复的相同请求返回原回执，同键不同请求返回 `AGENT_SKILL_OPERATION_KEY_CONFLICT`。`GET /operations/{idempotencyKey}?metadataScope=APP|TENANT` 只返回同 App、同归属、同操作租户及同操作人的记录，并重新检查该动作权限，响应禁止缓存。
- 控制台在当前会话仅保留待核对的对象、动作、修订和请求标识。写入结果未知时仅自动查一次回执，刷新后即使目录已删除，仍可从 Skill 列表核对。查无回执不代表失败，重试需重新确认原请求。操作原因仅保留在当前编辑界面。

控制台提供 Skill 元数据维护和受控正文预览；可执行依赖必须通过发布校验并由 Agent Release 显式绑定。原生 Skill repository 只读，不提供自动 Skill 晋升、自安装或动态授予工具权限。

## Agent 策略修订

策略编辑在同一事务中退役旧修订并创建 ACTIVE 修订，保留原激活人与激活时间，另记退役人和退役时间。当前状态仅为 ACTIVE 或 RETIRED。引用仍须按原生规则校验目标版本的归属和状态，撤销覆盖也须评估实际生效的约束并通过放宽授权。

部署 `V20261212220530__agent_policy_active_retired.sql` 前检查 `SELECT count(*) FROM agent_policy WHERE status='STAGED'`，结果应为零。检测到旧暂存记录时迁移中止，保留原数据，须先核对历史修订与真实操作事实。迁移不删除记录、不自动激活、不补写操作人。

## Agent 目录启停

目录启停只改变该资源参与后续准入的资格。已有版本、冻结引用、当前选择、Alias 指向和 MCP 凭据绑定原样保留。停用 Alias 只阻止借该入口创建新线程，已固定发布版本的线程不跟随 Alias 切换。旧目标失效时，可在停用期间另行校验并改绑可用版本。改绑保留停用状态，启用仍要求独立权限。需要停止该版本所属 Agent 的运行时，应停用 Definition。

| 相对于 `/api/v1/agent-directories` 的路径 | 权限资源 | 可选 metadataScope |
|---|---|---|
| `/definitions` | `agent:definition` | APP、TENANT |
| `/aliases` | `agent:definition` | 与父定义相同 |
| `/capabilities` | `agent:capability` | APP、TENANT |
| `/skills` | `agent:skill` | APP、TENANT |
| `/mcp` | `agent:mcp` | TENANT |

入口要求 ADMIN 租户、SYS_USER、Bearer 和相应资源的 `:read` 权限与 ALL 数据范围。预检、提交与回执还要通过相应资源的 `:disable` 或 `:enable` 及 ALL 数据范围校验，APP 管理另要求 SUPER_ADMIN。新权限登记为 GLOBAL API，不主动向角色授权。App、操作租户和主体只从可信上下文取得。

- GET 集合路径需要 `metadataScope`。可按 `keyword` 在名称和编码中查找至多 100 字符的子串，按资源 ID 升序读取。每页 1 到 100 项，默认 20 项。下一页将 `nextId` 作为 `afterId`，末页没有后续游标。Alias 行额外返回父定义 ID 和精确发布 ID。
- GET `/{resourceId}/impact` 需要 `metadataScope`。返回当前资源修订、下一动作和可见的有效版本、启用别名及在途运行数。MCP 的版本数指绑定该连接的 ACTIVE 工具版本。其他租户、无权读取的资源或非本人线程的影响只以 `hasOtherImpact` 提示。预检不保留锁。
- POST `/{resourceId}/disable` 或 `/{resourceId}/enable` 只接受四个字符串字段，分别为 `metadataScope`、`expectedVersionNo`、`reason`、`idempotencyKey`。原因去除首尾空白后长度为 1 到 1000，标识规则同 Skill 退役。实际提交串行化同一请求键，取得原生发布锁和目标行锁，复查权限、修订、状态和依赖，再由同一事务更新目录与写入不可变的 `agent_directory_action`。该表为 SYS_USER 操作日志，记录资源及范围、操作租户、真实主体、动作、原因、请求摘要、前后修订、影响计数、时间与追踪标识。目录仍属可变配置，单独记录最后修改人。
- GET `/operations/{idempotencyKey}` 带 `metadataScope`，只允许原操作人在原 App 和操作租户核对同类资源的回执，重新校验原动作权限。提交成功和同请求重试返回相同回执，包含操作 ID、资源 ID、状态、结果修订与发生时间。未找到回执返回 `AGENT_DIRECTORY_OPERATION_NOT_FOUND`，不代表写入失败。标识复用于不同请求返回 `AGENT_DIRECTORY_OPERATION_KEY_CONFLICT`。
- 修订或状态变化分别返回 `AGENT_DIRECTORY_VERSION_CONFLICT`、`AGENT_DIRECTORY_STATE_CONFLICT`。恢复时核对目录的 ACTIVE 版本及精确依赖，Alias 另要求目标发布及其父定义可用，依赖失效返回 `AGENT_DIRECTORY_DEPENDENCY_UNAVAILABLE`。不自动迁移到其他版本。APP 共享技能的外部连接由执行租户在使用时核对。
- 新线程按别名和发布精确加锁。Run 创建、恢复和模型或工具派发前重新检查定义及其传递技能、能力、补偿能力和 MCP 连接。短事务在提交准入后释放锁，不跨外部网络调用持有。停用后即使立即恢复，停用前的 Run 或会话也不能沿用旧授权继续派发。已发出的副作用无法撤销，仍需记录受控结果、用量或未知状态。目录回执不表示远端调用已经终止。

## Agent 版本治理与目录清理

入口为 `/api/v1/agent-lifecycle`，沿用目录启停的资源路径、读取权限、ALL 数据范围和可信主体要求。Skill 仍走[技能退役接口](#skill-普通退役)。生命周期预检、提交和回执核对还要求下表中的动作权限与 ALL 数据范围，管理 APP 资源另要求 SUPER_ADMIN。新增的六项权限只登记到 GLOBAL API 目录，不自动授予角色。

| 资源路径 | 动作 | 前置条件 | 权限 |
|---|---|---|---|
| `/definitions`、`/capabilities` | `RETIRE`、`SECURITY_RETIRE` | 指定 ACTIVE 版本 | 所属资源的 `:publish`、独立的 `:security-retire` 分别对应两种动作 |
| `/definitions`、`/capabilities` | `ABANDON` | 指定未被引用的 STAGED 版本 | 所属资源的 `:manage` |
| `/definitions`、`/capabilities`、`/mcp` | `DELETE` | 空目录，MCP 仅限 TENANT | 所属资源的 `:delete` |
| `/aliases` | `UNBIND` | 已停用且无计划绑定 | `agent:definition:unbind` |

1. 对定义或能力调用 GET `/{resourceId}/versions`，传入 `metadataScope`，按版本 ID 升序读取。下一页把 `nextId` 作为 `afterId`，为空表示结束。结果包含版本 ID、业务版本、修订、状态和内容摘要，能力另有执行目标。
2. GET `/{resourceId}/impact` 传入 `metadataScope`、`action`，版本动作还要传 `versionId`。页码 `pageNo` 从 1 开始，两类列表的 `pageSize` 均默认 20，最大 100。预检返回当前修订、是否允许、阻断原因和直接及传递影响。总数、阻断数与在途数只统计可见项。无权读取的依赖、其他租户信息和非本人运行仅以 `hasOtherImpact` 提示，仍参与准入判断。
3. POST `/{resourceId}/{action}` 使用小写路径 `retire`、`security-retire`、`abandon`、`delete` 或 `unbind`。请求体传 `metadataScope`、`expectedVersionNo`、`reason`、`idempotencyKey` 四个字符串，版本动作另传字符串 `versionId`。修订取自预检对应的版本或目录。原因去除首尾空白后为 1 到 1000 字，标识规则同目录启停。提交按请求键串行化，在原生发布锁和行锁下重查权限、修订、状态及阻断项。冲突分别返回 `AGENT_LIFECYCLE_VERSION_CONFLICT`、`AGENT_LIFECYCLE_STATE_CONFLICT`、`AGENT_LIFECYCLE_IN_USE`。
4. 响应丢失时使用 GET `/operations/{idempotencyKey}` 和原 `metadataScope` 核对。仅原 App、操作租户、资源种类及操作人可查，并复核原动作权限。原请求重试返回同一回执，修改请求复用标识返回 `AGENT_LIFECYCLE_OPERATION_KEY_CONFLICT`。暂未查到返回 `AGENT_LIFECYCLE_OPERATION_NOT_FOUND`，不能据此断定请求未提交。

控制台的 Agent 与 Skill 引用检查均按可见记录分页，支持前后翻页和长列表页码跳转。跳页只读取目标页。翻页期间暂停提交，保留操作原因。若目标页因引用变化消失，或本页记录、阻断数、在途数与汇总不符，需从首页重新检查。每次预检在同一条 SQL 中判定可见性、计算汇总并读取当前页，跨请求不固定数据快照。

Agent 预检靠近末页时从末端取数，再按原顺序返回。越界页仍返回汇总和完整的准入判定。写入时在事务内重新检查全部引用并在数据库内生成不可变影响快照，应用层只接收执行结果。隐藏引用继续参与阻断，未经授权的详情不会进入回执。

Agent 目录、生命周期、Skill 和草稿删除的待核对标识按登录会话分别保存。浏览器存储暂时不可用时只能重读。列表损坏时，用户可保留原记录，或确认仅清除无法解析的部分。确认时再次检查会话和记录原文，内容已变化时保留新记录。修复只保留校验通过的核对字段，不提交业务操作，也不代表原请求已取消。恢复后查询回执仍须通过当前授权。

普通退役检查精确的补偿能力、Skill 和 Agent 版本、启用的别名、有效策略、当前安装的恢复目标及在途执行。普通与安全退役都保留冻结历史，仅当目标本身是当前选择时清空选择，不自动改选旧版本。安全退役允许存在阻断项，提交后禁止依赖该版本的新执行、恢复及后续模型或工具派发。已发出的外部调用仍需记录结果或核对未知状态，不级联撤销外部副作用。

废弃保留版本历史，校验草稿、物化结果及其他引用。清理空目录要求无历史版本、草稿、别名、计划、选择或安装事实。MCP 还要检查已保留的绑定、凭据历史、发现快照（含失败）、工具版本和 Skill 来源。解绑仅移除已停用的别名，保留已固定版本的线程。成功动作与不可变 `agent_lifecycle_action` 同事务写入。该表按 SYS_USER 动作日志保存归属、操作租户、真实操作人、原因、请求摘要、修订、影响快照、时间和追踪标识。回执不返回内部影响快照。

### 删除 Agent Studio 未提交草稿

在工作室核对定义、范围、草稿 ID 和修订，填写原因后再次确认。当前有未保存内容或保存请求时不能删除。没有管理权限的操作者只读取工作室安全摘要，无需读取草稿正文。已有发布或物化记录时不显示删除入口，提交时服务端仍会检查所有阻断条件。

- POST `/api/v1/agent-definitions/{definitionId}/studio/draft/delete` 仅允许 ADMIN 租户的 Bearer SYS_USER，要求 `agent:definition:read`、`agent:definition:delete` 和 `agent:definition` 的 ALL 数据范围。APP 共享定义另要求 SUPER_ADMIN。App、操作租户及操作人均取自可信上下文，事务内取得锁后重新校验当前权限。
- 请求携带 `metadataScope`（APP 或 TENANT）、字符串 `draftId`、字符串 `expectedVersionNo`（草稿修订）、非空 `reason` 和 `idempotencyKey`。定义、草稿或修订不匹配返回 `AGENT_DRAFT_VERSION_CONFLICT`。基于已有发布的草稿、已冻结草稿、存在版本、别名、计划、执行、选择或安装等历史的定义拒绝删除，返回 `AGENT_DRAFT_DELETE_BLOCKED`。只删除该草稿及其技能与能力绑定，保留定义和所引用的资源。
- 同一事务写入不可变动作日志 `agent_draft_deletion`，记录归属、操作租户、SYS_USER 操作人、草稿和定义 ID、前后修订、原因、请求摘要、操作标识、时间和追踪标识，不保存草稿正文。回执包含 `actionId`、`idempotencyKey`、`metadataScope`、`definitionId`、`draftId`、`versionNo` 和 `occurredAt`。删除后空草稿的修订比原修订高一，重建时须以当前空草稿修订保存，旧窗口不能覆盖新草稿。
- GET `/api/v1/agent-definitions/{definitionId}/studio/draft/delete/operations/{idempotencyKey}` 携带原 `metadataScope`，只查询已提交的删除回执。调用条件与删除相同。服务端核对 App、资源范围、操作租户、操作人和定义，再复验当前权限。响应使用 `no-store`，不含删除原因、正文或请求摘要。未找到匹配回执时返回 `AGENT_DRAFT_DELETE_NOT_FOUND`，原请求仍可能执行。
- 网络结果未知时工作室先查询回执。在同一标签页和登录会话中，刷新后可继续核对。浏览器只保留定义编号、草稿编号、修订、范围和请求标识。回执中的定义、草稿、修订、范围和请求标识必须与原操作匹配。结束核对只清除本地记录，不会撤销原请求。
- 原删除弹窗中仍可再次确认后按原请求重试。若首次请求未执行，重试会尝试完成删除。若已完成，复验权限后返回原回执，不删除后来重建的草稿。更改请求复用同一标识返回 `AGENT_DRAFT_DELETE_KEY_CONFLICT`。

## MCP 和外部能力接入

本节描述出站 MCP 客户端。让内部客户端发现和调用 SaaSForge 本地工具，见[入站 MCP Server](./inbound-mcp-server.md)。

MCP Tool 通过 Capability Gateway 执行；Resource、Resource Template 和 Prompt 作为已发布 Skill 的显式上下文引用，由原生加载器按需读取。发现目录本身不授予工具执行或上下文读取权限。连接、发现和发布均使用可信 App/Tenant/主体，不从 MCP 内容恢复安全上下文，也不接受远端提示自动降低风险或取消审批。

- `agent_mcp_connection` 保存 endpoint、transport、独立安全修订、出网策略、启用状态和配置审计主体。transport 只接受 `STREAMABLE_HTTP`。租户 STDIO 不进入应用进程。
- `POST /api/v1/agent-mcp-connections/{id}/discover` 使用 `agent:mcp:discover` 权限发起真实探测，在事务外完成网络调用，再锁定连接并核对配置版本、可信发现会话及本次凭据代次。
- 发现快照保存 Tool/Resource/Prompt schema、服务端计算的 digest、配置版本、安全凭据指纹、可信发现主体和时间。连接详情的 `recentDiscovery`、`discoveryCurrent` 与 `unavailableReason` 表示最近真实探测及当前可用性。最近失败不会被更早的成功掩盖。
- 发现结果只由服务端真实探测生成，调用方不能导入任意成功或失败快照。
- `POST /api/v1/agent-mcp-connections/{connectionId}/stage-tool` 需要 `agent:mcp:publish` 和 `agent:capability:manage`，两项均要求 ALL 数据范围。导入从当前配置对应的成功发现快照建立 TENANT Capability 的 STAGED 版本。调用方必须明确声明所需权限、风险、审批、幂等性、数据分类、超时和字节限额。schema 与 `x-saasforge-mcp` 精确绑定由服务端派生。
- `POST /api/v1/agent-capabilities/versions/{versionId}/publish` 发布已暂存的 MCP 工具，传入 `metadataScope=TENANT` 和 `expectedVersionNo`。此时需要 `agent:mcp:publish` 和 `agent:capability:publish`，均要求 ALL 数据范围。原生 `AgentCapabilityPublicationService.publish` 在推进 ACTIVE 前再次核对目录、修订、连接、最新发现及工具契约。发现、导入和发布分别提交，暂存成功的工具尚不可执行。
- MCP 工具发布仅创建或复用当前租户的 Capability 父记录与版本。可见目录中的同 App 共享同码能力不作为写入父记录或幂等重放结果；租户发布自己的同码版本时保留共享能力及其他租户版本。
- 发布后的 Capability 固定连接、配置版本、快照 digest、工具名和 schema digest。执行时在同一初始化会话内核对当前工具 schema，漂移会阻止 `tools/call`。相同 code/version 和内容仅在仍为 STAGED 时可重复暂存，内容变化会冲突。发布结果未明时先核对版本和操作记录，不能直接重复发布。
- 连接状态为 `ACTIVE` 或 `DISABLED`。启停通过独立目录接口推进连接修订，原安全修订与凭据绑定保留。停用时显示 `MCP_CONNECTION_DISABLED`，启用后需重新发现并发布新的受影响能力版本，再显式更新引用。
- `PUT /api/v1/agent-mcp-connections/{id}` 不接受 `status`，编辑配置保留当前状态。省略 `credentialBindings` 或 `egressPolicy` 时保留现有配置。提交 `credentialBindings: []` 设置无认证，提交 `egressPolicy: {}` 清除出站规则。每条认证选择提交 `header`、`scheme` 和租户凭据 ID 字符串 `credentialId`。连接详情只返回 Header 和认证方式，具备凭据读取权限时另返回凭据 ID。

客户端完成 initialize、协议协商、session 处理和 initialized 通知后才调用工具或资源；接受 JSON/SSE，按 JSON-RPC ID 匹配响应并跳过通知。接收 SSE 时即时答复服务端 ping，拒绝不支持的请求；收到匹配结果后立即关闭响应，不等待服务器关闭流。双向消息数量和回复次数也有上限。发现分页有上限，DNS、连接、TLS 和响应读取受整个操作截止时间约束，响应体有字节上限。不会自动重放可能已产生副作用的工具调用；session 失效使当前操作失败，下一次操作重新初始化。协议依据：[MCP 生命周期](https://modelcontextprotocol.io/specification/2025-06-18/basic/lifecycle)、[Streamable HTTP 传输](https://modelcontextprotocol.io/specification/2025-06-18/basic/transports)。

出网策略使用 `allowedHosts` 与 `allowPrivateNetwork`，空对象仅允许配置 endpoint 的公共 HTTPS 地址。DNS 校验结果固定到实际连接，保留原主机名进行 TLS 校验；重定向、自动重试、系统代理和 Cookie 被禁用。内网连接必须同时获得连接主机白名单、连接内网开关和平台 origin 白名单许可。

MCP 客户端默认装配。认证从当前 App/Tenant 的通用凭据选择 `API_KEY` 或 `BEARER`。绑定精确关联到规范 Header、完整 HTTPS 端点和安全修订。名称、描述及启停仍使用连接 CAS，启停和展示编辑可保留原绑定。修改端点或出口策略时，服务在同一事务重新校验并保存绑定。

就绪检查仅读取安全凭据状态和代次。认证协议会话固定该次接受的代次，对初始化、通知、发现、工具、资源、Prompt、SSE 回应和会话结束逐次核对当前执行事实与凭据。交互发现使用实际后台会话，工具和 Skill 使用持久化执行证明，Workflow TOOL 节点使用对应实例及当前尝试围栏。轮换、撤销或到期会拒绝旧会话的后续网络请求。轮换后重新发现可使 schema 一致的已发布工具重新可用。Skill 来源及目标环境发布证明依赖当前发现和凭据代次。

已有材料可按[Agent MCP 批次](../../security/credential-upgrade.md#agent-mcp-连接)离线采用。私人网络 origin 配置仍由平台部署维护。

## 当前验收口径

当前回归范围包含以下核心链路，外部服务的真实可用性仍需独立验收：

- 创建 Agent definition/release/alias。
- 创建 thread、提交 run、进程内 async job 执行。
- 受控模型轮次生成 tool intent。
- 本地 trusted Todo read tool 无审批执行。
- 高风险 Todo create-follow-up tool 进入审批等待。
- 应用重启后审批决策、恢复 run、执行 tool、写入 Todo。
- Agent Sandbox capability executor 可通过通用 Sandbox facade 执行受控进程，并返回安全结果与 artifact 引用。
- Workflow AGENT/TOOL/SANDBOX 外部执行节点已通过 app 层 resolver 接入，workflow core 仍只依赖通用 `WorkflowNodeExecutorResolver` SPI。
- MCP 连接管理、发现快照持久化、租户隔离、托管凭据用途和目标约束、schema digest、MCP Tool executor、Streamable HTTP client 和 Skill MCP 上下文来源校验。
- Skill Definition/Release、精确 Skill/Capability 依赖、Agent Release Skill 绑定、递归依赖校验、原生只读加载、applicability 过滤、resourceRefs 按需快照、不可变内容、发布/退役主体和跨租户 DB 约束。直接管理动作的统一幂等与发布重验差距见生命周期设计；中央审计接入已全部取消，后续按明确用例单独设计。
- run event 查询/重连、tenant/source app 隔离、幂等提交、重复审批决策、权限撤销拒绝和 usage ledger。

Skill/MCP 管理、真实 MCP 发现和受治理的工具发布使用当前确定性 Agent 回归门禁。知识、长期记忆与评测由外部服务拥有，接入按[外部服务契约](./external-services-contract.md)核对；端口存在不证明供应商已接入。资源管理新增要求及验收范围见[资源生命周期设计](./resource-lifecycle-design.md)。

## Agent Studio 草稿、预览与平台能力复用

Agent Studio 使用 `AgentDraft` 作为唯一可变配置，保存采用版本 CAS 与客户端 mutation id；草稿正文由 `AgentPayloadCodec` 保存规范 JSON 并计算摘要。预览先把当前草稿物化为不可变 `STAGED` Release，运行标记 `PREVIEW`，生产别名仍只能指向 `ACTIVE` Release。Preview capability gateway 会拒绝非 `READ_ONLY` 能力，且预览消息保留期最多 24 小时。

Studio 不再提供知识/记忆策略、知识 profile 目录或草稿评测入口。外部上下文和来源由服务端通用端口接入。提示词优化调用既有同步 AI use case `agent-prompt-optimizer`，产生正常 AI Invocation，只返回建议，用户明确应用后才改变本地草稿。

Agent 定时运行复用 Scheduled Task 的 Cron、时区、并发、misfire、重试和触发历史。调度 payload 只携带不透明 binding id。输入按规范 JSON 保存，触发时重新验证创建者会话和当前权限。Scheduled Task 的 SYSTEM requester 不作为 Agent 执行主体。

- Studio 的运行别名初始取自发布别名，之后独立编辑。默认创建后启用，也可先保存为停用。别名或依赖失效时仍允许停用已有计划。
- 创建并启用、重新启用和首次派发时，在当前 App 和租户内锁定并验证别名、目标版本及依赖。管理操作遇到不可用路由返回 `409 AGENT_SCHEDULE_ALIAS_UNAVAILABLE`，保留输入供修改。启停回执必须匹配当前定义、计划绑定和请求的目标状态。
- 同一次触发重试时先校验原请求并查找已受理回执。如果别名已改绑，不会按新目标再次创建运行。已有提交缺少对应回执时停止处理。

## 支持范围

仅服务端显式配置的 OpenAI-compatible 原生路由可执行；不支持的 Profile 在目录中被过滤，并在发布/预览/运行时返回 `AGENT_MODEL_PROFILE_UNSUPPORTED`。当前模型传输为 buffered，IM SSE 是持久事件投影，不宣称 token streaming 或 TTFT。共享 AI 的 streaming 能力保持独立。

数据库按当前初始化基线创建。运行时只读取现行持久化协议，存储、模型、工具与来源细则见本目录契约；部署验证按质量门禁执行。
