# 元数据版本管理规则与接入契约

版本：v0.8

日期：2026-10-10

适用范围：App 共享、租户私有和显式全局元数据的内容历史、原生版本接入、恢复、发布选版和缓存协作。

目标是统一版本管理机制、查询交互和缓存接入，减少模块重复实现，同时保留各资源的领域校验和发布生命周期。统一能力不要求所有元数据立即迁入同一张表。

## 实现范围

| 能力 | 当前状态 |
|---|---|
| 统一内容历史、比较、删除记录、恢复来源与版本查看器 | 统一存储接入 `CACHE_POLICY`、`MESSAGE_EVENT_RULE`；23 类原生内容来源通过提供方读取，合计25类资源，详见下表 |
| 按场景配置 OFF / LOCAL / REDIS / TIERED 的 `CacheGateway` | AI 提示词和消息模板正文已接入缓存；缓存注册、历史接入分别声明 |
| 报表发布的条件、排除项、比例和执行绑定 | 生产 `REPORT_VERSION` 已使用唯一 `RouteService`；所属资源授权、原生安装和依赖闭包由 Report 适配负责，见[报表发布操作手册](../metadata-release/report-promotion-operations.md) |
| 原生版本提供方 | `MetadataVersionProvider`、唯一来源注册、公共投影校验与统一授权查询；列表/详情/比较只读所属原生来源 |
| 多维度多候选选版、指定版本和持久化绑定 | 通用机制支持 APP/TENANT/GLOBAL；资源按真实所有权和执行意图注册。Report 全链使用该机制，其他原生 alias/channel/明确 revision 保留权威入口，见[通用选版接入](../metadata-release/generic-routing.md) |
| 通用内容缓存桥接 | 已实现 `MetadataContentCache` / `MetadataContentReference`；原生版本投影和通用存储历史正文共用一个默认内容场景；所属资源的授权、修订与生命周期仍实时查询 |
| 本地版本发布 | `MetadataPublicationProvider` 统一协调精确版本和原生发布动作，保留审批、预览与安全治理规则，见[本地发布操作](../metadata-release/publication.md) |
| 可复用发布界面 | 已导出 `MetadataRoutingPanel`、版本浏览器和 `MetadataPublicationPanel`；宿主按资源能力与权限挂载 |

## 统一模块边界

后端统一使用 `backend/saasforge-modules/metadata`，Maven 坐标为 `io.saasforge:saasforge-metadata`。版本历史、跨环境发布、灰度路由和执行绑定属于同一个基础模块，不再拆成两个 Maven 构件。

模块内使用 `io.saasforge.metadatachange` 和 `io.saasforge.metadatarelease` 两组 Java 包，分别组织历史查询/记录与发布/路由；各自保持 core、port、adapter 和装配职责，由一个 Maven 模块部署。

应用和缓存模块依赖 `saasforge-metadata`，自动配置按数据源、SqlSessionFactory 和所属资源端口条件启用。元数据内容历史定位内容，中央审计保留独立日志与历史查询机制；当前元数据业务流程不追加中央摘要，后续按[明确用例](../audit/integration-design.md)接入。

## 已接入资源

| resourceType | scope | resourceKey | 权威来源 |
|---|---|---|---|
| CACHE_POLICY | APP/GLOBAL | 策略编码 | 统一存储；保存只生成草稿，发布同事务更新运行时投影 |
| MESSAGE_EVENT_RULE | APP/TENANT | 规则 ID 字符串 | 统一存储；发布后更新事件路由内容 |
| REPORT | APP | 报表编码 | Report 原生版本 |
| BI_DATASET / BI_DIMENSION / BI_METRIC / BI_CHART / BI_DASHBOARD | APP | 稳定资源 ID 字符串 | 所属 BI 版本聚合 |
| EXCHANGE_DATA_SOURCE / EXCHANGE_QUERY / EXCHANGE_TEMPLATE | APP/TENANT | 稳定资源 ID 字符串 | 所属数据交换版本；原生 PLATFORM 表示 App 共享，映射为 APP |
| AI_PROMPT | APP/TENANT | useCaseCode | 提示词业务版本 |
| MESSAGE_TEMPLATE | APP/TENANT | templateCode | 消息模板业务版本 |
| WORKFLOW_TEMPLATE | APP/TENANT | flowCode | 工作流模板业务版本 |
| FILE_PARSE_PROFILE | APP | profileCode | 文件解析 Profile 版本 |
| CONTRACT_TEMPLATE | APP | 模板 ID 字符串 | 合同模板版本，固定文档内容修订 |
| DOCUMENT_TEMPLATE | APP | 模板 ID 字符串 | 文档文件、设置及字段映射的原生原子内容版本 |
| AGENT_RELEASE / AGENT_SKILL_RELEASE | APP/TENANT | 定义 ID 字符串 | 冻结 Release 内容 |
| AGENT_CAPABILITY | APP/TENANT | capabilityCode | 能力版本 |
| AGENT_POLICY | APP/TENANT | 原生目标范围、目标引用及策略编码组成的身份 | 治理策略原生版本；编辑器即时发布新策略，退役历史不能重新激活 |
| SANDBOX_TEMPLATE / SANDBOX_PROFILE / SANDBOX_PROVIDER_ROUTE | APP/GLOBAL | 配置 code | 原生固定 code + version 内容 |
| IAM_INITIALIZATION_TEMPLATE | APP | 模板 ID 字符串 | IAM 初始化模板版本 |

各资源装配依赖所属查询端口，可选模块未启用时不注册空历史提供方。后端桥接按语义子包组织，并在统一 runtime 注册表之前装配；基础 metadata 模块不依赖这些资源。实际验收结果按验证记录索引（历史资料已从开源副本移除）中的源码版本与环境解释。

IAM 通用 APP 历史只读当前可信 App；跨目标 App 使用独立 `/api/v1/iam/tenant-app-initialization/templates/{templateId}/history` 包装，分页、`/{revisionId}` 详情和 `/compare` 比较复用相同视图。目标 App 从真实模板查询，BEARER/SYS_USER、ADMIN 租户、资源读权限与 ALL 范围统一校验，跨 App 额外要求 SUPER_ADMIN；不构造替代 SecurityContext。前端向同一查看器注入该数据源。

原生版本内容使用所属资源的保留与删除契约。IAM 版本创建只 INSERT，序号与激活通过父聚合锁串行推进；当前版本或被初始化执行引用的版本禁止删除。合法删除无引用版本会缩小原生目录，统一查看器不会从审计或第二套快照重建已删除内容，也不承诺这些资源永久保存全部历史。

## 当前运行时能力矩阵

历史提供方和统一存储 schema 必须声明 `MetadataRuntimeSupport`，由 `/api/v1/metadata-changes/{resourceType}/{resourceKey}/versions/runtime-support?metadataScope=...` 返回。以下 scope 是资源所有权，与请求的来源 App、运行租户及普通流量维度分别保存。所有当前类型明确提供授权实现；读取历史不能代替执行授权。

| 内容类型 | 所有权 scope | selector 与真实运行入口 | 通用路由 |
|---|---|---|---|
| REPORT | APP | ROUTE；Report 定义 currentPublishedVersion 和安装 SEALED 候选 | FOLLOW/FIXED，路由类型 REPORT_VERSION |
| CACHE_POLICY | APP/GLOBAL | NATIVE_ALIAS；已发布 currentRevision 与独立 bootstrap | 不配置请求级分流 |
| MESSAGE_EVENT_RULE | APP/TENANT | NON_EXECUTABLE；事件规则映射目录 | 不提供可执行版本 |
| BI_DATASET / BI_METRIC / BI_CHART / BI_DASHBOARD | APP | NATIVE_ALIAS；各父聚合 publishedVersion | 不另建策略 |
| BI_DIMENSION | APP | NON_EXECUTABLE；语义维度目录 | 不提供可执行版本 |
| EXCHANGE_QUERY | APP/TENANT | NATIVE_ALIAS；发布查询及精确配置绑定 | 不另建策略 |
| EXCHANGE_DATA_SOURCE | APP/TENANT | EXPLICIT_REVISION；查询携带数据源版本及配置绑定 | 不猜独立 current |
| EXCHANGE_TEMPLATE | APP/TENANT | EXPLICIT_REVISION；执行模板引用 | 保持真实执行引用 |
| AI_PROMPT | APP/TENANT | NATIVE_ALIAS；use case alias 或原生 pinned version | 不另建策略 |
| MESSAGE_TEMPLATE | APP/TENANT | NATIVE_ALIAS；实际渠道和租户选择已发布模板 | 不猜目录级 current |
| WORKFLOW_TEMPLATE | APP/TENANT | EXPLICIT_REVISION；流程启动固定模板 | 保持实例冻结版本 |
| FILE_PARSE_PROFILE | APP | NATIVE_ALIAS；Profile currentPublishedVersion | 不另建策略 |
| DOCUMENT_TEMPLATE | APP | NATIVE_ALIAS；模板已发布内容修订 | 不另建策略 |
| CONTRACT_TEMPLATE | APP | EXPLICIT_REVISION；合同模板及明确文档内容引用 | 保持授权预览和精确引用 |
| AGENT_RELEASE | APP/TENANT | NATIVE_CHANNEL；Agent 定义渠道 | 保持渠道权威及运行冻结 |
| AGENT_SKILL_RELEASE / AGENT_POLICY | APP/TENANT | EXPLICIT_REVISION；技能/治理策略精确引用 | 不猜独立 current |
| AGENT_CAPABILITY | APP/TENANT | NON_EXECUTABLE；能力目录 | 不提供可执行版本 |
| SANDBOX_PROFILE | APP/GLOBAL | NATIVE_ALIAS；Profile 已发布版本 | 不另建策略 |
| SANDBOX_TEMPLATE | APP/GLOBAL | EXPLICIT_REVISION；模板版本引用 | 不猜独立 current |
| SANDBOX_PROVIDER_ROUTE | APP/GLOBAL | NATIVE_CHANNEL；原生 provider 优先级与选择 | provider 选择独立于元数据 native owner |
| IAM_INITIALIZATION_TEMPLATE | APP | EXPLICIT_REVISION；初始化计划固定模板 | 不重新选择已受理计划 |

非 ROUTE 类型返回精确 `reason`，`genericFollowSupported=false`、`genericFixedSupported=false`，UI 不开放通用策略配置；其原生明确版本、alias/channel 及任务绑定能力照常由所属入口执行。`genericFixedSupported=false` 不否定原生固定引用。以后新增有真实流量分配意图的资源时，提供唯一 `RouteResource`，实现全部授权、精确准入与可信维度，再声明 ROUTE，不能只改能力开关。

## 统一管理与唯一历史来源

每种资源必须声明唯一权威内容历史来源。统一能力负责版本列表、内容比较、历史定位、恢复协议及公共交互；资源模块负责内容校验、权限、草稿、审核、发布、归档和执行准入。中央审计当前没有业务生产方；未来按明确用例追加的摘要也不能代替内容历史或作为恢复来源。

| 资源现状 | 接入规则 |
|---|---|
| 没有历史能力的普通配置 | 使用统一元数据版本存储，与资源主表同事务追加 |
| 已有完整原生版本历史 | 通过版本提供方适配复用原生历史、标识与生命周期；不再双写一套完整统一快照 |
| 仅有发布版本，缺少草稿修改历史 | 可增加草稿历史，但必须与发布版本显式关联，区分“编辑修订”和“发布版本” |
| 只有乐观锁 `version_no` | 不视为已有内容历史；先明确字段语义，再选择历史接入方式 |

统一原生目录不意味着已经保存每次草稿编辑：若同一业务版本行可修改，历史只能展示现存内容和真实 contentRevision，不能重建已经覆写的编辑记录。需要逐次编辑恢复的资源，应另行声明统一存储接入及与发布版本的关联。

DocumentTemplate 的业务 templateVersion、AI use-case 等配置的行级 CAS、路由绑定修订和缓存技术代次，都不能包装为原生内容历史；文档模板现使用独立不可变内容修订，业务版本号仍是内容字段。外部知识、长期记忆和评测材料由外部服务拥有，不进入本地元数据历史；反馈动作和运行记录保留所属生命周期。数据源连接修订携带凭据并用于固定执行绑定，不通过内容版本查看器暴露凭据。

原生资源注册 `MetadataVersionProvider`；统一存储注册 `MetadataResourceSchema` 和权限策略。同一 resourceType 不能同时声明两种来源，注册表拒绝重复，Recorder 也拒绝对原生资源追加统一快照。资源管理页与统一版本页读取同一来源，执行引用和原生动作引用定位真实源版本。

```mermaid
flowchart LR
    UI[统一版本查看器] --> API[版本列表 / 详情 / 比较]
    API --> Reader[授权查询应用服务]
    Reader --> Registry[唯一来源注册表]
    Registry --> Stored[统一存储 Repository]
    Registry --> Bridge[应用层原生 Provider]
    Bridge --> Port[所属资源查询 Port]
    Port --> Native[所属持久化 Adapter / 原生版本表]
```

### 版本号与当前状态

以下概念必须分别表达，不能用一个 `version` 字段互相替代：

- 内容修订：定位一份不可变内容；原生可编辑草稿若保留相同业务版本 ID，缓存仍需追加真实内容修订。
- 业务发布版本：资源模块确认可发布或可执行的版本，可能关联多个编辑修订。
- 乐观锁版本：控制并发写入，不天然包含历史内容。
- 发布策略修订：记录稳定版本、候选版本、条件及比例的变化。
- 缓存策略和技术修订：控制缓存策略收敛、键空间或失效，不代替上述版本。

最新编辑版本不等于当前生效版本；灰度期间不同上下文可能同时生效于不同版本。界面应分别展示“最新编辑”“稳定版本”“候选版本”和具体上下文的“实际命中”。当前已实现的版本 API 中 `current` 仅表示内容历史链的最新记录，不能解释为所有用户正在使用的发布版本。

消息模板由具体渠道与租户上下文选取已发布内容：同一资源的短信和邮件可命中不同业务版本。统一历史不携带渠道执行上下文，`effective` 保持空值，不将最大已发布版本标记为唯一生效版本。Agent 与 Sandbox 同样没有目录级唯一执行指针，历史状态不替代实际执行绑定。

恢复历史内容生成新的内容修订；切换流量或回滚发布生成新的发布策略修订，两种动作必须分开。恢复不能绕过资源的审核或发布流程，也不能自动修改正在执行任务的版本。当前内容不提供重复恢复入口；DELETE 是可见的删除事实，历史内容仍可定位，不能把 DELETE 本身作为内容恢复源。

## 多维度灰度与指定版本规则

版本管理保存“有哪些内容”，发布选版回答“本次使用哪份内容”。统一选版机制由 `metadata` 模块中的发布/路由能力提供，通过资源适配扩展；不得在内容历史包、资源模块和缓存模块各建一套相互独立的路由。每个策略资源只能有一个有效的选版入口；原生 alias/channel 和明确 revision 入口固定其真实引用，不创建第二套策略或推测未知 current。

### 维度、候选与规则

发布策略属于明确的环境、资源身份及发布域，引用精确版本或不可变版本集合。App 与租户首先是隔离和准入边界，不能仅作为普通灰度条件。内容历史支持 APP / TENANT / GLOBAL；按租户灰度与 TENANT 内容所有权是独立概念。GLOBAL 可见性不授予跨 App 执行权限；通用机制支持三种完整身份，实际资源能力仍受其原生所有权 scope 限制。

资源可声明支持的维度，例如租户、用户或用户组、已登记渠道、地域、服务端校验的客户端版本，以及明确的时间窗口。维度通过注册的类型、运算符和可信解析器提供；禁止任意脚本、SQL、客户端自报身份或将整个请求体作为匹配上下文。缺失、未知或不可信属性不能扩大准入；普通灰度条件不匹配时继续明确的后续规则或稳定版本，缺少必要安全上下文时拒绝。

同一资源的不同候选版本可以使用不同条件，并支持多条件组合及稳定比例分流。例如同一 App 内，优先级较高的规则让指定试点租户使用 v3；下一条规则让已验证渠道中的 10% 租户使用 v2；其余使用 v1。比例明确相对于该规则匹配集合，不能把“10%”误解为全 App 的 10%。

规则有显式顺序，首条命中后执行该规则的版本分配，不继续叠加后续规则。候选间使用互斥分桶区间，总比例不超过 100%，剩余区间去向明确。当前策略的范围与排除项先于有序条件和比例；排除灰度默认返回稳定版本，不等于授予原本没有的资源权限。稳定版本也必须合法可用。

分桶单位由场景声明为租户、用户或其他稳定主体；哈希输入包含环境、App、资源或发布域、分桶主体、固定盐值及必要的租户边界。一次放量期间固定算法、盐值及原有桶归属，不把策略修订号混入哈希；在适用人群和条件不变时，单候选增量不应让已命中主体退出。多候选调整必须显式说明重分配范围。不得逐请求随机选版；一个业务流程需一致时，在流程入口固定版本集合。

### 选择模式与权限

| 模式 | 行为 |
|---|---|
| 跟随发布策略 | 新请求使用当前有效策略，从条件、比例和稳定版本中确定结果 |
| 指定版本 | 经独立授权的入口或服务端持久化配置固定精确版本；租户例外、定时计划或受控测试可采用此模式 |
| 已有执行绑定 | 重试、异步续执行及同一幂等请求继续读取首次受理时绑定的版本，不重新灰度 |

已有执行绑定优先于新选版；新请求必须明确属于跟随还是指定模式。指定版本不是任意客户端 `versionId` 的透传，也不允许绕过当前权限、作用域、资源状态、候选准入或安全撤销。普通执行和管理测试入口分别授权；不可执行草稿不能因为被指定而变为可执行。指定版本不存在、归属错误或已被撤销时明确失败，不悄悄退回最新版本。

跟随策略选中的候选不可用时明确失败，不静默降级。暂停或普通规则剩余桶使用明确稳定版本，仍需完整准入。已有执行和指定版本不能因灰度规则而重新选版。

每次解析返回可解释的结果：资源身份、选中版本或版本集合、发布策略修订（适用时）、模式、命中规则与原因、内容及依赖绑定摘要。涉及持久化任务时，幂等请求身份先于选版判断，版本绑定与任务创建同事务保存；Worker 和重试从该绑定恢复。普通灰度调整不改写旧执行，但每次执行仍需检查当前权限和安全撤销。

跨资源依赖必须固定为兼容的版本集合，不能让报表、数据集或模板依赖分别随机命中。受执行、计划、发布策略和历史证据引用的内容不能直接物理删除；保留期限和引用解除由所属模块管理。已撤销版本保留历史可追溯性，不代表允许继续执行。

### 策略生命周期与现有能力复用

发布策略也属于可独立维护的配置，需声明审计类型、可信创建/修改主体，并保存唯一的不可变策略历史；规则修改使用 CAS 和事务，新修订先校验，再显式激活。激活前验证稳定/候选版本的作用域、状态、依赖和兼容性；启停、回滚及例外绑定均需动作权限，并保留不可变原生修订或受理绑定事实。不能直接编辑已激活修订。

回滚切换后续新请求，保留历史内容、旧执行及其结果；外部已发生的业务效果不会被配置回滚撤销。界面应支持在授权范围内预览命中版本和原因，展示策略已保存、已激活及节点观察状态，不能将它们合并为一个成功状态。

报表使用唯一 `RouteRegistry` / `RouteService` 的租户条件、稳定分桶、排除项和不可变执行绑定，见[报表发布规则](../metadata-release/report-promotion-operations.md)。通用框架支持 APP/TENANT/GLOBAL 完整身份；REPORT 原生所有权只支持 APP。NATIVE/PREPARED origin 显式表达真实版本和安装候选，正式应用在原生资源与路由身份锁下追加 NATIVE_CURRENT 事实并转向原生 current。原生 Query 配置闭包明确 `configurationOrigin=NATIVE_VERSION|CONFIGURATION_BINDING`，固定真实数据源版本和摘要；安装绑定另固定配置修订及绑定摘要。租户 grant/数据范围逐次重新授权，与跨租户共享内容摘要分离。安装 READY、依赖闭包、当前授权和安全撤销继续实时校验；这些属于当前执行一致性，不能在清理旧实现时删除。

## 统一缓存接入规则

读取顺序为：可信上下文与授权 → 资源准入及选版 → 固定版本引用 → `CacheGateway` 读取内容或回源。统一缓存复用相同的场景注册、codec、OFF / LOCAL / REDIS / TIERED 策略、失效和指标机制；各资源只提供受约束的内容加载与变更适配。资源生命周期和发布决策不能由缓存命中结果决定。

- 缓存键遵循既有环境、场景、可信作用域、codec 和策略代次约束，并包含资源身份与真实内容修订；需要时包含版本集合或依赖绑定摘要。不能仅按逻辑编码缓存，否则不同版本会串读。同一不可变内容可共享，但有权限差异的结果仍需完整隔离键，不能由内容缓存推导数据结果缓存安全性。
- 当前及首次通用接入均从权威来源确定生效版本，不缓存可变灰度决策。以后如缓存路由快照，必须另行声明策略修订、属性变化、撤销、过期上限和故障处理契约，不以内容 TTL 代替选版一致性。
- 内容主表与其权威历史同事务提交；发布策略、其历史与激活指针按所属模块的事务契约推进。提交后才发失效或重载提示。不可变旧版本内容可自然过期，更新必须使用新内容修订，不能覆盖旧键。
- 通知只是收敛提示，需权威修订复核和有界 TTL 兜底，不宣称跨节点强一致。历史内容恢复和发布回滚都要推进对应修订，不能回退技术代次来复用旧缓存。
- 缓存策略本身可以保存数据库历史并使用内存快照，但其加载必须继续使用独立、固定的 bootstrap 读取器，不能递归依赖受自身策略控制的 `CacheGateway`。不把请求级灰度默认套到节点级缓存策略快照。

默认元数据正文使用 `LOCAL`：L1 TTL 60 秒，L2 TTL 300 秒，禁止负缓存，场景/作用域/代次最多 10000 条和 16 MiB，默认单条最多 512 KiB，共享进程总预算仍为 64 MiB。已发布 APP 策略优先于 GLOBAL，最后继承场景默认；关闭应发布 OFF，删除 APP 覆盖只恢复继承。策略快照未初始化、不安全或超过复核期限时仍 OFF，不以默认策略掩盖显式关闭或数据库代次回退。Redis/TIERED 继续显式配置，不作为默认部署要求。

`MetadataSnapshotCache` 是 metadata 模块的正文端口，由 cache 模块的 `MetadataContentCache` 实现；依赖方向仍为 cache → metadata，metadata 不依赖 Caffeine、Redis 或 cache 模块。`MetadataContentReference` 携带完整 APP/TENANT/GLOBAL 身份、精确版本、真实内容修订、schema、可选规范化摘要与依赖摘要。原生适配先验证实际行与归属，再由统一投影支撑缓存规范化正文；源内容尚未投影时以实际原生内容指纹作为修订键，缓存始终核验 schema 和自身 SHA-256，有预期规范化摘要时还必须匹配该摘要。不能以当前指针、状态、审核人或操作人作为正文缓存值。

通用存储历史每次查询精确身份和不可变摘要，命中后省去正文加载；冷分页将已选定的一页 ID 按同一完整身份批量加载，不逐行发 SQL，不重新读取 latest 页。删除版本没有正文，不写负缓存。原生运行读取通过 `NativeMetadataContentCache` 的实时头、精确正文批量加载和重组机制减少正文 SQL。原生正文 codec 版本 2 在精确源计算引用与规范字段表的完整性摘要；在任何 hydration/所属转换之前核验，传输字段损坏失效并有界回源，权威源非法内容与源异常继续传播；状态、归属、当前指针和权限继续实时查询。24 类接入与 CACHE_POLICY 独立 bootstrap 边界见[运行时接入矩阵](../cache/runtime-metadata.md)。历史投影缓存与原生运行正文共用 Gateway 和策略，但分别使用准确的内容场景。

写事务、发布、恢复和锁定准入链路直接回源。明确只读事务可以缓存已确定的精确正文，但 miss 必须保留原调用线程、连接和事务快照；不得切到缓存回源执行器。普通场景不因只读事务自动获得缓存能力。锁定校验、版本选择、启停/撤销和权限每次实时执行。权威 SQL 的会话/二级缓存 fence 独立于正文 helper，缺失 helper 或全局禁用保持同样的数据库查询与原隔离级别；参数校验在选版前完成。精确正文不依赖失效通知即可隔离新旧内容；编辑、恢复和发布回滚推进真实修订，不能复用旧修订键。TTL/容量负责旧条目回收，跨节点通知仍只用于加速收敛。

完整缓存约束见[动态场景缓存运维与接入](../cache/operations.md)。默认正文缓存不会自动授予发布、恢复、灰度或执行权限。

## 当前统一历史存储的接入契约

以下接口和持久化描述对应统一存储路径。原生版本读取使用同一查询 API，由提供方获取源版本；通用发布选版使用独立 `/api/v1/metadata-version-routes` API，详见接入手册。

### 职责与持久化

`metadata_resource_head` 是资源版本链的技术协调行；`metadata_resource_revision` 是不可变的内容版本，保存规范化快照、schema 版本、SHA-256、前一版本、操作类型、恢复来源、可信动作主体和入口 App/租户。它们不记录登录、访问尝试或安全审计，也不依赖中央 audit_log。

资源身份为 `MetadataIdentity(scope, appId, tenantId, resourceType, resourceKey)`。APP 必须有可信 appId 且 tenantId 为空；TENANT 必须同时有可信 appId、tenantId；GLOBAL 两者均为空。Repository 使用三类独立查询，不能通过空 App 或租户优先覆盖混合历史链。客户端只选择资源支持的 scope，App/租户来自认证上下文。资源主表、版本链和技术协调修订有各自的版本含义，不可混用。

技术 head 使用完整 identity 的唯一约束；revision 的 head、前驱和恢复来源采用逻辑引用，由所属服务与 Repository 按精确 identity 校验，禁止跨链关联。数据库保留既有不可变保护，拒绝 revision 的 UPDATE 和 DELETE；不再使用物理外键。head 的当前指针与新 revision 在同一事务和 head 锁协议内推进。head 是技术过程，不伪造创建人；revision 是不可变动作历史，记录可信动作主体、入口上下文与发生时间。

### 注册资源

资源模块提供同一 resourceType 的 `MetadataResourceSchema` 与 `MetadataResourceAccessPolicy` Bean。注册表拒绝重复或缺失的配对。schema 显式选择可进入历史的字段，并实现 `encode(schemaVersion, json)`、`canRestore(schemaVersion)`；access policy 每次以当前 SecurityContext 执行 `requireRead` / `requireWrite`。

共享 `MetadataSnapshotCodec` 拒绝重复 JSON 字段、尾随内容、过深结构与超过 256 KiB 的存储快照，递归规范化对象字段顺序并计算摘要。投影通过显式字段 Map 或选定的类型化内容构造，嵌套 Long 使用字符串，BigDecimal 保留精度。摘要用于内容完整性校验，不作为权限或签名。不要把凭据、密钥或任意完整数据库行送入快照。

正常编辑动作只允许已认证 SYS_USER 的 BEARER 上下文；App、租户和主体 ID 不从请求体接收。迁移已有运行时配置时使用独立 BASELINE：首个版本、无前驱、SYSTEM、空主体和空入口 App/租户、真实迁移时刻与明确 execution_reference。数据库对两类来源分别约束，普通编辑命令拒绝 BASELINE；不能以 0、默认用户或任意租户补齐未知历史。

### 原生版本与展示投影

`MetadataVersionProvider` 必须声明唯一 resourceType、每次读取的资源授权、完整 identity 约束、数据库有界分页与总数、详情。`NativeMetadataVersionSupport` 复用身份、分页和显式投影校验；所属适配器继续执行资源权限、数据范围、管理租户和父资源归属校验，公共身份校验不能替代资源授权。应用桥接只调用所属模块 port，SQL 留在所属 persistence adapter。

原生 `operation`、入口上下文、主体或发生时间没有对应事实时保持空值；不得伪造 CREATE、DELETE、修改人或 epoch。数据库已有维护事实但领域对象未携带时，所属查询端口须返回真实事实。`current` 表示最新编辑，`effective` 独立标识原生生效指针；没有唯一生效指针的目录保持空值，不能把全部 PUBLISHED 或最大版本当作当前执行版本。`lifecycle` 保留原生状态；可变草稿的 `contentRevision` 随真实内容修订变化。

REPORT 适配以报表 code 定位当前 App 的资源，沿用 `report:definition:read` 权限和既有版本 Repository。已归档资源仍通过原管理列表定位历史；原生已封存版本遵循原查询范围。统一浏览器不提供 REPORT 恢复，继续由报表领域完成原生恢复和发布。

原生展示可声明有界的投影大小。REPORT 保留现有原始定义 1 MiB 限制，Long 引用投影为字符串后最大 2 MiB；展示投影摘要仅校验展示内容，不替代报表权威内容摘要。统一持久化历史仍限制 256 KiB，不能借原生扩展放宽配置写入限制。

Agent Release 的指令和 Skill 正文只投影所属管理接口允许的摘要、长度与绑定事实。受保护正文继续通过原生读取入口校验归属并使用 no-store，当前不追加中央访问摘要；统一历史不能绕过该授权协议。摘要变化可证明内容改变，不等同于正文的逐字段差异。数据源投影不得包含 credentialEnvelope、Token 或密钥。

浏览器使用字段展示协议给出名称、单位、结构化内容和差异；默认原文折叠。概览可通过 `summarizeValue` 显示复杂字段摘要，差异比较继续保留完整值，不能用数量摘要掩盖具体变更。原始 JSON 和数字字面量无损保留，不能经 JavaScript Number 舍入 Long 或高精度小数。来源版本和删除前版本可跨页跳转，恢复确认说明将生成新版本；恢复动作始终委托原资源。

### 同事务追加

资源应用服务开启写事务，先校验当前资源权限和乐观锁、修改资源主表，再通过 `MetadataChangeRecorder.append(context, command)` 追加版本。Recorder 必须参与现有可写事务；没有事务或只读事务会拒绝。主表失败或版本追加失败应一起回滚。

`MetadataChangeCommand` 携带 identity、该资源版本链的 expectedVersion、操作、快照及可选 restoredFromRevisionId。删除记录为无快照的 DELETE 版本，不抹掉历史。Repository 创建/锁定 head、检查 expectedVersion，生成不可变 revision 并推进 head。跨模块调用应固定锁顺序；缓存由 scope revision 行锁串行保护草稿/发布指针、策略投影与 metadata head；编辑不推进运行时代次。

元数据版本与原生状态按所属事务提交，当前不再独立发布中央审计动作。原生不可变动作仍按各资源契约保存，不能用中央 payload 代替内容历史。提交后失效/通知不得发布未提交内容。

### 查询、比较和恢复

`MetadataRevisionReader` 提供受授权的 list/get/getDetail/compare；查询应用服务在只读 REPEATABLE READ 中读取。列表返回页面与真实 currentRevisionId，详情返回内容与同一快照中的 currentRevisionId。分页第二页或读取历史详情时，head 仍在同一应用事务内解析；Controller 只包装组合结果，不开启事务或另行查询 head。API 位于 `/api/v1/metadata-changes/{resourceType}/{resourceKey}/versions`，Long ID 和版本以 JSON 字符串表示。详情与比较必须核对完整 identity，知道 revisionId 或拥有审计读取权限不授予资源读取权。

版本 API 返回 `current` 标记；按完整资源身份的最新记录判断，不把分页首行当作当前版本。`canRestore` 只对历史内容快照且 schema 支持的记录为 true，不能替代资源恢复权限校验。DELETE 表示删除内容修订；若生命周期为 DRAFT，页面显示“待发布删除”，运行时仍沿用已发布内容。只有删除生效后才表示“当前已删除”，不会把删除前最后一份内容误标为最新编辑。

前端 `MetadataVersionDrawer` 默认展开最新记录，区分当前版本、历史内容和删除记录。当前版本不显示恢复入口；删除记录继续可见，并可通过 predecessorId 查看删除前的内容（支持跨分页），再恢复为新版本。删除记录没有配置快照，不代表历史内容已丢失。恢复动作委托资源 API，通用模块不直接重写任意资源表。

资源服务恢复时重新检查读写权限、当前资源版本和 schema 可恢复性，校验并写入历史内容，然后追加 RESTORE 新版本。Recorder 再验证来源版本属于同一 identity、早于当前版本、内容一致且可恢复；结合 head 的 expectedVersion 校验拒绝当前版本恢复，失败时资源主表和版本链一起回滚。审计 ID、其他 App 的版本、删除版本或不可恢复 schema 都不能成为恢复源。恢复不会倒退或删除现有版本链。

## 验证与扩展

接入测试至少包含两个 App 的隔离、GLOBAL 明确权限、并发版本冲突、外层事务回滚、未知 schema、来源 identity 拒绝，以及清理审计 payload 后仍能从元数据版本恢复。基础模块不得依赖接入资源、audit 或业务模块；资源通过 schema/access SPI 注入。

原生版本适配与发布选版扩展还需覆盖：唯一历史来源及引用迁移、最新编辑与生效版本不同、删除后历史查找、资源恢复不跳过发布、规则重叠与缺失属性、多候选比例边界、稳定分桶与扩量、指定版本授权、两个 App 及多个租户的版本和缓存隔离、同幂等请求与异步重试保持绑定、依赖兼容性、撤销后拒绝执行，以及策略提交失败不改变流量。缓存应验证新旧版本并存、同内容不同依赖绑定、通知丢失和 Redis 故障下的回源行为。这些要求也是每个资源后续接入的验收边界；框架测试通过不代表未注册资源已经具备发布或缓存能力。实现验收以当前版本的自动化验证结果为准。

## 当前根字段契约

统一存储的 head/revision/publication 使用 `metadata_scope`，各原生元数据共享同一 `MetadataScope` / `MetadataOwner`，并限制自身可维护的归属子集。HTTP 根字段和查询选择器使用 `metadataScope`；嵌套的 `identity.scope` / `owner.scope` 保留精确角色语义。历史按完整 owner 读取，不能用运行时可见覆盖查询替代。旧根字段或新旧选择器混用会返回参数错误，不套用省略默认值。

作者、发布选择、准备引用、执行来源和入口 App 分别保存。此次统一不改原生正文、既有历史摘要或 portable 格式；实际边界和验证见统一报告（历史资料已从开源副本移除）。
