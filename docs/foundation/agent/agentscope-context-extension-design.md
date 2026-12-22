# AgentScope Skill 外部上下文扩展设计

版本：scaffold-v2
日期：2026-10-14
适用范围：AgentScope Java 2.0.5 原生 Skill 的显式 MCP 上下文引用、适用规则、会话快照和来源再授权。

本文描述当前资源读取契约，与 [工具、审批与 Skill 契约](./agentscope-tool-contract.md) 及 [多模态与资源模板设计](./agentscope-multimodal-resources-design.md) 配套。Tool、Skill、MCP 的统一管理、状态动作和依赖影响规则见 [资源生命周期设计](./resource-lifecycle-design.md)；其中新增管理规则的交付状态由该文档的现状矩阵限定，不能由本文的运行时能力推导为已实现管理入口。

## 使用方式

Skill Release 的 `resourceRefs` 只加载显式发布的引用，每项可声明 `required`：

| 类型 | 引用内容 | 读取方式 |
|---|---|---|
| `MCP_RESOURCE` | `connectionCode`、`uri` | 通过该连接调用 `resources/read` |
| `MCP_PROMPT` | `connectionCode`、`name`、字符串 `arguments` | 通过该连接调用 `prompts/get` |
| `MCP_RESOURCE_TEMPLATE` | `connectionCode`、`uriTemplate`、字符串 `arguments` | 校验并展开已发现模板，再通过该连接调用 `resources/read` |

发现目录不会自动注入 Skill，也不允许模型选择任意连接或 URI。当前内容支持文本、图像、音频和受控二进制附件；媒体类型、附件读取与预算见 [多模态与资源模板设计](./agentscope-multimodal-resources-design.md)。外部正文作为带来源的参考内容附在 Skill 中，不提升为系统角色，不扩展 Capability 白名单。

正文采用按需读取与会话快照：首次加载该 Skill 正文时读取已声明的外部上下文，成功内容存入受控虚拟 workspace。同一会话及进程重启在当前授权、来源和租约校验通过后复用快照，新会话重新读取。冻结快照固定已读取内容，不延长权限，也不允许在失效后自动换用新连接或新发现结果。

`applicability` 只支持来自可信 SecurityContext 的 `principalTypes`、`authenticationMethods`、`tenantTypes` 和全部满足的 `requiredPermissions`。空对象表示没有额外条件，未设置的字段应省略；未知字段、空条件数组或错误类型拒绝，不执行任意表达式。不匹配的 Skill 不进入原生目录；任一传递依赖不匹配时，依赖它的根 Skill 一同不可选。来源权限在后续使用与历史读取时继续校验。

## 读取、失效与持久化

- MCP Client 使用 HTTPS Streamable HTTP，协议版本固定为 `2025-06-18`。初始化、凭据授权、TLS、DNS 固定、禁重定向、禁自动重试、截止时间和响应大小上限继续生效。资源、模板和 Prompt 读取前核对服务端能力、冻结成员描述及参数契约。
- 每个会话使用前冻结连接 ID、连接配置摘要和发现快照 ID/摘要，绑定当前 App/tenant。Skill 的共享定义可在不同租户通过同一连接编码解析各自连接；快照按会话独立保存，不能串读。
- 成功发现快照的摘要统一覆盖 `tools`、`resources`、`prompts`、`resourceTemplates` 四组数组；没有模板时保存空数组并仍参与摘要。缺少字段、摘要不匹配或连接版本不一致均拒绝，不保留旧无模板快照摘要的兼容分支。
- `MCP_CONTEXT` 来源验证器在正文读取、模型/工具派发和恢复前检查连接可用、配置/发现版本、当前权限与凭据授权。连接禁用、配置/发现改变、撤权或来源过期会拒绝复用，并按会话来源失效机制阻断访问与执行，保留普通正文；历史快照不能绕过这些检查。
- `agent_scope_workspace_entry`（技术过程）保存 JSON 快照，`agent_scope_source_dependency`（关联动作）记录来源。可信 Run、session fence、App/tenant、摘要、TTL 与保留期约束继续生效；本次文档修订不新增表或 migration。
- 每个 Skill 最多 16 个外部引用、外部文本合计最多 64 KiB；读取限时不超过剩余 Run 时间与 15 秒。必需内容读取失败锁定本轮错误，SDK 捕获异常后也不能继续生成成功结果。可选引用仅在已授权且收到明确网络或截止时间失败时保存缺失标记；权限、作用域、配置、协议、格式和大小错误均阻断。
- 原生 Skill 目录枚举不预读外部正文。显式 MCP 发现及原生安装准备可在事务外探测描述；最终锁内检查只读取已持久化事实。运行时正文网络读取同样在事务外执行，完成后重新恢复当前身份、校验来源并保存快照，之后才能交给模型。

## 验证边界

验收覆盖条件过滤及依赖传播、未知字段、两 App/tenant、懒加载、不重复读取、进程重建、撤权/禁用/配置及发现变化、网络失败、缺少能力、无效参数、内容超限和 SDK 捕获异常后的停止行为。媒体与模板的补充检查见配套设计。装配需验证 ApplicationContextRunner 与应用 context smoke，界面需验证 Skill 编辑器与真实会话交互。

当前源码核对入口为 `AgentMcpSkillContextService`、`ScopedAgentSkillContext`、`AgentMcpDiscoverySnapshot` 与 `AgentMcpSkillResourceAdmission`；相关测试提供受控验证用例。本文的验收项目不表示本轮执行了这些测试，本次仅修订文档。真实模型和生产 MCP 服务须按具体 Provider 独立验收，受控 fixture 结果不能替代外部验收。

实时订阅、每轮自动刷新、发现目录自动注入、模型任意生成模板参数及新增 transport 不属于当前契约；已发布字符串参数的显式模板展开属于当前能力。

协议依据：[MCP Resources](https://modelcontextprotocol.io/specification/2025-06-18/server/resources)、[MCP Prompts](https://modelcontextprotocol.io/specification/2025-06-18/server/prompts)。MCP 定义发现与读取协议；会话快照、来源撤权和上述发布约束属于本平台契约。
