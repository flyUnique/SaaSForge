# Golden 调试、对比与诊断

日期：2026-11-02

本契约描述 `/api/v1/file-parsing/debug` 下的 Golden 样本、修订、运行、来源及诊断子资源。Golden 评测不创建正式 request、group、artifact、receipt、candidate、review 或业务采纳事实；正常解析、人工审核/采纳与完成投递仍由[原流程](implementation-contract.md)推进。来源可以是正常 File 或已导入的签名 URL File；不重读原签名 URL。

同一命名空间中保留的 `POST /debug/requests` 是正式解析提交接口，`POST /debug/demo-profile` 是接入示例配置初始化接口，二者不属于隔离 Golden 评测；不能根据 URL 中含有 debug 就认为没有正式数据写入。

## 工作台目标与管理交互

Golden 用固定来源、人工期望结果和显式断言验证规则或配置变更，帮助在发布前发现回归、复核差异与定位来源。样本库维护不可变标准版本，运行记录保存每次冻结目标与评估结论；原文、字段、来源与差异定位在文件工作区查看。运行成功结束与比较通过是不同事实，调试结果不自动进入业务审核或采纳。

样本库与运行记录复用平台标准表格、顶部操作与行内查看按钮。新建/编辑样本和追加版本使用独立弹窗，样本详情抽屉展示元数据与版本表；版本弹窗集中展示期望值、断言、来源及退役操作。运行详情抽屉展示结论、冻结配置与执行项表，查看执行项结果会关闭详情并进入工作区；从工作区的“运行详情”可返回同一次运行。组件单独使用时，结果在弹窗查看。

列表接口没有总数，分页展示当前页与本页条数，保留上一页/下一页和每页数量；授权过滤后的空页不表示末页。关闭未保存编辑需确认，409/失败保留输入，提交期间禁止重复提交或误关。关闭运行详情停止其轮询与读取；同一运行的失败续跑重试仍保留原幂等键。App、租户、会话或权限变化清空私有编辑与选中状态。验收边界与结果见交互验证记录（历史资料已从开源副本移除）。

同一身份的 Token 刷新在后台重新读取权限，保留当前未保存编辑和运行视图；身份、App、租户或有效权限变化仍清理私有状态。并发权限读取只采纳当前会话最新一次成功响应，当前会话的认证失效仍退出登录。

内置配置已升级为 v12 原生 Flow 参考，并提供固定两页 ZIP、人工期望及严格断言；操作、权限与当前格式边界见[参考示例](demo-reference.md)。预览/应用参考只改当前草稿，不自动创建样本或运行。

## 控制台入口与精确版本验证

- **文件解析配置**维护配置及持久版本，旧“调试”Tab 已移除；旧 `?tab=debug` 不会恢复上传面板。
- **文件解析任务 → 新建解析**使用独立弹窗，按已发布 Profile 上传并创建正式解析请求。仍使用 `file-parsing:request:debug` 和原文件 purpose/业务绑定协议；配置目录读取需要 `file-parsing:profile:read`。接入示例初始化保留在可选辅助区，非示例 Profile 要填写实际业务引用。
- 任务页允许请求读取或创建动作角色进入；`file-parsing:request:read` 仍控制列表、详情及后续读取。仅有创建权时不查询这些数据，受理后只显示实际返回的请求编号、版本和状态，不授予读权或审核/重试等额外能力。
- **配置详情 → 进入 Golden 验证**携带当前展示的持久草稿版本，否则当前已发布版本；未保存编辑、未完成 JSON、处理中、无版本或无 Golden 执行权限时不可跳转，并显示原因。保存成功后使用新 CAS 和内容摘要。

定向 URL 使用 `profileCode`、`profileVersionId`、`profileRowVersion`、`profileContentHash` 四个完整参数。ID/CAS 为字符串；这些值仅是待核验的选择条件，不能覆盖 App、租户、操作主体或执行命令。Golden 在可信当前上下文重新读取 Profile，核对版本 ID、状态、CAS 和 SHA256。参数损坏、版本变化/退役、无权或当前 App 中没有该版本时明确失败，不回退当前/latest。切换 URL、App、租户、会话或权限清理旧目标并隔离晚返回。

入口只预选候选配置，不自动创建 Run。用户仍需选择 Golden 样本、运行模式与必要基线，再显式提交。RULE_REPLAY 保持原有回放范围；涉及完整解析、OCR/AI 或前置阶段改动时，应显式选择 PARSE_COMPARE。默认候选应用于选中样本，原单样本草稿覆盖和手动候选选择优先；命令冻结后的重试不因入口默认值变化而更换目标或幂等键。

## 来源与运行模式

来源目录从实际已注册处理器的生产 unit/receipt/artifact 和 File 事实建立，按真实根、页、制品选择。RULE_REPLAY 验证保存的 OCR_RAW/结构化来源、摘要、几何与完整依赖闭包，重跑规则和注册的 CLEAN/MAP/AGGREGATE；不调用 OCR/AI、正式业务匹配/校验/采纳或通知。不是所有失败诊断都可回放：失败 EVIDENCE 可以展示，但必须有独立合格生产来源才能进入 Golden。

PARSE_COMPARE 是用户显式选择的外部调用模式，要求 BASELINE/CANDIDATE 两侧技术计划，使用相同受控输入、实际精确 OCR/AI 路由、预处理、配额与预算。发布版本或草稿内容在受理时冻结，包含处理器/操作/转换版本与实现摘要；执行不读取 latest。页面/根子集标为 PARTIAL_DEBUG，不能冒充全组结果。调试 RAW、派生输入、输出与差异使用自己的 File owner 和技术账本，不伪造生产 artifact/unit 身份。

## Golden、权限与 API

Case 是同 App/租户私有可维护配置。修改 expected 必须追加不可变 revision；expected File 的内容摘要和显式断言属于该修订，不能用实际输出自动覆盖期望值。JSON 等值、忽略路径、decimal 精确/显式容差、日期、必填/不存在字段、数组顺序或唯一键配对、数量和预期错误码分别显式表达；重复配对键和非法期望拒绝。PASS/FAIL 是断言结果，供应商/权限/执行错误属于 ERROR。

执行项的 `outputBytes` 是累计技术文件预算，失败的 Flow 也可能已生成技术文件。结果接口明确返回 `resultAvailable`，仅终态且正式 OUTPUT/DIFF 引用与摘要完整时为真；控制台不按字节数推断结果存在。没有评估结果的 ERROR 展示持久化错误码，不读取输出、差异或依赖结果的诊断；直接读取尚未发布的结果返回 `409 / DEBUG_RESULT_NOT_AVAILABLE`。合法 ERROR 若已保存完整评估结果，仍可正常查看。

读取历史样本、Run、输出及正式/调试诊断，不重新编译历史发布版本或草稿。各入口继续校验当前会话、App/租户、原草稿作者、当前 Profile 状态和业务读取授权；结果与正文读取保留冻结摘要、完整来源闭包、pin 和实际 File 校验，元数据授权不替代正文准入。部署实现发生变化不会改写旧冻结记录，也不会让一条旧记录阻塞整个历史列表。新捕获、提交、执行、结果复用和续跑继续验证当前实现与冻结绑定完全一致；历史可读不授予重新执行旧实现的资格。

样本、修订及运行列表采用元数据读取路径，不下载来源正文或重建正文证明。运行元数据继续核对冻结摘要与依赖、当前来源请求及 artifact、实际 File 状态和预期业务绑定；结果及执行命令仍使用完整来源闭包与正文验证。解析结果、权限和文件可用性只在一次读取操作中有界复用，不跨请求缓存授权。运行详情通过 `GET /runs/{runId}/snapshot` 一次取得运行和样本状态，每轮只发一个请求；响应为 `no-store`，继续使用当前 READ 权限与 Bearer 会话。隐藏或关闭详情停止轮询，终态停止自动刷新，权限或会话变化使在途响应失效。

本地对比方法、回归边界与交付结果见读取性能验证记录（历史资料已从开源副本移除）。

新 DIFF 文件声明 `schemaVersion: file-parse-debug-diff/v2`，每条差异同时保存 `expectedKind` / `actualKind`，取值为 MISSING、NULL、STRING、NUMBER、BOOLEAN、OBJECT、ARRAY。类型来自原始值；对象、数组及超过 4096 字符的标量不重复保存完整摘要，摘要为空不表示原值为 JSON null。数值继续按原十进制文本精确读取。历史不可变 DIFF 未记录版本和类型时，仅按“类型未记录”展示，不推断原值、不改写文件或摘要；未知版本、缺失一侧类型及类型与摘要不一致仍拒绝。差异路径不存在时，在当前字段检查器明确提示，并保留已有字段和来源选择。

当前修订不能单独退役，应由用户明确归档所属样本；接口返回 `409 / DEBUG_CURRENT_REVISION_REQUIRES_ARCHIVE`，控制台禁用该操作并解释下一步。非当前修订按现有 CAS 退役；历史 Run 引用、保留与 Hold 保护继续独立生效，不自动归档或删除文件。

| 路径（均在 `/api/v1/file-parsing/debug` 下） | 行为 |
| --- | --- |
| `/sources/{requestId}/roots`、`/roots/{rootCode}/items` | 当前权限下读取实际合格根/来源，按模式过滤 |
| `/cases`、`/cases/{id}` | 创建、分页、读取、CAS 更新用例 |
| `/cases/{id}/revisions`、`/revisions/{id}`、`/expected`、`/lifecycle` | 追加/读取不可变修订、独立读取期望与生命周期 |
| `/cases/{id}/archive`、`/revisions/{id}/retire` | 真实 SYS_USER 动作，保留历史并解除自身允许释放的 pin |
| `/runs`、`/runs/{id}`、`/cases` | 提交、查询运行及运行用例 |
| `/runs/{id}/snapshot` | 一次读取当前授权下的运行与执行项元数据，供详情轮询使用 |
| `/runs/{id}/cases/{caseId}/output`、`/diff` | 复核来源和 File 后读取独立结果正文 |
| `/runs/{id}/cancel`、`/resume` | 取消原运行、显式创建新运行续跑 |

入口仅 SYS_USER + Bearer，权限为 `file-parsing:debug-case:manage`、`file-parsing:debug-run:execute`、`file-parsing:debug-result:read`，目录登记不自动授予角色。每次受理、执行和正文/预览读取复核当前 Handler、业务来源、App/租户、文件状态及依赖；调试权限和 pin 都不授予来源读取权。Worker 从持久请求者和实际 Job 重建可信上下文，不伪造登录 session。客户端不能覆盖 actor/App/tenant/服务器配置；内部 ID 对外使用字符串。

## 冻结、恢复、配额与文件

一次最多 100 个 Case，Run 固定 30 分钟执行截止；单文件 20 MiB，Run 全部已发表技术产物加 OUTPUT/DIFF 总预算 200 MiB。更小的 Profile/解析预算先到先阻断。派生 PNG/JPEG、PDF 页/原生文本、OCR_RAW/AI_RAW 均经同一 staging/File/预算/pin 协议；重复读取成功产物不重复计费。

取消保持原 Run/Cases 的 CANCELLED 终态，原 Job 收敛和 generation/native job attempt/case attempt/token/lease 围栏拒绝迟到发表。`resume` 创建新 Run/Job，精确继承冻结来源、定义、参数、Golden 修订/断言与资源政策；PASS/FAIL 仅在完整输出与技术依赖仍有效时复用并记录 reusedFromRunCaseId。ERROR/CANCELLED/未开始项重新执行；新规则必须创建普通评测。复用链防环且最多八层。

实际 OCR 派发前保存持久调用身份和 UNKNOWN；明确返回后保存 RETURNED/FAILED，只有 RAW File 与技术事实原子发表才能 SUCCEEDED。UNKNOWN 不自动重发，也不因本地超时/取消声称远端已停止；晚回执只能细化原调用事实，不能绕过当前 Run/Case 围栏发表输出。AI 使用真实原生 invocation/attempt 依赖，不能仅根据状态标签重放未知结果。成功子调用可在外层恢复中复用。 类型化 OCR 已知失败可释放原资源占用；这不重写 UNKNOWN 调用事实，也不自动发起新调用。未知结果、超时和迟到返回继续受固定截止与宽限保护。

源 request 的完整最小依赖 pin 与原生 File 绑定共同保护回放：不能只保留原图而删除 receipt/RAW/几何。归档、废弃或 Run 过期只释放所属引用，不影响其他 revision/Run 或 Hold；原 request 当前按整条技术闭包保守保留。终态 Run 留存 30 天，expected/staging 回收、UNKNOWN 保护和迟到写入墓碑见[留存契约](../retention/resource-retention.md#golden-调试产物和原来源依赖)。

## 诊断与控制台

诊断读取实际规则 EVIDENCE 和执行/策略/修复事实，分层显示 VALUE、字段锚点、标题锚点、搜索范围与被排除候选；几何经过来源链映射，缺失/非法几何显示不可定位，不能扩大为整页命中。排除原因由版面引擎生成，每规则最多 100、每次最多 1000，保留截断标志。失败诊断关联保存原 RAW receipt 与本次 EVIDENCE receipt，当前请求 attempt 改变不抹除历史失败。

普通 `document.layout-extract@2` 的成功诊断使用已提交的 EXTRACT receipt、原发布 Profile 参数、RAW/EVIDENCE 的真实关系、字节摘要和预处理/File 来源闭包；不存在 ROOT 或 unit 时，响应 rootCode/unitId/generation 明确为空，location 保留实际 `stage:EXTRACT/receipt:<id>`，attempt 使用原 receipt 的阶段尝试。任何已有或残缺的 unit 身份都不能降级为普通 receipt；原生单元与失败账本继续各自严格验证。普通内容失败可能仅保留 RAW 和内存 pending 诊断；没有成功 receipt 输出与 createdArtifactIds 引用的部分 EVIDENCE 不可读取为已提交诊断，不补造失败账本、不触发供应商重试。

生产诊断正文通过同源 `GET /api/v1/file-parsing/requests/{requestId}/artifacts/{artifactId}/content` 读取，不以对象存储的浏览器CORS配置作为前置条件。当前 `READ_SENSITIVE` 授权、可信App/租户、实际请求/工件及File绑定仍逐次校验；仅开放INPUT、ARCHIVE_MEMBER、PREPROCESS_PAGE和NATIVE_TEXT的安全媒体，受限读取并核对文件长度与SHA-256，返回no-store/nosniff。Golden来源继续独立校验原作者、目标和来源pin；该生产正文入口不替代诊断证据或Golden来源闭包。浏览器仍校验所选视图的正文摘要，缺失几何不绘制框。

时间线分别呈现资源等待、内容失败、硬错误、选择、修复与复用；已知 PASS/FAIL outcome 元数据与未知状态严格解码，VALUE 无几何时仍显示文字事实。控制台支持 Case/revision、精确版本、差异和原图/变体预览，App/租户/会话或来源切换使旧响应与 overlay 失效。预览图例有文字/线型和键盘关闭，小屏可访问。控制台受控 API 浏览器证据与真实正常后端 HTTP 证据必须分别记录，不能互相替代。

## 审计与验证边界

可维护 Case 记录可信创建/修改人；revision/action 是不可变 SYS_USER 动作；Run/Case/source/staging/technical_file/ocr_call 是技术过程或技术关联，requested_by 和 SYSTEM 空 ID/真实 execution_reference 分开；pin 保存独立 bound/unbound 事实。新失败诊断为不可变技术关联。所有运行表携带非空 tenant/sourceApp、无物理外键，逻辑引用和删除由所属应用服务维护。完整分类见[表目录](../../scope/database-table-inventory.md)与[AUDIT-ACTOR-001](../../scope/quality-gates-scope.md)。

源码、本机 PostgreSQL/MinIO/Rabbit/Poppler、受控供应商 HTTP、受控浏览器和真实云准确率是不同层级。当前集成 fixture 证明协议、来源、恢复、审核与回调行为；真实云 OCR/AI 准确率、生产容量与部署环境仍须单独验收。

诊断时间线与来源目录按全部实际 Profile 版本授权（至多 20,000 个，与来源事实边界一致），逐版本 scoped published/revalidate 并逐 Handler 检查当前 READ_SENSITIVE。多个来源 Profile 使用同一 Handler 仍保留逐版本验证。该闭包契约独立于 Compare 的 candidate/baseline 两目标限制；不截断为前两个、不以请求 Handler 代替其他来源 Handler。查询本身不启动 provider 调用。

## 两侧 Flow 与恢复监督

PARSE_COMPARE 使用两侧独立的冻结 Flow 计划；side/root/repairRound/sidePlanDigest 都进入身份，普通 Processor 可与 Flow Stage 混用。规则回放和质量纯重放保持只读，不为投影制造运行尝试。控制台按真实 RunCase 读取 Flow、节点、尝试、集合、选择、来源及冻结结构，原文另行校验当前敏感权限。会话、App、目标和 Case 切换后的迟到响应不能更新当前状态。

Case 最终阶段可能继续普通配方和提取，租约由原监督/Run 及锁定父 Job 的持久期限界定，当前物理 Job/Case token/取消围栏仍不可缺失。取消不能发布迟到产物，续跑只复用可独立证明的事实。Flow PREPROCESS 与普通配方的真实 File/坐标链见[预处理](preprocessing-recovery.md#flow-预处理与混合配方)，整体契约见[Stage Tool Flow](stage-tool-flow.md)。
