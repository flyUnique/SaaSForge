# 通用文件解析扩展、预处理恢复与调试评测设计

日期：2026-10-27。状态：用户已确认“按设计全部实现”，进入实施。源码基点：`619babe17e3a59f9b8e521793f15ba00eadcc316`。

## 1. 目标、范围与已知事实

用户要求将本轮对照 BankReceiptPdfOcrHandle 梳理出的六项通用能力全部优化，继续保持银行规则在独立业务模块。本设计覆盖两项 P1 与四项 P2，不将“存在注册接口”作为可用能力验收，也不将某次 HTTP 2xx 等同于业务采纳。

| 编号 | 优先级 | 本次交付 |
| --- | --- | --- |
| G1 | P1 | 精确版本、可重放、可校验证明的自定义 CLEAN/MAP/AGGREGATE 扩展 |
| G2 | P1 | PDF 修复/备用渲染、图像变体、识别切换及完整来源绑定 |
| G3 | P2 | PDF/图像预处理逐页持久状态、中断恢复与成功复用 |
| G4 | P2 | 轻量/大文件执行池、工作量分类、跨实例厂家并发及速率配额 |
| G5 | P2 | 指定页面规则回放、基线/草稿对比、Golden 数据集及批量评测 |
| G6 | P2 | 搜索范围、标题/字段锚点、取值来源、候选排除与策略决策可视化 |

已有文件与普通/签名 URL 输入、多厂家路由、坐标/KV/表格、内容失败备用、质量修复、冻结计划、提取单元续跑、审核采纳及可靠投递继续作为事实源。已有 1–32 路提取并行、AI 本机/租户限制、PDF 渲染信号量和任务优先级，不重复实现。

不在本次添加银行字段、银行名单、金额裁决、账户修正、模板评分、AI 权益计费或资金服务 DTO。不新增另一套业务候选、审核或通知流程。逐页原生 PDF 字符布局与按需 OCR 属于后续格式优化，不在这六项授权范围扩张中。

进入本轮前已有四个未提交文件：GeneralFileParsingHttpLiveTest、上一轮联调报告及 summary、verification-index。其散列以 `.superpowers/sdd/2026-10-27-file-parsing-content-fallback-live/delivery-manifest.json` 为准。本轮实现必须保留这四份既有内容；新增验证索引项时保留并单独核对原有行。

## 2. 方案取舍与技术边界

采用现有 Java 21/Spring Boot、PostgreSQL、AsyncJob、Profile、文件制品和平台控制台，实现以下增量机制。这里是本设计建议，尚不能视为用户已确认的实现细节。

| 方向 | 取舍 |
| --- | --- |
| 复用现有事实源，增加专用契约和必要技术过程表（采用） | 提取单元和审核不变；预处理不伪造组/Profile，独立保留逐页状态；调试与正式业务隔离 |
| 将预处理、评测都塞入现有提取单元表 | 现有 ROOT/STRATEGY/REPAIR 强制绑定真实组和目标 Profile，无法承载路由前预处理；会削弱现有围栏 |
| 独立编排服务和第二套任务系统 | 增加重复状态、授权和投递事实源，当前模块化单体没有此需求 |

只有第一种能同时保留当前执行围栏、App/租户语义和用户要求的业务边界。实施按 G1 → G2/G3 → G4 → G5/G6 推进；六项都属于本次验收，阶段划分不表示省略 P2。

## 3. G1：可验证转换扩展

### 3.1 单一执行契约

增加 `FileParseProjectionTransform` 端口与注册表，适用于 CLEAN/MAP/AGGREGATE。描述符包含 `code + exactVersion + implementationDigest + stage + parameterSchema + limits`。仅服务器装配可信 Java 实现；客户端、Profile 和模型不能上传代码、脚本、类名或地址。重复身份、同身份不同实现摘要、未注册版本在启动/发布时拒绝。

builtin 转换也实现这一契约，普通阶段执行、修复后重算、策略证明、候选构建和采纳证明均调用同一注册表、输入包装和执行实现，移除 proof 对 builtin 名称的硬编码白名单，不保留另一套无法证明的转换分支。

转换参数按实际根阶段及目标 Profile 的现行继承规则选择；目标规则只能影响根实际执行的阶段。冻结解析后的处理器身份、实现摘要、配置摘要和参数 Schema 身份，不在恢复/审核时读取 latest。改变业务算法必须注册新版本；精确依赖不可用或内容摘要变化时拒绝继续，不能换成同名新实现。

纯执行器接收已验证的类型化输入信封，生产侧继续由原始 unit/receipt/proof 包装器验证真实身份；debug 则使用独立的评测输入信封，分别保存原始来源版本和待试规则版本。不能复制原生产 unit 并改写其 Profile 绑定来试跑草稿，也不让 debug 信封通过生产采纳证明。

### 3.2 纯转换、输入与来源

输入为不可变候选列表、稳定根 code、已验证来源引用及受限参数。不给转换器 SecurityContext、Repository、网络客户端、Clock 或可变工作区；不允许转换器采纳业务、查库或通知。Java 插件是受信代码契约，不宣称仅凭接口能对任意恶意 Java 实现完成沙箱隔离。

输出为候选、类型化 problems、转换轨迹和来源映射；组、根、Profile、单位、generation、lease、proof 和私有保留键全部由框架生成。来源必须引用真实输入及有效 JSON pointer，禁止插件制造单元身份、删除既有阻断或自行声称质量 ACCEPT。一般插件问题不能伪装为可备用内容失败；延期映射复用受控标量发现契约。

聚合输入采用稳定组/根顺序，金额保持 BigDecimal。保留现行 20 MiB、深度/节点、轨迹及问题数预算。重放输出和执行保存的 canonical 摘要不一致时阻断；不能用重放结果覆盖原始执行事实。对依赖查库的规则保留 BUSINESS_MATCH/BUSINESS_VALIDATE，只读事实输入若需供纯转换使用，必须先由合法阶段固化为有摘要的输入快照。

## 4. G2/G3：预处理单元、输入变体与恢复

### 4.1 计划和持久状态

新建 `file_parse_preprocess_unit` 技术过程，适用于来源检查、PDF 页渲染、图像归一/裁切和输入变体。它独立于人工确认用的 `file_parse_checkpoint`，不冒用该表。

关键列：内部 Long ID、tenant_id、source_app_id、request_id、source_artifact_id、page_index（文档级为 NULL）、operation_kind、unit_code、recipe_code/version/digest、renderer_code/version/digest、plan_digest、input_digest、state、generation、attempt、lease_token、lease_until、result_digest、output_artifact_id、safe_error_code、retryable、requested_by_type/id、execution_ref、created_at、completed_at。有多个输出时使用结构化关联表 `file_parse_preprocess_unit_output`，按 role/order 引用制品与关系。

页数发现后，在请求锁下原子冻结本批确定的完整页计划；变体配方在对应策略/修复计划开始前冻结。状态为 PENDING/RUNNING/SUCCEEDED/FAILED/CANCELLED。claim/complete/fail 校验当前请求、实际阶段 receipt、generation、attempt、lease、来源和摘要。远程 I/O、渲染和图像计算不持有请求锁；完成以短事务发布正式制品、关系和成功事实。

中断恢复读取同计划的成功事实，重新核对制品、文件状态、来源关系和摘要后复用；未完成页才重做。成功事实保留历史 generation/attempt，不能为适应本轮重写它们。预处理阶段最终输出只由完整成功集合构建，按输入顺序、页码和区域顺序稳定排序；部分成功不提前生成业务组或候选。

取消/过期返回不能发布制品；已写对象但事务未提交时只留下可由原幂等键核对/回收的临时文件绑定，不能被工作区当作正式成功来源。首次上线不把历史散落页制品推断成已验证的预处理成功事实；新请求统一走新服务，已完成的合法阶段 receipt 保留其既有恢复语义。

### 4.2 配方、实现及失败分类

增加预处理操作/渲染器注册表。配方只选择服务器注册的精确操作与有界参数，最多 4 个变体、每个 4 步，不支持递归、任意命令行或动态服务地址。普通 Profile 默认只执行当前原始处理配方；不自动增加供应商请求次数。

本次交付可执行的本地实现：现有 PDFBox 渲染器；可读 PDF 的 PDFBox 重新保存/结构归一；图像缩放、重编码/压缩、受控 HSV 区域去色和现有增强。再提供 Poppler 备用渲染适配器：可执行文件绝对路径、版本和工作目录由服务端登记，ProcessBuilder 使用固定参数、单独参数列表、无 shell；限制页范围、超时、输出字节与像素，取消终止子进程树并清理临时目录。缺少二进制时不能发布依赖该渲染器的 Profile，不隐式安装，也不静默回退。真实损坏到 PDFBox 无法读取的文档不能被“重新保存”宣称已修复。

失败分类至少区分：结构读取失败/字体渲染失败/可恢复编码问题、类型化内容质量失败、临时外部故障、配置/鉴权/作用域/预算/来源/几何硬错误。仅 Profile 明确允许的可恢复原因能触发相应配方。超预算、加密限制、401/403、来源错误等不能借修复绕过；超时也不默认视为内容差。临时错误先重试同一冻结操作，不自行换厂家或变体。

### 4.3 与 STRATEGY/REPAIR 的关系

策略项/修复轮次可选一个冻结的 `inputRecipe`。ROOT 保留原始来源及计划摘要；子尝试实际 artifactIds 指向预处理成功的衍生制品，并追加类型化 `derivedInputBinding`：原始来源、预处理单元、配方身份、实际衍生制品和摘要。inputDigest 包含两端来源、几何和配方，不继续沿用原图摘要。

子尝试冻结前在当前父围栏内校验成功预处理事实和声明配方；执行与证明使用同一个预期子计划构造器。策略来源、内容失败和质量修复的证明都校验该绑定；不能简单放宽“子来源等于父来源”判断，或接受候选 JSON 指定的新图片。恢复复用已完成变体和识别结果，不再次调用已成功供应商。

### 4.4 几何和原始来源

新增明确的 PDF_REPAIRED_TO、IMAGE_DERIVED_TO 关系（名称在实现时可依现有枚举规范调整），保留原图。颜色/编码变换是单位矩阵；缩放/旋转/裁切保存可逆有限仿射变换、两端宽高、原页、实际 PDF 来源和摘要。映射到统一左上归一空间后再组成关系链，不能只平移或沿用旧截图坐标。

本轮不提供无法准确逆映射的非线性变换；禁止伪造单位矩阵。证据属于本次实际识别输入。PDF 修复必须核对页数、页索引与页框；若改变页对应关系则阻断关联旧区域，后续需重新区域检测和路由，不把旧版面锚点强套新输入。

## 5. G4：执行池与跨实例资源配额

### 5.1 工作量分类和执行池

复用 AsyncJobExecutionLane，在 file-parsing 适配器内新增 LIGHT/HEAVY 两个有界执行池，只支持本模块 jobType。按服务端登记策略读取真实文件大小、可信检查页数/预计渲染像素及当前阶段分类；未知大小进入保守 HEAVY。按阶段得到更完整事实时可更新下一次派发提示，不能改变已冻结解析内容。

分类依据、策略摘要和分类结果保存在任务安全元数据；客户端 priority 不等于资源类别。两个池都有保留容量，避免大文件占满轻量池；池内沿用持久任务优先级和时间顺序。无槽位时 tryExecute 返回 false，任务保持持久可调度，不能空跑 worker、消耗失败次数或退回通用无限队列。取消、任务重复扫描、执行提交失败和服务重启均必须释放本机资源。

### 5.2 厂家配额

配置作用域为 APP，确需共享凭据资源时显式配置 GLOBAL pool 与允许使用的 App；解析请求不能指定 pool 或修改上限。资源身份为服务器登记的 provider/execution-profile/credential-resource 引用，禁止凭据明文进入 key、任务或日志。配额在最终路由解析后、真实 OCR/AI 调用前获取，不按最初候选厂家计数。

新增 `file_parse_resource_pool_state` 技术协调表和 `file_parse_resource_lease` 技术过程表：pool 保存显式 scope、可选 app_id、稳定 resource_key、策略摘要、速率窗口/令牌与版本；lease 每行有非空 tenant_id/source_app_id、真实任务/单元/调用引用、随机租约 token、过期时间、并发占用和实际执行来源。APP pool 的查询必须带 App；GLOBAL pool 使用独立端口方法并验证服务器授权，不能以 app_id NULL 表示缺失 App。

在短事务内锁定池、同时校验厂家总体并发/速率与当前租户份额。速率消耗成功放行后不因请求异常退还；并发按该次调用关闭/超时释放。使用注入 Clock 和幂等调用引用，数据库围栏拒绝迟到释放影响新租约。队列不足产生独立 RESOURCE_WAIT，由任务调度退避；不写内容失败证据，不选后续策略，不增加实际 OCR 尝试数。

### 5.3 等待不是失败

复用现有 `AsyncJobResultOutcome.RESCHEDULE`，但增加保留既往真实失败预算的显式选项：既有调用保持原语义；资源等待只抵扣本次无失败让出的执行，不把 retryBaselineAttempt 直接重置到全部 attempts。执行 attempt 仍单调递增用于围栏，不能靠回减 attempts 伪装未执行。等待总时长有服务器上限和明确 RESOURCE_WAIT_EXPIRED 终止原因，不能反复延长请求截止时间无限排队。

对预处理/提取单元追加 WAITING_RESOURCE、对 stage receipt 追加 DEFERRED 技术状态，绑定实际计划、generation、attempt、nextRunAt 和安全等待原因。当前请求保持进行中，不产生 PARSING_FAILED、内容失败或可审核候选。Repository 的 defer 在短请求锁事务内释放该调用仍持有的父/子执行租约，保留成功子结果；状态写入失败不得返回已等待。恢复用同一计划重新 claim、新 attempt/当前父围栏，不把旧返回当成功。取消/超时拒绝恢复。

资源等待异常必须先于 executor/orchestrator 的通用 RuntimeException 处理，不能被落成 FAILED；AsyncJobHandler 只接收已经保存并可重新核对的暂停事实后返回上述 RESCHEDULE。若有并发执行，应先收敛/取消当前批次其他活动调用，再原子暂停未完成链；已成功事实保持。批次中存在真实错误时优先传播真实错误，不能用资源等待掩盖它。已执行子调用失败仍按真实失败事实和独立冻结尝试处理，不能将其改写为等待。

调用幂等身份由真实单元、冻结计划和逻辑调用位置确定，不能随外层 job attempt 改名。已成功供应商结果若尚未完成父单元，必须先保存为可核验的调用成功事实再暂停；恢复核对同一调用身份/结果摘要后复用。不能因为释放父租约而丢掉该事实、重新向供应商发送已成功调用。

租约有效期必须覆盖服务器强制调用截止时间及保守释放宽限；仍在运行的调用不能只因短 TTL 被清扫后重新分配。超时取消不代表供应商端一定停止：不支持强取消的适配器保守占用至其固定截止上界，文档不宣称能控制供应商内部实际并行。支持心跳的本地执行若续租失败立即停止新增调用、禁止该租约结果写回；不自动重放未知外部副作用。清理器按租约/截止事实回收，不降低现行成功/失败围栏。

本机 CPU/PDF 信号量继续存在；跨实例厂家配额不代替它们。单实例也使用相同配额契约，不额外提供绕过配额的旧执行分支。连接和运行资源策略由服务端配置，基础机制默认装配。

## 6. G5：规则回放和 Golden 回归

### 6.1 两种明确的运行模式

新增独立 debug-run 应用服务和异步任务类型：

- RULE_REPLAY：复用选定页/根的已验证 OCR_RAW/结构化输入和提取结果，重跑版面规则、纯转换和聚合；不调用 OCR、AI、业务匹配/采纳或通知。需要业务验证时由独立的只读评测端口另行声明，本次默认不调用。
- PARSE_COMPARE：用户显式选择后，按同一受控输入分别执行 baseline/candidate 的技术解析，允许真实 OCR/AI，复用预算/配额；仍不建立正式业务候选、不审核、不通知。界面显示预计有外部调用。

回放绑定精确 Profile 发布版本，或作者草稿的不可变内容快照及摘要；不能在运行途中读取变化草稿。冻结真实组/来源、所选页、配方、转换版本、Schema 和规则摘要。部分页输出只标记 PARTIAL_DEBUG，不可冒充整组/整文件结果；不调用正式全组业务采纳。相同冻结输入/选择/参数才允许请求幂等复用。

### 6.2 数据、接口与权限

增加 TENANT 私有、同 App 隔离的 `file_parse_debug_case` 可维护配置及不可变 `file_parse_debug_case_revision`。case 只保存 code、描述、安全标签、source request/来源引用、当前 revision 指针、维护主体和版本；revision 保存固定来源摘要、期望结果文件引用/摘要、断言配置、动作主体与时间。更改 Golden 必须新建 revision，不能把实际输出自动写回期望值。

`file_parse_debug_run`、`file_parse_debug_run_case` 为技术过程，保存 mode、状态、请求者、execution_ref、真实 AsyncJob、冻结版本摘要、计数和结果文件引用。来源明细使用 `file_parse_debug_run_source` 结构化关联，记录原请求/组/根/制品/页码及摘要。调试输出以独立 FILE_PARSE_DEBUG_RUN 文件绑定保存，不向原请求工作区追加或覆盖 artifacts、issues、candidates、reviews、receipts。差异与结果正文是有预算的快照/文件，不用 JSONB 替代生命周期和关联列。

API 位于 `/api/v1/file-parsing/debug`：管理 cases/revisions，提交 runs，读取运行/分页用例与差异，取消运行；已有 demo-profile/requests 入口保留其明确语义。需要 case 维护、run 执行和结果读取的独立通用能力权限，追加权限目录迁移，不自动授予角色。所有入口仅可信 SYS_USER + Bearer，复用当前业务/目标 Handler 源读取授权；仅有 debug 权限不足以读取他人来源。

每次提交、执行和正文/预览读取都复核当前 App/租户、Profile、业务引用及源文件状态。签名 URL 导入后的本地 File 是来源，不重用原签名串。删除、撤权或 Hold 状态按所属文件/保留策略处理，不能偷偷从已删文件、缓存或另一 App 取数据。请求正文不能指定 actor、App、租户或服务器执行配置。

### 6.3 Golden 断言与资源

首批断言：结构化 JSON 等值、显式忽略路径、decimal 精确/显式容差、日期规范值、必填/不存在字段、数组顺序敏感比较或按显式唯一键配对、页/候选计数、预期失败机器码。重复配对键和无效期望拒绝，差异限制条数并提供截断标识。数组不隐式排序，金额容差不默认开启。

一次运行最多 100 个 case；每个输出/差异文件最大 20 MiB，总运行输出最大 200 MiB。受现行更小的解析预算约束，以先到的上限为准。单 case 失败不覆盖其他 case，汇总分别记录 PASS/FAIL/ERROR/CANCELLED；供应商错误不能记成普通结果差异。

### 6.4 取消和显式续跑

取消 run 保持 CANCELLED 终态，不重新打开。显式续跑通过提交新 run 的 `resumeFromRunId`，服务端校验当前源 run/目标 Handler 权限和完整冻结快照一致；关联新的 run/job/generation 与原运行，幂等键仍按新提交独立限定。mode、来源与页/根选择、baseline/candidate 内容、转换版本、Golden revision/断言或资源政策有任何改变时，不允许复用，必须新建普通评测。

已完成且结果摘要有效的 PASS/FAIL case 均是原评测事实，新 run 引用它们并记录 REUSED_FROM；仅 ERROR/CANCELLED/未开始项执行。PASS/FAIL 表示断言结果，不能把“FAIL 后换版本再测”混为同一冻结运行的续跑。新 run 的业务写入口不存在，不能用续跑采纳任何输出。

取消后先阻止未开始 case，再取消/收敛在途任务；迟到结果受原 run 状态、generation、case attempt 与租约围栏拒绝，不能写入新 run。内部暂停后崩溃恢复使用同 run 当前 generation；显式终态续跑使用新 run，不混淆两种语义。复用链禁止环并最多 8 层，超过时拒绝并要求新运行；引用到的结果依赖独立保留 pin，不因旧 run 过期失效。

### 6.5 Golden 依赖与留存

采用固定完整最小依赖闭包，不复制或伪造原始生产执行身份。新增 `file_parse_debug_source_pin` 关联动作：owner 为真实 case revision 或 run，固定原请求/组/根、OCR_RAW/AI_RAW/结构化/提取制品、输入图片/PDF、必要 EVIDENCE、unit/receipt/冻结 Profile 和完整几何关系；保存该闭包 canonical 摘要及真实 bound/unbound 主体、时间和 CAS。revision 内容仍不可变，释放 pin 是独立可审计动作。

创建 case revision/run 时在原请求与 owner 的所属锁协议内验证闭包完整且文件可用，再原子建立 pin；已清理/缺失的依赖明确拒绝建立，不能隐式重新 OCR。清理器使用同一逻辑引用守卫，存在 pin 时不得删除/擦除依赖或 clearOutputArtifactRefs。现行请求级清理粒度无法只保护子项时，保守保护整个原请求的技术闭包；这个存储影响在创建 Golden 时明确展示。

文件保留绑定和技术记录 pin 同时生效，不能只保原输入文件。pin 不授予读取权限，不复活已撤销授权；读取仍校验当前业务引用/目标 Handler、App/租户及实际文件状态。源文件删除守卫继续执行，不能在仍被 Golden 使用时物理删除。独立 run retention target 只清理无活动引用的过程和输出，不能删除已采纳业务数据。

case 归档/废弃 revision 是显式 SYS_USER 操作：保留不可变 revision 内容/动作摘要，解除不再使用的 pin；活动 run 或其他 revision 的 pin 不受影响。归档不能自动解锁仍被业务 Hold 的文件。技术清理只处理实际过期、无 pin、无 Hold、无活动复用者的对象；按来源 request 再 owner 的固定顺序加锁并在同事务复核，避免清理与创建引用并发。所有解除引用通过所属应用服务/文件端口，无物理外键或级联。

## 7. G6：证据与规则可视化

扩展现有 file-parsing feature 和来源预览，展示“值 / 字段锚点 / 标题锚点 / 搜索范围 / 排除候选”分层开关、图例、页/裁片/变体切换及完整派生链。不同类别同时提供文字标记和线型，不只靠颜色。未知或不合法几何显示证据不可定位，不能扩大范围或回退整页并假装命中。

排除候选诊断由实际版面引擎生成，保存在受控 EVIDENCE 制品，不从编辑器候选或浏览器自行重新计算可信判定。首批原因包括范围外、范围相交未包含、方向/距离不合、锚点缺失/歧义、重复候选及缺少合法几何。诊断按规则/页分页、单规则最多 100 条、全次最多 1000 条并标记截断；计入现行总预算，不能为了诊断绕过硬错误。

增加诊断查询应用服务，按当前权限读取真实 evidence/单元事实并转换为安全 DTO；输出只含真实制品引用、规则 ID/摘要、机器原因和合法几何，正文/原图仍经独立受保护读取。策略时间线显示实际尝试、内容失败、低质量拒绝、资源等待、变体、最终选中、修复轮次及复用，不从 UI 状态猜测成功。

调试页提供用例列表、页面/根选择、精确 baseline/candidate 选择、差异列表和证据预览；保留 loading/空态/持续错误/重试/取消/重复提交保护。切换 App/租户/会话、来源、规则或运行时，取消/丢弃旧请求响应和 overlay。页只组合，编排放 features，API 放 shared/api，复用现有 JsonEditor 和元数据版本选择，不新造编辑器。桌面/小屏和键盘都能关闭预览、切换类别与查看差异。

## 8. 持久化、审计与迁移

以上新增表只在实现时追加 Flyway migration，按 Asia/Shanghai 实际时间命名；不修改/重命名两份基线与已交付增量，不重建本地库，不 repair。所有内部 ID 使用 Long/bigint/ASSIGN_ID，对外字符串。所有表零物理外键；保留唯一索引、CHECK、NOT NULL 与所属应用服务的逻辑引用校验。

| 对象 | 审计类型与允许主体 |
| --- | --- |
| preprocess_unit / output、debug_run / run_case / run_source、resource_lease | 技术过程/关联事实；requested_by 来自可信 SYS_USER/CUSTOMER（调试仅 SYS_USER）；实际 SYSTEM 执行 ID 为空并有 job/unit/call execution_ref；不伪造创建人 |
| resource_pool_state | 显式 APP/GLOBAL 的技术协调状态；由服务器策略驱动，记录策略摘要、真实 SYSTEM 执行来源和协调版本，不伪装用户配置维护 |
| debug_case | TENANT 可维护配置；可信 SYS_USER 创建/修改人、时间与 CAS version_no |
| debug_case_revision | 不可变内容/动作事实；可信 SYS_USER 动作人、时间、前驱及内容摘要；拒绝 UPDATE/DELETE 改写历史正文 |
| debug_source_pin | 关联动作；真实 case revision/run、原来源依赖与摘要；SYS_USER 维护 Golden 或带真实 job 引用的 SYSTEM 执行绑定/清理；独立 bound/unbound 主体与时间，不以 updated_by 代替动作 |
| 新诊断/变换证据 | 不可变受限技术制品；依托真实 stage/unit/debug-run 执行来源 |

审核、发布、采纳事实继续由原应用服务推进。所有新读写从可信上下文贯穿 Command/Query/Domain/Repository/Entity/SQL/AsyncJob/文件绑定/retention，不使用默认 App、0 主体或客户端 actor。APP pool 唯一键包含 App；GLOBAL 独立唯一键与查询；运行表必须非空 tenant/sourceApp。登记 AUDIT-ACTOR-001，明确无新增/扩大缺口。高频索引至少覆盖作用域+请求/运行、状态+lease_until、pool+有效占用、case+revision、debug run+case order；分页不使用 CTE WITH。

## 9. 验收与验证文档

先写失败回归再实现。设计批准后再生成分阶段实施计划，逐阶段完成代码、装配和回归，最终对六项整体验收。

| 层次 | 必须验证 |
| --- | --- |
| G1 | builtin 普通路径结果相同；自定义三阶段执行/重放一致；版本漂移、非确定性、非法来源/私有键/预算阻断；聚合顺序、BigDecimal、延期发现；修复/构建/人工编辑/采纳证明 |
| G2 | PDFBox 修复/Poppler 真正执行、可读与不可修复输入；去色/压缩/缩放变体；内容允许后切换、临时重试原项、401/403/预算/证据硬阻断；原图不变；真实新输入摘要与矩阵链；伪造变体/父来源/计划拒绝 |
| G3 | 转页/归一/裁切中断重启；成功页调用次数不增加；单页失败、保存失败、输出丢失/摘要错；取消、过期和旧 generation 返回拒绝；最终组排序、ZIP 派生和确认链路 |
| G4 | 两池保留容量与大量 HEAVY 下 LIGHT 可运行；队满不 claim/不耗失败次数；两实例争抢无超额；两 App/两租户、APP/GLOBAL 授权；速率窗口、租约迟到释放/过期/续租失败、供应商超时保守占用；OCR/AI 最终路由计量 |
| G5 | 固定 OCR 输入的规则回放不调用供应商；精确草稿快照；局部不采纳；显式全解析调用数；Golden 修订/断言/重复键；取消 run 终态、新 run 精确继承与迟到回调、幂等、部分失败、错误与差异区分；源授权撤销/删除/Hold/清理；完整依赖 pin 与原请求擦除/并发、归档解除、复用链限额、双 App/租户和字符串 ID |
| G6 | 真实标题/范围/值分层；裁片/缩放/旋转/变体坐标；非法证据拒绝；诊断截断；失败/无权限/重复提交/迟到响应；键盘与小屏；实际尝试和规则 diff |
| 数据与装配 | 真实 PostgreSQL 完整迁移及零外键、唯一/CHECK/JSONB 映射、事务回滚、逻辑引用删除、审计来源；ApplicationContextRunner 与应用级 context smoke |
| 整体业务 | 文件/普通及签名 URL、多厂家同步/异步、内容备用/硬错误、失败续跑、审核合法编辑/采纳幂等、可靠 Outbox、通知及签名回调；普通成功路径供应商调用不增加 |

最终执行 Java 21 后端全量 clean test；受影响模块定向回归；前端 lint/typecheck/test/build（宿主及平台包覆盖）；无物理外键扫描及其自测、文档链接、git diff --check。实际后端受控 HTTP 联调与浏览器验证单独记录，固定桩不代表云厂商准确率。Poppler 的本机适配验收与未安装环境的发布拒绝分别记录，实际云服务/生产容量不以单测替代。

实现后更新完整流程、后置质量、抽取策略/版面、来源格式、环境变量、数据库初始化/表清单/审计和 retention 契约，同步 `backend/saasforge-app/src/main/resources/db/platform-owned-tables.txt` 并验证租户删除守卫，新增本次验证报告与证据清单。新文档和旧四份待提交内容独立核对，最终提交/合并按用户后续指令操作，先不推送。

## 10. 当前源码依据

- [纯转换投影](../../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/core/quality/PostQualityProjection.java)：当前 requirePureStage 只接受对应 builtin@1。
- [预处理](../../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/capability/BuiltinDocumentPreprocessProcessor.java)：PDF 页渲染/归一/裁切仍是阶段内循环。
- [提取执行](../../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/application/flow/FileParseUnitExecutionService.java)、[冻结计划](../../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/core/flow/FileParseUnitPlan.java)：现行真实组/Profile/父尝试和来源约束。
- [AsyncJob 执行通道](../../../backend/saasforge-modules/async-task/src/main/java/io/saasforge/asynctask/port/AsyncJobExecutionLane.java)、[任务模型](../../../backend/saasforge-modules/async-task/src/main/java/io/saasforge/asynctask/core/AsyncJob.java)：已有有界派发扩展和 RESCHEDULE，但当前重新调度会重置失败基线。
- [调试入口](../../../backend/saasforge-app/src/main/java/io/saasforge/app/fileparsing/web/FileParseDebugController.java)、[来源预览](../../../packages/platform-console/src/features/file-parsing/fileParseSourceEvidence.ts)：现有完整请求提交及取值证据展示。
- 现行完整契约：[流程](../../foundation/file-parsing/implementation-contract.md)、[后置质量修复](../../foundation/file-parsing/post-quality-repair.md)、[组合版面](../../foundation/file-parsing/advanced-extraction.md)。

## 11. 设计审查与实施状态

用户已在本会话确认“按设计全部实现”。确认前只新增设计文件并执行已有测试基线，未修改产品代码、数据库 migration 或前端行为。实施见[七项任务计划](../plans/2026-10-27-file-parsing-extensibility-recovery-debug.md)。

2026-10-27 在上述源码基点使用 Java 21 执行以下现有回归：PostQualityProjectionTest 17 项、BuiltinDocumentPreprocessProcessorTest 27 项、FileParseQualityProofVerifierTest 13 项、FileParseDebugSubmissionServiceTest 2 项、FileParseUnitExecutionServiceTest 6 项；合计 65 项，失败 0、错误 0、跳过 0。该结果仅为实施前基线，不是本设计新能力的验收。

```bash
JAVA_HOME=$(/usr/libexec/java_home -v 21) mvn -o -f backend/pom.xml \
  -pl saasforge-modules/file-parsing -am \
  -Dtest=PostQualityProjectionTest,BuiltinDocumentPreprocessProcessorTest,FileParseUnitExecutionServiceTest,FileParseDebugSubmissionServiceTest,FileParseQualityProofVerifierTest \
  -Dsurefire.failIfNoSpecifiedTests=false -Dstyle.color=never test
```

同日完成独立 builder check。首轮发现 Golden 原文件保留不足以支持完整回放、取消运行续跑状态未明确两项问题；已通过 6.4/6.5 明确“取消终态+新运行引用复用”及“完整来源依赖 pin”，并通过 5.3 明确资源等待、调用幂等身份和成功结果持久复用。复核结论为 `nothing important left`。此结论只表示设计可用于规划，不代表新能力已实现或验收。

本文件 11 个本地相对链接全部存在，无行尾空白、文件末尾有换行；git diff --check 通过。由于本文件尚未跟踪，另行直接读取检查其链接和空白。进入本轮前四个未提交文件的散列已逐一核对，与上一轮交付 manifest 一致。

前端已有基线尝试：

```bash
corepack pnpm --dir admin-web test \
  packages/platform-console/src/features/file-parsing/fileParseSourceEvidence.test.ts \
  packages/platform-console/src/pages/file-parsing-debug/FileParsingDebugPage.test.tsx
```

当前工作树未安装 node_modules，命令以 `vitest: command not found` 退出（exit 1），未执行测试；不计为前端通过。设计确认前没有安装依赖。实施时安装锁定依赖并执行前端定向/完整验证，不能引用该尝试替代验收。
