# AgentScope 工具、审批与 Skill 契约

本契约对应 AgentScope Java 2.0.5。SDK Toolkit、ToolSuspendException、ToolResultBlock 与 Skill middleware 只存在于 `agent/adapter/agentscope`。原生适配复用平台 Capability Gateway、MCP Connection 和 Sandbox facade。

本文描述当前执行契约；目录启停、版本发布/退役/废弃、依赖预检与删除治理统一见[资源生命周期设计](./resource-lifecycle-design.md)。其中待实现的管理能力不由本文的运行时支持推定为已完成。

## 工具身份与准入

每个发布绑定的 Capability Version 生成独立 SDK 工具名 `cap_<version-id>`。模型可见 schema 递归移除 `x-saasforge-*` 扩展，其中的路由、凭据引用和执行配置由服务端保留；业务 schema 本身的属性名不作猜测性删除。

`agent_tool_call.sdk_tool_call_id` 保存原始 SDK 调用身份；平台工具主键仍是 bigint。`tenant_id + source_app_id + run_id + sdk_tool_call_id` 唯一。工具参数直接保存规范 JSON 并固定摘要，恢复时不能更换 Capability Version、参数或幂等键。

锁顺序是 session root → Run → 工具/审批/预算。每次实际准入重新恢复可信身份并校验 lease fence、权限、发布绑定、策略、期限和预算。Gateway 在短事务内取得唯一执行权并预占工具调用、写操作预算，提交后才调用 executor。工具默认串行，SDK 自动重试次数为一次。运行观察不决定下一步推理动作。

## 审批与恢复

需要审批的调用产生单独审批记录和冻结 JSON 参数，原生工具抛出 SDK ToolSuspendException。SDK 返回 TOOL_SUSPENDED 并保存 pending 消息；宿主只在 SDK 状态保存成功后才能把 Run 发布为 WAITING_APPROVAL。

审批决定通过 AgentApprovalService 保存真实决定主体、事件与动作历史，禁止自批。宿主核对服务端审批和原始 SDK 待处理调用后，由 AgentScope 恢复工具执行。工具消费审批时继续验证精确 Run、任务、step、工具、参数摘要、期限和当前策略。同轮每个工具独立审批。

已成功回执在重新授权后返回保存结果。EXECUTING/UNKNOWN 不重发，同一 Run 的其他新 SDK 调用 ID 也不能绕过未知结果。拒绝、过期、失效会话和撤权停止执行。原生适配将致命结果转换为 SDK 暂停，避免 SDK 将异常当成普通错误结果后继续生成重试；宿主必须将非审批暂停收敛为失败。

## 外部调用和计量

工具接入保留现有业务、MCP、Sandbox 幂等键。MCP 初始化、发现和 schema 校验完成后才派发 tools/call；派发后丢失有效回执以独立类型字段 outcomeUnknown 表示，不能由工具 JSON 伪造审批或确定结果。Sandbox 的 UNKNOWN/TIMED_OUT，以及带不确定副作用的 FAILED，明确停止原生循环。

已知回执与额外实际用量在同一事务持久化。已在派发时收费的 TOOL_CALL/WRITE_ACTION 不重复收费，成功回执重放不新增用量。未知结果保留已发生派发的预算事实。晚到回执不能把 UNKNOWN 改回可执行状态。

## Skill 边界

ReleasedAgentSkillRepository 只解析当前 Release 固定的 Skill 及其精确依赖闭包。校验 App/tenant 可见性、ID、版本、状态、内容 hash、循环和数量上限；写入、删除、升为可写均拒绝。Skill 正文不会授予 Capability 权限，resourceRefs 不会自动转换为宿主文件或任意资源读取。

加载先按绑定的 `skillReleaseId` 查询，再在该版本自身的 App/tenant scope 下核对 code/version。名称优先级只用于首次选择：租户随后创建同名 Skill 不会替换已冻结的 APP 共享版本；重新创建运行时仍使用原 ID。退休、内容变更或当前授权失效仍拒绝执行。

Agent Release 创建、发布依赖准入与原生加载共用 `AgentSkillDependencyTraversal`：最多 1,000 个不同 Skill Release、最长依赖路径 64 层，根节点计入数量与深度。计数包含尚未完成的祖先，重复节点不重复占额；复用已验证子树时仍按其高度校验当前路径，避免遍历顺序掩盖超深依赖。超限返回 `AGENT_SKILL_DEPENDENCY_LIMIT`，循环返回 `AGENT_SKILL_DEPENDENCY_CYCLE`；创建入口保留循环错误的 HTTP 400。数量上限不替代模型输入预算，较大的目录仍可能触发上下文准入限制。

HarnessSkillMiddleware 使用冻结仓库、空 MarketplaceStager 和 noShell，提供只读 Skill loader。SDK 在装配期间关闭内置 Web、宿主文件、Shell、tools.json、动态 Skill 和动态子 Agent。宿主核对工具注册表中的名称和实例，冻结内容及其传递依赖纳入后续模型/工具派发前的来源再授权。

## MCP 加载边界

连接经实际发现获得冻结快照，指定工具经发布成为 Capability Version，再由 Agent Release 显式绑定。每次执行通过既有 Gateway 校验权限、预算、连接版本和工具 Schema；Skill 声明 Capability 依赖只检查其可用性，不会自动把工具加入白名单。

当前实际网络适配为 HTTPS Streamable HTTP，协议版本固定为 `2025-06-18`。本地或私网测试必须同时声明连接允许的主机、连接私网许可和服务端允许的 origin；TLS 校验、DNS 固定、禁重定向与禁自动重试继续生效。发现结果包含 resources/prompts 不会自动授权加载；只有 Skill 的显式资源引用经当前租户、连接配置、发现快照及参数契约验证后，才通过已授权连接调用 resources/read 或 prompts/get。其他 transport 未实现。

## 验证边界

使用实际 AgentScope Harness、真实 PostgreSQL 与JSON State 验证暂停、重建、批准恢复、重复恢复、同轮独立审批、拒绝/过期/自批/撤权、两 App 同名 MCP 与受控 Sandbox 调用。外部 HTTP 和 Sandbox 是受控 fixture；这不表示生产 MCP 服务或实际 Sandbox Provider 已通过验收。

新增 SDK 调用身份属于技术执行回执关联；操作主体与发起来源仍使用既有 Run、审批决定和任务引用，不新增伪造创建/修改主体。

`resourceRefs` 支持已发布的 `MCP_RESOURCE`（connectionCode、uri、required）、`MCP_PROMPT`（connectionCode、name、字符串 arguments、required）及 `MCP_RESOURCE_TEMPLATE`（connectionCode、uriTemplate、字符串 arguments、required）。在原生 Skill 正文首次加载时解析当前租户连接，冻结连接 ID、配置及发现快照，校验实时描述摘要后读取内容。模板按 RFC 6570 字符串标量契约展开，参数集合必须完整且无多余项；不支持 list/map 变量。平台不直接访问展开后的 URI，只通过已授权 MCP 连接 resources/read。外部内容不授予 Capability，也不提升为系统消息。每个 Skill 最多 16 项外部引用、文本合计 64 KiB。

`applicability` 只支持可信身份的 principalTypes、authenticationMethods、tenantTypes 和全部 requiredPermissions。各条件同时满足才进入目录；任一传递依赖不匹配时根 Skill 一同隐藏。未知字段、空条件数组或无效类型在发布依赖准入和运行前拒绝。字段留空应省略，空对象表示无额外条件。

外部内容以JSON workspace 快照保存，同一会话与重启复用，新会话重新读取；MCP_CONTEXT 来源与 Skill 来源在读取、派发和恢复前重新校验。连接禁用、配置/发现改变、权限或凭据授权撤回会拒绝复用并按现有失效机制清理派生状态。网络请求位于来源事务之外，读取后再次授权。必需读取失败会锁定本次运行的错误，避免 SDK 吞掉加载异常后继续生成成功答案；可选引用仅对明确网络/截止时间失败保存缺失标记，授权、协议、格式及大小错误仍失败。

Resource 的 blob 及 Prompt 的 image/audio/embedded resource 按 MIME、严格 Base64 和媒体头进行验证；不解压或执行文件。每附件最多 256 KiB，每 Skill 累计最多 1 MiB、16 个附件。resources/read 与 prompts/get 的传输响应上限为 2 MiB，其余 MCP 操作仍为 512 KiB。PNG/JPEG/WebP/GIF、WAV/MP3 进入对应媒体通道，其余 MIME 作为不透明 BINARY 附件。支持的 MIME 不等于完成文件格式解码或供应商验收。

附件按内容摘要存入已有JSON workspace，manifest 最后写入；状态与工具结果只保存 `agent-skill://sessionId/skillReleaseId/sha256` 引用。运行时读取要求当前会话、已发布 Skill 目录、manifest 成员、来源授权及有效租约；恢复时重新校验类型、大小和摘要。普通二进制可经受控 runtime reader 取得，没有绕过文件模块的公开下载接口。原生 Skill 工具的图片/音频引用在受治理模型派发前解析，详见 [多模态与资源模板设计](./agentscope-multimodal-resources-design.md)。

所有加载通过原生 Skill 与来源治理链路完成，详见[外部上下文扩展设计](./agentscope-context-extension-design.md)。

## 本地工具声明与发布序号

本地工具提供者声明能力编码、输入输出 schema 和完整部署清单摘要。Capability 的原生发布序号不参与执行器身份匹配；后续发布仍需满足相同编码和完整 schema，以及所属模块的治理与授权约束。目标绑定中的版本值是当前执行器部署契约摘要，不能填入固定的 `1`。

部署启用内置待办工具时，需要提供 `saasforge.agent.local-tools-deployment-manifest`，值为涵盖可执行代码、传递依赖和行为配置的真实 SHA-256 清单摘要。未声明时不注册相应可安装工具 Handler，待办规则仍按其独立配置装配。此配置不表示外部 Provider 已通过验收。
