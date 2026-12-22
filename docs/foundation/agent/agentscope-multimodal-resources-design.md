# AgentScope 二进制、多模态与资源模板扩展

版本：scaffold-v2
日期：2026-10-14
适用范围：AgentScope Java 2.0.5 原生 Skill 的 MCP 资源模板、媒体附件、受控二进制和模型派发。

本文与 [外部上下文扩展设计](./agentscope-context-extension-design.md) 及 [工具、审批与 Skill 契约](./agentscope-tool-contract.md) 共同描述当前资源契约。统一管理、状态动作和依赖影响遵循 [资源生命周期设计](./resource-lifecycle-design.md)；新增管理规则是否已交付，以该文档的现状矩阵为准。本文不将运行时资源支持视为管理闭环或真实外部 Provider 已验收。

## 目标与约束

Skill 的 `resourceRefs` 支持 `MCP_RESOURCE`、`MCP_PROMPT`、`MCP_RESOURCE_TEMPLATE`。已声明引用可加载文本、图片、音频和受控二进制附件；资源模板由已发布字符串参数展开后，通过原连接读取。验收必须检查实际 SDK 消息、Provider 请求、JSON 持久化、重启恢复、来源失效和双 App/tenant 隔离，不能仅凭模型的自然语言回答认定支持。

正文与附件共用按需读取、会话快照和当前授权失效语义。不允许任意 URL 抓取、宿主文件、脚本执行、文件解压或动态能力授权。一般二进制数据作为不透明附件保留并提供受控运行时读取接口；自动理解取决于已授权模型或明确的解析能力，文件下载入口仍要求登录和 App/租户、绑定校验。

## 资源与媒体契约

1. **资源模板**：`MCP_RESOURCE_TEMPLATE` 包含 `connectionCode`、`uriTemplate`、字符串 `arguments` 和 `required`。模板与普通资源分别发现，保留冻结快照及描述摘要；读取前核对同一初始化会话里的模板描述。按 RFC 6570 的字符串标量契约展开，不接受 list/map 参数；缺失或多余变量、非法 URI、超长结果明确拒绝。资源 URI 只是 MCP 请求参数，平台不直接访问该 URI。
2. **二进制内容**：严格检查 Base64、MIME、字节上限和媒体头。PNG/JPEG/WebP/GIF 归为 IMAGE，WAV/MP3 归为 AUDIO，其余 MIME 作为不透明 BINARY。媒体头检查不等于完整文件格式解码。附件以规范 MIME 和字节内容计算 SHA-256，保存大小、类型和 Base64 正文；每个附件最多 256 KiB，每个 Skill 累计最多 1 MiB、16 个附件，外部文本合计最多 64 KiB。`resources/read` 与 `prompts/get` 的传输响应上限为 2 MiB，其余 MCP 操作为 512 KiB。
3. **快照与读取**：附件按内容摘要存入 JSON workspace，manifest 最后写入；状态与工具结果仅保存 `agent-skill://sessionId/skillReleaseId/sha256` 引用。受控读取校验当前会话、已发布 Skill 目录、manifest 成员、来源授权与有效租约，恢复时重新校验类型、大小和摘要。同一会话及重启复用经校验的快照，新会话重新读取；连接禁用、配置/发现变化、撤权或来源过期会阻断复用并失效派生会话，保留普通正文。
4. **多模态派发**：原生 Skill 工具结果携带 ImageBlock / AudioBlock 的内部附件引用；受治理模型入口在授权后解析为媒体数据，并转换为 Provider 内容块。内部引用不会作为网络地址外发。普通二进制只提供附件说明及受控 runtime reader，不能伪装成文本或系统指令。
5. **模型能力与预算**：模型 Profile 声明输入模态，缺省为 TEXT；不支持所需模态时明确拒绝。计量与压缩使用相同的文本/媒体预算规则，Base64 不作为普通文本计量。原生请求仍受总大小、Run 预算、截止时间、来源和正文保留期限制。Profile 声明可接受某模态不等于对应真实 Provider 已完成验收。
6. **编辑与错误反馈**：Skill 外部引用编辑器使用显式类型及参数配置，并说明图片/音频按模型能力传递、一般二进制按附件保存。可选引用仅对已授权请求的明确网络或截止时间失败保存缺失标记；格式、权限、协议、能力和预算失败仍阻断。

## 快照格式与审计

当前 MCP 发现快照统一保存 `tools`、`resources`、`prompts`、`resourceTemplates`，成功快照使用这四组数组的完整摘要。无模板用空数组表示并参与摘要；缺少模板字段或沿用旧摘要的快照拒绝进入当前契约。可选 `resources/templates/list` 仅在首屏返回 `-32601`（method not found）时按空模板目录处理，后续分页、传输或授权错误仍失败；这不构成历史持久化快照的兼容分支，已声明模板仍必须实际存在。

发现快照保持不可变发现事实，保留可信 `discoveredBy` 与精确 App/tenant。附件沿用技术过程 `agent_scope_workspace_entry` 与来源关联表 `agent_scope_source_dependency`，不伪造创建人或执行主体。本次仅修订设计文档，不修改表或 migration；全新数据库使用当前完整初始化基线，已交付 migration 不回改。

SDK 状态由 `AgentScopeStateCodec` 保存当前版本 envelope，经现有 JSON payload codec 校验上下文和摘要；恢复严格核对 `sdkVersion`、`codecVersion`、`kind` 与正文。当前支持的格式可在重启后恢复，不承诺旧 JSON codec 或不完整历史状态可读，不自动迁移或补造缺失快照。

## 验证范围

- RFC 模板操作符、字符串转义、Unicode、缺失/多余变量、重复模板、描述漂移、可选模板目录返回空数组，以及缺少模板字段或完整摘要不匹配时拒绝。
- 文本/媒体混合、嵌入资源、损坏 Base64、类型冲突、超限、图片/音频头、未知普通二进制、模型不支持模态。
- 实际 SDK 工具加载和 Provider 序列化、状态中只有附件引用、重启后还原媒体、摘要和运行预算一致。
- 两 App/tenant、读取前后与恢复前的当前授权、无宿主文件、前后端回归及本地受控 MCP 验收。

当前源码核对入口为 `AgentMcpDiscoverySnapshot`、`AgentSkillContextPayload`、`ScopedAgentSkillContext`、`AgentScopeStateCodec`、`AgentScopeModelMedia` 和 `StreamableHttpAgentMcpClient`。这些契约及测试用例不构成本轮测试执行结果；本次仅做文档核对。受控 MCP、模拟 Provider 序列化、本地持久化及真实外部 Provider 验收须分别记录，未运行的外部模态不能标记为通过。

协议依据：[MCP Resources](https://modelcontextprotocol.io/specification/2025-06-18/server/resources)、[MCP Prompts](https://modelcontextprotocol.io/specification/2025-06-18/server/prompts)、[RFC 6570](https://www.rfc-editor.org/rfc/rfc6570)。
