# 跨环境元数据发布操作手册

版本：scaffold-v3
日期：2026-10-10
适用范围：服务端登记的全部 25 类元数据。报表条件和比例路由接入唯一通用 RouteService。

## 1. 发布模型

源环境选择具有真实发布事实的精确版本，导出完整依赖闭包和不可变发布包；目标接收后只保存安装过程。补齐目标绑定、附件和原生审核/预览门禁后，安装达到 READY。READY 不改变运行配置。操作者再预览并确认“正式应用”，以一次数据库事务提交整组原生发布、文件绑定和不可变回执。

元数据模块统一处理身份、包、绑定、准备和应用协调；内容、候选、审核、发布与撤销由所属模块负责。安装材料不是第二套作者历史，准备不能覆盖作者草稿，也不能把候选放进普通运行时选版。源数据库 ID 是来源证据，目标重新分配原生 ID。

当前包协议为 schemaVersion=2。协议或原生能力不匹配时明确阻断；不补齐旧字段，不用默认 App 或替代租户安全上下文。历史回执可查询，不作为当前协议的新执行计划。

## 2. 类型、版本和作用域

类型及允许作用域由 `GET /api/v1/metadata-releases/resource-types` 返回。页面使用该目录，资源及版本查询继续执行所属模块权限，不能用空内容或最大版本代替精确历史。


下表载荷均指完整原生内容，省略源审计字段和部署秘密。每项还须携带影响生效的父资源字段及明确的启停意图。

| 类型 | 作用域 | 完整载荷、依赖及目标原生门禁 |
|---|---|---|
| REPORT_VERSION | APP | 完整报表定义、父名称/描述/启停、参数、结果槽、工作簿和呈现；精确 Dataset、Metric、Query 依赖；目标重新编译并验证执行契约 |
| BI_DATASET_VERSION | APP | 完整查询绑定、输入/输出 schema、数据范围、安全、缓存与执行预算；精确 Query 及目标权限契约 |
| BI_DIMENSION | APP | Dataset 归属、源列、类型、时间与时区语义、筛选操作、排序及显示；精确 Dataset 版本；执行原生维度校验 |
| BI_METRIC_VERSION | APP | Dataset 归属、列、聚合、结果类型、单位、空值及显示；精确 Dataset 版本；执行原生指标校验 |
| BI_CHART | APP | 图表类型、维度/指标角色与顺序、排序、topN、样式；精确 Dataset、Dimension、Metric 闭包；校验角色矩阵及同 Dataset 约束 |
| BI_DASHBOARD | APP | 呈现器、导航属性、默认看板、完整布局/Widget/Filter/Binding；精确 Chart、Dimension 等依赖；目标权限与自定义呈现器可用；默认看板变更及恢复保持 App 内唯一 |
| EXCHANGE_DATA_SOURCE | APP/TENANT | 数据库类型、隔离与资源策略、池和预算；地址、数据库、用户、TLS、凭据引用在目标绑定；目标连接与资源准入、配置修订和原生审核；不把含密钥的原生摘要作为 portable 摘要 |
| EXCHANGE_QUERY_VERSION | APP/TENANT | SQL、参数/输出、安全及预算；精确 Data Source 或受控环境绑定；目标 SQL/Schema 推断、CODE 所有权和原生审核 |
| EXCHANGE_TEMPLATE | APP/TENANT | 方向、处理模式、定义、预算、工作簿；精确 Query、注册 ImportHandler、授权文件；目标重新验证并盖目标版本戳，执行原生审核 |
| CACHE_POLICY | APP/GLOBAL | 全部策略字段与覆盖语义；目标注册 Scene、策略边界、Redis 能力；恢复无覆盖状态不等于写 OFF；节点加载另行观测 |
| MESSAGE_EVENT_RULE | APP/TENANT | 完整条件、模板绑定、收件人、上下文增强、限流、幂等及启停；精确模板依赖、目标 Trigger/Strategy 和业务引用绑定；所属路由原子发布，不能经有损编辑命令重建 |
| MESSAGE_TEMPLATE | APP/TENANT | 渠道、业务版本、语言、正文、变量、配置与邮件静态资源；Provider 模板目标绑定；静态文件迁移，运行时动态附件不迁；保留按渠道和归属的原生选版语义 |
| WORKFLOW_TEMPLATE | APP/TENANT | 完整作者内容、serviceScope、templateConfig、描述、节点和图定义；节点/Form/Edge 能力及依赖绑定；目标重新编译，不复制源编译结果；不改运行实例 |
| FILE_PARSE_PROFILE | APP | 父展示名、Handler、输入策略、七阶段完整配置、输出/质量/审核/保留规则；目标 Processor/Route/Sandbox 契约；执行完整 Profile 校验 |
| DOCUMENT_TEMPLATE | APP | 编码/业务版本、设置、源文件、全部 Mapping 和 FieldRule 组成原子内容；目标文件和 Mapping 生成新 ID；目标授权、校验和、渲染试验及精确内容 CAS |
| CONTRACT_TEMPLATE | APP | 完整变量/签署字段、样本、签署策略、主体/授权/印章选择及默认项；固定精确目标 Document 修订和 Mapping；合规身份绑定及目标预览重新生成、验证后发布 |
| IAM_INITIALIZATION_TEMPLATE | APP | 父定义、角色、权限、数据范围和所有绑定；目标权限/范围引用验证；精确创建所选编码并发布、激活；发布不执行租户初始化，不撤销已经执行的角色授权 |
| AI_PROMPT | APP/TENANT | 完整 System/User 提示词、变量/输出 schema、温度和 token 预算；关联 UseCase 的执行/敏感输入/权限/模型配置另有冻结摘要和 CAS；目标 ModelProfile 及权限验证；首次创建和激活通过所属 AI 服务 |
| AGENT_RELEASE | APP/TENANT | 完整 ReleaseContent，包括模型覆盖、交互和全部治理限额；精确 Capability/Skill、Avatar 文件依赖；目标模型/执行器/闭包校验；发布不移动 alias |
| AGENT_SKILL_RELEASE | APP/TENANT | 完整正文、MCP Resource/Template/Prompt 引用、arguments、applicability 和 Skill/Capability 闭包；目标 MCP 契约及 required 引用可用；发布重新校验闭包，不只检查 STAGED |
| AGENT_CAPABILITY | APP/TENANT | 完整 Schema、治理/重试/成本/补偿等契约；LOCAL_TRUSTED 真实 Handler；MCP 从目标发现重建扩展；SANDBOX 精确三类配置与 Provider；专用执行目标须通过其真实发布端口，枚举名称不代表已实现 |
| AGENT_POLICY | APP/TENANT | 完整治理策略、原生支持的 targetScope、目标逻辑 Release/Capability 引用；目标硬上限与变更差异审核；通过原生新版本生效，不直接复制 ACTIVE 行 |
| SANDBOX_TEMPLATE | APP/GLOBAL | 完整受支持的 runtimeContract/runtimeFamily；目标原生固定 code/version 准入、摘要重算和启停 |
| SANDBOX_PROFILE | APP/GLOBAL | TTL、网络、后台进程策略；目标安全边界和原生固定版本准入 |
| SANDBOX_PROVIDER_ROUTE | APP/GLOBAL | 精确 Template 逻辑引用、Provider/Protocol、可移植 Route 契约；地址、模板部署 ID、凭据引用目标绑定；目标 Provider 配置校验及必要连接验证，不能把静态校验当连接成功 |

Data Exchange 的 PLATFORM 归属对应 APP，不转换成 GLOBAL。APP/TENANT 的创建、目录、版本和发布均使用显式归属，操作主体与 App 来自可信会话。Agent Policy 的 targetScope 不等于 owner scope，继续执行原生支持的组合。Sandbox APP Route 可依赖同 App 或 GLOBAL Template；GLOBAL Route 只能依赖 GLOBAL Template。

TENANT Exchange Query 的普通执行、流式读取和 Template 导出使用实际运行租户：租户自有 Data Source 不需要也不伪造 grant，App 共享 Data Source 则必须有该租户当前真实授权。执行版本戳包含 Query/Data Source 的所有者作用域及租户、真实 grant、内容与状态版本、安全/数据范围摘要和精确连接绑定；错误 App/租户、候选版本、授权撤销或配置漂移会阻断执行。BI 的目录与运行入口继续明确要求 APP 共享 Query 和 Data Source，不因 Exchange 支持 TENANT 而扩大共享分析范围。


本地 Agent 发布内容不再包含知识/记忆策略或 profile 绑定；知识、向量和长期记忆由外部服务拥有，不随元数据迁移，见[外部服务契约](../agent/external-services-contract.md)。用户、角色授权、部署连接、模型 Profile、凭据和 MCP 服务通过各自配置入口维护，不复制为元数据内容。原生准备与恢复协议见[发布接入说明](publication.md)。

## 3. 目标登记与凭据

源、目标使用 `APP_ENV` / `saasforge.env` 声明环境。普通目标要求 HTTPS 且全部 DNS 地址可用于公网连接。明确启用 `saasforge.metadata-release.allow-loopback-http` 的部署允许本机回环验收，HTTPS 仍执行 TLS 主机名校验。源当前 App 和目标接收身份必须通过登记校验。

目标管理员提供该部署的环境 ID（`saasforge.env` 或受控部署配置）、HTTPS 服务地址，以及有接收权限的专用 API Key。收据对账需要 `metadata-release:receiver:read`，附件接收需要 `metadata-release:receiver:attachment`。

源端在当前 App 的「通用凭据」保存 API Key，使用「目标环境登记」选择该凭据并填写环境 ID 和服务地址。服务端经 `GET /api/v1/metadata-releases/receiver/identity` 同时核对已声明的环境 ID 和当前 App。源端需要目标维护、App 凭据绑定与材料使用权限。目标继续按自身 IAM 规则校验请求。同一 App 凭据 ID 的已导入、有效或历史绑定，以及持久化派发准入，锁定完整服务 origin（含端口）、接收环境及接收 App。首次登记尚无这类事实时，由仍有效的待验证目标保留接收坐标。过期或失败且未获派发准入的候选释放该保留。发现历史准入涉及不同接收坐标时，该凭据停止用于发布。后续登记、换绑与历史对账沿用同一接收坐标，即使旧绑定已解除。更换接收坐标时应使用独立颁发的目标凭据。

源端使用通用凭据 keyring。换绑通过 `PUT /api/v1/metadata-releases/targets/{targetId}/credential` 提交所选 `credentialId` 和目标 `expectedVersion`。两者均为十进制字符串。验证成功后新发布使用新绑定。已发出的发布使用原凭据版本查询原幂等键的收据及续传附件。保留原接收端 API Key 的有效期以完成对账。收到原包收据且全部附件确认后，源端持久记录完成事实，同包同键重复请求按当前授权返回已核对的原始收据。旧修订无待完成发布时解除固定绑定。未确认收据或附件继续使用原修订；绑定清理失败可由后续同目标操作恢复。

接收来源登记、包来源身份、源版本和该次接收主体分别保存。接收认证主体为 API Key 所属的注册用户。收据对账沿用实际接收主体和操作租户，核对原幂等键、接收 App、环境和目标库中原安装所引用的不可变发布包 SHA-256。目标环境绑定变更后，仍用同一原包核对收据。相同幂等键对应另一份包时保存冲突结果，保留已知历史，停止该次发布的重发和附件续传。

### 接收协议与升级顺序

停用升级窗口内的旧源端推送，等待正在执行的请求退出，先升级接收端，再升级源端并恢复发布。接收端的认证身份响应通过 `X-Metadata-Release-Protocol: 2.1` 声明支持保护协议。早期标记 `2` 按旧源端处理，仍须先停写和排空。新源端只有验证该能力、环境和 App 后才发送请求。每组身份校验与后续操作固定使用解析结果中的第一个已核验 IP，并使用原服务 TLS 主机名及端口。每次请求重新校验使用授权。HTTP 重定向会被拒绝。

保护协议在 `/api/v1/metadata-releases/receiver/v2` 提供 `POST /bundles`、`GET /receipts/{requestKey}` 和 `POST /installations/{installationId}/attachments/{artifactDigest}/{logicalKey}`。请求使用原 `X-Api-Key`，并携带协议版本、`X-Metadata-Release-Environment` 与 `X-Metadata-Release-App`。环境和 App 头字段分别使用原标识的 UTF-8、Base64url 编码，省略填充字符，精确保留 Unicode 标识。接收端先检查环境和实际已认证 App，之后才受理包或附件。旧写入路由停止使用。旧收据查询继续提供历史读服务。新收据查询从原始安装生成包证据，供源端继续核对升级前的已知及未确认发布。

## 4. 源环境操作

1. 在“元数据发布”选择类型、明确 APP/TENANT/GLOBAL，检索有权访问的资源。
2. 查看精确版本、依赖、文件和发布事实，选择所需根版本；同一资源可以包含多个精确版本，只有所属模块支持时才提供 PINNED 发布。
3. 生成发布包并检查完整闭包、能力契约、环境要求和附件大小。
4. 选择已登记目标推送。目标接收成功仍需到目标完成准备及正式应用。

目录接口为 `/resources`、`/resources/{type}/{code}/versions` 和精确 `/versions/{id}`，均位于 `/api/v1/metadata-releases`，作用域必填。`POST /bundles` 只接受 roots 中的资源身份、精确 localVersionId 与 originDomain，不接受客户端操作主体。内部 ID 全部使用字符串。

包生成与推送分别保存；关闭向导不会删除已保存包。源包分页、推送结果和目标安装记录可独立查看。App、租户、会话切换清除旧列表和选择，旧请求的延迟结果不能写入新会话。

## 5. 目标绑定和附件

目标安装详情分别展示缺失绑定、附件、审核、预览和阻断原因。普通详情 `GET /installations/{id}`、列表和 activation-context 返回同一实际包的 roots 与权威 publicationStatus；安装状态和正式发布状态分别展示，不从 READY 推测已生效。目标 App 来自已验证的接收身份，资源所属租户通过显式 TENANT 绑定解析；操作会话租户保持原值，不能用目标资源租户构造新 SecurityContext。

各资源的模型、策略目标、签署主体、权限和 Sandbox Route 等局部槽按精确 artifact 身份限定。两个版本或不同 APP/GLOBAL 资源可以独立绑定；不要把同名局部槽当成整个安装的唯一槽。TENANT 共享槽保持显式租户映射。类型化绑定只接受该 kind 允许的字段，拒绝额外 Token、任意 JSON 和不完整归属。

通过 `/installations/{id}/binding-candidates` 选择已登记且当前有权访问的目标资源。绑定保存完整目标身份、配置修订和摘要；后续配置漂移、权限撤销或资源停用会使门禁失效。修改已执行安装的绑定产生独立安装变体，不改写其历史材料与回执。

安装页使用 `activation-context` 返回的 `sourceResourceCode` 匹配已发布的同编码目标数据源，保存绑定时提交原始 `logicalKey`。缺少来源编码的依赖可在高级设置中选择目标。

地址、数据库用户、模型部署、MCP 连接、Sandbox 凭据和签署身份留在目标环境，只保存受控引用。Provider 模板、权限、执行器和注册 Handler/Processor 必须具有实际实现；枚举或目录存在不代表已可执行。

文件经过文件模块的 App/物理租户、精确绑定与状态校验，以有界流传输并核对校验和；发布操作权限仍由原生服务校验。接收文件与材料化文件用途分别验证；INSTALLING 只允许当前计划所需的材料化，不允许替换接收附件。文件预留/完成在短事务内，存储 IO 在事务外；来源文件与目标发布文件具有不同物理身份，访问仍核对完整 App、文件所属租户、精确业务绑定和角色。

manifest 最大 16 MiB；文档文件最大 16 MiB；文档原子配置最大 256 KiB；单包默认最多 64 附件、总量最多 128 MiB，部署只能收紧。普通内容直接存储，展示和日志继续脱敏。

## 6. 准备、审核和预览

预检核对依赖拓扑、类型与原生契约、目标能力和绑定。提交安装任务时保存可信请求者会话及原 App/操作租户。Worker 是 SYSTEM、空主体 ID，使用实际 job/attempt 执行引用；不得把请求者当作执行者或伪造用户。

每次外部探测前后及原生短事务入口核对真实会话、当前权限、RUNNING/attempt/取消/超时状态和计划/绑定修订。失去执行权后不继续后续探测或原生写入。连接检查、SQL/schema 推断、MCP discovery、编译与渲染在事务外执行；短事务只保存精确材料、候选和证据。

Data Exchange 对实际独立候选提交审核，再由合格审核者作决定；保留双人规则及受控超级管理员例外。候选详情和主体摘要经 `/installations/{id}/exchange-candidates` 查看，`/{versionId}/submissions`、`/{versionId}/decisions` 操作所属原生审核。API Key 与 Worker 都不能代为审批。CODE 资源保留代码所有权，不能通过在线安装接管；复用必须完整匹配原生发布事实。

Document 重新验证精确文件与全部 Mapping；Contract 在目标产生真实 PDF 预览任务、文件和证明，不复制源 preview、VALID 或 checksum。候选的原 PREPARE 操作人、入口租户和会话是不可改写的来源事实，不是后续 INSTALL/RESTORE 的永久授权。每次目标预览和正式提交都使用本次真实会话与当前 owner 权限；新请求的用途、精确目标、当前主体、操作租户、任务和证明必须一致。会话重新登录或另一个有权管理员发起动作时，生成新的动作证明，不能消费原安装者的旧授权。

已审核/预览后改变最终内容、文件、依赖、绑定或目标配置，需要重新取得证据。旧动作证明过期不删除真实候选或发布历史；正式安装与撤回分别需要本次有效的证明。继续同一计划的待办完成后恢复安装任务；重新预检会分配新计划，不能继续消费前一计划的证明。失效任务不能自动改绑新会话，需从当前可信会话重新提交。

任务 SUCCEEDED 只表示该次任务完成，仍需核对安装的实际门禁状态。只有所有必要条件成立才达到 READY；APPROVAL_REQUIRED、PREVIEW_REQUIRED、BLOCKED 等状态保留具体原因，不能手工改表跳过。

## 7. 正式应用与受控撤回

“正式应用”先产生最长 600 秒的预览，展示完整目标、替换影响、启停/默认导航和实际发现。确认提交精确 preview ID、摘要、幂等键和必要的替换确认。后端重新验证本次真实会话、当前控制面权限及原生所有者权限，并核对本次预览、命令与任务的操作 App/租户和主体；不将历史 PREPARE 主体当成当前授权。

外部再校验在事务外。最终事务采用 READ_COMMITTED，锁定安装、原生 head、候选和绑定，执行完整 CAS、原生发布与整组最终依赖校验。任一失败回滚所有运行状态、文件角色和应用回执。原生计数器及不可变历史只能前进；恢复比较精确归属和运行投影，不把新动作计数误当内容变化。

确认页逐资源展示真实运行影响：当前与操作后的启停、默认导航、激活初始化模板、缓存模式和有效期。依赖固定版本与当前版本独立展示；未改变的运行别名明确保持。撤回展示本次整体恢复完成后的设置，不照搬首次发布的影响。同父多版本按实际动作顺序计算，复用动作保持该步已有状态。运行配置漂移需要重新预览；最终事务还会锁定并复验继承的 GLOBAL 缓存策略，无法确认影响时不能提交。

入口为 `POST /installations/{id}/application-previews`、`POST /installations/{id}/applications`。网络结果未知时保留原命令和幂等键，先按键查询 `GET /installations/{id}/applications`；已提交回执在预览过期后仍可查询。没有回执才重试完全相同命令。明确收到 PREVIEW_EXPIRED 后结束待确认状态，再获取新预览，不能盲目生成新幂等键重发。

撤回通过 `POST /applications/{id}/revert-previews`、`POST /applications/{id}/reverts`。按恢复后的完整依赖图安排动作，在同一事务内恢复原生选择并验证最终状态；不机械反转发布顺序。外部资源引用、本地后续编辑、CAS 冲突、安全撤销、权限变化或恢复后的依赖不成立时，整组拒绝，展示真实引用和原因。

首次安装的撤回恢复实际空选择/默认策略，不能伪造历史版本或写 OFF 冒充无覆盖。消息模板保留按渠道的原生选版；Agent 同父多版本按精确 ArtifactRef 分开保存，最多一个 CURRENT 与多个 PINNED 独立取得原生资格；仅安装固定版本时保留当前空选择，REUSE_PINNED 核对已有的真实固定发布。PINNED 不移动 current、作者投影或 alias；头像按精确 ACTIVE 版本、本次 journal 和 CURRENT/PINNED 资格绑定，不能仅以父 head 判定。合格撤回只撤销本次固定发布或通过原生服务恢复选择，不复活安全退役版本。IAM 发布/撤回不执行或撤销已经完成的租户角色授权。知识存储不随 Agent 发布改变。

## 8. 报表路由、观测和回滚

安装 READY 后，详情页展示“发布结果”“验证与放量”“安装详情”。Report 根资源由服务端激活上下文提供完整 `identity` 和 typed `candidate`，验证页使用通用 `MetadataRoutingPanel`。不输入策略 ID、版本集合 ID 或安装候选 ID；候选保留真实 PREPARED 材料、原生 owner、计划修订和 native candidate。稳定基线可以是明确 NATIVE 版本，也可以是经核验的 PREPARED 引用；原生定义摘要与 installedDigest 不混用。

1. 在“验证与放量”中确认稳定版本。首次没有稳定基线时保持空值，必须配置明确租户条件和完整候选分配；未命中受众的新请求保持不可执行。
2. 当前安装候选自动填入规则。添加租户条件，从服务端 App 活跃租户目录按名称/编码选择少量验证租户，设置候选比例；排除条件优先于规则，规则按顺序首次匹配。租户筛选需要 `iam:tenant:read` 和 ADMIN 范围，选择不能授予 Report 执行权限。
3. 填写变更说明，点击“保存草稿”，再独立确认“激活已保存规则”。保存不影响已激活修订；每次动作校验当前 `versionNo`，并重新核验版本、安装 READY、同计划完整依赖闭包及环境配置。
4. “解释当前上下文”使用当前登录 App、租户和身份，返回实际精确引用、内容修订、策略修订、命中规则与原因。不接受任意解释租户 ID，不创建执行任务或占用幂等键。
5. 验证后点击“保存当前全量受众草稿”，确认服务器冻结当前完整活跃 App 受众，再单独激活。该动作没有未来租户自动加入开关；后续新租户要重新保存名单并激活。FULL/GRAY/WHITELIST 专用模式不再存在，受众由普通条件表示。
6. “暂停灰度”让后续 FOLLOW 使用稳定基线；无稳定基线时不可执行。策略修订历史可“回滚至此规则”，核验精确历史版本后创建新动作并激活，不重写旧修订。需要结束候选并发布原生默认值时，使用正式应用及其受控撤回。

当前 API 是 `/api/v1/metadata-version-routes/REPORT_VERSION/{reportCode}?metadataScope=APP`。PUT 保存 `expectedVersion, policy, reason`；POST `/full-audience` 保存服务器受众草稿；`/activate`、`/pause`、`/rollback` 明确追加动作；`/explain` 只解释当前可信上下文；`/observe` 读取激活修订观测。所有 Long 为规范字符串，比例是整数基点；不接受 App/租户/主体覆盖或旧字段。完整契约见[通用路由接入](generic-routing.md)。

Report 新执行在任务创建的同一事务保存 `routeBindingId`，冻结精确版本、依赖及策略修订。同幂等键重试返回首次执行，Worker 不重新跟随策略，但仍重新校验当前 IAM、资源权限、安装/配置准入和安全撤销。原生依赖的 `configurationOrigin=NATIVE_VERSION` 固定数据源版本及摘要，`CONFIGURATION_BINDING` 另外固定安装配置修订和绑定摘要；执行时重新验证当前租户 grant，不能把策略编辑者的 grant 当作执行者授权。计划模式为 FOLLOW / FIXED；FOLLOW 在每次新执行受理时选版并绑定，FIXED 在计划创建时保存真实绑定。客户端不能直接给普通执行入口传固定版本来绕过授权。

正式应用预览展示受影响完整路由身份与 `versionNo`。确认在原生资源锁和路由身份锁下核对预览与 exact-next CAS；原生发布、关联内容、应用回执和 NATIVE_CURRENT 动作同事务提交。随后 FOLLOW 使用真实原生 current。安装完成、路由生效和正式应用是独立事实；旧安装不会继承后续安装的状态。列表与详情分别展示安装状态、ROUTE_ACTIVE/暂停状态及正式应用 APPLIED/REVERTED/LOCAL_CHANGED。BI/Exchange 等无 RouteResource 的资源不伪报 managed 路由状态。

健康策略声明窗口秒数、最小样本、失败阈值和超限动作。后台 `METADATA_ROUTE_OBSERVATION` 保存 typed owner、精确 policy/revision 与可信来源 App/运行租户；执行时恢复当前发起人 IAM 和模块权限。窗口从激活时开始，WAIT 有界重调度，窗口结束且样本不足为 INSUFFICIENT_SAMPLES 正常结束。HEALTHY 不自动扩量；超限按配置暂停或 WITHDRAW_CANDIDATES。存在更新草稿时暂停并保留草稿，不用旧健康结果覆盖较新配置。任务正常结束仅表示观测工作结束，不能当作候选业务验证通过。

已有请求继续原绑定，安全撤销仍即时阻断；暂停/回滚不会恢复已撤销版本。当前 schema 2 应用历史保留不可变动作事实，未知 schema 明确拒绝，不返回历史兼容 DTO 或空 artifacts。

本地浏览器推广夹具 [report-metadata-promotion.spec.ts](../../../admin-web/e2e/report-metadata-promotion.spec.ts) 需要两个实际本地 HTTP 服务。源环境须有已发布报表及其依赖，目标环境须有稳定版本和试点租户。按用例中的 `REPORT_PROMOTION_*` 参数配置源和目标账号、发布目标、环境绑定及测试数据。在 `admin-web` 运行 `corepack pnpm test:e2e:report-promotion` 执行真实双环境验收，缺少必填配置时用例会失败并列出变量名。普通 `corepack pnpm test:e2e` 在没有发布配置时将该用例记为跳过，其余用例照常运行。已配置的环境仍可用普通命令运行该用例。

如果 Exchange 安装候选需要审核，使用独立的目标审核账号，并设置 `REPORT_PROMOTION_TARGET_REVIEWER_ACCOUNT` 和 `REPORT_PROMOTION_TARGET_REVIEWER_PASSWORD`。审核者需要安装读取以及相应候选的阅读和审核权限，且须能登录目标操作租户。夹具验证推送网络重试的同幂等键、目标切换后的迟到响应、候选审核与 READY、PREPARED 路由请求、服务器全量受众草稿、当前上下文解释及历史回滚。

## 9. 权限与发布后核对

管理入口要求可信 SYS_USER/Bearer、完整 App/租户与真实会话。目录/包/目标/绑定/安装读写和正式应用 APPLY、REVERT、READ 权限分别验证；路由使用 `metadata:version-route:read/write/activate/pause/rollback`，均叠加当前原生模块权限和数据范围。API Key 不允许路由管理、解释或观测。客户端不能传 actorId、createdBy、updatedBy、reviewedBy 或覆盖入口 App/租户。

发布后核对原生发布事实、真实运行时选版、默认导航/启停、回执与实际操作主体；缓存的数据库提交与节点收敛分别观察。Worker 事实和请求者事实独立保存，以材料、job/attempt 与原生 journal 关联。不可变动作和行级维护主体继续保存，当前交付与附件流程不追加中央摘要；后续按[明确用例](../audit/integration-design.md)接入。

当前 25 类已使用所属模块的真实源内容、依赖、目标绑定、准备和发布/撤回协议。全面验证范围与外部限制见全量跨环境验收记录（历史资料已从开源副本移除）。外部 AI 推理、MCP 发现、真实签署和 Sandbox 执行需相应部署，元数据移植测试不能代替外部生产验收。

## 10. 已验证链路与最终门禁

真实跨环境用例启动两个独立 PostgreSQL 和两个 SaaSForgeApplication HTTP 服务，从普通作者入口创建并发布源版本，经真实目标身份、HTTP 传输、候选与类型化绑定，进入原生准备、整组应用、目标运行读取和受控撤回；源版本与历史保持不变。不注册替代 Contributor，也不通过强制候选状态构造通过结果。各类证据与测试内的受控外部端口在全量验收记录（历史资料已从开源副本移除）登记。

Root236 已实证 7 项用例全部通过，包含 Report/BI/Exchange 九类完整闭包、TENANT Exchange 三类实际租户链路、交换模板 CSV 导出及执行授权回归。Agent 同父 CURRENT/PINNED 头像、APP/GLOBAL Sandbox Route 和两种 Agent Policy 的独立绑定也已有真实双环境回归。Contract 当前动作证明单元/装配 13 条、真实 PostgreSQL 发布/恢复及转换期间撤权 7 条通过；另一合法管理员或新会话需取得本次有效证明，不能复用历史准备人的授权。上述专项证据与完整交付门禁分别登记，后端全量 Maven clean test 和当前浏览器终态见全量验收记录（历史资料已从开源副本移除）。

受控模型、签署目录或 Sandbox 配置端口只证明元数据契约、选版、归属和绑定；真实 AI 调用、MCP 远程执行、供应商签署或 Sandbox 工作负载不在这些受控测试夹具的验收范围内。知识文档、向量和长期记忆由外部服务维护，不列入第 26 类迁移。
