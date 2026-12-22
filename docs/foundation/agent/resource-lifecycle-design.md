# Tool、Skill、MCP 与 Agent 资源生命周期设计

日期：2026-10-14
范围：Tool / Capability、Skill、MCP Connection / Discovery / Resource / Prompt，以及它们依赖的 Agent Definition / Draft / Release / Alias、Policy、凭据授权和运行事实。
交付边界：本次只补充设计与文档。以下规则是统一目标；[当前实现与差距](#当前实现与差距)区分已有机制与待实现能力，不构成代码、API 或外部服务验收声明。

## 设计归属

本文是上述资源的状态含义、管理动作和依赖影响的统一设计入口。[运行集成](./runtime-integration.md)记录当前实现；[工具契约](./agentscope-tool-contract.md)、[状态契约](./agentscope-storage-contract.md)和[来源与输出契约](./agentscope-source-output-contract.md)规定运行边界。其他文档不另建相反的状态机。

继续复用[原生元数据历史](../metadata-change/contract.md)、[发布服务](../metadata-release/publication.md)、[缓存策略](../cache/runtime-metadata.md)、凭据授权、原生动作事实和留存机制。中央审计保留独立机制与已有历史，当前没有业务生产方；后续按[明确用例](../audit/integration-design.md)另行设计接入。统一层只编排、读取动作能力和结果，不增加第二套版本表、发布状态或执行引擎；状态由所属领域模型和应用服务推进。

Tool 指可执行的 Capability，ToolCall 指一次调用。Skill 是冻结的说明与精确依赖组合，本身不授予执行权限。MCP 是受控连接与协议来源，发现工具不等于发布工具，发布工具不等于把工具授予任意 Agent。

## 对象、作用域与状态分层

| 对象 | 管理内容 | 目标状态或选择 | 所有者与限制 |
|---|---|---|---|
| Capability / Skill / Agent Definition | 稳定 code、名称、归属和目录可用性 | `ACTIVE / DISABLED` | APP 或 TENANT；同 code 不合并不同 owner |
| CapabilityVersion / SkillRelease / AgentRelease | 不可变正文、schema、精确依赖、内容摘要 | `STAGED / ACTIVE / RETIRED / ABANDONED` | 继承父对象 owner；STAGED 已冻结 |
| Agent Draft | 可编辑输入及试运行来源 | 编辑修订 CAS；提交后形成独立 Release | 不是可编辑的 STAGED Release |
| Agent Alias | 显式渠道与精确 Release 绑定 | `ACTIVE / DISABLED`，独立绑定修订 | 只能选择同一 Definition 的 ACTIVE Release |
| MCP Connection | endpoint、transport、egress、凭据引用、配置修订 | `ACTIVE / DISABLED` | TENANT，携带 App；连接不能作为 APP 共享凭据 |
| MCP Discovery | 某次配置下发现的 tools/resources/templates/prompts 及摘要 | 不可变 `SUCCEEDED / FAILED` 事实 | 属于精确 Connection 与配置修订 |
| MCP 工具绑定 | 工具名、连接/配置/发现身份、schema 摘要 | 随 CapabilityVersion 发布 | 不创建独立 Tool 目录或第二套发布状态 |
| MCP Resource / Template / Prompt 引用 | 来源声明、参数、required | 随 SkillRelease 冻结 | 发现项不单独启停或授予权限 |
| Agent Policy | 当前约束与不可变策略修订 | `ACTIVE / RETIRED` | 原生策略 scope；即时发布，见下文例外 |
| 凭据与授权 | 密钥版本、grantee、用途、期限与撤销 | 使用凭据模块原生状态 | 与目录启停独立，不在 Agent 中复制状态机 |
| Run / ToolCall / Approval / MCP 协议会话 | 一次执行、审批或连接会话 | 各自运行状态 | App、执行租户和可信主体；不是元数据版本 |

所有资源身份、查询、历史、缓存、写入和引用检查携带精确 `MetadataOwner`，根作用域字段统一为 `metadataScope`。运行事实固定可信 `sourceAppId + tenantId`；APP 共享 Skill 的外部引用只在当前执行租户中解析 MCP 连接，并固定真实连接身份。不存在从客户端覆盖 App/租户、默认 App、跨 App 同名回退或租户私有版本自动替换已绑定 APP 版本的路径。

目录 `ACTIVE` 表示允许参与准入；版本 `ACTIVE` 表示内容具有发布资格；Alias 表示入口选择；就绪性表示当前执行条件。四者独立展示，不用单个“已启用”表示全部就绪。新建目录可为 ACTIVE，但没有合格版本与显式授权时不能执行。框架基础能力默认装配；资源停用属于治理动作，不引入模块级 `enabled` 开关。

## 内容版本与目录状态

```mermaid
stateDiagram-v2
    [*] --> STAGED: 冻结内容与精确依赖
    STAGED --> ACTIVE: 发布并重新准入
    STAGED --> ABANDONED: 废弃未发布版本
    ACTIVE --> RETIRED: 退役
    ABANDONED --> [*]
    RETIRED --> [*]
```

1. STAGED 起正文、schema、依赖、owner 和内容摘要不可变；修正内容创建新版本。发布/退役/废弃仅改变生命周期、并发修订和独立动作事实。
2. ACTIVE 可以有多个精确版本。父对象当前选择、Alias、固定引用分别管理；发布不自动切换 Agent Alias，也不替换其他 Release 的依赖。Capability/Skill 的 CURRENT 与 PINNED 选择沿用原生发布契约。
3. RETIRED 与 ABANDONED 均不能重新激活。需要再次使用时从内容创建新版本，重新校验、发布并显式绑定；保留原版本身份和历史。
4. ABANDONED 只表示从未发布的冻结版本被放弃，不等于运行失败或物理删除。自动废弃须满足保留期限且没有 Draft、Run、安装候选等有效引用；执行主体使用 SYSTEM 空 ID 和明确任务来源。
5. 目录 `ACTIVE ↔ DISABLED` 与版本迁移独立。停用阻断该目录参与的新准入和后续派发，保留版本和已有引用；启用重新检查当前配置、依赖与授权，不恢复退役版本、旧审批或已失效 session。停用期间可维护和校验草稿，不能发布、建立可运行绑定或执行。
6. 正式运行只接受 ACTIVE Release。授权的试运行可显式固定 STAGED **AgentRelease**，仍须使用 ACTIVE Capability/Skill、当前策略、预算与来源授权；不得经生产 Alias 或隐式回退进入。ABANDONED/RETIRED 不可试运行。内置评测已退出，外部评测只保留精确 Release 端口，见[外部服务契约](./external-services-contract.md#外部评测)。

Policy 是有意保留的原生子集：编辑即时形成新 ACTIVE 修订，并原子退役该 scope 的旧修订；不提供无实际流程支撑的 STAGED、目录停用或延后安全约束生效的通用草稿。下表的独立退役/安全退役不适用于 Policy；策略撤销覆盖沿用原生发布/恢复契约，提交前计算撤销后的完整有效约束，执行独立的放宽授权并原子切换，不能出现无策略校验的间隙或隐式默认。不能以“清理”绕过治理。

## 统一管理动作

下表是目标命令契约，不表示已有同名 HTTP API。所有入口，包括统一元数据发布、模块管理、跨环境安装和系统清理，都调用同一所属服务的守卫；不提供客户端任意 `setStatus`。

| 动作 | 前置条件 | 结果与约束 |
|---|---|---|
| 创建目录 / 保存 Draft | 当前维护权限、精确 owner、code 唯一、内容合法 | 保存真实维护主体与编辑修订；不授予执行权 |
| 创建 STAGED | 父目录可用，schema/资源声明/精确依赖合法 | 固定正文和依赖，返回不可变版本与摘要 |
| 校验 / 影响预检 | 当前读取及相应动作权限 | 返回当前修订、就绪证据、阻断原因与依赖影响；不变更状态，不授予永久资格 |
| 发布 | STAGED、父目录 ACTIVE、CAS、当前发布权限、完整依赖及真实执行器就绪 | 原子保存 ACTIVE 和发布事实；失败保留 STAGED；无隐式 Alias 切换 |
| 绑定 / 切换 Alias | Alias 维护权限、Definition/Release/依赖当前合格、绑定修订 CAS | 只影响新入口选择；既有 Run 固定原 Release |
| 停用 | 当前停用权限、原因、影响预检与 CAS | 立即阻止新准入；保留引用和历史，按在途规则处理；不能声称撤销已发生的外部动作 |
| 启用 | 当前启用权限、CAS、配置/依赖检查 | 恢复目录或 Alias 可选性；不会恢复终态版本、会话或调用 |
| 普通退役 | ACTIVE、发布治理权限、原因、CAS；没有阻断引用 | 转 RETIRED，清除自身 current 选择；不自动选另一个版本 |
| 安全退役 | 当前安全撤销权限、原因、精确版本与 CAS | 可越过依赖阻断立即撤销资格；记录所有影响，不越过作用域、原生动作事实或并发控制 |
| 废弃 | STAGED、维护权限、CAS；没有有效引用 | 转 ABANDONED，保留冻结内容与动作历史 |
| 删除空目录 / 未提交 Draft | 从未形成冻结版本、发布/发现/绑定/调用事实且无引用；删除权限和 CAS | 原生短事务确认后删除。Agent Studio 同时核对草稿 ID 和修订，删除后保留定义，重建草稿继续递增修订。按所属资源契约保留删除事实，不复用已删除的内部 ID |

发布权限与维护权限分离；普通退役复用发布治理权限，安全退役需要独立动作授权。新动作必须在 API 权限目录、后端守卫、前端动作能力和所属原生事实契约中一起登记；中央接入另行按用例设计。超级管理员沿用平台授权规则，但仍遵守状态、作用域、CAS、依赖和原生动作约束。

请求包含精确资源身份、预期内容/状态/绑定修订、原因和请求幂等键；操作者由可信上下文提供。内部 Long ID 和计数修订在 JSON/OpenAPI 中使用十进制字符串，原生内容修订沿用 `kind + value` 契约。相同键与相同请求返回原结果，相同键不同请求拒绝；重试先验证当前读取授权，不能泄露旧结果。响应返回原生动作身份、结果修订和可查询状态。响应丢失或提交后状态读取失败必须先查询原操作，不能凭网络错误再次执行。

统一发布入口已有的 `expectedContentRevision`、`operationId` 和不确定提交语义继续使用，不叠加另一套状态。新增命令的幂等与结果查询需补齐实现；“统一入口已支持”不能作为全部原生入口幂等的证明。

## Tool 与 Skill 发布准入

Tool 在创建 STAGED 和发布时均检查 schema、治理字段、输入输出限制、权限、审批、幂等语义、执行 target 和完整依赖。发布时以**当前**事实重新验证，不能复用创建时曾通过的结论。

- 本地可信工具必须有唯一、真实注册的 handler，schema 与部署清单摘要匹配。部署变更后原绑定是否可执行由精确契约验证；找不到执行器时明确失败，不按同名 handler 或其他 target 回退。
- MCP 工具通过 `stage-tool` 从真实发现导入 STAGED，随后通过能力原生发布守卫转 ACTIVE。导入时固定连接、配置修订、发现快照、工具名和 schema 摘要。发现不发布。导入与发布分别检查两组权限与 ALL 数据范围，发布时重新核对最新发现。详见[MCP 接入契约](./runtime-integration.md#mcp-和外部能力接入)。
- Sandbox 等 target 复用其原生准入与运行契约。枚举存在、编译成功或数据库配置存在不能证明外部执行器可用。
- 补偿能力也是精确依赖，只能通过显式业务授权触发。取消或超时不能自动调用补偿工具，也不能把补偿成功当作原调用未发生。

Skill 发布重新遍历全部精确 Skill/Capability 闭包，核对父目录、版本状态、owner 可见性、内容摘要、循环和规模；沿用最多 1,000 个不同 Skill Release、最长路径 64 层的统一遍历器。APP 共享定义不能固化某租户的私有依赖；租户私有定义只引用本租户或同 App 明确共享的合格版本。

`applicability` 使用可信主体、认证方式、租户类型和 requiredPermissions，按全部条件成立筛选；传递依赖不满足时根 Skill 一起不可用。`resourceRefs` 的三类声明与参数在发布前做结构校验，真实外部内容在执行租户首次加载时取回；APP 共享 Skill 发布不遍历所有租户连接或复制凭据。生产加载、派发和恢复仍须重新授权。

## MCP 配置、发现与协议会话

连接仅保存安全配置及凭据引用，不保存明文密钥；支持的 transport、协议与出口约束以[工具契约](./agentscope-tool-contract.md)为准。连接 ACTIVE 只允许按权限发现或尝试受治理调用，不表示健康检查成功，也不赋予发现项执行权。

| 层次 | 生命周期规则 |
|---|---|
| 配置修订 | endpoint、transport、egress、凭据引用或其他执行配置变更推进修订；保存后旧就绪证据与旧固定绑定不再代表当前配置 |
| 发现事实 | 在网络调用前固定配置修订；网络调用在事务外，持久化前锁定并复核修订；竞态结果不可标为当前有效 |
| 发现失败 | 保存安全错误码与本次事实，不用更早的成功覆盖最新失败；不得把发现失败自动改成目录 DISABLED |
| 当前就绪视图 | 区分未检查、当前可用、不可用/证据已失效；由目录状态、配置修订、最新发现、当前凭据授权等推导，不保存第二套发布状态 |
| 工具发现变化 | 不自动修改 ACTIVE CapabilityVersion 或给 Agent 增加工具；明确生成新候选、发布并重新绑定 |
| Resource / Template / Prompt | 引用随 Skill 发布；首次读取固定运行租户连接、配置和发现身份，读取前后复核授权与描述摘要 |
| 协议 session | 初始化/会话失效/关闭由客户端适配器管理；重建 session 重新握手和验证，不重复发送已派发的有副作用调用 |

凭据轮换不将密钥内容加入发布包或普通审计。引用、授权或实际凭据版本变化必须使相关就绪证据与协议会话重新校验；撤销立即阻断新使用，不能靠缓存 TTL 延迟生效。

连接停用不退役所有 CapabilityVersion，但这些固定版本当前不可执行。重新启用只恢复连接检查资格。Tool 固定原发现 snapshotId；最新成功快照只有在同一连接配置修订且完整 schema 摘要相同的情况下才可佐证原绑定继续有效，不替换原 snapshotId。配置修订或 schema 改变必须重新发布。Skill 会话来源还固定 snapshotId，因此即使同 schema 的新发现也会使旧会话来源失效，需要新会话重新读取；不能把 Tool 的同 schema 校验规则用于复活旧 Skill 快照。

Skill 外部文本和媒体保存在受控会话 workspace；同一会话与重启复用同一快照，新会话重新读取。当前连接/发现/凭据/权限失效时禁止复用，并通过来源失效和 fence 清理派生状态。必需引用失败停止；可选引用仅允许已授权情况下的网络/截止时间失败降级，不能降级权限、结构、配置、能力或预算错误。

## 依赖影响与在途执行

影响预检按精确版本反查 Skill、AgentRelease、Alias、当前治理策略、Draft/试运行、未结束 Run/Approval、安装候选以及 session 来源依赖；分页展示直接与传递影响，标明阻断项、已接受历史和可能被中断的执行。查询只显示当前有权查看的细节；涉及无权读取的依赖时仅返回安全的阻断摘要，不能泄露其他租户内容。

预检不是锁或承诺。提交在原生短事务内重查修订和引用，建立引用与退役使用相同资源锁序/CAS，避免“预检无引用，提交时已被绑定”。跨系统执行器验证在事务外产生有期限的证据，事务内复核精确身份、配置和授权，禁止长事务持有网络请求。

普通退役被当前 Alias、ACTIVE 内容与策略的固定依赖、有效安装候选及未结束执行引用阻断。先切换入口和依赖、等待在途结束，再退役；Draft/STAGED 的普通编辑引用可保留，但必须明确显示依赖失效，后续发布重新验证。安全退役和停用可以立即中断准入，不被业务引用无限阻挡；禁止级联改写、自动退役依赖方或自动选择“最新可用版本”。

| 变化 | 新 Run / 新读取 | 审批等待、恢复与后续派发 | 已提交外部执行 / 已接受历史 |
|---|---|---|---|
| Alias 切换到新 Release | 新请求选择新版本 | 原 Run 固定旧版本；旧版本仍合格才可继续 | 不改写原身份或回执 |
| 父目录停用、版本安全退役、凭据/权限撤销 | 拒绝使用受影响资源 | 重新准入失败即停止相关执行；旧批准不授权新版本 | 不能撤销已发生副作用；只接收受控回执与用量证据，禁止继续模型/工具执行 |
| MCP 配置或发现变化 | Tool 按同配置/同 schema 规则复核；变更契约须新版本 | Skill 来源 snapshotId 变化即失效并推进 session fence；新会话读取，Tool 契约变更另行发布 | 保留原调用与来源身份，不按新 schema 解释旧回执 |
| 留存到期、来源忘记/撤回 | 不再读取已清理正文 | 按来源契约失效并清理派生内容 | 可保留必要摘要和动作事实；历史正文仍按当前授权及留存决定可读性 |
| 取消或到期 | 不再接受新派发 | 未派发 ToolCall 取消/到期，审批停止 | 已派发而结果不明的 ToolCall 保持 UNKNOWN，不伪装为无副作用的 CANCELLED |

授权检查与派发占位的提交是准入边界。撤销先提交则后续派发被拒绝；派发先提交则按“可能已执行”处理，即使网络尚未返回。管理界面不得承诺立即撤回外部写入。session root → Run → 子事实的既有锁序、租约与 fence 继续使用；旧 Worker 不能覆盖已终止 Run 或复活会话。

ToolCall 沿用独立执行状态：`PROPOSED`，可经 `WAITING_APPROVAL → APPROVED`，再进入 `EXECUTING → SUCCEEDED / FAILED / UNKNOWN`；派发前可因拒绝、期限或取消进入 `REJECTED / EXPIRED / CANCELLED`。失败分类以实际执行证据为准，不能把有副作用的不确定结果归为可重试失败。

SDK tool call ID、精确 CapabilityVersion、参数摘要和幂等键一经固定不能替换。UNKNOWN 和 EXECUTING 不允许自动重发或生成新调用 ID 绕过；成功回执只能在当前授权下复用。对账如能取得外部确定证据，应追加关联原调用的不可变核验事实，并由所属原生服务决定结算；不能手工把 UNKNOWN 改成 APPROVED 或重启旧 Run。无对账端口时保留未知事实，界面明确说明，不能伪造已修复结果。

## 删除、归档与留存

“停用目录”“退役版本”“清理正文”“删除记录”是不同动作。默认管理列表可折叠停用/终态对象，归档视图由现有状态和筛选得到，不增加没有独立语义的 ARCHIVED 状态。

- 已冻结版本含 STAGED、ABANDONED、ACTIVE、RETIRED 均保留稳定身份与不可变历史，不通过普通删除 API 物理删除。内容纠错创建新版本，不能覆盖旧版本。
- 只允许删除没有任何冻结版本、发布/发现/授权绑定/执行/安装事实和有效引用的空目录或未提交 Draft。Agent Studio 的[未提交草稿删除](./runtime-integration.md#删除-agent-studio-未提交草稿)单独校验草稿修订和所属范围，仅清理草稿自身及其技能和能力绑定。MCP 有发现、授权或工具/Skill/运行引用后保留连接身份；关闭使用应停用连接、撤销所属凭据授权。
- 未发布 STAGED 的清理使用废弃动作；有 Draft/Run/候选引用或运行结果不确定时不废弃。系统扫描不能静默删掉调试/对账依据。
- 当前集中清理仅保留删除类目标，不再对 Agent 参数、工具结果、消息、审批材料或 session/workspace 执行按年龄擦除；AI、OCR 的纯擦除目标也已退出，见[现行资源清理契约](../retention/resource-retention.md)。来源删除、撤权、连接失效仍按原生安全契约失效派生状态，旧 session CAS 不能复活已失效正文。凭据由凭据模块处理；普通业务内容不额外加密。
- UNKNOWN 调用的最小身份、摘要、回执关联与原生调用事实按对账和所属资源规则保存。来源失效后不能重新执行以“补回”不可读结果；后续如需新增正文保留策略，另行设计接入，不另建 Agent 保留引擎。

## 审计、缓存与管理交互

目录、Draft、连接属于可变配置；版本正文及发布/退役/废弃/绑定事实分别保存内容与不可变动作；发现属于不可变事件，协议 session/调用属于技术过程，凭据授权与依赖绑定属于关联动作。字段与主体按[编码规范](../../scope/coding-standards.md)分类，不用最后修改人代替发布者/撤销者，也不为 SYSTEM 伪造用户 ID。

每个管理动作保留 owner、资源/精确版本、预期与结果修订、真实主体、动作时间、原因、请求/操作关联及结果。系统清理保存 job/执行来源，发起人与实际执行者分开。当前没有向中央 `audit_log` 写入的管理、访问或运行生产方，统一发布也不再保存中央请求/完成摘要。已存在的行级主体、原生不可变发布/退役/审批/安装事实继续保留；未来中央摘要不能替代这些事实。日志和预检不输出密钥、完整参数或外部错误原文。

元数据不可变正文通过 `NativeMetadataContentCache` / `MetadataContentCache` 复用统一 `CacheGateway` 与可配置策略，缓存键包含类型、精确 owner、资源和内容修订。写事务、发布、恢复和锁定准入直接回源，不读写正文缓存；只读路径按既有事务契约接入。当前目录状态、版本资格、Alias、授权、fence、配置/发现修订与发布守卫仍读取当前权威事实，不因命中正文缓存跳过。提交后失效/通知帮助刷新目录；通知延迟或缓存 TTL 不能成为撤销延迟的依据。外部 Skill 会话快照不是共享元数据缓存，不能跨主体/租户复用。

管理界面遵循[前端设计规范](../../scope/frontend-design-standards.md)，至少具备：

1. 独立展示目录状态、版本状态、入口选择、连接就绪性；缺少凭据、执行器、发现或依赖时给出可定位原因与有权限的下一步。
2. 按当前服务端可用动作展示保存、校验、发布、切换、启停、退役、废弃与删除；不可操作时显示原因，前端隐藏不替代后端守卫。
3. 危险动作确认页显示精确对象/版本、依赖范围和在途影响，要求原因；安全退役明确说明会立即阻断依赖。确认时使用预期修订，冲突后保留输入并重新预检。
4. MCP 配置、连接测试/发现、导入候选、发布、Agent 绑定分步展示；失败留在具体失败阶段，不将“连接已保存”显示成“工具已可用”。密钥只显示引用与授权状态。
5. 提交中防重复，响应未知时保留原请求身份并查结果；已提交但刷新失败提示刷新错误，不能重新提交。分页、取消请求、切换 owner 和迟到响应处理沿用平台约束。
6. 从发布失败、被依赖、运行 UNKNOWN 等结果可到达对应版本、依赖、调用、原生动作或已有中央审计详情；可读历史不意味着可重新启用/执行。

## 当前实现与差距

本表在 2026-10-14 初次核对，后续更新包括中央审计接入边界、2026-11-09 托管凭据传播和 2026-12-12 五类目录启停、版本治理、目录清理与 MCP 工具两阶段发布。仍需按下表中的差距单独验收其他生命周期动作。

| 项目 | 当前实现证据 | 与本设计的差距 |
|---|---|---|
| 目录状态 | Definition、Alias、Capability、Skill、MCP 统一使用 ACTIVE/DISABLED。[目录管理契约](./runtime-integration.md#agent-目录启停)覆盖独立授权、预检、锁定复核、不可变动作与结果查询。MCP 配置接口不能编辑状态 | 启用只恢复准入资格，远端连通性、最新发现和各执行主体授权仍由相应入口独立确认 |
| 内容状态 | CapabilityVersion、SkillRelease 和 AgentRelease 均支持 STAGED、ACTIVE、RETIRED、ABANDONED。Policy 仅支持 ACTIVE 和 RETIRED | [策略升级检查](./runtime-integration.md#agent-策略修订)要求历史暂存策略为零，保留既有激活与退役事实 |
| Skill 发布 | [AgentSkillService](../../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/application/skill/AgentSkillService.java) 普通发布在 STAGED/CAS 校验外核对父目录、运行格式、精确依赖闭包、内容摘要与执行器，沿用数据库发布锁 | 外部 MCP 连接和发现快照仍由运行时及原生安装准入单独校验 |
| Tool 发布 | [Capability 发布服务](../../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/application/capability/AgentCapabilityPublicationService.java) 对本地能力校验真实 handler，对 MCP 工具校验精确连接、配置及最新发现。[MCP 导入服务](../../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/application/mcp/AgentMcpToolPublicationService.java) 只创建或复用 STAGED 候选 | 生产网络与远端服务连通性仍需部署验证 |
| Agent 发布/策略 | [Definition 服务](../../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/application/definition/AgentDefinitionService.java) 重验发布依赖；[Policy 服务](../../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/application/policy/AgentPolicyManagementService.java) 即时替换并审查放宽 | 保留原生服务，补齐共同的目录、引用与动作约束 |
| MCP 发现/Skill 上下文 | [Discovery 服务](../../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/application/mcp/AgentMcpDiscoveryService.java)、[SkillContext 服务](../../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/application/mcp/AgentMcpSkillContextService.java) 已有配置锁、快照和当前授权 | 连接删除保护发现和授权历史。外部供应商验收需独立证据 |
| 凭据变更传播 | 连接使用通用凭据绑定。轮换、停用、撤销和到期传播到当前就绪、协议请求、Skill 来源和目标环境准入 | 外部供应商端到端验收需独立证据 |
| 调用与失效 | [原生 Tool 服务](../../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/application/runtime/AgentNativeToolService.java) 已有精确身份、审批及 UNKNOWN 阻断。目录锁与停用历史覆盖新线程、Run、旧会话复用和后续模型及工具准入，保留晚到结果记录入口 | 既有外部副作用无法收回，远端执行结果仍需按服务独立对账 |
| Skill 退役、废弃和空目录删除 | [预检、回执和提交契约](./runtime-integration.md#skill-普通退役)覆盖跨资源反向依赖分页、在途影响、独立安全退役、无引用 STAGED 版本废弃、空目录删除、原因和原生动作记录。提交重新加锁核对 | 已发出的外部副作用不可撤回。安全退役不级联修改依赖方。发布仍沿用自身契约 |
| 版本治理与清理 | [版本治理与目录清理](./runtime-integration.md#agent-版本治理与目录清理)覆盖 AgentRelease、CapabilityVersion 的普通退役、安全退役与人工废弃，以及空 Definition、Capability、MCP 的删除和停用 Alias 的解绑。Agent Studio 支持[独立删除未提交草稿](./runtime-integration.md#删除-agent-studio-未提交草稿)。影响复查与不可变动作记录同事务提交，发布与安装恢复共用引用保护 | 不自动迁移依赖或撤回已派发操作。运行正文按现行留存契约处理 |
| 原生事实/幂等 | 多数原生动作已有维护/发布人和版本；当前全部中央业务接入已取消 | 各管理命令的幂等/结果查询继续逐项验收；中央审计仅在后续明确需要时按用例设计，不作为默认待补生产方 |

不设计旧数据库修补、双状态并存、默认 App、旧接口字段补齐或运行回退路径。后续实现以目标契约一次收敛；已交付 Flyway 文件保持不变，必要的结构调整遵守新增迁移规范。

## 后续实现验收要求

| 验收主题 | 必须覆盖的场景 |
|---|---|
| 状态机与接口 | 全部合法/非法迁移、STAGED 不可编辑、终态不复活、Policy 子集、目录启停与版本/Alias 不混淆 |
| 作用域 | 两 App 同 code、同 App 两租户与 APP 共享依赖；精确 owner 的创建/查询/预检/发布/删除/缓存全链路，缺少 App 必须拒绝 |
| 发布与并发 | 创建后依赖被停用/退役、发布与建立引用竞态、CAS 冲突、安装与普通入口同守卫；网络检查不持有数据库长事务 |
| MCP | 配置更新与 discover 竞态、最新失败不能复用旧成功、schema 漂移、凭据轮换/撤销、导入候选与发布分离、无自动工具授权 |
| 在途与恢复 | 切换 Alias 不换原 Run；停用/退役发生在准入前后、等待审批和外部派发后；UNKNOWN 不重发、晚到回执不复活、预算不重复结算 |
| 来源、缓存与清理 | 缓存命中仍立即识别撤权；跨实例失效；Skill 会话快照隔离、fence 防复活、正文到期与最小对账事实保留、删除引用竞态 |
| 审计与交互 | 可信人/系统主体、原因与原生事实、幂等结果未知；未来中央接入单独按用例验收；前端动作/失败/下一步/分页/冲突与恢复闭环 |
| 装配与验收层级 | 变更自动配置须有 ApplicationContextRunner 和应用 smoke；领域/服务、真实 PostgreSQL、前端测试分层，受控 MCP 与真实外部服务验收分开记录 |

本次文档交付只验证内容一致性、相对链接和空白格式；不将上述未来验收场景记为通过。
