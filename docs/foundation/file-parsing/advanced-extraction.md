# 通用区域解析与质量策略

日期：2026-10-27。补充[完整流程契约](implementation-contract.md)；自动检测配置见[区域检测](region-detection.md)，CLEAN/MAP/AGGREGATE 之后的选择性补偿见[后置质量修复](post-quality-repair.md)；业务字段、银行匹配、修正规则和业务落库仍由独立模块负责。

## 区域与原页

`builtin.document-preprocess` 的 `regions` 参数启用页内裁剪。默认不配置时保持整页处理。框架保留规范原页和裁片，二者均为 `PREPROCESS_PAGE`，用 `EVIDENCE_OF` 关系追溯；自动分组选择裁片，不重复识别已被裁片替代的原页。归档文件保留顶层输入、成员、规范页、裁片的完整来源。

```json
{
  "groupingMode": "PER_REQUEST",
  "regions": {
    "detectorCode": "configured.grid",
    "options": {"rows": 1, "columns": 2},
    "emptyResultPolicy": "REJECT",
    "overlapPolicy": "REJECT",
    "maximumRegions": 16,
    "maximumTotalPixels": 20000000,
    "maximumTotalBytes": 20000000
  }
}
```

`configured.rectangles` 的 `options.rectangles` 接收 `{regionCode,x,y,width,height}`；坐标为左上原点的 `[0,1]` 比例，宽高为正，边界不得越界。网格按行列生成区域。空结果只有显式 `KEEP_PAGE` 才回退整页；重叠只有显式 `ALLOW` 才接受。区域数、源像素、总裁片像素及编码字节预算在存储裁片前验证，检测器不能通过修改传入图片影响裁片内容。

业务模块可实现 `FileParseRegionDetector` 并注册 Bean，重复或未知 code 拒绝。`ocr.layout-groups` 只使用厂家真实 `layout.groups` 和已知输入坐标；其 options 为 `{kind,providerCode?,executionProfile?:{code,version}}`，必须显式选择厂家或配置档。缺失坐标、纠偏坐标或不匹配尺寸不会补造区域。检测响应另存 `OCR_RAW` 并关联原页。

服务器写入 `safeSummary.geometry`：包含原始输入/规范页 ID、页号、源尺寸、区域 code、检测器 code、归一与像素矩形，以及裁片和原页的双向平移。像素范围采用 floor/ceil，实际范围与双向变换必须一致。读取时通过 `FileParseRegionGeometry.fromSummary` 校验；候选编辑 JSON 不承载可信几何。

## 组合版面字段提取

`document.layout-extract@2` 先执行真实 OCR、保存 `OCR_RAW`，再按唯一的 `layoutRules.version=v2` 契约提取字段。其他规则版本明确拒绝，不执行脚本或任意正则。

```json
{
  "ocrRecognitionType": "GENERAL_TEXT",
  "executionProfile": {"code": "text", "version": "v1"},
  "layoutRules": {
    "version": "v2",
    "fields": [{
      "target": "/reference",
      "anchor": {"text": "Label", "match": "EXACT"},
      "direction": "RIGHT",
      "maxDistance": 0.5,
      "tolerance": 0.02,
      "multiline": false,
      "repeat": "ERROR",
      "required": false
    }]
  }
}
```

target 是相对 `candidate.fields` 的 JSON pointer；结果为嵌套对象，例如 `/record/reference` 写入 `fields.record.reference`。字面匹配支持 `EXACT/CONTAINS/PREFIX`，方向支持 `RIGHT/BELOW/LEFT/ABOVE/SELF`，重复锚点策略为 `ERROR/FIRST/JOIN`。`separator` 控制同一行拼接，`lineSeparator` 控制多行及 JOIN 拼接；不配置 multiline 时只选择距离最近的行。空间方向只用真实 `INPUT_IMAGE` 坐标及可靠页面尺寸；`SELF` 可保留未知几何。字段、列组的目标不得重叠，也不能指向来源元数据名称。

单块中的多个 KV 通过明确字面边界分开。`value.selection` 默认为 `WHOLE`；`AFTER_ANCHOR` 必须使用 SELF，从锚点字面串之后取值，`delimiter` 非空时要求紧接配置的分隔符（允许其前有空白），`endBefore` 取最早出现的字面终止标签，`trim` 显式清理首尾空白。例如 `Code: A-17 Total： -20.50 End`：

```json
{
  "version": "v2",
  "fields": [
    {"target":"/code","anchor":{"text":"Code","match":"PREFIX"},"direction":"SELF",
     "value":{"selection":"AFTER_ANCHOR","delimiter":":","endBefore":["Total："],"trim":true}},
    {"target":"/total","anchor":{"text":"Total","match":"CONTAINS"},"direction":"SELF",
     "value":{"selection":"AFTER_ANCHOR","delimiter":"：","endBefore":["End"],"trim":true}}
  ]
}
```

结果为 `fields={"code":"A-17","total":"-20.50"}`；提取保留原文本，数字、日期等业务转换由 MAP 声明。多块标签改用 `anchor={"fragments":["Record","Code"],"maxGap":0.04,"tolerance":0.01}`，不能同时提供 text。片段按声明顺序组成同页、水平相邻且对齐的标签，间隔和容差为原页比例；有其他文字块插入、顺序颠倒、间隔过大或跨页均不拼接。证据保留每个真实标签块，不生成合成块或合成字段坐标。

重复明细使用 tables，columns 必须按页面从左到右声明；列 target 相对每行对象，表 target 相对 fields。每页单独寻找完整且唯一的表头，按相邻表头之间的中点划分列范围、按 rowTolerance 聚行；不同页的行按页面顺序追加，同名表头不会跨页补列。

```json
{
  "version": "v2",
  "tables": [{
    "target": "/items",
    "columns": [
      {"target":"/code","anchor":{"text":"Code"},"required":true},
      {"target":"/amount","anchor":{"text":"Amount"},"required":true}
    ],
    "headerTolerance": 0.02,
    "rowTolerance": 0.01,
    "maxDistance": 0.8,
    "maxRows": 100,
    "stopAnchor": {"text":"End"}
  }]
}
```

例如输出 `fields={"items":[{"code":"A","amount":"10"},{"code":"B","amount":"-2"}]}`。maxRows 为跨页总行数，必须显式提供且不大于 1000；默认列必填，可显式设为 false。maxDistance 限定表头下方的原页比例距离，可选 stopAnchor 选择范围内最早的后续终止标签。缺表头、同页表头歧义、列重叠、行内必填单元格缺失、块跨列/终止边界或必要原图坐标缺失均阻断，单个列组不输出部分行。完整表头但没有明细时输出空数组并保留表头来源。fields 与 tables 可组合，但至少配置一项。

单页候选位于根 fields，多页 OCR 输入的候选保持 pages，不隐式合并字段。原生响应证据缺失时保留 OCR_RAW 并明确阻断。普通 `document.ocr-extract` 继续使用自身 OCR 提取契约。必填缺失、歧义、非法规则或来源指针不能回放会阻断；可选字段缺失形成非阻断问题，可由持久化质量策略评估。

派生 `EXTRACTED_JSON.safeSummary.fieldEvidence` 为 `{target,sourceArtifactId,rawArtifactId,anchors,sources,scope?}`。表格每个单元格的 target 为 `/items/0/code` 这类具体输出路径；anchors 包含实际列边界表头与选中的终止块，sources 包含实际值块，空数组在数组 target 保留表头证据。块保持真实 pageId/blockId/providerPath/region/confidence，不补造置信度。所有使用的原生 JSON pointer 必须合法且能在同一 `OCR_RAW.nativeEvidence.payload` 中回放。来源身份来自可信制品，候选编辑不能更换。

规则、输入和输出均有有界资源约束：字段与列组共不超过 128 项，每表最多 64 列；输入不超过 10000 块/1000000 字符，单块和单值不超过 32768 字符，累计输出不超过 262144 字符、证据块引用不超过 10000、比较预算 2000000。规则树深度最多 16、节点最多 5000、文本最多 65536 字符。超预算清空本次结果并报告阻断问题。

控制台制品预览提供“查看原页区域”和“字段来源”，取得授权预览地址后在原页高亮区域或文本块。缺失/非法几何、纠偏坐标和拒绝的预览授权不会生成来源跳转；普通图片及 PDF 预览保留。

## PDF 原生版面提取

在 PDF Profile 的 EXTRACT 阶段选择 `document.pdf-layout-extract@1`，使用同一份 `layoutRules.version=v2`。PREPROCESS 使用整页 PDF 渲染。使用内置本地渲染时，部署配置 `saasforge.file-parsing.preprocess.local-pdf-rendering-enabled=true`，阶段参数配置 `localPdfRenderingEnabled=true`。处理器从冻结的整页制品关联到同 App、租户和请求的原 PDF，核对页索引、File 绑定和源字节摘要。PDF 的有效 CropBox（含非零原点）和页面旋转决定文字坐标。方向、距离和范围规则均使用显示后的页坐标。

```json
{
  "layoutRules": {
    "version": "v2",
    "fields": [
      {"target":"/reference","anchor":{"text":"Reference"},"direction":"RIGHT","maxDistance":0.25,"required":true}
    ]
  }
}
```

每页保存一份受限 `EVIDENCE`（`schema=pdf-native-layout-v1`）。它记录原 PDF、整页预览制品、零基页号和视觉阅读顺序，`blocks` 包含实际文字、归一化多边形及投影到整页预览的像素多边形。候选的 `pdfSource` 和 `fieldEvidence` 关联该制品，字段来源指针可在 `/blocks/{index}` 回读。具备当前请求敏感读取权限的调用方，可通过 `GET /api/v1/file-parsing/requests/{requestId}/artifacts/{artifactId}/content` 读取该证据。PDF 原生证据没有 OCR 置信度，归属仍为 PDF。此处理器在 Profile 的普通阶段和持久抽取策略中使用。

混合 PDF 用 `document.route@1` 的 PAGE 粒度和 `document.strategy-extract@1`。只有一条显式 fallback 且无 `when`、`minimumConfidence` 时，入口可省略 PREPARSE。第一策略选择 `document.pdf-layout-extract@1` 并配置 `"onContentFailure":["FIELD_MISSING"]`，下一策略选择已配置的 `document.ocr-extract@1` 或需要版面规则的 `document.layout-extract@2`。无可用原生文字块的页在保存真实证据后进入内容备用路径。若只希望扫描页走 OCR，原生策略的质量谓词只校验版面规则已要求的字段，且不要求 OCR 置信度。额外的质量拒绝仍按策略契约触发后续策略。规则、来源、授权、几何、预算等错误阻断。PDF 的 CropBox 和内容流路径剪裁在源页坐标内处理。以字形轮廓建立剪裁区的文字渲染模式返回 `FILE_PARSE_PDF_LAYOUT_TEXT_CLIP_UNSUPPORTED`。区域检测后的图片裁片使用图片抽取器。

## 版面搜索范围

字段与表格规则可声明可选的 `scope`。未配置时沿用整页搜索，证据不输出空的 scope 字段。范围使用当前 OCR 输入图的归一化坐标 `INPUT_IMAGE`；裁片的原图回投继续使用已有 geometry，不能把原图坐标直接填入此范围。

```json
{"rectangle":{"x":0.05,"y":0.4,"width":0.9,"height":0.3}}
```

也可按逐页唯一的标题锚点定位，offset 从标题左上角计算；锚点支持现有字面或复合 fragments 语法：

```json
{"anchor":{"text":"SectionB"},"offset":{"x":0,"y":0.1,"width":0.9,"height":0.2}}
```

rectangle 与 anchor+offset 只能选择一种；x/y 的 offset 可为 -1 到 1，宽高须大于 0 且不大于 1，计算后的范围必须完整位于页内。标题缺失按当前必填语义报告缺失，同页标题不唯一则报告歧义。字段标签、近值、表头、单元格和停止标签都只在实际范围内选择；跨范围边界的候选阻断，不相关跨界段落不影响取值。使用范围的页面必须具备所有文本块的有效原图几何，不能静默排除未知坐标块；不改变未配置范围的既有行为。

`fieldEvidence.scope` 保存实际 pageId、RECTANGLE/ANCHOR_OFFSET、规则 canonical SHA-256 和计算后 bounds。标题范围还把真实标题块追加到 anchors，sources 仍只保存实际值块；标题和标签的原生 pointer 都须能在受限 OCR_RAW 中回放。字段来源预览继续以值来源为主，标题范围详细证据可从制品 JSON 查询。本轮不增加控制台页面或预览交互。

范围编译、逐页标题匹配和块筛选共用已有规则、输入、比较与输出预算；可判定的问题集合最多 128 项，超出按预算错误阻断；不引入无界扫描，也不接受 NaN/无穷坐标。直接和嵌套的 layout@2 规则均在发布时按同一有界语法验证。

## 持久化质量策略

入口使用 `document.route` 和 `document.routed-extract`；目标 Profile 的 EXTRACT 配置 `document.strategy-extract@1`。策略必须在持久化且仍有效的根执行单元内运行。PAGE 表示逐页/裁片质量与续跑，GROUP 表示整个组作为一个质量与重试单元；需要保留成功页时选择 PAGE。

```json
{
  "strategies": [
    {
      "code": "first",
      "processorCode": "document.ocr-extract",
      "processorVersion": "1",
      "parameters": {
        "ocrRecognitionType": "GENERAL_TEXT",
        "executionProfile": {"code": "text-primary", "version": "v1"}
      },
      "quality": {"requiredPaths": ["/fields/reference"], "minimumFieldCount": 1}
    },
    {
      "code": "second",
      "processorCode": "document.layout-extract",
      "processorVersion": "2",
      "parameters": {
        "ocrRecognitionType": "GENERAL_TEXT",
        "executionProfile": {"code": "text-secondary", "version": "v1"},
        "layoutRules": {"version":"v2","fields":[{"target":"/reference","anchor":{"text":"Label"},"direction":"RIGHT"}]}
      },
      "quality": {"requiredPaths": ["/fields/reference"]}
    }
  ]
}
```

最多四条明确策略，注册处理器必须为匹配版本的具体 IN_PROCESS EXTRACT，不接受路由或策略递归。质量谓词支持候选路径、字段数、文本长度及真实置信度；缺失置信度不补默认高分。

每个策略通过内部 `document.extraction-attempt` 复用既有执行单元的计划、锁、租约、结果摘要和审计。技术调用成功但质量不合格时，子尝试仍保存成功结果及 `_fileParseExtractionDecision`；普通路径由该明确质量拒绝触发下一策略。另可按下面的显式内容失败政策继续；权限、作用域、来源、几何、预算和普通远程错误始终阻断，不能通过换策略绕过。

远程失败按原任务 retryable 重试同一子尝试；已完成质量判断和成功页校验摘要后复用。全部策略不合格返回不可重试 `FILE_PARSE_EXTRACTION_QUALITY_REJECTED`，不发布假成功候选。原始制品及每次判断保留，未选策略的普通 warning 不污染选中结果；已持久化阻断不会被质量降级忽略。

子尝试的 `parent_unit_code` 是同请求/App/租户内的逻辑引用；来源必须为根单元来源子集，Profile/Handler 相同，不允许嵌套。`parent_attempt` 绑定实际父尝试，父重试或取消后旧子结果不能写回；父与子租约截止时刻均不能继续接收子结果。根路由/加工查询只返回根单元，子尝试独立查询，避免重复执行或聚合。

## 类型化内容失败与受控备用

策略可配置 `"onContentFailure":["FIELD_MISSING","AMBIGUOUS_LAYOUT"]`，数组非空、不重复、最多两项，且后面必须还有策略。未声明时保持原有阻断与重试行为。处理器 descriptor 必须显式声明支持的原因，发布和执行均检查该子集；内置 layout@2 声明这两项，普通 OCR 提取器没有隐式声明。不能在不支持的 OCR/AI 处理器上靠错误文本或错误码猜测内容失败。

范围标题缺失、表头或单元格缺失不会跳过其他可判定页与行的检查；问题集合包含后续内容原因，任何后续硬错误或预算失败都阻止备用，失败字段/表格不输出半成品。GROUP 还会检查每个独立 OCR 源页，汇总全部内容原因，并引用所有已检查源页及其 OCR_RAW；不能在第一个源页内容失败后漏掉后页硬错误。对外失败码优先说明确定的硬错误。

layout@2 只把完整阻断集合中的必填字段/表头/单元格缺失和确定的锚点/表头/标题歧义分类为内容失败；所有原生来源与输入图几何都必须有效。一个问题可分类但另一个属于来源、规则、预算或几何硬错误时，整体仍阻断。可选字段缺失不升级为内容失败。后续扩展处理器通过 descriptor 和类型化异常协议声明能力，不在基础框架登记行业规则。

提取器只提交受限的 `{reason,code,target}` 和真实源/证据制品 ID。尝试包装器从当前持久 ROOT/STRATEGY 租约绑定 scope、组、精确 Profile/Handler、输入摘要、generation、attempt 和 parentAttempt，并新读制品角色、校验值和同请求来源关联。`OCR_RAW` 等证据须为受限的 SYSTEM 过程产物，safeSummary 明确提供字符串 ID `sourceArtifactId` 或非空字符串列表 `sourceArtifactIds`，两者不可同时存在；引用必须与本次 affectedSourceArtifactIds 精确一致。failure_evidence 正文不携带原文值、URL、凭据或任意异常消息，canonical UTF-8 总量最多 64 KiB。

单元保留真实 `FAILED / retryable=false`，failure_kind=CONTENT，failure_evidence 与 failure_digest；绝不伪造成功质量结果。只有失败写入成功、重新读取并校验完整事实后，才执行冻结列表中的下一项。写入被拒、父租约失效或存储异常都不能继续。网络超时等临时错误仍重试原策略。

续跑可复用历史终止内容失败和已成功子单元，原始代次、父尝试、失败正文及摘要保持不变。根结果保存私有 `_fileParseStrategyProof@1`，覆盖从第一项到最终成功项的完整前缀，包括质量未达标的成功尝试与内容失败；绑定真实作用域、根/子 ID、冻结计划及结果/失败摘要，不能跳过未执行项或跳过更早已经接受的结果。

候选构建和审核采纳都会独立验证上述证明，即使没有后置 repair；验证实际根、子结果、完整原因、原始制品身份及按现行路由公式重新计算的来源摘要。缺少校验器的装配也必须拒绝新策略。构建还以注册表中精确冻结的 CLEAN/MAP/AGGREGATE 纯投影重算当前机器候选，拒绝“有效证明＋被替换候选”；自定义纯转换必须经过同一注册表与保存结果摘要校验，NORMALIZE 不能冒充该投影。未配置新政策的流程不增加此约束。校验针对原始机器来源，授权人工编辑仍经过当前 Schema、正式业务校验、并发控制及幂等采纳，不要求编辑后的业务 JSON 等于原始 OCR 文本。后置修复选择哪个成功根/修复结果，仍由其独立证明负责。

## 配置、证据与作用域

运行时能力档由服务器按来源 App 注册，详见[OCR 路由](../ocr/runtime-routing.md)。文件解析只接受 `{code,version}`，不接受厂家地址、Header、密钥或任意 options。

首次识别前，将服务器冻结配置存为 `EVIDENCE`、kind=`OCR_EXECUTION_PROFILE`；后续校验正文摘要、真实 SYSTEM 来源、同请求/App/租户及当前注册状态。并行单元/来源使用包含阶段回执、单元或真实源页的独立存储标识，最终幂等键为固定长度哈希；同请求内多个同摘要快照可复用，冲突快照拒绝。注册内容变化、禁用或缺失时拒绝续跑，不按新配置漂移。受限单元的 `artifacts()` 仍只含选定输入；只读 `sourceEvidenceArtifacts()` 提供同请求不可变来源元数据，不能扩大识别输入集合。

OCR 配置快照、策略子尝试、后置修复来源及内容失败事实四份增量只扩展既有技术过程表；不改历史基线、不新增表或物理外键，完整清单见[数据库初始化](../../scope/database-initialization.md)。请求发起人、实际 SYSTEM 空 ID 和独立执行引用沿用原约束，银行规则、人工纠正含义、业务关联和最终落库由独立业务模块持有。

## Flow 抽取与原生事实

`flow.extract@1` 在真实 ROOT/REPAIR 执行单元内运行；按页 FOREACH 使用共享并发预算，SWITCH 冻结类型化条件选择，FALLBACK 仅消费允许的内容失败或质量拒绝。原生 `document.native-extract`、OCR、版面与 AI Tool 分别保留所属结果、产物及来源证明，调用返回但本地接受丢失时读取原事实，不重发已知或 UNKNOWN 调用。原生单元输出必须经有效 AGGREGATE 才成为业务候选。

同页多 Tool、重试、修复轮次和 Golden 两侧具有独立调用身份。显式裁片可作为识别来源，实际像素、SHA、父媒体与坐标帧由服务端验证；远端响应不能自行声明可信几何。精确目标发布与远程 Tool-v1 协议见[Stage Tool Flow](stage-tool-flow.md)。
