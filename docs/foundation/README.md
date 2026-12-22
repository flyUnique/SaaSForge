# 基础能力文档索引

版本：scaffold-v2
日期：2026-10-24

## 当前契约和运维

| 能力 | 文档 |
|---|---|
| 事件 | [事件协议与派发](./event/event-design.md)、[派发模式图](./event/event-processing-modes.svg) |
| 中央审计 | [独立能力与按需接入设计](./audit/integration-design.md) |
| 异步任务 | [持久化、任务、恢复和回写](./async-task/persistence-design.md)、[架构图](./async-task/async-task-architecture.svg) |
| 通知 | [THREAD/MQ 投递、可靠受理与恢复](./notification/delivery.md) |
| 数据交换 | [完整内容、隔离候选和独立审核](./data-exchange/implementation-contract.md) |
| BI | [查询、校验、预览与时间契约](./bi/implementation-contract.md) |
| 定时任务 | [定义与执行作用域](./scheduled-task/definition-scope.md) |
| 数据留存 | [资源目标、期限、保留锁与任务恢复](./retention/resource-retention.md) |
| Workflow | [模板、节点、图运行与持久化](./workflow/persistence-design.md) |
| OCR | [输入文件与直接 URL](./ocr/source-input.md)、[运行时厂家路由](./ocr/runtime-routing.md)、[统一版面、坐标和字段来源](./ocr/layout-contract.md)、[火山引擎接入](./ocr/volcengine-provider.md)、[华为及本地原生协议](./ocr/huawei-local-provider.md) |
| 文件解析 | [来源、文档路由、数据加工、采纳与投递](./file-parsing/implementation-contract.md)、[自动区域检测](./file-parsing/region-detection.md)、[组合版面与抽取策略](./file-parsing/advanced-extraction.md)、[后置质量评估与持久修复](./file-parsing/post-quality-repair.md)、[持久预处理与变体](./file-parsing/preprocessing-recovery.md)、[Golden 调试与诊断](./file-parsing/golden-debug.md)、[单工具在线调试](./file-parsing/single-tool-debug.md)、[OCR / AI 配置与调试](./file-parsing/ocr-ai-configuration.md) |
| AI | [模型目录、选择、生效边界与调用证据](./ai/model-selection.md) |
| Agent | [运行集成](./agent/runtime-integration.md)、[模型](./agent/agentscope-model-contract.md)、[工具](./agent/agentscope-tool-contract.md)、[状态](./agent/agentscope-storage-contract.md)、[来源/输出](./agent/agentscope-source-output-contract.md) |
| Skill/资源 | [上下文扩展](./agent/agentscope-context-extension-design.md)、[多模态与资源模板](./agent/agentscope-multimodal-resources-design.md)、[工作区导航](./agent/agent-workspace-navigation.md) |
| 入站 MCP Server | [内部客户端和工具注册](./agent/inbound-mcp-server.md) |
| Tool / Skill / MCP 生命周期 | [状态、管理动作、依赖与在途执行的统一设计及实现差距](./agent/resource-lifecycle-design.md) |
| IM | [集成](./agent/im-agent-integration.md)、[HTTP 协议](./agent/im-http-protocol.md)、[流式](./agent/im-streaming.md)、[运维](./agent/im-operations.md) |
| 外部知识、长期记忆与评测 | [职责、通用端口、来源与授权](./agent/external-services-contract.md) |
| Sandbox | [集成与运维](./sandbox/integration-and-operations.md)、[操作信封](./sandbox/contracts/v1/operation-envelope.schema.json)、[操作结果](./sandbox/contracts/v1/operation-result.schema.json) |
| 云函数 | [异步调用和回写](./cloud-function/async-api-callback-design.md)、[多云运维](./cloud-function/multi-cloud-operations.md) |
| 缓存 | [接入和运维](./cache/operations.md) |
| 元数据 | [内容历史契约](./metadata-change/contract.md)、[本地版本发布](./metadata-release/publication.md)、[通用选版](./metadata-release/generic-routing.md)、[发布操作](./metadata-release/report-promotion-operations.md) |
| Ledger | [快照、钻取和当前授权下溯源](./ledger/README.md) |

没有独立说明的能力，阅读 [模块目录](../../backend/saasforge-modules/pom.xml)、Domain/port 和自动配置，而不链接已经剥离的源仓库规格。

验证按 [质量门禁](../scope/quality-gates-scope.md) 执行，保存当前源码对应的测试和部署结果。数据库从现行初始化基线创建；不包含源系统数据切换或旧格式恢复工具。

验证结果按源码版本和环境单独记录，入口见验证记录索引（历史资料已从开源副本移除）。已完成的实施计划不作为当前能力契约；生命周期设计中的真实待实现项仍保留明确边界。
