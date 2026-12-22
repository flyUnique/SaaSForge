# 原生运行时元数据缓存

## 默认与策略

24 类普通元数据的精确正文共用 `NativeMetadataContentCache`。所属模块通过 `NativeMetadataContentDefinition` 声明正文允许字段、资源身份、真实修订和场景；缓存模块不认识业务表。全部复用 `CacheGateway`、`RevisionedContentCache`、场景注册表、Caffeine、既有 Redisson 和策略发布流程，不再为提示词、消息模板保留独立的缓存管理器。

默认 LOCAL：本地 TTL 60 秒、Redis TTL 300 秒、负缓存 0、10000 条、16 MiB、默认单条 512 KiB；全进程本地总预算 64 MiB。原生场景单条硬上限 1 MiB，策略可以在该范围内调整。超过缓存预算的合法源正文仍直接返回，不写缓存。统一历史投影 `metadata-version-content` 的单条硬上限为 512 KiB。

在 `/platform/cache-policies` 按内容场景设置 OFF / LOCAL / REDIS / TIERED、两层 TTL、条数、字节预算和 Redis 故障回源策略。已发布 APP > 已发布 GLOBAL > 场景默认。保存、恢复和删除先生成草稿；版本历史中发布后才生效。删除 APP 覆盖发布后恢复继承，关闭应发布 OFF。没有共享 Redis 客户端时不允许配置 REDIS/TIERED。

## 读取与事务

每次使用可信上下文先完成当前授权、父资源准入和当前或固定版本选择，查询实时头，再按实际拥有者、精确版本 ID 和真实修订读取正文，最后与新的状态及审计事实组合。APP 共享资源的拥有者租户为空；调用者租户不能进入共享行的身份。GLOBAL 使用明确全局身份，不补默认 App。

键包含环境、内容场景、完整 APP/TENANT/GLOBAL 身份、资源键、精确版本、行修订或权威摘要、codec 版本、策略代次及需要的依赖绑定摘要。缓存值为精确引用、显式允许的不可变字符串正文及源端完整性摘要；每次重新构造 JSON/领域对象。当前指针、状态、权限决策、动作人、发布事实、执行结果、实际连接绑定及认证凭据均不能进入正文缓存。

原生正文使用 codec 版本 2 的完整性信封。精确源读取后，使用既有 `Sha256Digests.framed` 对精确引用及按字段名排序、区分 null 与值的字段表计算 SHA-256；解码不能自行补摘要。命中先核验引用、完整字段集合及摘要，再执行 hydration 或所属模块的 JSON/领域转换。字段值的传输损坏（包括数字字符串和内嵌 JSON）先失效，再按既有两轮有界重选与精确回源恢复，随后可命中健康正文。该摘要用于检测缓存传输损坏，不证明源内容合法；权威源的非法数值、JSON、领域内容和访问异常继续传播。原生内容修订/hash 不变，通用历史场景保留自己的 codec 版本。

冷批量先选定引用，然后一次批量读取对应正文。子表内容和父修订必须一致；并发修改导致不匹配时有界重选，最终执行原权威查询。源异常直接传播，空结果和异常不缓存，不把不同修订的内容写入旧键。实时头、父资源/当前选择和直接源 SQL 必须关闭 MyBatis 二级缓存并清理会话一级缓存，不能依赖默认 SESSION 缓存重用先前结果；空选择也须重新执行。正文缓存策略为 OFF 时仍使用相同权威 SQL；必需 App/租户/code 参数在选择前校验，不受策略模式影响。READ COMMITTED 观察新的提交，REPEATABLE READ 保留数据库快照，缓存不得改变隔离级别。

写事务、发布、恢复、提交校验和锁定读取直接回源，既不读取共享正文缓存，也不填充它。明确只读事务的 miss 保留原线程、连接和数据库快照；不能切换回源执行器。Agent 受控正文预览/导出的当前权限、精确版本绑定与 HTTP no-store 保留；当前不逐次追加中央访问摘要，也不为此开启写事务。后续审计接入遵循[独立设计](../audit/integration-design.md)。

## 资源接入矩阵

除提示词和消息模板保留唯一既有场景名外，原生场景统一为 `metadata-<资源类型小写，以下划线替换为短横线>-content`。表中“实时”包括原契约要求的授权和父资源检查；命中正文不赋予执行权。

| 类型 | 原生内容入口 | 正文与真实修订 | 持续实时检查 |
| --- | --- | --- | --- |
| WORKFLOW_TEMPLATE | WorkflowTemplateRepository 当前/精确版本 | 节点、图、编译及设计配置；version_no | App、租户覆盖、发布状态；启动锁定路径直接源 |
| FILE_PARSE_PROFILE | FileParseProfileRepository 当前/固定版本 | 六类解析 JSON 配置；row_version_no | profile 状态、当前版本、业务处理器与执行授权 |
| DOCUMENT_TEMPLATE | DocumentTemplateRevisionRepository 发布/精确修订 | 模板与 Mapping 原子 snapshot_json；digest | 发布引用、文件作用域和绑定 |
| CONTRACT_TEMPLATE | ContractTemplateVersionRepository 当前/精确版本/页 | schema 与 sample_data；row_version_no | 生命周期、发布事实、签署选项；选项按页批量实时查询 |
| IAM_INITIALIZATION_TEMPLATE | IamTenantAppInitializationRepository 精确版本 | 角色与权限等四类定义；原生 publication digest | 显式 App、模板/版本归属、状态；无 publication 的内容直接源 |
| MESSAGE_EVENT_RULE | NotificationRepository 有效规则 | 六类规则 JSON；version_no | 触发条件、租户覆盖、ENABLED；停用租户规则继续覆盖共享规则 |
| MESSAGE_TEMPLATE | NotificationRepository 当前/固定模板 | subject/body/provider/variables/config；version_no；message-template-content | 当前发布、语言/渠道、租户覆盖与固定版本归属 |
| AI_PROMPT | AiPromptTemplateRepository 有效提示词 | 四类提示词/schema 正文；version_no；ai-prompt-content | ACTIVE、App/租户覆盖、指定业务版本 |
| REPORT_VERSION | ReportVersionRepository 当前/精确版本 | definition_json；version_no | 当前发布路由、固定执行绑定、报表权限 |
| BI_DATASET_VERSION | BiDatasetRepository 当前/精确/批量版本 | 参数/输出 schema 和参数绑定 JSON；version_no | 数据集状态、固定查询/数据源、执行预算、当前数据权限 |
| BI_DIMENSION | BiSemanticRepository 精确/批量维度 | 时间粒度、筛选操作和格式 JSON；version_no | App、父状态、表达式/列绑定及维度准入 |
| BI_METRIC_VERSION | BiSemanticRepository 精确/批量指标版本 | 格式 JSON；version_no | 当前/固定版本、父状态、表达式/维度绑定及依赖准入 |
| BI_CHART | BiChartRepository 精确/批量版本 | 展示定义和精确序列子表；version_no | 父状态、版本选择、依赖权限；子表加载后复核父修订 |
| BI_DASHBOARD | BiDashboardRepository 精确/批量版本 | 布局、筛选及组件子表；version_no | 父状态、版本选择、数据权限；子表加载后复核父修订 |
| EXCHANGE_DATA_SOURCE | ExchangeDataSourceRepository 精确/获取版本 | resource_policy；content_digest | 实际父拥有者、连接绑定、凭据和访问授权 |
| EXCHANGE_QUERY_VERSION | ExchangeQueryRepository 精确版本 | SQL/schema/参数定义；content_digest | 父拥有者、数据源准入、租户隔离执行 |
| EXCHANGE_TEMPLATE | ExchangeTemplateRepository 精确版本 | 映射与交换定义；content_digest | 父拥有者、固定依赖与运行授权 |
| AGENT_CAPABILITY | AgentCapabilityRepository 精确/批量版本 | schema、执行和治理定义；content_hash 与行修订 | ACTIVE、当前权限/主体/认证方法、实际执行器和绑定 |
| AGENT_SKILL_RELEASE | AgentSkillReleaseRepository 精确 release | payload 与精确技能/能力依赖；content_hash 与行修订 | 当前状态、适用性、固定依赖、正文访问授权 |
| AGENT_RELEASE | AgentReleaseRepository 精确 release | payload 与精确能力/技能绑定；content_hash 与行修订 | 当前 Alias/状态、用途、主体、模型、文件作用域与知识来源授权 |
| AGENT_POLICY | AgentPolicyRepository 当前目标/精确版本 | 治理预算与开关；content_hash 与行修订 | 当前目标和 ACTIVE 选择；有效策略每次重新计算 |
| SANDBOX_TEMPLATE | SandboxTemplateRepository APP/GLOBAL 精确版本 | template_snapshot；digest 与行修订 | 明确作用域、enabled、运行协议 |
| SANDBOX_PROFILE | SandboxProfileRepository APP/GLOBAL 精确版本 | TTL/网络/后台进程定义；digest 与行修订 | 明确作用域、enabled、当前准入 |
| SANDBOX_PROVIDER_ROUTE | SandboxProviderRouteRepository APP/GLOBAL 精确版本 | 固定模板绑定与非凭据 route_snapshot；route_digest 与行修订 | APP/GLOBAL 优先级、enabled、模板摘要、实际 provider/凭据授权 |

## CACHE_POLICY 的独立快照

第 25 类 CACHE_POLICY 是上述策略本身。运行时读取使用完整、有界、原子替换的独立 bootstrap 内存快照，不递归经过受自身策略控制的 `CacheGateway`。其历史正文仍可复用统一 `metadata-version-content`。

服务启动参数为 `saasforge.cache.check-interval`（`CACHE_CHECK_INTERVAL`，默认 5s）、`maximum-stale`（`CACHE_MAXIMUM_STALE`，默认 60s）、`policy-load-timeout-seconds`（`CACHE_POLICY_LOAD_TIMEOUT_SECONDS`，默认 5，范围 1–60）；策略刷新固定运行，不提供禁用开关。数据库修订变化时在 REPEATABLE READ 中加载完整策略并原子替换；Redis 通知只加速复核。未初始化、不安全、修订回退或超过复核期限时普通内容缓存按 OFF 处理。

## 接入和验收约束

新增资源必须显式声明允许缓存的正文、真实修订、实际拥有者、精确源查询、批量行为和事务边界，并通过所属自动配置注册定义。只注册场景不算接入。至少验证第二次正文复用但头仍实时、两个 App 隔离、当前与历史版本并存、停用/撤销生效、OFF/写事务直接源、只读原快照、批量无 N+1 和源错误不被吞掉。复用共享缓存对损坏 codec、超限和 Redis 故障的契约测试。

统一规范见[元数据缓存契约](../metadata-change/contract.md#统一缓存接入规则)，运行与排障见[缓存运维](./operations.md)。查询结果、报表计划及表达式编译缓存拥有独立执行语义，不属于元数据正文，不用它们证明原生元数据读取已接入。

## 当前作用域契约

策略与集合修订使用 `metadata_scope`，HTTP 根属性/选择器使用 `metadataScope`，仅支持 GLOBAL/APP。GLOBAL 有独立查询，APP 显式限定正数 appId；精确版本内容缓存与完整 owner 键保持隔离。历史 identity.scope 和策略包装值对象的角色 scope 不改。旧根选择器被拒绝。验证见统一报告（历史资料已从开源副本移除）。
