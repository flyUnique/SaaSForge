# 持久预处理与本地输入变体

日期：2026-10-27

`BuiltinDocumentPreprocessProcessor` 的 PDF 页与原生文本、图像归一、ZIP 成员和区域裁切统一调用 `FileParsePreprocessService.prepare(context, plans)`。普通 Profile 仍执行既有默认配方，不自动增加 OCR/AI 调用。预路由技术过程只绑定真实请求、来源制品和实际阶段 receipt；不创建虚假 group/Profile，也不复用人工确认 checkpoint。

## 执行与恢复

每批同来源/配方的完整计划在请求锁下原子冻结。计划包含来源制品 ID/摘要、页码/顺序、精确操作版本与实现摘要、有界参数、输出角色和关系类型。不同计划不能覆盖原批次。操作最多四步，不接受命令行、动态程序或服务地址。

`file_parse_preprocess_unit` 保存 PENDING/RUNNING/SUCCEEDED/FAILED/CANCELLED/WAITING_RESOURCE、真实 receipt、generation、单调 attempt、随机 lease token、期限、结果摘要和安全错误。每次变更校验 App/租户/请求、请求状态、实际 receipt 与租约；成功历史不为适应恢复轮次而改写 generation/attempt。

对象读取、PDF 渲染、图像计算和对象写入在锁外进行。服务校验保存后的文件状态/绑定/字节摘要，再由 `complete` 在短事务内通过原 `FileParseStageWorkspaceWriter` 发布正式制品、关系及成功结果/输出关联。失败或取消不能把临时对象当正式工作区来源。存储幂等键绑定请求、单元和冻结计划，不随 job attempt 改名。

重试逐个核验成功事实的制品、输出关联、ZIP 派生 InputItem、关系、元数据和实际文件摘要，成功页/成员/裁片直接复用，未完成项重新 claim。完整阶段成功后按输入、页码和区域顺序组装业务组；部分成功不提前生成组或候选。裁切先冻结区域计划和有效 `maximumBatchOutputBytes`，每个编码器也接收冻结的字节上限。恢复先核验并计入全部成功裁片，再对新输出累计收费；发布事务在请求锁下复核已成功批次总量，超限回滚本次发布，不能生成最终业务组。恢复复用该计划，不再次检测和裁切成功区域。ZIP 派生 InputItem 与成员制品在成功事务内同时保存。

后续阶段仍通过 `FileParsePipelineOrchestrator.loadWorkspace -> transactions.readSnapshot` 读取已提交的新工作区，保持现有会话缓存边界。同阶段寻找刚产生的来源制品也经过相同 `readSnapshot` 边界，避免非事务外层会话复用旧查询结果。同阶段新成员与页面直接使用 `prepare` 的已核验结果和 `derivedInput`，不把旧 workspace 当新事实。

## 本地操作与来源

- `pdfbox.render`：精确 PDFBox 版本和实现摘要、页范围、像素/字节预算、有界超时；等待本机 PDF 容量不消耗页渲染超时。
- `pdfbox.native-text`：非空 PDF 原生文本作为不可分组制品持久发布；失败页续跑复用已成功文本，不重复登记。
- `pdfbox.normalize`：只重新保存可读 PDF，重新打开结果核验页数、页框、rotation/userUnit。不能把无法读取的文档声称为已修复。
- `local.image-normalize`：原有 EXIF 方向、缩放、编码/压缩和增强；可选 `enhancement.removeHsv={hueMin,hueMax,saturationMin,valueMin}`，数值为 0–1，色相区间允许跨 1/0。保留原始字节，匹配像素置白。
- `local.image-crop`：使用服务端冻结的合法区域几何，校验实际来源尺寸、页索引与来源 ID。
- `local.zip-member`：沿用 ZIP 安全路径、成员数、类型和解压预算，按已发现成员顺序冻结和保存。
- `poppler.render`：服务器显式注册 `PopplerPreprocessOperation(absoluteExecutablePath, exactVersion, absoluteWorkRoot)` Bean 后进入同一注册表；固定 argv、无 shell，版本和二进制摘要漂移拒绝；显式 `-cropbox` 与冻结 DPI 渲染；按旋转后的 CropBox 预检并核验实际像素尺寸，不使用基于 MediaBox 的隐式缩放。记录 MediaBox/CropBox 原点和尺寸、rotation/userUnit/DPI、参考与实际栅格；遇小数像素时将 Poppler 向上取整栅格映射回 PDFBox 同 DPI 向下取整参考栅格，不能伪造单位映射。限页、超时、输出字节/像素，取消终止子进程并清理目录。没有默认地址、安装操作或静默回退。

发布/冻结消费方调用 `FileParsePreprocessRegistry.validate(recipe)` 核验精确依赖与当前可用性；缺少 Poppler 不能接受依赖它的配方。STRATEGY/REPAIR 的 `inputRecipe`、父子尝试派生绑定与证明统一消费此服务，不能由客户端候选 JSON 任意指定新图片。

结果的 `FileParseAffineGeometry` 是输出像素到直接来源像素的有限可逆映射，包含两端尺寸。色彩/编码为单位映射，缩放/方向/裁切记录真实矩阵。`compose` 仅接受前后尺寸衔接的变换；通过来源制品 ID/摘要及 PDF 页框事实关联真实原图。既有 translation-only `FileParseRegionGeometry` 保持严格契约，不被该仿射类型放宽。新增 `PDF_REPAIRED_TO` 和 `IMAGE_DERIVED_TO` 关系用于后续输入变体。

## 持久化和审计

新增两表均非空 tenant_id/source_app_id，无物理外键，纳入平台表清单和租户删除守卫。单元属于技术过程，发起人从锁定请求恢复；SYSTEM 执行不伪造主体 ID，使用独立 async-job/preprocess-unit execution_ref。输出关联只在成功事务内插入，保存执行来源/时间和实际制品摘要。取消、过期 receipt/lease、旧 generation、产物丢失/摘要错或来源关系缺失均拒绝成功。

独立 `defer` 契约保留成功事实，释放当前租约并保存 nextRunAt。资源等待由执行服务原子保存预处理/父子单元 WAITING_RESOURCE 与阶段 DEFERRED，再由既有 AsyncJob RESCHEDULE 调度；成功结果保留，真实失败预算不重置。参见[完整流程的资源调度](implementation-contract.md#执行池资源等待与恢复)。

## 识别输入变体与完整证明

STRATEGY 的策略项与后置质量 REPAIR 的轮次现在可以声明 `inputRecipe={code,version,steps}`。每步必须含 `operation={code,version,digest}` 与显式 `parameters`；发布与执行共用 `FileParseInputRecipe` 的严格校验。仅允许图像归一/增强链，或可选 PDFBox 规范化后由 PDFBox/已注册 Poppler 渲染，再接图像处理；不接受地址、脚本、凭据、递归或客户端几何。每配方最多四步。`pdfRecovery` 的备用配方与策略/修复配方按完整身份和参数摘要去重，同一有效 Profile 最多四种；默认原始处理不计入变体。root 的预处理/继承修复与 target 的有效策略/覆盖修复组合在发布和运行绑定处调用同一限制函数。

`FileParseExpectedChildPlanner` 是执行、恢复、内容失败证明、最终构建/采纳证明的共同计划构造器。先通过真实阶段 receipt 调用持久 `prepare`，重新读取成功单元和正式制品，再构造 STRATEGY/REPAIR。绑定包含原 ROOT 单元/计划、原始制品完整快照摘要、真实预处理来源/单元/计划/generation/attempt、输出摘要及仿射几何；新的 `inputDigest` 同时绑定 ROOT 原始摘要与这些事实。ROOT 及原业务组项不改写，子工作区通过服务端映射读取实际派生制品。最终校验只读取事实，不重新渲染或调用供应商；准备成功而供应商临时失败时，恢复只重试原供应商项。

PDF 变体只接受有完整持久来源链的整页图，追溯到真实原 PDF，使用原页索引，按原整页栅格重建输出到原图的几何映射。发布时 PDF 变体声明 PDF-only、builtin 整页预处理来源；作为路由目标前同时验证上游 root 的输入/区域保证。PDF 重渲染与区域裁片组合当前明确拒绝，不能以整页代替裁片。裁片可使用图像缩放/增强变体，其原裁片几何与来源快照仍绑定在证明中。

## 初次 PDF 页渲染的受控备用

`builtin.document-preprocess` 可声明 `pdfRecovery={onFailure:[...],recipes:[...]}`，最多三个备用配方，加默认共四次。只允许明确声明的 `STRUCTURE`、`FONT_RENDER`、`ENCODING`，且必须与可信操作给出的类型化安全错误匹配。配置/缺工具、授权、Scope、预算、来源、几何错误硬阻断；临时错误重试原项。没有声明时沿用原默认调用数和行为。

全部页面和尝试的有界计划先冻结；各备用计划携带 `recoveryAttempt={primaryUnitCode,primaryPlanDigest,policyDigest,attemptIndex}`。只有前一尝试的类型化失败在原请求/receipt/lease围栏内保存成功，才能切下一项。`failure_kind` 与 FAILED/errorCode/retryable 的数据库约束保留真实类别；缺失类别的历史失败不可触发备用。保存失败或取消不切换；成功页和已失败前缀恢复均不重放。备用配方受原页面像素/字节/超时限制，末尾保留默认图像归一限制。

未选中的备用单元可能保持 PENDING：它们是已冻结的候选尝试，不代表尚未完成的业务页。时间线可通过 typed `recoveryAttempt` 关系及同页成功输出识别选择事实，不能只按单元状态统计待办页面。

此入口处理已经取得真实页数/页框后的页面渲染失败。检查阶段无法读取的 PDF 继续硬阻断；`pdfbox.normalize` 仅能规范化可读文件，不承诺修复任意损坏文件。

## Flow 预处理与混合配方

`flow.preprocess@1` 可在受控图中组合 PDF 检查/文字/渲染、图像处理、区域裁剪和 ZIP 成员；冻结来源、File、媒体和几何，实际操作仍走原生预处理及 File 所属链。`region.crop@1` 也可供 EXTRACT Flow 使用；后续识别必须显式绑定它的 ARTIFACT_REF 输出，不靠同名业务 JSON 取得来源能力。

Golden 的 Flow PREPROCESS 输出可交给普通提取器及普通 inputRecipe。配方处理实际选定字节，产生独立普通技术 File，保留真实父 File 与组合仿射坐标；原 PDF 的页框和原生文字来源分别核验，不回退成最初来源字节或伪造 Flow attempt。原生事实复用、原始期限与完整证明见[Stage Tool Flow](stage-tool-flow.md)。
