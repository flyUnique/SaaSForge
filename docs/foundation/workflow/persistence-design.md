# 工作流持久化与运行契约

版本：scaffold-v2
日期：2026-10-02
范围：版本化模板、图运行、节点、草稿、业务引用与恢复

## 事实源与边界

Workflow 保存编排事实，不保存行业表单主数据。实例固定实际模板、版本、模式和摘要；业务模块自己维护领域记录，可单向引用实例或节点。所有表间关联使用逻辑引用，所属应用服务校验存在性、状态与作用域，删除或解除引用显式执行；基础模块通过自身端口访问业务能力，不注册行业模板或表单 Handler。

模板为 APP 元数据，App/tenant 共享与显式覆盖按自身查询契约选择。实例、节点、Attempt、Signal 和事件为租户运行事实，来源 App 显式传递，不回退默认 App。

## 模板与发布

模板必须显式提交 `flowMode=GRAPH`、`graphDefinition` 和每个节点顶层唯一的 `nodeType`；缺失或非现行格式拒绝。API 的设计器数据仍为 `graphDefinition.designerPayload`，持久化只写 `designer_payload`，拒绝 `graph_payload.designerPayload` 嵌套旧格式。顺序流程使用线性图表达。

当前只有图运行引擎，`flowMode` 是模板、实例和发布摘要中的固定契约标识，不是用户可切换的运行选项。前端不显示模式筛选、模式列或模式统计；设计器的编辑、分析、端口同步及运行检查均直接使用图流程路径。API、导入和运行快照入口仍拒绝非 GRAPH 或缺失标识的输入，不提供自动转换或顺序运行回退。

现行模式和界面清理的实际核对记录见工作流模式核对（历史资料已从开源副本移除）。

workflow_template 使用 flow_code/version 和不可变内容摘要；nodes_payload 保存节点定义，领域模型负责校验和编译。草稿编辑、发布、归档锁定精确模板版本后做状态校验/CAS。新实例只使用已发布版本，历史实例不跟随模板修改。

模板行保存可信创建/修改主体与注入 Clock 时间。`WorkflowTemplateTransitionValidator` 核对真实持久行的精确身份、状态、版本计数和合法前后转换；安装入口另校验已授权 owner，所属 Repository 与 SQL 继续执行精确作用域和 CAS。当前不追加中央 `audit_log`，未来按[明确用例](../audit/integration-design.md)接入；原生安装 journal 和发布资格保持原契约。

发布分为外部编译准备和短事务提交。准备绑定 App/Tenant、caller、auth revision、草稿版本与 digest；长耗时外部探测不放在数据库锁内。提交重新验证状态、当前授权、引用和编译期承诺后才发布。

草稿修改与管理发布必须提供 `expectedAuthoringDigest`、`expectedRevisionDigest`，缺失或不匹配均拒绝。发布准备同时固定执行内容摘要与完整编辑修订摘要；短事务锁定精确草稿后无条件核对两者，编译期间只改名称、说明或设计器布局也会使原准备失效。执行内容 hash 保持独立于布局，管理入口不保留省略摘要的发布重载。

内容历史遵循[统一元数据版本契约](../metadata-change/contract.md)，APP 共享与 TENANT 私有按 flowCode 分别查询；不能用运行时租户覆盖目录拼接历史。版本查看与比较只读原生模板，发布、归档和运行实例的固定引用仍由 Workflow 自身负责。

通用节点示例（业务 formCode 需显式注册 Handler）：

```json
{
  "nodeKey": "submit_details",
  "nodeName": "提交资料",
  "nodeType": "FORM",
  "ownerType": "CUSTOMER",
  "viewCode": "form.details",
  "sortNo": 10,
  "required": true,
  "actionSchema": { "actions": ["save_draft", "submit"] },
  "config": { "form": { "formCode": "details", "schemaVersion": 1, "fields": [] } }
}
```

ownerType 是符合 `[A-Z][A-Z0-9_]{0,29}` 的责任 code 值对象，保留 CUSTOMER/PLATFORM/EXTERNAL 常量，接入 App 可声明自己的合法 code。code 只表达责任，由所属 App 的显式策略解释，不决定认证身份或权限；viewCode 选择前端渲染器，formCode 选择服务端业务 Handler。动作、Schema 和表单配置随模板固定到运行节点，不能用配置中的客户端身份覆盖可信上下文。

## 接入契约

接入方显式注册 Handler、责任授权与当前资源策略，缺少策略时拒绝执行。责任 code 必须符合格式约束，不能用它恢复安全身份。运行节点固定发布时的动作集合；保存、提交等写入必须在该集合中显式允许，缺少动作声明不能获得默认写权限。

实例必须固定非空 `template_id` 与 `expected_content_hash`，不再保存 `current_node_key`；`workflow_node`、`workflow_event` 顺序表已删除。

## 表与审计分类

| 表/模型 | 事实 |
|---|---|
| workflow_template | 可维护的版本化配置；APP 与显式 tenant override |
| 模板维护主体与原生安装 journal | 真实创建/修改及发布字段、精确状态转换校验和安装/恢复动作；当前不追加中央摘要 |
| workflow_instance | 固定模板来源和运行生命周期 |
| workflow_run_execution_authority | 不可变运行授权事实。手动启动同时保存发起人作用域内的请求编号和摘要，不重复保存输入 |
| workflow_node_run / workflow_node_attempt | 图运行节点与每次执行过程 |
| workflow_token | 图控制流 token |
| workflow_signal_subscription / signal inbox | 外部等待及消费事实 |
| workflow_approval_task / workflow_approval_decision | 审批过程与不可变决定 |
| workflow_join_snapshot / workflow_branch_snapshot | 固定收敛/分支运行事实 |
| workflow_run_event | 图运行追加事件 |
| workflow_join_arrival | 图运行收敛到达事实 |

实际字段和约束以[结构初始化基线](../../../backend/saasforge-app/src/main/resources/db/migration/V20261117102500__initialize_platform.sql)与当前持久化 Entity 为准；此处不是完整 schema 或数据库执行证明。

## 设计器中的 HTTP 端点

设计器按编码和名称检索端点。选项同时显示两者，保存时使用选定端点的标识。同名端点应核对编码，搜索条件变化后旧结果不能覆盖新结果。选择端点需要 `http-client:profile` 的 ALL 数据范围、`http-client:profile:read`、`http-client:profile:write` 及 `credential:material:use`。缺少条件时，画布和节点面板说明原因，不加载候选项。已保存的引用仍由服务端按发布及执行时的授权和端点策略校验。

端点管理页在只剩读取权限时保留受权列表并关闭编辑器。切换会话或失去读取范围时清除原有结果，不复用原会话的请求和草稿。

## 控制台手动启动

工作流运行页和已发布模板行提供手动启动。操作人必须持有效的 `SYS_USER` Bearer 会话、`workflow:run:start` 和 `workflow:run` 的 `ALL` 数据范围。仅有启动权限的用户可按编码检查版本、提交、核对自己的回执，不会请求模板目录或运行列表。查询运行列表和打开详情仍需独立的运行态读取授权。已有 `POST /api/v1/workflows/runs` 保持独立的程序化启动契约。

1. `GET /api/v1/workflows/runs/manual/preview?flowCode=...` 以可信 App 和实际运行租户选择有效发布版。优先使用租户覆盖版，其次使用同一 App 的共享版。返回实际作用域、版本、确认摘要、START 的参数声明及可能产生外部影响的节点类型。没有有效声明时拒绝启动，不回传节点配置或凭据。指定版本只用于核对当前有效版本，不能选择历史版本绕过发布策略。
2. 用户检查应用、租户、版本和调用影响，再次确认后提交 `POST /api/v1/workflows/runs/manual`。请求仅包含 `requestId`（UUID v4）、`flowCode`、`version`、`confirmationDigest` 和 `input`。服务端校验声明、必填与可空、类型、闭合字段和大小限制。确认摘要绑定调用主体、App、租户、模板 ID、版本和内容摘要。引擎在读已提交事务中锁定当前发布行，创建实例前再核对模板身份和摘要。同版本号的租户覆盖也会使先前的共享版确认失效。
3. 同一来源 App、租户、用户和请求编号的提交串行执行。实例、运行授权和调度在同一事务写入，提交前再次校验当前会话和权限。完全相同的重试返回既有回执，同号不同内容拒绝。结构与唯一索引见[手动启动迁移](../../../backend/saasforge-app/src/main/resources/db/migration/V20261212212825__workflow_manual_start_receipt.sql)。程序化启动的两个手动请求字段均为空。
4. 结果不明时用 `GET /api/v1/workflows/runs/manual/receipts/{requestId}` 核对。回执限原 App、租户和发起人，重新验证实时启动授权，仅提供请求编号、运行 ID、流程编码、版本及启动时间。未找到回执也可能是事务尚未提交，不能据此自动创建新请求。当前对话框允许用户再次确认后按原编号与原内容重试。标签页会话仅保存核对用的编号、编码与版本，关闭后不恢复输入。回执只说明实例已创建，节点效果需查看运行结果。

设计器与启动页共用字段路径校验。预检若返回重复、父子重叠或保留路径，控制台不展示参数表单。数字和数字列表在确认前逐项核对原始十进制值与 JSON 序列化值。等值的尾零和指数写法可用，舍入、下溢、非有限值和超出 JavaScript 安全整数范围的整数会阻止提交。报错时聚焦对应字段，列表精度错误会选中原文中的出错数字，并将选区滚动到文本框可视范围内。服务端返回字段位置时只定位本次声明中的字段。

在同一次参数预览中，勾选空值后再取消可恢复该字段刚才的输入。勾选时提交值为 `null`，用于撤销的原值只保留在当前表单内存中，重新检查版本、离开参数页或关闭对话框即丢弃。

对于格式正确且未超过项数上限的 JSON 数组，按输入顺序检查每项的类型、长度与数值精度。发现错误时显示序号，滚动到第一处错误并选中原文。直接键入可替换该项，保留其他项的顺序、空白和数字写法。启动参数总量超限时提示已用项数或序列化后的字节数，错误提示中不回显输入内容。

确认与提交期间锁定输入，结果不明时保留原命令供核对。浏览器会话存储暂时不可读时可以重试读取。损坏的记录不会触发查询或提交，用户可保留记录或明确清除。清除前再次核对，避免覆盖随后写入的有效请求。

在运行页可返回修改流程或版本。编码超过 256 个字符时保留原文并提示修改，版本号仅接受 1 至 2147483647 的整数，也可留空。在这两个输入框中按回车只检查版本。模板行入口仍锁定所选流程与发布版本。

返回修改或服务端明确拒绝过期版本后，可展开“查看原输入”只读查阅和复制本次填写的值，重新检查前无法提交。重新检查会保留同一流程中适用范围、路径与类型仍匹配的输入。切换流程、范围变化、字段移除、类型或列表元素类型变化、显式空值不再被接受时，先列出受影响的路径，由用户确认后再清除对应输入。关闭弹窗后清除原输入。

## 图运行

GRAPH 使用独立 NodeRun/Attempt/Token，支持 START、END、FORM、CONDITION、FORK、JOIN、LOOP、WAIT、APPROVAL、TOOL、AGENT、SANDBOX 等已注册组件。是否可发布和执行仍取决于当前装配的 resolver 与准入校验。

JOIN 支持 ALL、ANY、N_OF，N_OF 要声明 requiredArrivals。LOOP 声明 maxIterations，并按需要限制节点执行次数和时间。图 ready 节点通过 workflow_graph_execute_ready AsyncJob 恢复到期重试和继续执行，不创建模块专属唤醒表或线程池。执行载荷显式包含规范字符串 workflowInstanceId 和 1..100 的 Integer maxExecutions，并匹配 workflow_run 业务引用；缺失或旧类型在读取运行图前拒绝，不从 bizId 补值。恢复依据 NodeRun、Attempt、Token、Signal 及分支/收敛事实；无效的 workflow_checkpoint 表、Entity、Mapper 与装配依赖已移除，不保存重复检查点。

外部 Attempt result 校验实例 App/Tenant、attempt 代次、已发布端口和当前身份；旧代次拒绝覆盖。Signal inbox/订阅消费与下一次调度在受控事务中完成，失败进入持久恢复而非静默丢失。

运行态 API 只返回 NodeRun、Attempt、Token、Signal、Event 和状态摘要；dispatch 只提交持久任务，不能成为业务表修改入口。

## 表单与授权

后台模板和图表单入口要求 SYS_USER、RBAC 和数据范围。读取表单使用 `GET /api/v1/workflows/runs/{runId}/nodes/{nodeRunId}/form`；保存草稿使用 `PUT /api/v1/workflows/runs/{runId}/nodes/{nodeRunId}/draft`；提交使用 `POST /api/v1/workflows/runs/{runId}/nodes/{nodeRunId}/submit`。旧 instances 和 customer 顺序入口已删除。生产 WorkflowFormHandler 从可信 SecurityContext 重新校验归属、动作快照和业务状态，并调用所属业务应用服务。

业务写入和工作流推进加入同一 REQUIRED 事务。保存和提交都必须提供非负 `expectedVersionNo`，与锁定节点的实际版本不一致时返回冲突，缺失版本不进入写入。表单上下文直接携带真实持久化 `WorkflowNodeRun` 和图表单视图，校验租户、实例和 nodeRun 归属，不合成顺序节点、责任人或时间。草稿保存于 NodeRun，提交成功清空。草稿是未提交缓存，不是业务事实源。GRAPH FORM 输出只保存 Handler 返回的引用和安全摘要，配置业务 formCode 但未注册 Handler 时拒绝。

当前 schema/formActions 与实际运行身份是发布/创建时固定事实；授权仍需执行时复验。不能从节点 JSON 恢复 App、tenant、user 或 actor。

## Agent 与 Sandbox 桥接

桥接位于 saasforge-app，workflow core 不依赖 Agent/Sandbox 或外部 SDK。Agent executor 从持久实例恢复 App/Tenant 和执行授权，origin/instance/node/attempt metadata 绑定当前执行；Agent 终态通过 Signal 唤醒原流程，失败/取消/超时仍由后续流程策略处理。

Sandbox executor 直接调用通用 Runtime，显式解析 template/profile/providerRoute 的 APP/GLOBAL scope；选择 GLOBAL 不能被 APP 优先级覆盖。系统执行保留真实 workflow executionRef、空无注册主体 ID，Provider 只返回技术结果。输出保存 safe summary、artifact 引用与 usage，重试/timeout/unknown 按明确策略判断。

## 恢复与取消

持久化任务复用 nextRunAt/RESCHEDULE/opt-in 超时恢复。任务从实例和记录恢复 source_app_id，缺失拒绝；SYSTEM 执行来源关联实际 job，不伪造请求用户。状态变更和后续任务提交在同一应用事务；终态 Hook 不能成为唯一崩溃恢复保证。

工作流 HTTP 已派发的原始 Job 进入 `TIMEOUT` 时，如果流程仍在运行且响应头证据尚未入库，回执结算保留从该 Job 终态时间起五秒的入库窗口。只有实际传输在原请求期限前收到的状态和观察时间可以写入原尝试。超过入库窗口仍缺证据时，已有 30 秒扫描任务的下一次恢复将其结算为 `UNKNOWN`。五秒只用于回执入库和结算，网络与 Job 截止时间仍按原值执行，恢复始终复用同一尝试。

取消、审批和人工动作使用当前可信主体、专门动作历史和 CAS。Worker、Controller、Listener 不能绕过应用服务直接改核心表。

## 验证要求

覆盖版本固定、APP/tenant override、双 App 同 code、发布并发、草稿边界、表单事务回滚/幂等、JOIN/LOOP、attempt fence、Signal 重放、任务恢复、取消、当前权限撤回、系统主体和引用合法组合。自动配置变更加 ApplicationContextRunner 与应用 smoke；真实 Provider 另行验收。

参考 [事件设计](../event/event-design.md)、[异步任务](../async-task/persistence-design.md)、[权限设计](../../security/permission-design.md) 和 [质量门禁](../../scope/quality-gates-scope.md)。

节点执行参数引用只使用当前 `argumentRefs` 对象；`arguments` 保存显式常量，引用按 inputRefs 的完整键匹配（点号不是路径）。没有显式映射时原样传入当前 inputRefs；显式空值保持为空，不解析旧字段别名。
