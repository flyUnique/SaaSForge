# 通用文件解析实现契约

版本：scaffold-v4
日期：2026-10-27
范围：来源受理、可组合阶段、文档路由、执行单元、数据加工、候选采纳与可靠投递。区域裁剪见[自动区域检测](region-detection.md)，组合版面、初次抽取策略及来源预览见[进阶提取契约](advanced-extraction.md)，加工后的选择性补偿与最终证明见[后置质量修复](post-quality-repair.md)

## 完整流程

```mermaid
flowchart TD
    A[业务授权 / File 引用或受控 URL 导入] --> B[输入分析 / 格式与质量校验]
    B --> C[预处理 / 拆页 / 原生内容与分组]
    C --> D[初始化 / 轻量预解析]
    D --> E{配置规则与置信度路由}
    E --> F[冻结同 App 目标 Profile / Handler / 页面单元]
    F --> G[按页或组并发抽取 / 成功复用与失败重试]
    G --> H[清洗 / 字段映射 / 同组聚合]
    H --> I[目标 Schema / 质量 / 当前业务权限校验]
    I --> J[独立候选 / 原始结果与字段来源]
    J --> K[同事务保存结果和完成事件 Outbox]
    K --> L[统一 MQ / 通知规则 / 可重试 HTTP 投递]
    J --> M[当前权限下审核 / 业务 Handler 幂等采纳]
    M --> N[业务事实 / Review / 候选 CAS / 采纳事件]
```

框架维护请求、批次、输入、阶段、制品、分组、Checkpoint、执行单元、候选与审核生命周期。行业 Schema、对象匹配、跨业务关联及业务表由独立模块通过 Handler 提供。预解析提取特征，路由只消费已发布的显式规则；无法匹配、重复命中或低置信度会阻断，不根据文件名或未受治理的模型输出随意指定 Handler。

## 阶段与文档路由

阶段按依赖顺序配置：`INPUT_VALIDATE → PREPROCESS → INITIALIZE → PREPARSE → ROUTE → EXTRACT → CLEAN → NORMALIZE → MAP → AGGREGATE → BUSINESS_MATCH → BUSINESS_VALIDATE → BUILD_CANDIDATE`。只执行配置中包含的阶段，权重总和为 100；四个必需阶段是输入校验、抽取、业务校验和候选构建。NORMALIZE 是可省略的整体归一处理器；文档单元流程使用 CLEAN/MAP/AGGREGATE，不能在聚合前把单元输出交给整体 NORMALIZE。控制台固定展示全部内置阶段，以启用开关控制可选阶段，必需阶段保持开启；开启后展示配置，显式关闭后从本次提交中省略该阶段，并自动重分配权重。当前编辑期间保留关闭阶段的参数及 Tool Flow 草稿，重新开启可继续编辑；未注册处理器的阶段不能开启，不自动制造处理器或执行缺失阶段。BUSINESS_MATCH 使用当前 `business-handler.match@2`，先完成只读质量评估与受控后置修复，再执行正式业务匹配；正式 BUSINESS_VALIDATE 与审核采纳继续独立校验。

入口 Profile 固定受理版本。ROUTE 将每个已确认文档组绑定同 App 的精确目标 Profile 版本、业务 Handler 和 EXTRACT 处理器，目标必须已发布；新路由还要求父配置 ACTIVE。`routes` 的每条规则包含 `routeCode`、`profileCode`、`profileVersionNo`、`granularity`（PAGE/GROUP），以及 `when.pointer/equals` 或显式 `fallback`。可配置 `minimumConfidence`；规则消费 groupType、summary 和 PREPARSE 的 probe 特征。人工分组确认通过已有 Checkpoint 恢复。

业务路由与 OCR 厂家路由分开：目标 Profile 的 EXTRACT 参数继续选择 `ocrProviderCode` 或 AI UseCase；不能把厂家当作互斥全局开关。阶段执行位置仍支持 IN_PROCESS、MANAGED_FUNCTION、SANDBOX；文档单元使用本地注册的具体 EXTRACT 处理器，其内部可调用云 OCR/AI。单元不冒充远程阶段 receipt，不支持递归路由或把函数/沙箱配置静默改成本地执行。

`file_parse_execution_unit` 保存冻结来源、目标版本、配置和依据摘要、租约、attempt、generation、结果摘要及实际执行引用。相同单元计划不能修改；成功单元校验摘要后复用，失败单元按 retryable 重试，旧代次不能覆盖新执行。显式 onContentFailure 允许的类型化内容失败仍为终止 FAILED；存证、回读和来源校验通过后才能继续冻结备用策略，并在续跑复用原事实。根结果的完整前缀证明独立于后置修复，构建与采纳均验证，详见[进阶提取](advanced-extraction.md#类型化内容失败与受控备用)。并发数由服务端 `saasforge.file-parsing.execution.unit-parallelism` 限制在 1–32，默认 4；输出按计划顺序聚合，部分成功不会伪装全部完成。

### 业务发布目录

独立业务模块可以实现只读 `FileParseRoutingProvider`，由应用装配。入口 Profile 的 `document.route@1` 可声明 `{"providerCode":"registered-code","providerVersion":"1"}`。提供方以可信 App 和运行租户查询目录。业务模块维护目录及发布动作，发布摘要应覆盖匹配规则、目标 Profile 版本和清洗规则。激活前调用 `FileParseRoutingConfiguration.validateRelease` 检查同 App 已发布目标、输入来源、可执行 EXTRACT 和有效 CLEAN；激活只影响新受理请求。

受理事务将精确发布引用和摘要写入请求的 App 作用域流水线任务。ROUTE 从同请求任务恢复绑定，读取该发布版本，根据已确认文档组及 PREPARSE 特征取得路由编码。每组目标由发布清单解析，再校验当前业务权限。实际计划的不可变快照包含发布版本及摘要、依据摘要、清洗规则和实际人工确认引用，与原始抽取配置分别保存。相同计划可复用，配置缺失、漂移或越权明确失败。

若业务提供了可用人工选项，未解析的组发起 `ROUTE_CONFIRMATION`，等待期间整批没有抽取单元。操作员通过 `POST /api/v1/file-parsing/requests/{requestId}/checkpoint/confirm-route` 提交检查点 ID、版本、各待确认组的路由编码与理由。等待阶段回执、请求等待状态和当前任务的输入等待状态在同一事务提交。确认动作校验确认人对目标 Handler 的操作权限，保存真实人工决定后重新运行 ROUTE。框架复核已固定发布、证据和发起人当前权限，在一次请求锁事务中冻结全部组，再进入 EXTRACT。确认历史保留选择和操作主体。

有效 CLEAN 使用 `document.rule-clean@1`，Profile 静态参数为空。业务规则集为 `{version,digest,rules}`，其中 digest 是有序 rules 数组的规范 SHA-256。规则字段为 `id,path,match,text,replacement`，path 是候选 JSON Pointer，match 支持 `EXACT`、`PREFIX` 和字面 `CONTAINS`。同一字段按列表顺序选用首条命中规则，轨迹绑定真实原值、替换结果及来源。CLEAN、质量修复及构建和采纳的机器候选复算读取同一原始执行计划绑定。清洗规则持久版本及银行版式始终由业务模块维护。

## 清洗、映射与聚合

原始抽取结果、单元清洗结果、单元映射结果和最终候选分开保存。CLEAN 支持递归 trim、显式空值别名和数组去重；MAP 用 JSON Pointer 定位，支持字符串、BigDecimal、整数、严格日期、枚举、显式默认值、数组明细和单位倍率。普通非法值产生阻断问题；显式 `repairOnInvalid` 的受限标量失败保留类型化待修复证据，要求后置修复与构建/采纳证明。不以默认值掩盖已有非法数据，详见[延期映射与真实来源](post-quality-repair.md#延期映射与真实来源)。

AGGREGATE 仅合并同一文档组且同一目标 Profile 的完成单元。支持按页序合并对象、数组 APPEND/DEDUPE、显式 collectAt 收集明细及表头一致的跨页表格续接；字段冲突默认阻断，可显式 FIRST/LAST。不同 Schema 的文档保留独立候选。跨文档业务关联通过 `business-handler.match@2` 和 `business-handler.validate@1` 调用所属 Handler 完成，框架不内置行业关联字段。

`transformationTraces` 记录阶段、单元、组、源/目标路径、规则版本、变换类型、前后值与准确来源制品引用；位于技术阶段输出中，不混入可编辑候选作为可信身份。OCR 已归一的 KV、文字块、表格、页面坐标和字段来源继续保留。

### 可信纯转换扩展

CLEAN/MAP/AGGREGATE 统一使用 `FileParseProjectionTransform` 与 `FileParseProjectionTransformRegistry`。独立模块仅注册可信 Java Bean；描述符必须声明 code、精确版本、实现 SHA-256、参数 Schema 与资源限额。重复 code/version 在启动时拒绝，未知版本与非法参数在两条发布入口拒绝。框架发布时生成 `StageDefinition.frozenTransform`，保存实现、Schema、完整描述符及配置摘要；客户端提交的冻结值必须与服务器重算值完全一致。作者输入可以不带冻结值，由发布器生成；已发布执行中的 builtin 与扩展转换都必须携带完整绑定，运行时不补绑、不用调用上下文补造缺失阶段。Golden 已发布目标、原生导出及撤销恢复资格要求服务端重算冻结后的完整摘要仍等于原发布摘要；重算只作验证，不返回改写后的旧发布内容。Golden 技术计划只验证准备好的冻结绑定，草稿作者准备仍可生成新绑定。首次实际转换事实保存在原有阶段 receipt 中。

普通阶段、质量修复投影和构建/采纳证明共用注册表及 `effectiveStage(root, target, stage)`：根实际执行的同阶段才允许目标覆盖身份和参数，缺失/跳过的根阶段不补执行。builtin 也实现同一端口，现有 trim、映射和聚合规则保持；实现摘要包含显式算法依赖的实际字节码，改变算法必须发布新版本。

`FileParseProjectionInput` 仅提供防御性复制的候选、稳定根 code、已校验制品来源、参数和保留问题；不提供 SecurityContext、Repository、网络客户端、Clock 或工作区。插件必须纯净且确定，Java 接口不构成恶意代码沙箱。输出使用不可变 `FileParseTransformEngine.Result`；框架验证 source pointer、真实 before 值、来源引用、保留键、受限标量延期发现及预算，并保留既有阻断。普通插件问题不能声明内容失败备用资格或质量 ACCEPT。聚合按稳定组/根顺序执行，金额继续使用 BigDecimal。

`_fileParseTransformExecutions` 为框架私有技术证据，保存纯输入、冻结依赖与 canonical 输入/结果摘要，随权威阶段信封持久化。执行器进行一致性复算；后续证明再次执行并比较已保存摘要，拒绝漂移，不覆盖历史执行结果。无提取单元的普通转换从同作用域成功转换 receipt 重放；有单元的生产投影仍必须通过真实 unit/Profile/结果摘要包装器。调试可以另建评测信封调用相同纯执行器，不能改写生产 unit 的 Profile 绑定或作为采纳证明。

普通非 routed Profile 的 CLEAN → NORMALIZE → MAP 及 CLEAN → NORMALIZE 继续合法。此类链的最终校验逐阶段读取精确处理器、同作用域、最新成功的权威 receipt，核对相邻 inputDigest/outputDigest、任务和 generation，并检查已验证转换事实完整保留；NORMALIZE 的合法中间输出成为下一纯阶段的真实输入，结束于 NORMALIZE 时其输出就是机器候选。不把 NORMALIZE 宣称为纯插件，也不跨越它假定前后纯阶段必须直接等值。

预算保持每次纯输入/输出最多 20 MiB、节点 200000、轨迹与问题各最多 10000；候选、参数及轨迹前后值的内容深度最多 64，描述符只能进一步收紧。固定框架信封最多额外占用 8 层，生产输入、普通阶段事实恢复与最终投影共用这一口径；信封中的节点和实际 UTF-8 字节仍全部计入同一节点/20 MiB 总预算。来源引用规范化及保留问题合并时累计预算，最终真实 Result 再做统一检查，不能借框架补全输出突破插件限额。纯执行路径无新表，沿用 Profile 配置与发布动作、stage receipt 技术过程的现有审计主体和作用域；不新增或扩大 AUDIT-ACTOR-001 缺口。

## 业务接入与配置

1. 独立业务模块实现 `FileParseBusinessHandler`，拥有业务引用授权、匹配、校验和幂等采纳；由 app 装配，框架不附带行业 Handler。
2. 在同一 App 发布目标 Profile，再发布入口 Profile。目标 Profile 声明具体 EXTRACT、CLEAN/MAP/AGGREGATE 规则、输出 Schema 和质量阈值；入口声明分组、预解析和显式路由，EXTRACT 使用 `document.routed-extract`。单元仅执行目标 EXTRACT，后续通用阶段读取该目标版本的规则。
3. 通过受授权的 File 引用或 URL 入口提交；使用请求状态、Checkpoint 和候选 API 完成确认、重试及审核。最终业务数据由 Handler 所属应用服务保存。
4. 配置统一消息通道与派发器，通知通过现有通知目录/规则接入。需要 HTTP 时，在「文件解析完成订阅」维护当前 App/租户的订阅，从租户凭据选择原生 HMAC-SHA256 签名材料。投递签名时清零临时密钥字节。

例如以下片段是 ROUTE 的 `safeParameters`，匹配 PREPARSE 的明确特征，绑定已发布目标版本；示例编码必须替换为所属 App 的真实配置：

```json
{
  "routes": [{
    "routeCode": "document-a",
    "when": {"pointer": "/probe/documentType", "equals": "document-a"},
    "profileCode": "document-a-parser",
    "profileVersionNo": 1,
    "granularity": "PAGE",
    "minimumConfidence": 0.8
  }]
}
```

通用加工规则置于目标阶段的 `safeParameters.rules`，例如 MAP：

```json
{
  "rules": {
    "version": "1",
    "fields": [
      {"source": "/fields/value", "target": "/amount", "type": "decimal", "factor": "100", "required": true},
      {"source": "/fields/date", "target": "/date", "type": "date", "pattern": "uuuu/MM/dd"}
    ]
  }
}
```

映射只输出显式声明的目标字段；`copy` 可保留结构，`array` 使用相对于明细元素的 `items.fields`。十进制源值、倍率及结果均受公共数字展开预算保护。聚合规则可声明 `conflictPolicy=ERROR/FIRST/LAST`、`arrayPolicy=APPEND/DEDUPE`；`collectAt=/items` 收集完整单元为明细，`tables` 的 `path/header/rows` 描述续表结构。规则不携带 App、主体或可信来源身份。

通过 `/api/v1/file-parsing/delivery-subscriptions` 分页查看、创建和修改订阅。列表使用 `pageNo` 和 `pageSize`，每页最多 100 条。管理 API 从可信 Bearer 会话确定 App 和租户，查看和维护分别使用 `file-parsing:delivery-subscription:read` 与 `file-parsing:delivery-subscription:write`。创建或替换绑定同时需要凭据绑定和材料使用权限。凭据详情只为同时有订阅读取授权的用户展示订阅引用。

下面的 JSON 可用于创建 HTTPS 订阅。凭据 ID 必须来自当前 App 和租户。修改使用 `PUT /api/v1/file-parsing/delivery-subscriptions/{subscriptionId}`，以字符串 `versionNo` 代替 `code`。编码在创建后固定。文件解析绑定需要至少 16 字节的原生 HMAC-SHA256 材料。已绑定凭据轮换时继续校验同一最低长度。缺少可验证长度事实的早期原生 HMAC 版本须经授权轮换。

```json
{
  "code": "business-result",
  "endpoint": "https://receiver.example.com/callback",
  "credentialId": "9007199254740993",
  "eventKinds": ["CANDIDATE_READY", "PARSING_FAILED", "ADOPTED"],
  "active": true
}
```

HTTPS 只连接 DNS 验证后固定的公网地址并验证原主机的 TLS 身份。回环 HTTP 目标限于 localhost、127.0.0.1 或 [::1]。部署配置 `saasforge.file-parsing.delivery.approved-loopback-endpoints` 按 `app-id`、`tenant-id` 和完整 `endpoint` 批准地址，受控存量导入也可登记订阅原目标的精确批准。维护和派发都校验完整规范地址，解析结果必须为回环地址。投递禁用代理、重定向和传输层自动重试。目标拒绝用户信息、片段及常见秘密查询参数。

新部署通过维护 API 创建订阅并绑定通用凭据。需要采用已有订阅配置时，可在排空受影响任务后用 `FILE_PARSE_DELIVERY` 批次按精确清单导入；见[凭据离线采用](../../security/credential-upgrade.md#文件解析完成订阅)。

接收方按 `X-File-Parse-Event-Id` 幂等。签名头 `X-File-Parse-Signature` 为 `sha256=` 加 HMAC-SHA256 十六进制值，签名内容是 UTF-8 的 `X-File-Parse-Timestamp + "." + 原始请求正文`。接收方校验签名、时间窗及事件 ID，再用自己的受授权接口获取结果；回调正文不直接携带候选原文或凭据。HTTP 2xx 表示本次投递已确认，失败由投递任务重试，解析和采纳状态保持独立。

## 上传与恢复

上传应用服务从可信 SecurityContext 校验 App/Tenant、操作者和业务引用。批次以幂等键及文件清单摘要受理；相同键不同摘要冲突。ZIP 检查路径、数量、单项与展开总量，批次保留逐项成功/失败，网络不确定时查询原批次。

控制台在任务页“新建解析”弹窗创建正式请求；配置页不再承载旧上传调试 Tab。弹窗保留本次选择与归属一致的已上传 fileCode；部分上传失败后只继续剩余文件。正式提交一旦发送即冻结原命令，响应异常后的显式重试沿用原文件引用、payload 和同一幂等键，不自动换键重放。发送前重新选择文件或修改归属会开启新上传批次，不复用不同归属的文件。成功受理与后续列表/详情读取分别反馈，读取失败不变成提交失败。无请求读取权限的创建者不触发列表/详情读取。发布与停用确认仍等待服务端请求完成。

请求固定 Profile 已发布版本和可信 fileCode。任务只调用解析应用服务，不直接写业务表。阶段代次/attempt 做 fence：旧回调不能覆盖新执行。成功 receipt 保存规范 JSON 输出、摘要、Schema 与类型化制品引用；恢复时解析 JSON 并校验作用域、执行代次和摘要，缺失、擦除、JSON 错误或摘要不符拒绝推进。

阶段恢复和远程完成共享现有事务及 receipt 契约；外部任务成功不能等同于业务采纳成功。

远程阶段只支持 `file-parse-stage/v3`。`StageInvocation.outputUploads` 包含预留的 `fileCode`、`artifactRole`、`uploadUrl`、`method`、`uploadHeaders`、`allowedContentTypes`、`maximumBytes`、`required`、`slotCode`、`expiresAt`，不再传递 `outputGrants` 或 `grantCode`。完成回执的 `CompletedArtifactRef` 使用 `fileCode`、角色、MIME、字节数和 SHA-256；按 fileCode 唯一匹配 receipt 中的上传槽位。

receipt 的 `outputArtifactRefs` 以预留 fileCode 为键，保存角色、类型、预算、是否必需、槽位及期限，不保存 URL/Header。预留立即建立普通 `PENDING_UPLOAD` 资产与 FileBinding；完成先核验请求、阶段、attempt、角色和内容元数据，再 finalize；取消按可信 tenantId/sourceAppId/fileCode 与实际执行来源关闭预留。原始来源绑定和共享引用保护继续生效，远程成功仍须经过本地完成事务。

## 候选与可信身份

候选内容是唯一审核单元。每个候选及 Review 保存真实目标 profileVersionId，审核时从工作区恢复实际输入、页码及制品来源，不能回退成请求根 Profile 或空来源。tenantId、sourceAppId、requestId、candidateItemId、groupId、profileVersionId、业务引用及 input/artifact references 由持久化关系恢复，不能通过编辑业务 JSON 修改。请求级结果保存质量、摘要和数量，不额外复制一份可独立修改的候选主数据。

候选读取和安全摘要筛选同时限定 App/Tenant/Profile/业务引用。摘要路径、文本范围和等值谓词受控校验；业务模块选择自己的摘要字段，框架不持有行业常量。

## 审核与事务

接受前验证候选状态、版本、digest、所属文档组冻结的目标 Profile Schema、质量阈值和当前业务授权。根请求权限不能代替目标 Handler 权限；原始结果、制品预览和候选查询同样校验目标权限。业务 Handler 验证行业规则并调用所属应用服务，在同一事务幂等保存业务事实、追加 Review 并 CAS 推进候选。重复/并发接受返回相同采纳结果，业务写入失败回滚并保留可重试候选。

拒绝与接受有独立动作事实。技术任务/候选状态不能替代业务采纳结果；调用方查看已采纳数据时读取自己的业务事实源。

## URL、格式和质量

解析来源可使用 File 引用，或通过 `/api/v1/file-parsing/requests/from-url` 导入普通/签名 URL。解析 URL 先在当前业务授权下受控下载，再成为有真实业务绑定的 File 来源；异步任务只保存文件引用与摘要，恢复不依赖过期签名。该路径与独立 OCR API 把 URL 直接传给指定厂家是不同契约。

服务端 `saasforge.file-parsing.source.allowed-hosts` 显式登记允许的主机；下载验证协议、地址、每跳重定向和 DNS 绑定，并限制字节数与超时。Worker 的业务授权使用真实请求者的当前权限与独立执行引用，不伪造登录会话。请求不能覆盖这些策略，签名查询串不进入任务、日志或普通错误。相同业务/幂等键复用已导入来源，提交失败仍可重试。

格式及配置细则见[来源与原生格式](source-and-native-formats.md)。内置格式为 PDF、图片、UTF-8 文本、JSON、CSV 和受限 ZIP；原生内容保留结构，无需统一图片化。文本/JSON/CSV 有严格内容与规模校验。Office 等格式需注册新的格式/预处理适配器，未注册格式明确拒绝。图片质量评估和增强按显式配置执行，原始来源和派生关系保留。

## 完成事实与可靠投递

`CANDIDATE_READY`、`PARSING_FAILED` 和 `ADOPTED` 是不同事实。成功终态与必需事件 Outbox 在同一数据库事务提交，Outbox 失败必须回滚状态；不能把阶段可重试失败当作请求终态。重复终态、重复审核不会再次生成业务采纳。若任务已持久失败但终态 Hook 的本地事务失败，专用调度贡献者按实际任务/请求及版本恢复终态和 Outbox，不重新执行解析；已产生可审核候选的请求不会被旧失败任务降级。

完成事件走统一 MQ_ASYNC 消费。通知桥接管这三种事件，普通提交后通知跳过已接管版本；MQ 重放调用原通知应用服务及其幂等契约，不重复创建通知。另一监听器按可信事件 App/租户匹配持久订阅，创建 `SCHEDULED` AsyncJob，由统一扫描器派发。幂等键沿用 `file-parse-delivery:<eventId>:<subscriptionCode>`，接收方继续按稳定事件 ID 去重。Job 保存订阅 ID、CAS、安全配置摘要、绑定 ID/代次与材料版本，正文只有结果引用和安全摘要。Worker 根据真实 RUNNING Job/attempt 打开凭据租约，发送前按同一快照消耗许可。材料轮换或换绑后，原 Job 不取得新材料。泛型任务创建保留该类型和幂等键前缀给文件解析。终态旧格式任务保留原事件去重身份及可读历史，手工重试只接受受理快照完整的托管 Job。远程 I/O 在事务外，收到 2xx 响应头即确认本次投递并关闭响应体。解析和业务采纳独立保存。

可靠完成发布使用 RELIABLE_OUTBOX。仅关闭消息发送时，基础数据库入口仍保存 required Outbox，普通事件发送语义不变，也不启动 Broker 连接；启用派发后恢复发送。显式选择 DIRECT 时拒绝 required 事实提交，不能静默退化为直接发送或 after-commit 内存通知。现有通用事件普通 publish 行为保持；只有显式 publishRequired 使用强原子约束。人工审核继续由当前授权的真实用户执行，不把 Worker 冒充审核人或自动采纳主体。

## 安全与留存

App/Tenant 从可信入口贯穿模型、Repository、SQL、任务和审计。候选、审核内容与阶段正文直接存储，正文读取走当前授权；采纳后的业务主数据不随解析技术记录清理。运行引用可作为历史溯源；所有关联使用逻辑引用，所属应用服务校验作用域和生命周期，平台只能通过自身端口访问业务能力。

`file_parse_submission_item` 的 `ACCEPTED` 状态继续受 `async_job_id` 非空 CHECK 约束，不能在任务删除时置空。原 `SET NULL` 也会因此阻止父任务删除；现由引用 Guard 明确阻塞，保留该检查与记录。非 ACCEPTED 项才可由所属模块在删除协调事务内解除任务引用，不为取消外键改变已受理状态语义。

审计类型分别声明批次/阶段技术过程、候选状态和不可变 Review；真实发起人、实际执行者与 job/receipt 来源分开。内部文件访问经过 File 模块的 App/租户、精确绑定与资产状态校验；当前不追加中央访问摘要，也不保留专用审计留存策略端口。后续按[明确用例](../audit/integration-design.md)设计接入与留存。

当前存储字段如下，均保存实际内容：

| 字段 | 类型与内容 |
|---|---|
| `file_parse_candidate_item.candidate_payload` | JSONB，候选 JSON；读取校验 canonical digest |
| `file_parse_stage_receipt.output_payload` | JSONB，Schema、可信安全上下文与阶段 payload；恢复校验摘要及 receipt 作用域 |
| `file_parse_review.reviewed_candidate` | JSONB，实际审核后候选 |
| `file_parse_review.reason` | text，审核原因 |

`FileParsePayloadJsonCodec` 负责规范 JSON 序列化与严格解析，`FileParseStageOutput` 保存阶段输出及摘要元数据。StageOutputService 与 RemoteStageCompletionService 使用该 codec；启用解析无需内容加密密钥。阶段临时 URL、访问 Header 和过期上传/下载信息不进入持久正文，任务结果及普通日志只保存安全摘要。

Profile 的清理配置仅保留 `intermediateDays`，用于从终态时间计算专用派生文件的删除期限；清理使用受理时固定的 Profile，继续校验来源 App、租户、Hold、文件绑定及业务删除守卫和共享引用。候选、审核和阶段输出正文不再由集中清理清空，已采纳的业务主数据仍由所属业务维护。`candidatePayloadDaysAfterTerminal` 与全局 `candidate-retention` 配置取消。只允许当前 JSON/text 存储契约；持久化读取和可移植导入严格拒绝退休字段，不静默丢弃。重复发布、Golden 目标和导出要求完整发布快照与当前定义的 canonical 摘要精确一致，不提供旧摘要回退。开发旧数据不自动转换或删除，正常版本历史与恢复事实仍保持不可变。

## 发布与完整回执

配置验证使用独立的 `FileParseDefinitionRoutingContext`，只携带可信 App、阶段、输入策略与安全参数。`FileParseExecutionPolicy.targetsForDefinition` 必须声明该配置在所有合法输入下可能使用的执行目标。发布验证逐一检查处理器支持、执行器和 Sandbox 注册情况；不得构造租户或请求 ID 为 `0` 的运行时上下文，也不得调用运行时 `resolve` 探测一个分支。动态预处理同时可能进入进程内和 Managed Function 时，两个目标都必须满足所属处理器契约。

阶段 receipt 必须显式传递 generation、完整输出元数据和持久化版本；不提供短构造器或占位版本。代码 Profile 通过 `FileParseProfilePublication` 发布，显式提供可信 App、SYS_USER 或 SYSTEM 主体与执行来源，以注入 Clock 的真实时间记录发布，不使用 EPOCH。Profile 版本属于可维护配置及发布动作，`created_by_ref`、`updated_by_ref`、`published_by_ref` 独立保存系统执行来源；无稳定注册主体时主体 ID 为空。管理入口只接受可信 SYS_USER 上下文，不能把 CUSTOMER ID 标为后台用户。数据库拒绝缺系统来源、零用户 ID 和发布时间/主体不完整的组合。

Profile 内容历史使用[统一元数据版本契约](../metadata-change/contract.md)的 FILE_PARSE_PROFILE，APP 身份以 profileCode 定位。所属查询端口按精确 App/Profile 分页并返回数据库中真实主体、时间与版本事实；历史浏览不另存一套快照。草稿校验、发布和任务固定的 Profile 版本沿用所属应用服务，最新编辑不替代运行引用。

## 验证要求

覆盖多文件批次、ZIP 边界、部分失败、Checkpoint、阶段恢复、旧回调 fence、候选身份不可编辑、审核并发幂等、失败事务回滚、双 App/租户、来源绑定与业务权限及留存保护。实际执行结果和未验证的外部边界见本次验证报告（历史资料已从开源副本移除）；框架不注册行业 Handler。

### Profile 的安装、历史发布事实与撤销

`FileParseProfileInstallationService` 使用显式 APP owner，保留原调用人的 App、入口租户、会话和审计主体。可移植内容包含展示名、Handler、输入策略、全部阶段、输出 Schema、质量、审核与保留策略；不包含源环境的内部 ID、App ID、版本序号或发布主体。目标验证使用定义路由契约，目标版本序号由原生历史分配，普通作者草稿不被安装覆盖。

`file_parse_profile_version.published_display_name` 记录真实发布时的展示名，与原生版本配置、内容摘要及专用发布主体共同构成不可变发布事实。历史版本读取不得使用当前父配置的展示名代替发布快照。缺失真实发布快照的记录不能作为可移植源；安装替换前也必须验证旧发布可合格恢复。代码配置发布需要保存本次定义声明的名称。已存在 Profile 的 Handler 编码遵守原生稳定绑定约束。

正式发布和撤销只推进原生父配置、版本与共享不可变安装日志。完整并发状态包括父配置的真实计数器、所有原生版本的计数器与内容、作者草稿及当前发布选择。确认时锁定准确资源和版本，任何状态变化均拒绝沿用旧证明。撤销仅退役本次安装的版本，恢复真实前序父配置和发布选择，保留作者草稿。首个安装撤销使用 `WITHDRAWN` 与空当前版本表示尚无发布选择，保留真实资源身份及审计历史；运行时查询只接受 `ACTIVE` 且选中真实 `PUBLISHED` 版本。

安装、恢复、撤销与双 App 跨环境隔离由 `TwoEnvironmentFileParseNativeAcceptanceTest` 验证；实际文件解析、目标 Profile、审核与完成事件由应用完整流程集成测试验证。结果见本次验证报告（历史资料已从开源副本移除），上述本地测试不替代真实外部厂家和消息服务的部署验收。

持久预处理的完整计划、逐页/成员/裁切恢复、仿射来源和本地 PDFBox/Poppler 配方见[持久预处理与本地输入变体](preprocessing-recovery.md)。


## 执行池资源等待与恢复

文件解析沿用真实 AsyncJob，LIGHT/HEAVY 两个本机有界 lane 默认各 2。服务端只把可信、大小有界的单文本/CSV/JSON 判为 LIGHT；图片/PDF 在提交时没有可信页/像素事实时保守 HEAVY。客户端 priority 不选择类别；分类依据和策略摘要随任务保存。无槽位不 claim、不空跑 Worker、不消耗失败次数。

实际 OCR/AI 路由确定后获取数据库 APP 资源池配额；显式 GLOBAL 共享要求服务器注册允许 App。短事务同时校验总并发、租户份额和准入速率，成功放行后的速率不退还；调用身份来自真实 owner/冻结调用，不能随外层 attempt 改名。默认并发 4、单租户 2、每分钟 60 次；不代替本机 PDF/CPU 限制，也不承诺控制厂家内部并发。

资源不足先保存单元 WAITING_RESOURCE、阶段 DEFERRED 和 nextRunAt，释放当前父子租约、保留成功事实，再由 AsyncJob RESCHEDULE 调度。执行 attempt 单调递增用于围栏，本次无失败让出保留此前真实失败预算；真实错误优先，不转换成等待或内容失败。OCR 已完整返回且类型化异常明确声明 outcomeKnown=true 时，释放该调用原租约占用并保留原异常；retryable 只决定失败重试资格，不能据此推断远端结果。未知异常、AI 异常、超时/中断及调用者退出后的迟到返回仍保留固定截止和 30 秒保守释放宽限，取消/过期/旧返回不能发表结果，UNKNOWN 不自动重放。

## Golden 与失败诊断

配置版本详情可携带精确持久版本进入 Golden，先核对 ID/CAS/内容摘要和当前可见性，再由用户选择样本并提交；未保存配置不能作为已持久版本跳转。[Golden 调试契约](golden-debug.md)定义 RULE_REPLAY/PARSE_COMPARE、不可变修订、新 Run 续跑、原来源 pin、独立输出文件和审计。正常候选就绪、人工编辑/采纳、完成事实与 HTTP 回调确认仍是独立事实。诊断可展示真实失败来源，但不能把可展示 EVIDENCE 自动当成合格回放来源。

诊断 File 的幂等键使用 `file-parse-ocr:` 加 tenant/App/request/identity/role/payload 摘要的分帧 SHA-256，固定 79 字符，保留完整身份维度并满足原 File 长度约束；重复发布不增加识别调用。

## 候选来源身份与部分 BUILD 恢复

候选的 `candidate_digest` 仍是纯业务 JSON 的 canonical SHA-256，用于读取完整性和审核 CAS，不能充当跨来源文档去重规则。App/租户/request 内的 `item_code` 表示稳定逻辑身份：通用 BUILD 根据真实 group、候选类型、sourcePointer、已验证 sourceReferences 及同来源的序号构造；不同 group 或同组不同候选可拥有完全相同 payload/digest，分别审核、编辑和采纳。业务扩展若需要合并文档，须显式提供自己的规则。

BUILD 的各写入由既有围栏事务保护，不宣称整个批次原子写入。部分成功后的重试重新验证原来源/质量证明，并使用同一逻辑身份读取已保存候选，仅补缺失候选；已审核或编辑的候选不被重建覆盖。未编辑候选在相同逻辑身份下产生不同 payload 时拒绝，不用新 ID 绕过不确定性。

## 资源池策略受控升级

`saasforge.file-parsing.resource-policy-generation` 默认 1，为正数单调代际。调整默认并发、租户份额、速率等参数时，操作方将代际提高，再停止旧配置节点并以同一新配置启动全部节点。显式 `FileParseResourceRegistration` 同样在 policy 中提供更高 generation；GLOBAL allowlist 必须明确注册，不能从空 App 推断。资源 key 始终是实际资源，不拼接策略摘要或代际。

同代际不同摘要拒绝；低于持久池代际的旧节点拒绝。更高代际在同一池锁内，仅当旧 ACTIVE/UNKNOWN 租约已确认释放或经过原固定截止与宽限后推进；等待沿用既有资源等待协议。升级保留原 window admissions，窗口截止只延长不提前，避免缩短窗口获得额外额度；即使新限额使当前调用等待，代际推进也持久提交。新旧节点共享同一池，不能获得两份配额。已有 request/Run 的授权、冻结预算与 UNKNOWN 不重放继续独立验证。

升级前已有池未保存窗口截止，其摘要不能逆推出原窗口，迁移保守按原支持的最大一小时保留该次窗口。后续新窗口采用实际策略时长。无需直接修改数据库；运维应检查配置一致性、活动租约及新请求的资源等待/拒绝状态。

## 恢复与审核一致性补充（2026-10-30）

正式 OCR 在网络派发前将稳定调用账本的 `outcome_unknown` 持久化。配额租约到期只解除占用；同一未知调用仍拒绝派发，查询与重试入口亦按原 App/租户/request 检查。明确成功或 `outcomeKnown=true` 的原生失败经原 token 确认后解除未知；晚于租约的返回不冒充当前调用完成。无法确认的调用需先核对外部事实，不能自动清除标记或更换调用身份。

手工重试的执行期限取自当前持久 AsyncJob.timeoutAt，原 request.createdAt 保留；资源等待和供应商调用共用该期限，不使用运行节点当前配置重新计算旧请求期限。查询与操作使用同一恢复资格，核对当前来源 File、完整 App/租户/绑定/摘要和未知调用；来源条目缺失时拒绝重试。有效来源下超过原期限的请求可以使用原生重试建立的新任务窗口。

候选审核汇总使用作用域内状态计数查询，不解码其他候选正文。已删除候选保留历史总数但不计入有效审核结果；最后待处理候选删除后，同事务汇总为 ACCEPTED/REJECTED/PARTIALLY_ACCEPTED，全部删除为 CANCELLED。已终态请求保持原状态及终态时间；重复删除可汇总原先尚未结束的请求，不新增 Review、采纳或完成事件。

派生文件清理仅保存原 File 删除意图；后续独立物理清理复用真实 Job、Hold 与共享绑定守卫。外层事务回滚不删除字节，存储失败不恢复已解绑的逻辑状态，持久意图可以重试。

## Stage 内工具编排

阶段内可选 `flow.<stage>@1`，使用类型化 TOOL、SEQUENCE、SWITCH、PARALLEL、FOREACH、FALLBACK 和已封装表达式引擎编排；普通 Processor 可逐阶段混用。发布冻结所有分支、Tool/表达式/StageContract/原生目标的精确依赖，实际 owner、执行器、证明与留存链完整后才提供对应能力。原生 `flow.extract` 输出执行单元，必须配置有效 AGGREGATE；全局四个必需 Stage 不变。

运行沿用 AsyncJob 和现有资源池，UNKNOWN 不重发，成功原生事实跨物理恢复复用。独立构建和审核证明实际来源、选择与机器候选；质量纯重放不制造运行/尝试。详细配置、默认 17 个 Tool、固定预算、远程 SDK 与受保护历史视图见[Stage Tool Flow 现行契约](stage-tool-flow.md)。

## 内置技术参考

`demo-batch-document` v12 使用真实原生内容与作者 EXTRACT Flow，配套两页参考 ZIP、人工 Golden 期望和断言。内置资源只保留当前 v12，初始化使用普通发布器，不保留历史版本适配或专用升级逻辑；示例没有行业业务采纳或外部供应商验收含义。配置、使用与权限见[内置原生 Flow 参考示例](demo-reference.md)。
