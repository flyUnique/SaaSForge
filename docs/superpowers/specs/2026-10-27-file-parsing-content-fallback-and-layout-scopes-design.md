# 通用文件解析：内容失败备用策略与版面搜索范围

日期：2026-10-27

状态：2026-10-27 用户已批准，实施中

源码基点：本地 master / codex/file-parse-p1-refinement，0ed60316

## 目标与边界

用户已确认继续优化上一轮对照 BankReceiptPdfOcrHandle 得出的两项 P1 通用能力：

1. 抽取没有生成合法候选时，允许明确声明的内容失败切换到下一项冻结策略。
2. 在同一候选中，通过几何区域或标题锚点限定字段、表格的搜索范围，处理同名标签。

继续使用现行单一路径：document.strategy-extract@1、document.extraction-attempt@1、document.layout-extract@2、layoutRules.version=v2，以及 business-handler.match@2。不增加旧流程、旧版规则或双版本输出适配。策略未声明新的内容失败政策、版面规则未声明搜索范围时，现有正常行为保持不变。

银行名单、收付款含义、模板、账号纠错、金额裁决和资金服务写回仍由独立业务模块提供。本轮不建设 P2 的 PDF 修复、原生 PDF 坐标提取、图像滤镜、跨请求缓存、集群限流、计费或样本管理平台；不引入新依赖。

本稿是 Agent 根据已确认目标提出的具体技术选择，不能当作用户已经批准这些实现细节。产品代码、迁移和回归测试在本稿获批后实施；提交、合并、推送、主服务重启及主数据库升级分别遵循用户授权。

## 技术路线

采用扩展现有持久单元、证明校验及版面引擎的路线。

另两条可行路线是：业务模块各自提供一个组合抽取处理器，或在 PipelineOrchestrator 增加通用回边。前者会让各业务重复实现失败切换和范围提取；后者扩大阶段重入及远程执行的验证范围。当前目标是补齐通用机制，现有执行单元已经提供冻结、租约和续跑基础，因此本轮沿既有扩展点实现。

## 一、内容失败的显式分类

新增类型化内容异常、内容失败事实和值对象。外部异常文本、供应商原始错误消息及现有 errorCode 字符串均不作为分类依据。普通异常继续沿原有重试或阻断路径处理。

首批提供两类通用原因：

| 原因 | 内置版面处理器可分类的问题 |
| --- | --- |
| FIELD_MISSING | REQUIRED_FIELD_MISSING、MISSING_TABLE_HEADER、REQUIRED_TABLE_CELL_MISSING，以及必需标题范围缺失 |
| AMBIGUOUS_LAYOUT | AMBIGUOUS_ANCHOR、AMBIGUOUS_TABLE_HEADER，以及标题范围锚点歧义 |

INVALID_RULES、BUDGET_EXCEEDED、INVALID_SOURCE_PATH、MISSING_GEOMETRY、跨列或跨范围边界、原始响应/证据缺失、作用域和摘要不一致，均不属于可切换内容失败。一次结果包含任何此类阻断问题时，整体按硬错误处理，不能只取第一个可恢复问题。出现多个可恢复原因时保存完整原因集合，要求政策全部允许。

FileParseProcessorDescriptor 声明处理器能够产生的内容失败原因；默认集合为空。内置 layout@2 声明上述两类。注册的扩展处理器可使用同一通用类型，但必须声明能力并提供合法来源证据。发布校验和运行时校验均要求政策属于处理器声明的能力；没有声明的异常不能触发切换。

类型化异常保留当前对外安全错误码和 retryable=false。普通直接抽取、未声明内容失败政策的策略，以及现有质量判断的行为均不因此改变。

## 二、冻结政策与执行顺序

策略增加可选 onContentFailure，值为非空、不重复的上述原因数组，最多两项。未声明表示阻断；不引入模块启用开关。存在该政策的策略后面必须有另一项策略，否则发布和运行时校验拒绝。总策略数继续为 1–4，委托继续要求精确版本、IN_PROCESS、非递归的具体 EXTRACT 处理器。

以下为至少两项策略中的第一项示例；后续项仍由业务配置选择已注册的具体 OCR 或 AI 提取处理器：

    {
      "code": "layout",
      "processorCode": "document.layout-extract",
      "processorVersion": "2",
      "parameters": {
        "ocrRecognitionType": "GENERAL_TEXT",
        "executionProfile": {"code": "registered-text", "version": "1"},
        "layoutRules": {
          "version": "v2",
          "fields": [{"target": "/reference", "anchor": {"text": "Reference"}, "direction": "RIGHT", "required": true}]
        }
      },
      "quality": {"requiredPaths": ["/fields/reference"]},
      "onContentFailure": ["FIELD_MISSING", "AMBIGUOUS_LAYOUT"]
    }

示例中的 executionProfile 必须替换成当前 App 实际注册、可用的精确 OCR 能力档。

政策同时进入已发布 Profile、ROOT 参数、STRATEGY 子计划及其摘要。没有新政策时，子计划不新增空字段，已有冻结普通计划保持原内容。客户端、候选及模型输出不能补写政策，也不能选择下一家厂商或处理器；下一项始终来自同一冻结列表。

顺序如下：

1. 验证活动 ROOT 的 App/租户、组、精确 Profile、Handler、来源、generation、attempt、租约和完整计划。
2. 冻结并执行当前 STRATEGY；已有成功子结果直接复用并重新核对质量判断。
3. 委托抛出类型化内容异常时，attempt 包装器核对完整阻断问题、原因能力、来源及政策，生成绑定当前真实子租约的失败事实。原因未被完整允许时继续原有失败路径。
4. Repository 在请求锁事务内保存 FAILED、retryable=false 和内容失败事实；只有持久化成功并重新读取校验通过，策略链才可进入下一项。
5. 临时网络、限流、中断等 retryable 失败仍重试原子尝试，不切换。普通终止失败也不切换。
6. 后续策略仍先通过自身质量门槛。耗尽策略、备用失败或证明无效时阻断，不发布旧的无效候选。

STRATEGY 的失败保持真实 FAILED，不能伪装成成功候选，也不转为后置 REPAIR。ROOT 只在某个后续策略成功并满足质量门槛后成功。后置质量修复继续只接收成功 ROOT；如后续需要修复，原策略来源证明仍须有效。

## 三、持久化、失败证明与恢复

在 file_parse_execution_unit 追加 failure_kind、failure_evidence、failure_digest，分别表示显式分类、受限技术事实快照和 canonical SHA-256。failure_evidence 使用 JSONB 技术边界，最多 64 KiB，不保存 OCR 原文、字段值、任意异常消息、URL 或凭据。

统一 Repository 的 fail 契约接收类型化失败值，不保留一条绕过新校验的旧失败写入路径。普通失败的三个新字段均为空；内容事实只允许写入 STRATEGY 的终止 FAILED，不能被当作 ROOT 或 REPAIR 的成功结果。

失败事实包含：格式版本、完整原因集合、安全问题码/目标路径、真实 unitId/unitCode、ROOT 与子计划摘要、可信 App/租户/请求/组、精确目标版本与 Handler、输入摘要、generation、attempt、实际 parentAttempt，以及来源制品和已保存原始证据制品的 ID/摘要。身份由持久单元和可信上下文构造，不接受异常中自带的任意身份覆盖。

包装器必须从同作用域的持久制品重新核对证据，不能依赖委托前 workspace 的旧快照。内置 layout 的证据必须关联本次真实 OCR_RAW 和真实输入页；来源指针、几何、原始响应或证据不合法时按硬错误处理。新事实不把错误消息字符串转换成可信证据。

数据库 CHECK 约束保证新字段成组存在、分类合法、证据为对象、摘要格式正确，且有内容事实时 state=FAILED、retryable=false。终止失败不能 claim 后改写；普通可重试单元的 claim 清理本次失败字段。fail 继续受请求状态、父租约、App/租户、generation、attempt 和截止时间围栏保护。

新增一份按实施时 Asia/Shanghai 时间命名的 Flyway migration；不修改已交付迁移、不推断历史失败分类、不回填历史证据、不重建主库。该表仍是 TECHNICAL_PROCESS：保留真实 requested_by、SYSTEM 空主体 ID 和独立 execution_ref，不新增或扩大 AUDIT-ACTOR-001 缺口，不增加物理外键。

ROOT 成功输出新增私有策略来源证明，只保存有界引用：按声明顺序的完整已尝试前缀、每个结果/失败摘要，以及最终选中的成功子单元。成功低质量尝试也在前缀内，并可重新计算其拒绝依据；失败尝试必须满足其冻结政策。最终候选来源只指向实际选中结果。

新增共享的策略证明校验器，由现有候选构建和审核采纳证明入口调用，且在没有后置 repair 配置时也生效。只对声明 onContentFailure 的 ROOT 要求新证明；这属于显式新能力的当前契约，不是旧版输出适配。校验完整前缀、预期子计划、真实持久状态/摘要、来源归属和最终候选与所选子结果的一致性，拒绝跳过未执行策略或用候选 JSON 伪造事实。人工编辑继续接受当前 Schema、业务权限及正式校验，不要求编辑后的字段等于机器值。

恢复时直接复用合法的终止内容失败事实；不重新执行该失败子单元。后续未完成子单元按原冻结计划续跑，已成功子结果不重复调用。历史失败的 generation/parentAttempt 保留真实值，只在记录事实时验证当时父租约；恢复校验要求子计划和 ROOT 计划/来源完全相同，不把历史事实改成当前代次。取消、旧租约返回、失败事实保存未成功或证据缺失时均不能继续切换。

## 四、版面搜索范围

在现行 v2 的 fields 和 tables 上增加可选 scope。scope 只限定版面搜索区域，不含 App、租户、操作主体或业务角色，不推断左右字段的行业含义。不声明 scope 时使用原有规则。

支持两种互斥形式，不支持任意嵌套、表达式或未声明的属性：

    {"scope": {"rectangle": {"x": 0, "y": 0, "width": 0.5, "height": 1}}}

    {
      "scope": {
        "anchor": {"text": "Section A", "match": "EXACT"},
        "offset": {"x": 0, "y": 0, "width": 0.45, "height": 0.4}
      }
    }

rectangle 使用每个真实 OCR 输入页的 INPUT_IMAGE 左上原点归一坐标；x/y 在 [0,1]，width/height 在 (0,1]，不得越界。offset 使用同一页比例，以唯一标题锚点包围框左上角为原点；x/y 可在 [-1,1]，宽高为正且不大于 1，计算后的范围仍必须完全在页内。裁片输入使用裁片自身坐标，原页回溯继续使用既有制品关系，不能把裁片坐标直接当原页坐标。

标题锚点复用既有字面匹配及有序多块片段，逐页独立解析，不能跨页拼标题。字段标签、方向、距离、重复策略和表格提取均在计算后的范围内执行；当前版面引擎继续负责原有多块、同行 KV 和表格规则。

范围标题歧义不会使用 FIRST/JOIN 隐式裁决；标题缺失按所属字段/表格的必需语义产生缺失问题。应用 scope 的真实输入页上，全部文本块都必须有合法 INPUT_IMAGE 几何；否则该范围阻断，不能把未知位置的块默认为范围外。该严格条件不施加于未声明 scope 的规则。

与范围相交但未完整包含的候选块、运行时越界范围和不合法来源指针均阻断；不得扩大范围、裁掉候选块的一部分或退回整页搜索。完全位于范围外的块不参与。字段候选包含命中字段标签的块，以及满足该字段方向/距离的待选值块；表格候选按现有表头、终止锚点及行列筛选规则确定。

规则预算继续包含 scope：字段与表格共 128 项、深度 16、节点 5000、规则文本 65536 字符、输入 10000 块/1000000 字符、比较预算 2000000，以及当前输出/证据上限。范围查找和过滤也计入同一比较预算，不增加无界扫描。

证据复用 anchors/sources：标题范围锚点与字段/表头锚点都保留为真实来源块，值来源只包含真实值块。fieldEvidence 可增加 scope 证据，记录模式、规则摘要、实际页及计算后的范围；未配置范围时不新增空字段。矩形不伪造来源块或 providerPath。当前字段来源预览继续保持取值块优先；范围标题及几何依据保留在可查询的原始证据中，本轮不扩展 UI。业务模块通过不同 target 定义 Section A/Section B 的含义，基础框架不定义收款或付款等行业字段。

## 五、回归与交付验收

先为新能力写失败测试，再实现；以下矩阵均进入实施计划，不以仅验证新分支替代普通路径回归。

| 层次 | 必须覆盖 |
| --- | --- |
| 内容分类 | 完整问题集合、多原因政策、合法空结果、必填缺失、歧义；未知异常、配置、权限、证据、预算和几何错误保持阻断 |
| 策略执行 | 未声明政策不变；内容失败后 OCR/AI 成功；失败真实落库；备用失败/耗尽；网络重试同一子单元；无效政策及未声明能力发布拒绝 |
| 围栏与恢复 | 保存失败/租约过期/取消不切换；失败后中断、备用成功后中断、跨 generation 恢复；失败和成功历史均不重放、不改写；双 App、双租户隔离 |
| 证明与采纳 | 无 repair 配置也检查新证明；伪造原因、来源、摘要、选中子结果、缺失前缀和跨组引用拒绝；合法人工修改、正式业务校验、幂等采纳和通知正常 |
| 范围提取 | 左右同名标签、标题相对范围、复合标题、同名表头与重复明细、多页独立范围、裁片回原页、同块 KV；未配置范围的全部现有行为 |
| 范围拒绝 | 标题歧义/缺失、跨页标题、未知/非法几何、候选越界、非法/重叠目标、非有限数字、未知键和资源预算；证据指针可回放 |
| 持久化与装配 | 真实 PostgreSQL migration 与新 CHECK、JSONB 映射、回滚及父租约围栏；相关 ApplicationContextRunner 和 app context smoke |
| 完整回归 | file-parsing/OCR 模块、应用级文件/URL/审核/回调链路；固定桩证明普通成功不多调供应商，外部真实服务准确率独立列出 |

实施后更新[版面契约](../../foundation/file-parsing/advanced-extraction.md)、[完整流程](../../foundation/file-parsing/implementation-contract.md)、[质量修复边界](../../foundation/file-parsing/post-quality-repair.md)、数据库初始化与审计门禁说明，以及本次验证记录和索引。文档区分源码/单测、真实 PostgreSQL/受控 HTTP 联调及真实云服务验收。

运行 Java 21 Maven 的相关模块与 app 检查，并按最终修改范围完成全量后端回归；运行无物理外键扫描、自测、文档链接及空白检查。准确命令、最终计数、跳过、失败和限制以本次生成的验证文档为准，不能复用上一轮通过数字。

## 实施前基线事实

2026-10-27 完成一轮独立 builder check，结论为“nothing important left”。此结论仅针对设计能否用于规划实施，不代表产品代码或新能力已通过验证。

在原有源码基点使用 Java 21 离线执行以下现有测试，共 72 项，失败 0、错误 0、跳过 0：DocumentStrategyExtractProcessorTest（16）、DocumentLayoutExtractProcessorTest（13）、LayoutFieldExtractionEngineTest（12）、LayoutCompositionTest（12）、FileParseUnitExecutionServiceTest（6）、FileParseQualityProofVerifierTest（13）。

    JAVA_HOME=$(/usr/libexec/java_home -v 21) mvn -o -f backend/pom.xml -pl saasforge-modules/file-parsing -am -Dtest=DocumentStrategyExtractProcessorTest,DocumentLayoutExtractProcessorTest,LayoutFieldExtractionEngineTest,LayoutCompositionTest,FileParseUnitExecutionServiceTest,FileParseQualityProofVerifierTest -Dsurefire.failIfNoSpecifiedTests=false -Dstyle.color=never test

设计批准前只新增本设计文档，当时产品代码、数据库 migration 和新回归测试尚未改动。新文档的 3 个本地相对链接均可解析，空白检查通过。上述 72 项仅是实施前基线，不是本设计新能力的验收结果。
