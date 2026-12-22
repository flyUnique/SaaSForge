# 文件解析 Stage 内工具流程编排设计

版本：proposal-v2

日期：2026-10-30（Asia/Shanghai）

状态：用户已于 2026-10-30 批准 proposal-v2；进入实施计划阶段，尚未实现，不改变现行运行契约

范围：文件解析 Stage 内的工具配置、条件分支、按页/组并行、失败备用、持久恢复、来源证明、Golden 调试及平台配置界面

源码核对基点：本地 master 的 74ae418f（fix(file-parsing): harden recovery and artifact cleanup）

## 1. 需求与设计结论

用户已选择：在 Stage 内通过配置编排 Tool，同时支持条件分支、按页并行和失败备用，先提交完整设计方案。2026-10-30 补充要求：支持 eval，复用已封装的表达式引擎，并通过明确类型支持扩展。

本方案建议保留现有 Stage 骨架，在每个 Stage 的处理边界内引入版本化 Tool Flow。配置描述调用关系、输入绑定、条件、并行和备用；Tool 代码实现具体算法或调用所属能力。Stage 继续负责不可省略的准入和最终验收。

例如，同一个 EXTRACT Stage 可配置为：按页并行，每页检查原生文本，符合条件时使用原生提取，否则 OCR；明确内容失败或质量不合格时使用 AI 备用；最后按原页顺序收集结果。改变这条调用关系只需发布新 Profile 版本；增加一种新算法仍需注册对应 Tool 实现。

本方案的结构化流程表达、节点种类、表结构和限额最初由设计提出；用户已在确认类型化 EVAL 修订后批准 proposal-v2。后续实现以本文与[实施计划](../plans/2026-10-30-file-parsing-stage-tool-flow.md)为依据。

成功标准：

1. 已登记能力可以在允许的 Stage 内增删、排序、分支、并行和配置备用，无须为每种组合新增 Processor。
2. 执行图、每页实例、分支依据、失败前缀、原生 OCR/AI 调用和输出来源均可追溯。
3. 重启和重试复用已核验的成功事实，只继续合法未完成项；结果未知的外部调用不重发、不切备用。
4. 配置不能绕过 App/租户、文件绑定、来源几何、质量、业务校验、审核和采纳。
5. Golden 与生产共用编译及执行语义；Golden 继续使用独立来源、调用和输出事实。

本次只形成设计文档。产品代码、migration、部署、历史配置改写和外部调用不在本次执行范围。

## 2. 当前实现与复用依据

| 当前部件 | 已有行为 | 本方案如何使用 |
| --- | --- | --- |
| FileParsePipelineOrchestrator | 按冻结 Profile 的 stageConfig 执行，合并输出，保存 receipt，处理恢复 | 保留为阶段总编排入口，增加对未完成 Tool Flow 的恢复 |
| FileParseStageProcessor / ProcessorRegistry | 按精确 code/version/target 选择一个 Stage 处理器 | 增加各 Stage 的 Flow Host Processor，继续使用原选择契约 |
| FileParseProcessorContext | 可信作用域、safeInputs、safeParameters、workspace 与受围栏保护的 writer | 拆分为最小 Tool 输入与受控执行端口，不将完整上下文交给所有 Tool |
| FileParsePreprocessRecipe / PreprocessService | 有序 operation、精确实现、冻结计划、逐页恢复与制品发布 | 提取为可复用的原子预处理 Tool，保留原生单元与来源账本 |
| DocumentStrategyExtractProcessor | 冻结策略前缀、质量判断、类型化内容失败和备用证明 | 作为新 FALLBACK 语义的依据；原策略仍保持原事实 |
| FileParseUnitExecutionService | PAGE/GROUP 根单元、租约、generation、attempt、成功复用 | routed EXTRACT 的目标 Flow 继续归属真实 ROOT 单元 |
| ProjectionTransformRegistry | CLEAN/MAP/AGGREGATE 的纯转换与重放证明 | 纯转换 Tool 必须接入该注册表及证明，不另造转换执行器 |
| FileParseResourceAdmission | APP/GLOBAL 配额、等待恢复、正式 OCR 未知调用保护 | Tool 调用复用原配额，扩展稳定调用身份，等待不消耗失败预算 |
| Golden / diagnostics | 独立 Case/Run、调用事实、File staging、pin、时间线 | 增加流程计划和节点视图，保持生产与调试所有权分离 |
| expression-core / expression-aviator | ExpressionCompiler、ExpressionEvaluator、发布计划、上下文 Schema 和有界执行；核心结果枚举含 BOOLEAN/NUMBER/STRING，当前 AVIATOR/1/SAFE_V1 Provider 只实现 BOOLEAN | 直接复用编译/求值端口，通过显式 EVAL 和结果类型接入；其他类型按 Provider 契约扩展 |

当前代码定位：

- [阶段编排器](../../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/application/pipeline/FileParsePipelineOrchestrator.java)。
- [阶段处理器端口](../../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/port/FileParseStageProcessor.java)与[阶段定义](../../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/core/profile/FileParseProfileDefinition.java)。
- [预处理执行](../../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/application/preprocess/FileParsePreprocessService.java)与[抽取策略执行](../../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/capability/DocumentStrategyExtractProcessor.java)。
- [真实单元执行器](../../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/application/flow/RegisteredFileParseUnitExecutor.java)。
- [表达式编译端口](../../../backend/saasforge-modules/expression/core/src/main/java/io/saasforge/expression/port/ExpressionCompiler.java)、[求值端口](../../../backend/saasforge-modules/expression/core/src/main/java/io/saasforge/expression/port/ExpressionEvaluator.java)、[发布计划](../../../backend/saasforge-modules/expression/core/src/main/java/io/saasforge/expression/model/PublishedExpressionPlan.java)和[当前 Aviator Provider](../../../backend/saasforge-modules/expression/aviator/src/main/java/io/saasforge/expression/aviator/provider/AviatorSafeV1Provider.java)。
- [现行解析契约](../../foundation/file-parsing/implementation-contract.md)、[预处理恢复](../../foundation/file-parsing/preprocessing-recovery.md)、[质量修复](../../foundation/file-parsing/post-quality-repair.md)、[Golden 契约](../../foundation/file-parsing/golden-debug.md)。

现有代码没有通用 Stage Tool Flow。文中新增类型、状态、表和 API 均为拟议能力。

## 3. 方案比较与范围

| 方案 | 能力与代价 | 结论 |
| --- | --- | --- |
| 顺序工具链 | 能配置顺序和参数，运行模型简单，不能完整表达条件、并行和备用 | 用户未选择 |
| Stage 内受控流程，编译成有界执行图 | 能覆盖所需控制流，并与文件来源、执行单元和纯转换证明整合；需要编译器和节点持久化 | 本方案 |
| 直接使用通用 Workflow / Agent 工具运行时 | 现有图能力较丰富，但其审批、Token/Signal、会话和业务生命周期不能代替解析 receipt、逐页来源和转换证明；跨模块接入仍需大量专用桥接 | 不采用为解析事实源 |

采用结构化节点描述执行图，不开放任意 next 跳转、循环、递归和运行时修改图。数据计算与条件支持显式类型的 EVAL，统一调用已封装的表达式引擎；图执行与表达式语言分别版本化。画布可以呈现为图，持久配置使用同一结构化语法。复用 X6、Schema、JSON 和表达式能力；不复制 Workflow/Agent 的业务运行模型，也不为每个 Tool 创建 Workflow 实例。

设计包含现有全部 Stage 的接入规则。预处理、抽取和数据加工可以深度编排；输入、路由、业务校验和候选构建仍具有框架必需动作。所谓“Stage 内可配置”不意味着框架的权限、状态和来源约束也能删除。

不包含：模型自主规划工具、任意 HTTP/MCP 工具导入、行业业务入库、自动审核采纳、跨 Stage 任意跳转、跨 App 数据交换、全新通用编排产品。

## 4. 总体架构与责任

~~~mermaid
flowchart TD
    A[Profile 草稿 / 阶段工具流程] --> B[纯配置编译与准入]
    B --> C[发布版本 / 冻结工具与规则依赖]
    C --> D[PipelineOrchestrator]
    D --> E[Stage 准入与输入快照]
    E --> F[Flow Host / 持久执行图]
    F --> G[条件 / 并行 / 遍历 / 备用]
    G --> H[原子 Tool / 所属能力端口]
    H --> I[原生预处理 / OCR / AI / 纯转换事实]
    I --> J[节点结果接受与来源证明]
    J --> F
    F --> K[Stage 最终验收]
    K --> L[成功 receipt / 下一 Stage]
~~~

主要职责：

- FlowCompiler：只读取定义、Schema 与注册描述符，通过 ExpressionCompiler 统一编译 EVAL，生成有界计划及诊断，不创建虚假请求、不调用外部能力。
- ToolRegistry：注册可信实现及精确版本，声明 Stage、输入输出、效果和支持的错误类别。
- FlowExecutionService：拥有图状态、节点激活、实例展开和结果接受事务。
- ToolExecutor：调用所属能力端口；不直接修改请求、候选、审核或业务表。
- StageContract：拥有阶段前置校验、输出契约、必需动作与最终验收，配置不能替换它。
- FlowProofVerifier：从真实执行与原生来源重建证明；纯计算可复算，外部调用只核验已保存事实。
- AsyncJob：继续拥有任务投递、到期、重试、执行通道和恢复，不把图事实塞入 steps_payload。

## 5. 配置归属、发布与阶段入口

### 5.1 配置只归属 Profile 版本

Tool Flow 是现有 APP scope Profile 版本正文的一部分，不新增独立“流程配置版本表”或第二套内容历史。复用原生草稿、校验、发布、安装、撤销、元数据查看与缓存契约。

StageDefinition 保留 stageCode、processorCode、processorVersion、routePolicyCode、weight、skipped、safeParameters。为选用 Flow Host 的 Stage 增加服务器生成的 frozenFlow 绑定；普通 Processor 不携带该绑定。

- 配置 flow 使用 safeParameters.flow，语法版本为 file-parse-tool-flow/v1。
- Flow Host 按 Stage 分别注册，例如 flow.preprocess@1、flow.extract@1、flow.clean@1，描述符指向对应 StageContract。
- Flow Host 的执行位置固定 IN_PROCESS，routePolicyCode 必须解析到该位置；单个 Tool 是否访问 OCR/AI、Managed Function 或 Sandbox 由 Tool 的明确执行契约决定。
- 不能把整个 Flow 静默交给一个远程 Stage 执行，也不能把未知 target 回退本地。
- 新 Flow 的服务器绑定包含语法版本、编译器版本/实现清单、图摘要、StageContract 身份、工具闭包、参数/Schema 摘要、全部 PublishedExpressionPlan 及表达式类型、预算和可重放等级。
- 草稿可保存结构合法但语义未通过的内容；发布必须完成全部校验。前端未完成的表单行留在表单状态，不伪造成可执行节点。

普通 Processor 和 Flow Host 是两个显式的有效实现选项。已发布的普通 Profile 不改写、不自动升级；不通过缺字段推断 Flow、不补默认工具、不建立旧调用方适配器。

### 5.2 冻结和当前权限分开

发布时校验所有可能分支中的依赖，包括备用工具。受理时固定精确 Profile 与依赖正文；进入节点前重新校验当前权限、撤销状态和服务端资源可用性。冻结正文不能充当永久授权。

依赖的 code/version/digest 发生漂移时稳定拒绝；不能改用 latest。逻辑 OCR/AI 能力档只接受受治理的精确引用，实际目标在派发前解析并保存原生绑定，恢复继续使用同次已持久的绑定，不再次分流。

安装到另一环境时，逻辑定义与环境绑定分别处理：按目标注册表和精确依赖重新验证并计算 frozenFlow，不照搬源环境的执行 ID、凭据、地址或实现证明。

## 6. 六种节点与控制流语义

| 节点 | 必需字段 | 输出与完成条件 |
| --- | --- | --- |
| TOOL | id、tool(code/version)、inputs、parameters、retry | 原子能力返回的类型化输出；所属结果成功接受后完成 |
| SEQUENCE | id、steps、yield | 按数组顺序执行；全部必要子节点成功，输出 yield |
| SWITCH | id、cases、default | 按互斥条件选一个分支；输出选中分支的结果 |
| PARALLEL | id、branches、join=ALL | 同时运行具名独立分支，输出按分支 code 命名的对象 |
| FOREACH | id、items、parallelism、failurePolicy、body | 冻结集合后逐项执行；输出稳定顺序的 ItemResult 集合 |
| FALLBACK | id、attempts、continueOn | 逐个尝试；首个通过明确验收规则的结果成为输出 |

所有静态节点 ID 在整张 Flow 内唯一，格式为小写字母开头的字母、数字、点、下划线、连字符，最长 64 字符。持久身份使用完整结构路径；移动/重命名节点会改变新定义摘要，不改变既有运行。FOREACH 的多次实例化不要求修改其静态子节点 ID。

### 6.1 SEQUENCE 与数据依赖

后一个节点只会在前一个必要节点完成后激活。yield 必须显式引用可用结果或构造符合声明类型的常量对象。不自动把所有输出 putAll 到共享上下文。

编译器检查引用只能来自 Stage 输入、当前遍历项、合法祖先输入和当前路径上确定完成的前序节点；禁止前向引用、兄弟并行分支内部引用和跨分支读取未选择结果。

### 6.2 SWITCH

条件使用第 7 节的类型化 EVAL，结果必须为 BOOLEAN。每个 case 有稳定 code、when、body；default 必须显式存在。需要拒绝时，其 body 使用受注册表约束的 flow.reject Tool 返回稳定硬错误，不增加隐含的第七种节点。

所有 case 条件在同一冻结输入上求值。恰好一个命中时选中；零命中进入 default；多个命中返回 FLOW_BRANCH_AMBIGUOUS，不依赖列表优先级掩盖重叠。选择依据及输入摘要先持久化，再激活分支。未选分支登记 NOT_SELECTED，不计为失败或待办。

各分支的输出必须符合统一输出 Schema；分支结果只能通过 SWITCH 节点输出交给外层。重启复用已核验决策，不根据当前文件状态重新选分支。

### 6.3 PARALLEL

仅支持 ALL 收敛。分支输入是同一已核验快照的不可变视图；互不写共享变量。结果按分支 code 组织，字段合并必须由后续显式纯工具完成。

一个分支确定失败后停止激活尚未开始的兄弟工作，并请求终止可中止的本地计算。已经派发的外部调用继续保留真实调用事实；存在 UNKNOWN 时整个节点不能被当作可切换备用的已知失败。所有已开始分支的效果得到确认后，才形成完整失败汇总。

不提供 ANY / “谁先成功就用谁”，避免浪费外部调用、非确定选择和未确认的失败前缀。

### 6.4 FOREACH 与按页并行

items 只能绑定 StageContract 提供的 PageManifest/GroupManifest，或可信 Tool 产出的有界、已发表集合。不能用客户端拼接的 artifactId 列表绕过来源授权。

展开前在所属锁内冻结完整 manifest：itemKey、稳定 order、实际来源引用、来源摘要及集合摘要。页号只用于顺序和展示，唯一身份不能只用页号；不同文件第一页必须不同。派生页/区域保留原页与几何来源链。

每项拥有独立 NodeInstance、输入视图、attempt 和输出；聚合顺序固定为 manifest order，与完成顺序无关。重试核验已成功项，保留原事实，仅恢复未完成或允许重试项。

failurePolicy：

- REQUIRE_ALL：默认；任一项最终失败则该遍历失败，不输出冒充完整的集合。
- COLLECT_OUTCOMES：输出每项的 SUCCEEDED/KNOWN_FAILED 及真实结果引用；不能捕获授权、作用域、来源、几何、预算等硬错误，也不能把 UNKNOWN 变成普通失败。仅允许 StageContract 声明支持该类型时配置。

COLLECT_OUTCOMES 不是丢页开关。后续 reducer 必须核对完整原 manifest；某个文档组缺必要页时，该组不能生成 READY 候选。只有现有部分就绪协议允许的完整成功组才能进入 PARTIALLY_READY，失败组保留事实。

PAGE routed ROOT 已经代表一页/裁片时，其目标 Flow 的页集合只有该项；不重新扫描组中其他页面。GROUP ROOT 可以展开其全部冻结页面。外层根并发与内层页并发共用请求并发预算，不能相乘。

`FOREACH.maximumItems` 可显式收紧本节点集合项数，范围为 1–10,000；省略时使用来源契约与全局上限。编译成本及输出集合 Schema 使用来源上限和该值中的较小值。实际集合超出上限时，在冻结 manifest、创建子节点或调用来源读取端口前硬失败，不截断、不忽略任何页。该上限与 `parallelism` 分别控制总工作量和同时执行量，持久化字节与动态节点总预算保持原限制。

### 6.5 FALLBACK

attempts 为 1–4 个有稳定 code 的子流程，每项声明 body 和可选 acceptance。所有项输出同一 Schema。只按声明顺序尝试，首个通过 acceptance 的结果获选，之后项 NOT_SELECTED。

acceptance 复用受限质量规则：必需路径、字段数、文本长度和真实置信度；可以引用登记的纯质量评估实现。无置信度不能补高分；业务拒绝不能降格成质量不足。

可增加 acceptance.expression，使用结果为 BOOLEAN 的 EVAL 表达附加质量谓词，并保存表达式求值证明；它与已有必需质量约束共同生效，不能覆盖硬阻断或将任意异常转换成备用资格。

切换须同时满足：前一项已结束、完整失败/质量依据已提交且回读有效、错误类别被 continueOn 明确允许、没有未解决外部效果、没有硬错误、原作用域和执行围栏仍有效。

质量不合格的技术调用仍保留 SUCCEEDED 原生结果，由独立 QUALITY_REJECTED 决策触发下一项。内容失败保留真实 FAILED 和类型化证据，不能伪造成功结果。普通警告不污染选中结果；已有硬阻断不能通过备用清除。

不接受 catch-all、异常文本匹配、任意错误码列表和“超时就换厂商”。同一项的技术重试与跨项备用分别计数；失败预算不能通过多套嵌套 FALLBACK 重置。

## 7. 输入、上下文和条件表达式

### 7.1 两类上下文

可信执行上下文由应用服务提供，包含 owner、App/租户、真实 request 或 debug RunCase、Stage/ROOT、原始请求人、实际 Job/attempt、generation、deadline 和受控执行端口。用户配置、Tool 普通结果和模型正文不能覆盖这些字段。

业务数据输入只包含节点声明绑定的数据、制品引用、参数和来源证据。PURE Tool 不得到 SecurityContext、Repository、网络、Clock 或 workspaceWriter；其他 Tool 仅得到描述符声明的最小端口。

大文件通过受保护的 File/ArtifactRef 传递，不在上下文复制字节，不把签名 URL、密钥或原文放进 Job payload、普通日志和图摘要。

页输入中的 `nativeTextLength` 仅在原生记录存在实际观测时提供；不存在适用文本时可以明确记录 0，已有文本但缺少度量时保留缺失，由配置使用显式 optional/default 或备用决策。`document.inspect-page` 不把缺失度量解释为 0。整份 PDF 的文本只能通过真实页索引或原生单页事实关联到物理页。

### 7.2 绑定语法

值绑定使用显式 type 的封闭联合，禁止通过普通字符串隐式猜测表达式：

~~~json
{
  "page": {"type":"REFERENCE","from":"ITEM","pointer":"/page"},
  "text": {"type":"REFERENCE","from":"NODE_OUTPUT","node":"inspect","pointer":"/nativeText"},
  "mode": {"type":"CONSTANT","value":"STRICT"}
}
~~~

type 当前允许 REFERENCE、CONSTANT、EVAL，按类型解析所需字段，未知类型拒绝。REFERENCE 的 from 只允许 STAGE_INPUT、ITEM、NODE_OUTPUT；pointer 使用规范 JSON Pointer。ITEM 可额外声明 loop 为某个祖先 FOREACH 的静态 ID，省略时指最近一层，用于嵌套遍历中明确读取原页/当前区域。NODE_OUTPUT 按静态 ID 解析到当前 item 祖先路径对应的唯一实例，不能跨项索引或扫描其他动态实例。只有编译器能证明可达且类型合法的 node 才能被引用。普通 JSON 数据和可信 ArtifactRef 使用不同端口类型，不能从普通对象或 EVAL 结果强转为授权来源。

MISSING、null、空数组和空字符串分别处理。必需绑定缺失直接失败；可选输入必须显式声明 optional 及默认值，默认值也通过 Schema 校验。禁止默认生成 ID、身份、来源、置信度或质量 ACCEPT。

对象组合使用具名端口；同名写入、重叠 JSON pointer 与隐式 last-write-wins 拒绝。精确数值使用既有 canonical JSON/BigDecimal 规则，ID 使用规范正 bigint 字符串。

容器的结果结构固定：SEQUENCE 为 yield 的值；SWITCH/FALLBACK 为选中 body 的值；PARALLEL 为 branchCode 到分支值的对象；FOREACH 为 {collectionDigest,items:[{itemKey,order,outcome,value或errorRef}]}。REQUIRE_ALL 成功时各项 outcome 均为 SUCCEEDED。控制元数据不混入各 Tool 的业务输出。Schema 从精确 Tool 描述符、绑定和容器结构推导；SWITCH/FALLBACK 各路径必须满足同一个经编译确认的结果 Schema，不能仅用无约束 object 逃避类型检查。

### 7.3 EVAL 类型与统一求值

EVAL 固定声明 type、definition、resultType 和 inputs。例如：

~~~json
{
  "type": "EVAL",
  "definition": {
    "providerCode": "AVIATOR",
    "providerContractVersion": "1",
    "dialectVersion": "SAFE_V1",
    "source": "input.nativeTextLength >= 80"
  },
  "resultType": "BOOLEAN",
  "inputs": {
    "nativeTextLength": {
      "type": "REFERENCE",
      "from": "NODE_OUTPUT",
      "node": "inspect",
      "pointer": "/nativeTextLength"
    }
  }
}
~~~

type 区分值的产生方式，resultType 区分求值结果，provider/contract/dialect 区分表达式实现和语言。三者不能互相代替：

| 维度 | 当前契约 | 扩展规则 |
| --- | --- | --- |
| 值绑定类型 | REFERENCE / CONSTANT / EVAL | 新类型有独立解析器、Schema 和编译/执行适配，不按字符串猜测 |
| 结果类型 | 复用 ExpectedResultType：BOOLEAN / NUMBER / STRING | Provider 必须实际支持；NUMBER 使用 BigDecimal，拒绝隐式真值/字符串强转 |
| 引擎身份 | providerCode + providerContractVersion + dialectVersion | 从真实 Expression Provider 注册表选择并固定，不能回退 latest 或另一引擎 |

SWITCH.when、附加质量判断只接受 BOOLEAN；Tool 输入 EVAL 的 resultType 必须与目标端口相同。EVAL.inputs 只允许 REFERENCE/CONSTANT，不递归内嵌 EVAL；复合计算写在同一表达式或引用前序 expression.eval 结果，避免隐式求值顺序。需要把表达式作为独立可观察步骤时，使用 PURE Tool expression.eval@1，复用相同 EVAL 模型和执行适配；控制节点仍是原六种，不单独新增一套 EVAL 运行引擎。

当前 AVIATOR/1/SAFE_V1 只保证 BOOLEAN 编译及返回；核心枚举含 NUMBER/STRING 不表示该 Provider 已支持这些结果。类型选择器与发布校验按 Provider 的真实支持信息开放。需要 NUMBER/STRING 或更多函数时，在 expression 模块扩展相应 Provider/方言的类型检查、执行和声明，发布新的精确契约；不能原地扩大已冻结 SAFE_V1 计划的语义。本方案保留并定义该扩展路径，不把未实现类型标为当前可执行。

图中不再单独实现一套条件 AST/解释器。结构化条件编辑器可以生成选定方言的表达式 source，但保存及执行的权威是 EVAL 定义和共享表达式计划。运算符、函数与缺失/null 语义沿选定 Provider 的真实契约；当前 SAFE_V1 的 include/contains/exists 等已有函数可以使用，不再一概禁止函数调用。

### 7.4 编译、上下文、冻结与表达式扩展

发布/预览从已声明 inputs 的端口 Schema 生成 ExpressionContextSchema，包括实际字段类型、required/nullable、列表元素类型和数据分类。运行时把这些绑定值放入 input 根，不将整个 workspace、原文、SecurityContext 或可变服务对象交给引擎。不把普通 JSON 对象、变量名或求值结果当作文件授权凭证。

共享 Provider 的变量根和安全策略照其声明整体使用；例如 SAFE_V1 的策略声明包含 input/workflow/variables/evaluation，解析适配只提供真实需要且有 Schema 的 input 和不可变 evaluation 元数据，不伪造 workflow 实例，也不自行删改 Provider 要求完整匹配的 policy。可信 owner/执行身份通过应用端口另外传递，不能被表达式变量覆盖。

作者表达式只选择明确支持 UNTRUSTED_AUTHOR、纯净确定且具备有界同步执行的 Provider profile。新增函数也必须声明相同性质；网络、状态修改、时间或随机相关能力作为有独立执行事实的 Tool 接入，不能藏在 EVAL 中破坏恢复与重放。配置不能选择 TRUSTED_PLATFORM 提升执行权。

草稿预览调用 compileForValidation，身份来自真实 App/租户和草稿摘要，不创建假 request/Job；发布调用 compile，并把 PublishedExpressionPlan 保存进 frozenFlow.expressions。表达式身份使用独立 resourceNamespace=file-parse-profile、真实 Profile 版本、静态 nodePath 和 expressionSlot；Debug 草稿使用真实 owner 下的冻结内容身份及 side/root/slot，避免不同表达式互相命中缓存。

运行调用 ExpressionEvaluator.evaluate(plan, request)，沿用共享计划缓存、rehydrate、上下文清洗和有界 executor；不直接调用 JavaScript eval 或 AviatorEvaluator，不另建表达式线程池。有效函数和扩展能力由服务器注册的 Provider 提供，配置不能提交 Java 类、反射方法或实例 Bean。

冻结依赖包括原生计划的 source/contextSchema/policy/functionRegistry 摘要、结果类型、engineArtifactVersion/securityProfileVersion，以及 Provider 实际实现清单；图输入绑定摘要也进入闭包。扩展函数/结果能力需要在 expression 描述符或对应统一能力声明中显式登记，包含支持类型、函数签名和实现清单摘要；当前描述符若缺这些能力信息，应在所属模块补齐，不由 file-parsing 硬编码或推断支持。现有函数名字摘要不冒充扩展函数的实现/签名摘要。

每次求值保存 ExpressionEvaluationReceipt 及 Flow 自己的绑定输入/结果摘要，关联当前节点、表达式槽位和已冻结计划。内联 EVAL 在 file_parse_flow_decision 中登记 EXPRESSION_EVAL，独立 expression.eval Tool 沿原 node attempt 保存；不新增表达式结果事实源。表达式正文和输入值只在当前授权的配置/技术正文中展示，普通日志只记录摘要与机器码。

EXPRESSION_EVAL 的 decision_slot 包含 expressionPath、绑定输入摘要，以及实际 Tool attempt 或控制节点 activation 身份；不能只用静态表达式槽位，否则同一节点的合法重试会撞唯一键。相同求值身份的重复接受核对计划/输入/结果摘要并复用原回执，不覆盖旧记录；SWITCH 决策和该次表达式结果引用与分支激活同事务提交。纯质量重放的回执随该轮 ProjectionFlowProof 保存，不向原持久节点伪造 EXPRESSION_EVAL attempt。

BOOLEAN/NUMBER/STRING 的结果在运行再次校验；未声明类型、缺字段、类型错误、表达式超时、Provider 不可用或计划漂移均为明确错误，不能默认 false、忽略分支或触发内容失败备用。纯转换重放和 Golden 通过同一个编译计划/求值器复算；耗时等非语义指标不进入结果摘要。

表达式预算沿共享 ExpressionHardLimits，不新增放宽开关：当前代码硬上限为 source 4 KiB、512 tokens/AST 节点、AST 深度 32、上下文 64 KiB/深度 16、集合项 512、字符串 8 KiB、Aviator 50 ms、evaluation 100 ms、compile 200 ms。节点/请求可进一步收紧；同一 request/Debug Run 最多 100000 次求值，技术重试和纯质量重放都计入。更长算法由注册 Tool 承担。

## 8. Tool 契约与注册

拟新增 FileParseTool、FileParseToolDescriptor、FileParseToolRegistry、FileParseToolInput/Result 等类型，放在 file-parsing 的 core / port / adapter 对应层。Tool 是文件解析领域的原子能力，不等同于 Agent Capability。

描述符至少包含：

| 字段 | 契约 |
| --- | --- |
| code / version / implementationDigest | 精确实现身份；摘要覆盖实际执行代码、算法依赖及影响行为的部署配置 |
| allowedStages / supportedTargets | 可用阶段及真实已装配执行目标 |
| inputSchema / parameterSchema / outputSchema | 具名输入、参数与输出；拒绝外部 Schema 引用和未知协议字段 |
| effectClass | PURE、LOCAL_ARTIFACT、EXTERNAL_CALL、READ_ONLY_BUSINESS |
| resourceRequirements | CPU/像素/字节、外部资源池等真实需求，来自服务器注册 |
| supportedContentFailures | 实现明确可证明的内容失败原因，不是任意 exceptionCode |
| retryContract | 哪类已知失败可重试、是否具有查询/原生幂等契约 |
| replayContract | PURE_RECOMPUTE、NATIVE_FACT_VERIFY 或不可用模式 |
| outputRoles / provenanceContract | 可发表角色、来源关联和几何要求 |
| debugSupport | RULE_REPLAY / PARSE_COMPARE 的真实支持情况 |

重复 code/version 启动失败；发布时任何可达分支依赖缺失都拒绝。未配置外部连接不伪造默认实现，不增加 file-parsing.enabled 之类模块总开关。

实施裁定：默认 `document.ai-extract` 的 `executionProfile.code/version` 引用确切的 App 级 `AiUseCase` 及其 `versionNo`，服务端同时冻结其当前活动的 App 提示词模板、实际模型目录版本、Provider/SDK 和资源策略。发布使用独立 App 作用域查询，不隐式选择租户覆盖、latest 或属性默认模型；原生目标引用保留实际模型 code/version。默认原子单页请求向已封装的提示词渲染器提供 `page` 和 `outputSchema` 两个变量，响应 Schema 来自真实目标 Profile；图片先冻结为实际 Artifact 的语义身份，按现有传输策略在当前执行权下生成 URL 或内联内容。供应商调用前复核用例、模板和模型的全部冻结绑定。

实施裁定：生产 `region.crop@1` 使用已授权的规范 `PREPROCESS_PAGE` 来源，以及显式 `rectangle`（归一化 x/y/width/height）和技术 `regionCode` 参数。服务端按实际页尺寸生成既有 `FileParseRegionGeometry`，规范源页本身作为该裁切的 root/source，来源关系继续指向真实页制品；不从配置声明生产 regionId。Golden 保留独立的冻结 Debug 几何输入，不借用生产身份。动态检测区域需要真实注册的来源，不能由任意 JSON 冒充。

首批能力从现有端口和算法拆分：PDF 检查/原生文本/渲染、图像归一/增强/裁切、ZIP 成员、原生内容读取、OCR、OCR 版面字段提取、AI 结构化提取、候选收集及注册的纯转换。具体 Tool 编码以实施时登记的目录为准，下面示例编码为拟议名称。

先把现有不可再分的可信能力包装成原子 Tool，再逐步拆开混合职责；不能将整个带有隐藏策略循环的 Processor 包装成一个“原子 Tool”，同时在外层再执行一套备用。

## 9. Stage 接入与不可删除的验收

| Stage | 可配置内容 | 框架保留的动作 |
| --- | --- | --- |
| INPUT_VALIDATE | 检查器、质量检查、内容探测的组合 | 真实 File/绑定/格式/预算与当前授权校验 |
| PREPROCESS | 解包、拆页、渲染、增强、区域检测与裁切流程 | 原始来源、派生 InputItem、几何、制品原子发表和完整分组准入 |
| INITIALIZE | 轻量特征、初始化材料组合 | 在真实工作区中创建/确认合法分组与 Checkpoint |
| PREPARSE | 原生/OCR/AI 探测、条件选择与特征归并 | 特征类型、可信来源和只读范围 |
| ROUTE | 生成和组合路由特征 | 同 App 发布目标、规则歧义/置信度、精确 Profile/Handler/ROOT 绑定 |
| EXTRACT | 原生、OCR、版面、AI 的分支、页并行和备用 | 冻结来源、ROOT 归属、真实调用和结果证明 |
| CLEAN / MAP / AGGREGATE | 只允许可信纯转换和纯控制节点 | 原始问题保留、字段来源、变换轨迹、确定重放与同组边界 |
| NORMALIZE | 声明允许的整体处理能力 | receipt 输入输出链和来源校验；不能冒充纯投影 |
| BUSINESS_MATCH | 只读辅助材料与匹配准备 | 现有只读质量评估、受控修复轮次、最终正式 match |
| BUSINESS_VALIDATE | 只读校验材料准备与通用检查 | 当前 Handler 权限、正式业务校验和输出 Schema |
| BUILD_CANDIDATE | 候选展示材料及安全摘要组装 | 完整来源/质量证明、真实身份、幂等候选写入与完成事件 Outbox |

实施裁定：初次 CLEAN/MAP/AGGREGATE/NORMALIZE 按真实文档组使用独立的持久 Stage 槽位，仍属于同一 request 和权威 Stage receipt。`StageOwner.projectionGroupId` / `file_parse_flow_run.projection_group_id` 显式引用实际原生组；组的现有 ROOT 目标绑定决定 effectiveStage，单组 `projection` 输入契约保持不变。根 Stage 使用普通 Processor、目标组以 Flow 覆盖时，仍使用根 Stage 的真实回执；当前与历史校验核对根 Profile 的实际 processor code/version，不借用或伪造 flow.* 回执。辅助 Stage 继续使用请求级槽位。各槽位独立冻结输入和程序，但累计预算、Pending 协调、当前执行围栏和留存仍属于原请求。质量重算 PURE_REPLAY 不创建这些槽位或伪造 attempt。代价是追加一份 migration，并由初次 Stage 输出保存、独立核验完整逐组证明集合。

StageContract 的前置/最终动作不在可删除的 Tool 节点列表里。各接入适配器将当前动作拆成“前置 → 可配置工作 → 必需验收”，保证每个必需动作只执行一次，不能先由 Tool 执行再由旧 Processor 重复执行。

Flow Host 的 `safeParameters.flow` 保存图；可选 `safeParameters.contract` 独立保存本阶段必需动作的冻结配置，例如路由规则、分组确认与质量修复策略。服务端按原生契约校验这部分配置，辅助图只能输出 `flowAuxiliary`，不能替换可信候选、来源身份或正式业务判断。预处理收尾只消费最终图值通过冻结输出 Schema 的 `ARTIFACT_REF` 类型显式导出的已发表制品，共用原分组与 Checkpoint 逻辑；原生文本与同来源渲染页同时存在时，文本作为来源证据，不另建物理页分组。 失败备用中被放弃分支的制品仍保留在完整证明与留存依赖中，但不进入本次分组；普通业务 JSON 中形似制品引用的字段没有导出资格。

默认 `flow.preparse` 的 `contract.featureSchema` 声明单组特征的对象 Schema，执行前验证此配置，完成时验证真实已确认组的完整覆盖。图可返回显式 `documentProbes` 对象，或直接返回按原生 `groups` 清单执行的 FOREACH 集合；后一形式核对冻结集合摘要、顺序、实际 `group:<id>` 键及成功结果，由服务端生成 `documentProbes`。仅接受这些特征，不执行旧的整段探测循环，不覆盖候选或来源。供应商探测 Tool 仍须按其允许 Stage 和实际所属执行器单独资格检查。

初次 NORMALIZE 的值通过真实成功 Stage 回执及逐组 Flow 证明读取，初次验证入口单独连接 NORMALIZE 前后的候选视图，核对前一阶段输出与当前输入摘要、来源和保留证据。ROOT 保留实际单元候选视图与来源，不伪造或替换 UnitSnapshot；无 ROOT 时仍以真实组为来源。原子 `candidate.normalize@1` 复用现有算法，仅改变候选值；NORMALIZE 整个阶段继续使用普通回执链，不进入质量修复 PURE_REPLAY。

BUSINESS_MATCH 的正式顺序保持：辅助材料 → assessQuality → 按冻结轮次修复并重算纯投影 → 正式 match。修复仍由原质量协议控制；不以通用循环节点替代。审核采纳只由现有用户操作与 Handler 应用服务推进，不提供 adopt Tool。

### 9.1 routed EXTRACT

根入口仍可使用 document.route / document.routed-extract；目标 Profile 可以明确选择 flow.extract@1。Router、发布校验、RegisteredFileParseUnitExecutor 与来源证明同时认识这个新入口，不把 Flow Host 当作任意具体提取器放进旧 strategy/repair 包装器。

每个真实 ROOT 的初次提取对应独立 UNIT FlowRun。ROOT 的来源、目标 Profile/Handler 不改写；节点实例不占用原 ROOT/STRATEGY/REPAIR kind，不创建假业务组。未路由的 `flow.extract` Stage 沿真实阶段输入和现有组契约，为每个已确认的真实文档组规划一个真正的原生 ROOT，再由相同 UNIT Flow 协议提取并交给现有原生单元汇总器；已有 routed ROOT 计划保持不变。外层 receipt 协调这些 UNIT Flow，不另造单组 STAGE Flow、节点级 ROOT 或业务组；发布 readiness 核验这一实际 UNIT 所属路径。第 9.2 节的 REPAIR 则归属自己的真实修复单元，不与初次 ROOT Flow 共用 owner/槽位。

阶段内按页并发、根单元并发、Tool 内部并发共用一份请求准入。实现必须消除嵌套固定线程池，不能在持有全部外层槽位时等待需要同一槽位的内层工作。

历史 UNIT 来源验真读取实际已发布或已退役版本内的冻结 Stage／修复计划，并独立重载实际 Flow、原生来源和输出证明；不因当前厂商目标、凭据或 Host 暂不可执行而重新编译并拒绝已知原始事实。新发布和新执行继续进行当前精确目标资格校验；历史元数据读取不授予执行权，也不解除原工具实现／来源／输出闭包校验。

### 9.2 纯转换与后置修复

CLEAN/MAP/AGGREGATE 的整张有效 Flow 必须可确定重放；所有 Tool 都来自 ProjectionTransformRegistry 或已登记的纯控制适配器。PURE 标签由服务器实现证明，不能由配置自报。

effectiveStage(root,target,stage) 仍只允许目标覆盖根实际执行的阶段。覆盖时替换整个阶段实现和冻结 Flow，不拼接两份图；根缺失/跳过的阶段不补执行。

FlowProofVerifier 与现有 Strategy/Quality/Projection 证明组合：外部提取核验真实来源，纯图重算最终机器候选，再验证当前业务流程。NORMALIZE 保留自身权威 receipt 边界，不能跨越它假定纯输入等值。

修复定义来源沿用 `PostQualityConfiguration.matchSource(target, root)`：目标 Profile 自带修复策略时绑定其精确版本，否则绑定原请求 Profile 的精确版本；不接受无关第三份 Profile，也不改写真实 ROOT 的目标身份。

REPAIR 需要重新提取时，只允许发布校验确认的有限提取子流程：不得 route、写候选、递归修复或无限备用；执行依然绑定原 ROOT 和真实修复轮次。复用同一编译器/原子 Tool，但保留 REPAIR 原生执行归属与证明。

具体身份固定为：PRODUCTION_UNIT owner_id 指向本轮真实 REPAIR unit，purpose=REPAIR，并保存 original_root_unit_id、repair_round_code 与 repair_source_digest。初次 ROOT 使用 purpose=INITIAL_EXTRACT。两者不能共用 FlowSlot，也不能把 REPAIR 结果改写到原 ROOT。REPAIR 自身具有第 12.3 节的等待监督，原 ROOT 作为不可变来源/父尝试证明，不要求已经成功的原 ROOT 再持有运行租约。

修复 Tool 的逻辑 tool_stage_code 为 EXTRACT，所属 owning_stage_code 和实际 receipt 为 BUSINESS_MATCH；两个角色分别传递，不能伪造 EXTRACT receipt。修复 Flow 完成后先由原质量服务接受本轮 REPAIR，再重算纯投影、评估并进入正式 match。恢复必须复核已冻结的轮次选择，不能重新 assessQuality 决定另一组修复单元。原 PostQualityConfiguration、ExpectedChildPlanner、delegate 校验及质量证明须在同一交付中认识受限 Flow 提取器，不能仅放宽当前具体 EXTRACT 白名单。

修复后的 CLEAN/MAP/AGGREGATE 重算采用受控 PURE_REPLAY 模式，不创建另一套阶段 FlowRun，不覆盖原阶段的不可变 input，也不伪造持久 node attempt。纯重放器读取本轮已核验的提取选择和 effectiveStage，执行同一编译计划/纯控制语义，并生成 ProjectionFlowProof@1：质量轮次、实际 REPAIR/选中 ROOT 结果、各阶段 input/output/trace digest、精确工具依赖以及分支/集合/备用决策。

这份证明随现有 BUSINESS_MATCH 的权威质量输出保存，属于 QualityProof 的纯投影部分；原先 DURABLE_FLOW 的节点执行证明仍解释初次阶段事实。构建/采纳根据当前有效质量选择验证对应 ProjectionFlowProof，不要求修复后的机器候选等于原阶段输出。PURE_REPLAY 只能由质量服务在真实轮次和当前执行围栏下生成，不能由客户端声明来免除原提取执行事实；供应商和制品产生操作均禁止。其计算、轨迹和正文仍计入原预算，编译成本上界还需计入最多两轮质量重算。

## 10. 示例：条件选择、逐页并行和备用

以下为 flow.extract 的拟议 safeParameters.flow 示例，用 YAML 便于阅读；HTTP/数据库使用等价 JSON。所有引用端口、工具与规则都须真实注册。省略的是外围 Profile 元数据，不是运行时必需身份。

~~~yaml
schemaVersion: file-parse-tool-flow/v1
body:
  id: extract
  type: SEQUENCE
  steps:
    - id: pages
      type: FOREACH
      items: {type: REFERENCE, from: STAGE_INPUT, pointer: /pages}
      parallelism: 4
      failurePolicy: REQUIRE_ALL
      body:
        id: recognize
        type: FALLBACK
        continueOn:
          qualityRejected: true
          contentReasons: [FIELD_MISSING, AMBIGUOUS_LAYOUT]
        attempts:
          - code: primary
            acceptance: {minimumTextLength: 80}
            body:
              id: primary_flow
              type: SEQUENCE
              steps:
                - id: inspect
                  type: TOOL
                  tool: {code: document.inspect-page, version: "1"}
                  inputs: {page: {type: REFERENCE, from: ITEM, pointer: /page}}
                  parameters: {}
                  retry: {maxAttempts: 1}
                - id: choose
                  type: SWITCH
                  cases:
                    - code: native
                      when:
                        type: EVAL
                        definition:
                          providerCode: AVIATOR
                          providerContractVersion: "1"
                          dialectVersion: SAFE_V1
                          source: "input.nativeTextLength >= 80"
                        resultType: BOOLEAN
                        inputs:
                          nativeTextLength: {type: REFERENCE, from: NODE_OUTPUT, node: inspect, pointer: /nativeTextLength}
                      body:
                        id: native
                        type: TOOL
                        tool: {code: document.native-extract, version: "1"}
                        inputs: {page: {type: REFERENCE, from: ITEM, pointer: /page}}
                        parameters: {}
                        retry: {maxAttempts: 1}
                  default:
                    code: ocr
                    body:
                      id: ocr
                      type: TOOL
                      tool: {code: document.ocr-extract, version: "1"}
                      inputs: {page: {type: REFERENCE, from: ITEM, pointer: /page}}
                      parameters:
                        executionProfile: {code: text-primary, version: registered-1}
                      retry: {maxAttempts: 2}
              yield: {type: REFERENCE, from: NODE_OUTPUT, node: choose, pointer: ""}
          - code: ai
            acceptance: {minimumTextLength: 80}
            body:
              id: ai
              type: TOOL
              tool: {code: document.ai-extract, version: "1"}
              inputs: {page: {type: REFERENCE, from: ITEM, pointer: /page}}
              parameters:
                executionProfile: {code: multimodal-secondary, version: registered-1}
              retry: {maxAttempts: 2}
    - id: collect
      type: TOOL
      tool: {code: candidate.collect-pages, version: "1"}
      inputs: {pages: {type: REFERENCE, from: NODE_OUTPUT, node: pages, pointer: ""}}
      parameters: {}
      retry: {maxAttempts: 1}
  yield: {type: REFERENCE, from: NODE_OUTPUT, node: collect, pointer: ""}
~~~

示例行为：

- 原生文本长度条件仅决定首选路径，后续 acceptance 仍独立验证其输出。
- 原生或 OCR 输出质量不合格，保存原事实和 QUALITY_REJECTED，再执行本页 AI 备用。
- OCR 临时且明确失败时最多在原项内尝试两次；重试耗尽仍不自动成为内容失败。
- OCR 网络结果未知时阻断这一项及其备用，其他已成功页保持可复用。
- candidate.collect-pages 核对完整 manifest，按原输入/页/区域顺序输出同组结果，不按完成顺序拼接，也不跨目标 Schema 合并。
- FOREACH、SWITCH 和 FALLBACK 未选路径不产生真实外部调用。

## 11. 编译、静态校验与限额

编译分为：有界语法解析 → 节点/引用解析 → Schema 与 Stage 能力检查 → 控制流及效果分析 → 最坏展开成本估算 → 精确依赖冻结 → canonical 计划摘要。

发布必须拒绝：

- 环、递归、重复 ID、悬空引用、不可达或不合法的输出绑定。
- EVAL 类型缺失、引擎/方言不可用、结果类型不受支持、上下文 Schema 不匹配、函数/策略/实现漂移。
- SWITCH 输出类型不一致，FOREACH 无上界，PARALLEL 分支跨读，FALLBACK 无受限继续条件。
- 在纯 Stage 使用外部调用/可变 workspace，或在辅助图中写候选/业务状态。
- 备用捕获不支持的内容原因、授权/Scope/来源/预算硬错误。
- 任何可能分支缺工具、缺精确版本、Schema 非法或不可用执行目标。
- 引用冻结证明和服务器重算不一致，或声明了超过服务器资源/权限边界的配置。

拟议框架硬上限如下；Profile/Tool/服务器策略可以进一步收紧，不能放宽：

| 项目 | 上限或规则 |
| --- | --- |
| 单 Stage 定义 | canonical JSON 256 KiB；静态节点 256 个 |
| 结构深度 | 8；FOREACH 最多嵌套 2 层 |
| EVAL | 共享 ExpressionHardLimits 与固定 Provider 契约，BOOLEAN/NUMBER/STRING 按真实支持开放；全 request/Debug Run 最多 100000 次求值 |
| 单个展开集合 | 10000 项，同时受原 maxPages/ZIP/区域预算约束 |
| 单 owner 一次完整解析 | 动态节点 50000 个，编译按所有可能路径和全部备用估算 |
| FALLBACK | 每块最多 4 项；每个实际识别输入路径最多 4 次策略候选，嵌套不重置 |
| 技术重试 | 每 Tool 最多 3 次，包含首次；资源等待/纯重调度不计真实失败 |
| 请求内并发 | 1–32，默认 4；实际取请求、节点、lane、厂商配额的最小可用值 |
| 节点 JSON 输出 | 256 KiB；大正文存受控 File，输出引用；仍受原 Stage 20 MiB 等更小预算 |
| 图持久正文 | 同一 request 或 Debug Run 全部图的新增节点 payload/决策证据合计 64 MiB，重复保存也计入；不反复复制完整前序上下文 |
| 运行 deadline | 固定为当前合法原生 Job 的执行窗口，子节点只能收紧，自动重试/重调度不延长；人工 retry 见第 16 节 |
| 派生文件、OCR/AI 调用 | 全请求累计计量；失败、重试、备用和已发表无效产物都不能重置预算 |

最坏估算不能用当前样本只有一页掩盖已发布输入策略的最大页数。合法大输入超过新图上限时明确拒绝该图配置或本次受理，不截断输入。现有普通 Processor Profile 不因新增 Flow 限额被自动改写。

## 12. 执行调度与 Stage 恢复

### 12.1 状态推进算法

1. 从真实 owner 和固定 Profile/ROOT 建立 FlowRun，持久冻结计划、输入及依赖。
2. 短事务锁定 owner/FlowRun，验证当前权限与执行代次，展开确定可执行的控制节点。
3. 在同一事务创建 READY Tool 节点及其真实子 AsyncJob；提交后才允许执行。
4. 子 Job 通过 NodeExecutionService claim，保存 attempt、输入/工具摘要、deadline、token，再在事务外执行。
5. 原生调用/制品完成后，短事务重新验证完整围栏，接受节点输出、保存依赖及原子推进下一状态。
6. 父 Pipeline 的下一次调度读取持久事实，推进控制节点及后续工作；全部完成后执行 StageContract 最终验收，保存成功 receipt 和标准阶段输出。

轻量纯控制节点在有界协调 tick 内执行，不为每个判断创建 Job。重型计算和外部 Tool 使用统一 AsyncJob 任务类型 file_parse_flow_node_execute；Handler 只调用所属应用服务。

不新增模块私有线程池、等待扫描器、定时任务定义或唤醒表。延迟、重试和租约超时恢复复用 async-task 的 nextRunAt / RESCHEDULE / 显式超时恢复。

### 12.2 父任务与待完成节点

Flow Host 遇未完成子节点返回类型化 Pending，由编排器保存/复用同一个开放 receipt，并将父 Job RESCHEDULE，保留失败预算；父 Worker 返回后释放执行槽位。

新增 receipt 状态 WAITING_NODES。请求仍为 PROCESSING，在安全摘要中提供 waitReason，不伪造已成功 receipt。重进同一 Stage 时优先恢复开放 Flow，不创建重复 FlowRun/receipt，不重复提升 request generation。

父 Job 以服务器有界协调间隔（默认 2 秒，或更早的已知 nextRunAt）继续；由通用调度保证恢复。子完成后的即时 trigger 只是延迟优化，不是唯一推进保障；不依赖 after-commit 内存回调或终态 Hook 的成功。

同一父 tick 内的多个原生 ROOT 共用捕获的协调截止，不为每个 Flow 重置预算。截止后仍有已冻结但尚未启动的原生 ROOT 时，以 `UNIT_FLOW_FRONTIER` 让出：沿用真实已打开的本代 ROOT Flow 引用作为 receipt 锚点（可为已完成 Flow），保留其真实终态和其余 ROOT 的原生待执行状态；不创建假 Flow/Node、业务组或等待租约。尚无锚点时，至多让一个真实 ROOT 打开 Flow，并将已耗尽的截止传给协调器，不继续执行控制图；下一 tick 仍恢复同一 receipt/generation。

父 Job 在 RESCHEDULE 期间无需 RUNNING，但必须仍为该 owner 的当前有效非终态 Job、generation/deadline 一致；每个子 Job 必须证明自己实际 RUNNING/attempt/token。不能要求父 Worker 一直持锁等待子任务。

协调 Job 的物理 attempt 仅记录哪个 tick 激活了节点，不作为长期子结果接受条件；否则父 Job 下一次 RESCHEDULE/claim 会使全部在途子节点过期。长期接受权使用 owner generation + FlowRun generation + 当前 parent_job_id/执行窗口 + ROOT supervision（如有），子节点另加自己的 Job attempt/token。协调 tick 不改变上述监督身份，显式重试/接管/取消才改变。不能以旧 parent Job attempt 的完整相等比较代替这一协议。

### 12.3 ROOT 单元等待

routed ROOT 增加 WAITING_NODES，保存 FlowRun 及实际监督 generation/attempt。等待不占 Worker 和 CPU/厂商资源槽，不能继续依赖已释放的 ROOT 执行租约。

Repository 提供专门的 suspendForFlow / resumeFlow 协议：监督 attempt 在合法等待中保持不变，协调重进同一 attempt；真正失败重试才增加 attempt 并使旧子接受权失效。子结果接受同时校验所属 ROOT 或 REPAIR 单元处于 RUNNING/WAITING_NODES、监督身份、当前 owner、计划和 deadline。用于新 Flow 的专门监督协议不放宽旧 STRATEGY/REPAIR 同步执行的租约校验。

单位执行返回类型增加明确的 Pending 结果，由 routed-extract / PostQualityService 向所属阶段传播，不能落入现有“结果非 SUCCEEDED 即失败”的分支。正式预处理、OCR/AI 的原生上下文和 File 发表适配器也必须显式接受经过校验的 Flow 子执行来源，不能简单把新子 Job 填入原 pipeline Job 字段。receiptCurrent 等 Mapper 条件仅在该新协议下接受 WAITING_NODES，并仍验证真实阶段、当前 request generation、有效子 Job/监督身份。

### 12.4 资源等待

未取得资源不派发调用，保存节点 WAITING_RESOURCE 和 nextRunAt，并以 RESCHEDULE 续执行。父图保存实际等待原因。若任何预计重试时刻不早于原 deadline，明确结束为到期，不能重置原始请求创建时间或放大期限。

嵌套并行只能通过同一请求并发令牌与现有资源池准入。不允许外层占槽后同步等待内层，以免产生饥饿和死锁。

## 13. 状态、事务和执行围栏

拟议节点状态：

~~~text
PENDING -> READY -> RUNNING -> SUCCEEDED
                       |--> WAITING_RESOURCE -> READY
                       |--> WAITING_RETRY -> READY
                       |--> WAITING_CALLBACK
                       |--> BLOCKED_UNKNOWN
                       |--> FAILED
PENDING/READY/... -> CANCELLED
未选择路径 -> NOT_SELECTED
~~~

FlowRun 具有 RUNNING、WAITING、BLOCKED_UNKNOWN、SUCCEEDED、FAILED、CANCELLED。WAITING 的具体原因来自节点事实，不以单个计数掩盖混合等待。FAILED 是否可重试由完整失败类型和统一资格策略计算。

attempt 是单次执行事实：claim 后记录 RUNNING，随后保存 SUCCEEDED / KNOWN_FAILED / UNKNOWN / CANCELLED_BEFORE_DISPATCH。明确外部返回可以在原生账本细化 UNKNOWN，但已失去接受权的 attempt 不直接变成有效图输出。技术 attempt 与节点的逻辑成功不同。

每次执行前后、发表制品和接受输出时至少验证：

- tenantId、sourceAppId、ownerKind/ownerId、FlowRun/Node 身份。
- 原始请求/Debug RunCase 仍允许执行，当前权限与来源有效。
- 实际父/子 Job、Job attempt、owner generation、Flow generation、node attempt、随机 lease token 和固定 deadline。
- 对 UNIT Flow 额外验证原 ROOT、精确 Profile/Handler、来源计划和监督 attempt。
- 输入摘要、工具/依赖摘要、原生调用引用与输出摘要。

模块内锁序为真实 request/Debug owner → FlowRun → node → attempt；跨 File/OCR/AI 的发表按所属端口锁协议衔接。任何读取成功后再写入的路径都在提交事务重验，不能在长数据库事务中做网络、渲染或文件 IO。

分支决策与分支激活、manifest 与项实例、失败/质量决策与备用激活、节点成功与依赖关联分别在同一个短事务提交。状态要求后续异步执行时，子 Job 也在该事务入库，崩溃不会丢失后续工作。

## 14. 外部调用、重试、备用与 UNKNOWN

Flow 不复制一套供应商效果账本。OCR/AI/Managed Function/Sandbox 的原生执行记录仍是效果事实源；节点 attempt 保存精确原生引用和接受状态。

稳定调用身份包含可信 owner、FlowRun、完整 node instance key、实际 node attempt、调用用途/序号、冻结输入及目标绑定摘要。不能只用 stageCode、页号或整个请求的 OCR 通用键，避免同页不同节点错误复用。

派发前在持久事务中登记原生调用身份和 UNKNOWN，并关联 node attempt，再执行外部 IO。若复用已有原生结果，必须验证其完整 owner、输入、版本、作用域、文件/制品与来源；原生账本只完成返回但节点成功事务失败时，恢复只接受该返回，不再次派发。

| 事实 | 当前节点处理 | 是否切备用 |
| --- | --- | --- |
| 配额不足且未派发 | WAITING_RESOURCE，持久 nextRunAt | 否 |
| 明确返回的临时失败 | 同一项内按上限退避重试，新增真实 attempt | 否；耗尽后仍为技术失败 |
| 明确未派发的本地瞬时失败 | 允许原项重试 | 否 |
| 技术成功但质量未通过 | 保存成功输出及 QUALITY_REJECTED | 仅显式允许时 |
| 完整、可信的类型化内容失败 | 保存失败证据/摘要及失败前缀 | 仅匹配 continueOn 时 |
| 权限、Scope、来源、几何、预算、非法配置、摘要漂移 | 硬失败 | 否 |
| 超时、断线、进程崩溃且不能确认远端结果 | BLOCKED_UNKNOWN，保留原生事实 | 否，也不重发 |
| 取消后晚返回 | 原生账本可记录实际结果，图不接受为新输出 | 否 |

UNKNOWN 不因配额 lease 过期、Job 超时、新 generation、取消或用户重试而消失。跨 attempt 的资格检查必须查询仍未解决的原生调用。已有 hasUnknownCalls 与 Golden 调用资格共同扩展到 Flow 原生依赖，列表按钮与操作入口共用资格契约。

只有所属原生能力能以可信回调、查询或已保存的明确返回细化效果。没有查询/幂等保证的能力保持阻断，不提供“强制当失败”或任意成功回写 API。原生确认后，恢复服务仍需重新授权并建立合法接受尝试；旧 worker token 不能直接提交。

若远程节点支持异步完成，新增 file-parse-tool/v1 专用 envelope，绑定真实 flow/node/attempt/native execution、输入摘要及预留 File 输出槽。旧 file-parse-stage/v3 仍只处理原 Stage。远程结果必须经认证、作用域与围栏校验，并由本地应用服务接受，不能直接写图或候选表。未实现完整协议的 target 不进入可用目录。

## 15. 持久化模型与审计声明

不改写历史 migration；实施时追加 Asia/Shanghai 秒级命名的 Flyway。所有逻辑引用无物理外键，使用主键、唯一性、CHECK、NOT NULL、索引及应用事务维护一致性。

建议新增六张表，配置仍在 Profile 版本，不另建配置主表：

| 表 | 结构化核心字段 | 审计类型与来源 |
| --- | --- | --- |
| file_parse_flow_run | tenant/sourceApp、owner_kind/id、production_request_id/unit_id/original_root_unit_id 或 debug_run_id/run_case_id、owning/tool_stage_code、purpose/repair_round_code、debug_side/root_code、flow_slot、definition_kind/profile_version_id/debug_snapshot_ref、plan/input_digest、plan_snapshot、state/generation、parent_job_id/active_receipt_id、execution_window_no/deadline、expression_evaluation_count、version_no | 技术过程；真实 requested_by 与实际执行引用分开 |
| file_parse_flow_node | flow_run_id、node_path、instance_key、parent_node_id、item_key/order、kind、state、current_attempt、accepted_attempt_id/reuse_decision_id、result_digest、next_run_at、version_no | 技术过程；继承真实 FlowRun 来源，实际推进有 execution_ref |
| file_parse_flow_attempt | node_id、attempt_no、owner/flow_generation、实际 job/attempt/receipt、ROOT supervision、lease/token/deadline、input/tool_digest、outcome、native_ref、output_payload/ref/digest、error_type/code、execution_ref、开始/完成时间 | 技术尝试；实际 SYSTEM 无注册主体时 ID 为空，不以 Job ID 冒充 actor |
| file_parse_flow_decision | flow_run/node/attempt、flow_generation、decision_type/slot、输入/规则摘要、selected_code、质量/失败/manifest 摘要、原始结果/复用依据引用、occurred_at、execution_ref | 不可变技术决策；追加发生事实，不伪造修改人 |
| file_parse_flow_item | foreach_node_id、item_key、stable_order、source_kind/id/digest、collection_digest、execution_ref | 不可变展开明细；归属冻结 manifest，不独立维护 |
| file_parse_flow_dependency | flow_run/attempt、reference_kind、真实 reference_id、角色、内容摘要、绑定发生时间/来源 | 不可变技术关联；原生对象与 File 仍保留自身绑定/解绑动作 |

所有表显式非空 tenant_id/source_app_id，内部主键 Long/bigint/ASSIGN_ID。owner_kind 仅允许 PRODUCTION_STAGE、PRODUCTION_UNIT、DEBUG_CASE，通过 CHECK 明确各引用组合：

- PRODUCTION_STAGE：owner_id 为真实 request，具有实际 stage receipt，不要求业务 group 存在。
- PRODUCTION_UNIT：owner_id 为真实 ROOT 或 REPAIR execution_unit；unit_id 与 owner_id 相同。ROOT 的 purpose 为 INITIAL_EXTRACT，REPAIR 必须具有 original_root_unit_id、真实 round/source 证明及 owning_stage=BUSINESS_MATCH；均关联真实 request/receipt/目标 Profile。
- DEBUG_CASE：owner_id 为真实 debug_run_case，关联实际 debug Run/Job、BASELINE/CANDIDATE side、技术计划 rootCode 和 side plan digest；production_request_id/unit_id/receipt 必须为空。被读取的生产来源 ID 只出现在受授权 dependency/source 引用，不冒充运行 owner。

definition_kind 为 PUBLISHED_PROFILE 时要求真实 profile_version_id；为 DEBUG_SNAPSHOT 时要求当前 Run 冻结的 side/target 定义引用及摘要，profile_version_id 可空。不能给未发布草稿伪造版本 ID。CHECK 拒绝不符合 owner/definition_kind 的空值组合。

技术过程表需要的真实请求人从锁定 request 或 Debug Run 复制，允许的 SYS_USER/CUSTOMER/SYSTEM 子集与原 owner 契约一致；SYSTEM 无注册身份使用空主体 ID 和非空真实执行来源。不可变子事实以非空真实父过程关联及 execution_ref 证明来源，不能补造创建/修改人。

run 的首次计划与输入不可变；parent_job/active_receipt、generation 和执行窗口是当前协调事实。plan_snapshot 只保存本次解析的绑定材料，完整静态语法和编译依赖通过精确 Profile 或 Debug 冻结定义读取，不为每页复制整张图。attempt 永久保留其原 job/receipt/generation/deadline；成功复用不能把历史 attempt 改成当前代次。decision/item/dependency 在 owner 留存删除之外禁止普通 UPDATE/DELETE。

JSONB 仅承载冻结配置快照、Schema 受限的输入/输出 payload 和决策证据；节点状态、父子、顺序、重试时刻、原生引用和关键摘要有明确字段，不能用一列 JSON 替代运行结构。

唯一约束与索引至少包括：

- run：(tenant_id, source_app_id, owner_kind, owner_id, owning_stage_code, flow_slot) 唯一；不包含 generation，以阻止重试建立第二条逻辑运行。
- node：(tenant_id, source_app_id, flow_run_id, instance_key) 唯一，并存完整路径防摘要碰撞。
- attempt：(tenant_id, source_app_id, node_id, attempt_no) 唯一，原生调用关联有明确唯一用途。
- item：同 foreach 节点的 item_key 与 stable_order 各自唯一。
- decision：(node_id, flow_generation, decision_type, decision_slot) 唯一；FALLBACK 的逐项前缀/验收、REUSE 与窗口接管分别使用明确 slot。复用原分支决策不能变成重新选择。
- dependency：同 attempt/用途/原生引用唯一；反向引用索引用于 Hold、删除与来源校验。
- ready/wait 查询索引限定完整 owner/state/next_run_at/id；详情分页按稳定 id/order，禁止分页 CTE WITH/ORDINALITY。

新增表纳入 platform-owned-tables.txt、租户删除守卫与 Schema 一致性测试。实施交付同步更新 AUDIT-ACTOR-001 登记；本设计不宣称主体门禁已实现。

表达式累计预算在真实 request/Debug Run 锁下核对所属全部 FlowRun 计数并预占，技术重试和质量纯重放不能各自重置。失败/超时的实际求值仍计数；崩溃后的保守预占不自动归零，相同已接受求值的结果复用不重复计次。该计数属于图技术过程，不替代原生模型/OCR 用量账本。

## 16. 运行身份、恢复和成功复用

FlowSlot 从真实冻结位置推导：生产阶段为 stage/<stageCode>；单元为 unit/<actualUnitId>/<purpose>/<roundCode或initial>；Golden 为 side/<BASELINE或CANDIDATE>/root/<technicalRootCode>/stage/<stageCode>/purpose/<purpose>/round/<roundCode或initial>。Golden 的两侧、多根和不同修复轮次分别建 FlowRun，不因同一个 Case 而共用槽。slot 不由客户端任意传入，不以动态 planDigest 取代 side/root 身份来掩盖漂移。

NodeInstanceKey 由冻结图摘要、完整 nodePath、祖先 itemKey、fallback 分支身份构成；attempt 不进入逻辑节点 key，而属于真实执行次数。Debug 两侧/根的图预算计入同一个真实 Run，不能各自重置。

同一逻辑 FlowRun 的 plan/input/owner 发生变化必须拒绝，不能覆盖为新内容。改规则需发布新 Profile 并创建新解析/评测；普通重试沿原配置恢复。

恢复步骤：

1. 验证 owner、当前 Job/deadline、固定 Profile/ROOT 和精确工具可用性。
2. 核验图、输入、依赖及已持久的所有控制决策。
3. 回读成功输出和原生制品，检查完整来源闭包、实际字节/摘要、几何和当前读取资格。
4. 对符合条件的成功节点登记本次复用关系；保留原 attempt/generation/receipt，不复制成虚假新执行。
5. 对明确已失败且可重试节点建立新 attempt；对尚未开始节点继续执行。
6. 任何 UNKNOWN、来源缺失或摘要错误阻断本恢复边界；不能靠重新 OCR 修补损坏证明。

FlowRun 的 generation 只在显式恢复接管/取消等实际执行权变化时推进，协调 tick 不推进。复用证据通过 decision 的 REUSE 类型关联当前接受 epoch 与原成功 attempt；不修改旧事实。节点成功来自旧代次时，必须同时证明完整输入、工具、计划与来源仍相同。

自动重试、资源等待和协调 tick 沿当前原生 Job 的固定执行窗口。现有人工 retry 若在其已授权控制事务中更新原生 Job timeoutAt，FlowRun 通过 WINDOW_ADOPT 决策登记新 execution_window_no/deadline 并提升 generation；不改 request.createdAt、旧 attempt/call deadline 或未知事实。子 Job 只能使用其所属窗口的截止。新窗口不是清 UNKNOWN 或重放旧调用的资格。

取消在真实 owner 事务中先撤销接受权并记录真实取消人/时间，再停止待开始工作、请求中止可停止的本地操作、取消子 Job。取消不是外部回滚；原生未知调用及 Hold 保护继续保留。是否允许继续执行沿现有 request / Golden 规则；Golden resume 仍创建新 Run。

## 17. 来源、执行证明与最终候选

成功 Flow 输出必须带框架私有 FlowProof@1 引用，保存在权威 receipt/节点技术事实，不能放进可编辑候选作为可信身份。证明至少覆盖：

- 精确 owner、Stage/ROOT、Profile、flow/compiler/StageContract 与工具闭包摘要。
- 每个 EVAL 的精确表达式计划/类型、输入绑定、原生求值回执及结果摘要；分支输入来自相同冻结事实。
- 入口文件、原页/裁片、派生关系和必要几何。
- 实际选择的 SWITCH 决策、完整 FOREACH manifest、FALLBACK 从首项到获选项的完整前缀。
- 每个有效节点的 attempt、输入/输出摘要、原生效果引用及复用来源。
- 纯转换输入、规则、轨迹、保留问题和最终机器候选摘要。

证明明确区分 DURABLE_FLOW 与第 9.2 节的 QUALITY_PROJECTION/PURE_REPLAY：前者的有效节点必须对应真实 attempt 或合格 REUSE；后者保存质量服务的实际纯求值记录与摘要，不引用不存在的 attempt，并必须绑定真实质量轮次/修复选择及 BUSINESS_MATCH 输出。Verifier 按这两个封闭用途核验，不能把普通图的丢失 attempt 解释成纯重放。

构建候选和审核采纳都验证所需闭包，不能只相信“FlowRun=SUCCEEDED”。Verifier 只读取原生执行事实、来源与受保护正文，复算纯规则；不再调用供应商、渲染新页或产生新派生文件。

不能跳过较早已接受的备用项，不能把别组/别 Profile 的节点结果拼入证明，不能持有有效证明却替换机器候选。人工编辑候选仍走独立的当前 Schema、业务校验和并发审核协议。

Stage 间继续输出标准 safePayload/ArtifactRef，由原编排器合并和保存 receipt。Flow 私有中间结果不自动暴露成后续 Stage 的全局变量；只有 StageContract 验收后的导出端口进入下一阶段。

## 18. Golden 与诊断

复用同一个 FlowCompiler、条件/控制语义、Tool 描述符与纯执行器；以独立 ProductionFlowOwnerAdapter / DebugFlowOwnerAdapter 提供真实来源与结果接受，不能通过伪造生产上下文共用实现。

### 18.1 Golden 等待监督

现有 FileParseDebugExecutionOwner.requireActive 要求父 Job RUNNING、当前 Case lease/token 和 nativeJobAttempt。本方案保留该同步执行契约，不能全局放宽为“父 Job 未结束即可”。新增明确的 requireFlowChild 契约：

- Debug Run/RunCase 增加 WAITING_NODES 及稳定 flow_supervision_generation/window；Case 在等待期间释放父 worker lease，父 Job 可为 RUNNING/PENDING/WAITING_RETRY，但必须仍为该 Run 的有效当前 Job且未取消、未到期。
- suspendCaseForFlow 在原 Case lease 下建立稳定监督并登记全部 side/root Flow；父协调重进走 resumeCaseFlow，不因 native_job_attempt 变化触发普通 claimCase 的 attempt+1/换 token。
- 每个子节点使用自己的实际 AsyncJob attempt/token，加 Run generation、Case attempt、稳定 supervision、side/root/plan 和 Flow generation 校验，接受权不来自过期的父 Case lease。
- debug staging、技术 File、OCR/AI 和资源 owner 增加类型化 Flow-child 执行来源，直接验证自己的实际子 Job与稳定 Case 监督；不把子 Job ID冒充原 debug父 Job，也不复用旧 requireActive 的失败结果。
- 两侧/多根完成后，父协调取得一个真实、限于当前 tick 的 Case finalize lease，重新授权、核验全部图和文件，才执行现有断言与 OUTPUT/DIFF 发表。Case 仍只完成一次，协调等待不增加真实 Case 尝试数。
- Run 取消/超时/真实 Case 重试使监督失效；所有旧子输出拒绝，原生晚回执仅细化效果账本。Golden resume 仍另建 Run，不能借稳定监督复活原终态。

以上字段和状态需追加迁移到既有 Debug Run/RunCase，并同步其状态 CHECK、claim/reconcile、预算接受与留存条件；不新增独立 Golden 调度器。

### 18.2 运行模式与结果复用

RULE_REPLAY：

- 只允许完整闭包可验证的已存来源与纯计算路径。
- 外部节点必须绑定可核验的已存原生结果；缺失则返回“不支持本次重放”，不能临时调用 OCR/AI。
- 分支输入来自冻结事实，纯判断可复算；被选择的新路径若缺原生来源，明确拒绝。
- 不执行正式业务匹配、校验、采纳或通知；这些节点只能展示生产已有事实，不能在 Golden 再执行。

PARSE_COMPARE：

- 两侧冻结独立定义、依赖和来源；显式允许外部调用。
- 使用真实 debug RunCase/Job、既有 staging/File/pin/调用账本和 30 分钟截止、20 MiB 单文件、200 MiB Run 技术产物预算，更小限制优先。
- 新 Flow 节点依赖加入既有 debug 来源闭包与 pin；同一原生调用由原 debug/OCR/AI 账本管理，不产生第二条可重发身份。
- Case 断言及 expected revision 不变；PASS/FAIL 是断言结果，图/供应商/权限错误仍是 ERROR。
- resume 仍创建新 Run；复用必须满足既有来源、输出及最长复用链规则，再加图/工具/节点证明。

跨 Run 的节点复用只沿已授权的 Golden resume 来源链：新图以 REUSE 决策和 dependency 指向原 RunCase/side/root/attempt，保存原 owner，不改写原调用归属；新 Run 建立自己的 pin 并重验完整来源。生产 Flow 仅在同一真实 owner/计划内复用，不开放通过输入摘要搜索其他请求的结果。

生产诊断和 Golden 显示：静态图、已展开项、每节点状态/耗时/尝试、分支依据、备用原因、原生调用、输出/字段来源、是否复用与真实等待原因。节点统计区分“未选择”和“未执行”，不把冻结但未选备用当待办。

## 19. API 与权限

下列为拟议扩展，均在 /api/v1/file-parsing 下，统一 WebResponse 与字符串 ID。客户端不能提交 App、Tenant、actor、lease、native execution 或可信冻结证明。

| 接口 | 契约与权限 |
| --- | --- |
| GET /catalog/tools | 按 Stage/能力过滤的真实已注册目录；复用 file-parsing:profile:read，目录有服务器上界，超过上界分页 |
| 现有 Profile draft 保存/validate/publish | 增加 Flow 内容、节点路径诊断与 frozenFlow；继续原权限与 CAS |
| POST /profiles/{code}/draft/tool-flows/{stageCode}/preview | 纯编译预览、依赖/成本上界、Stage 输出契约；不执行工具，不构造运行身份；复用 Profile 维护权限 |
| GET /requests/{id}/stages/{receiptId}/flows | 分页读取该真实 receipt 的 Flow，含 UNIT Flow；原 request:read 与当前业务来源授权 |
| GET /requests/{id}/flows/{flowId}/nodes | 按父节点/状态分页，支持定位静态节点和展开项；不得越过 owner |
| GET /requests/{id}/flows/{flowId}/nodes/{nodeId}/attempts | 分页技术尝试与安全摘要，不直接返回原文 |
| GET /requests/{id}/flows/{flowId}/nodes/{nodeId}/output | 单独正文读取，重验业务 Handler、File/来源、App/租户及当前权限 |
| /debug/runs/{runId}/cases/{runCaseId}/flows/... | 与生产平行的独立 owner 路径，复用 debug-result:read 和现有来源授权 |

Flow decision、manifest 项和依赖明细通过同一 owner 下的分页子资源读取，筛选字段白名单化。新增节点诊断不授予额外业务读取权，不新增自动角色授权。

重试/取消沿用现有 request retry、stages/{stageCode}/retry、cancel 与 Golden resume/cancel。服务端计算合法恢复前沿，不接受客户端指定“从某个节点跳过前序”。本版不提供任意单节点强制执行、手工改成功、清 UNKNOWN 或覆盖来源 API。

若实现时发现现有原文权限比安全摘要更严格，正文端点沿用该更严格契约，不把新增图视图当放宽权限的理由。

## 20. 配置界面与运行视图

在现有 Profile 阶段编辑中，选择 Flow Host 后提供“工具流程”编辑区域，保留普通 Processor 的参数编辑。页面继续由 platform-console feature 拥有交互，宿主只组合。

工具目录按当前 Stage 过滤，展示可配置能力、输入输出、版本、可用状态和真实阻断原因。用户可添加上述六种节点，通过结构树或 X6 画布编辑同一模型；不能在画布和 JSON 中维护两套事实。

配置内容包括工具参数、具名输入绑定、条件、页并发、明确失败备用和预算收紧。值编辑显式选择 REFERENCE/CONSTANT/EVAL；EVAL 展示真实 Provider/方言、结果类型、变量 Schema、可用函数及编译错误位置，不能把普通文本自动解释为表达式。结构化表单为默认入口；原始 JSON 作为高级查看/编辑，复用 shared JsonEditor 和同一后端校验，不提供临时 textarea 协议。

图预览标注输出端口、依赖、所有可能路径和成本上界；显示“静态有效”与“运行成功”的区别。前端坐标等布局属于独立展示草稿/快照，不能进入执行语义摘要；保存仍通过原 Profile CAS，编译摘要只计算语义字段。

生产/Golden 运行页在现有工作台中增加流程视图：选节点后展示相关页、字段/来源和尝试；上方保留当前文件、Profile/Run 身份。大规模展开按需分页，不一次渲染 10000 个页节点。

必须覆盖加载、空工具目录、无权限、404、版本漂移、并发保存失败、未保存修改、重复提交、迟到响应及会话切换。图只用颜色不足以表达状态；提供键盘/结构列表替代拖拽、可访问名称、小屏局部二维滚动、清晰返回与关闭出口。

具体视觉稿和像素布局留给后续交互实现，本设计固定数据与动作语义，不宣称现有工作台已具有这些界面。

## 21. 留存、删除与数据保护

Flow 技术事实跟随真实 owner 的原保留策略。活跃图、可重试节点、未结束候选证明、Golden pin、Hold 或 UNKNOWN 依赖阻止提前清理。不能为了复用缓存而无限复制文件正文。

FlowDependency 提供反向保护：原生调用、RAW、预处理单元、实际 File 和派生几何仍被有效图引用时，原所属删除守卫必须能识别。pin/技术关联不授予内容读取权限。

清理在真实 owner/Flow 锁下二次校验，先禁止新接受/新引用，再按依赖顺序删除 attempt 输出关联、决策、展开项、节点及 run；原始来源、已采纳业务事实、Review 和其他有效引用保持其生命周期。源记录删除与新引用建立必须遵循同一所属锁协议。

技术 File 清理只提交原 File 删除意图，物理对象删除继续由现有 cleaner/Hold/共享绑定协议处理。状态取消、配额 EXPIRED 和清理 Job 完成都不能冒充远端调用已确认。

日志和列表只保存安全摘要、机器码、引用与计数。正文依法按原授权和保留策略直接存储、展示脱敏；密钥/Token 等继续走原安全能力，不进入配置示例、图或冻结正文。

## 22. 模块变更面与演进方式

| 区域 | 设计上的变更 |
| --- | --- |
| file-parsing/core | Tool/Flow 类型、类型化 EVAL/值绑定、编译模型、StageContract、证明和值对象 |
| file-parsing/port | 原子工具、执行 owner、原生引用/发表、图仓储与验证端口 |
| file-parsing/application | 编译/发布、运行/接受/恢复、查询、资格与纯投影证明整合 |
| file-parsing/adapter | 原能力 Tool、MyBatis、AsyncJob、File/原生调用/保留桥接 |
| file-parsing/autoconfigure | 默认装配机制、精确注册与依赖排序 |
| expression/core、已注册 Provider | 复用现有端口/计划/有界执行；结果能力或函数扩展在所属模块登记、版本化并验证，不在解析模块重写引擎 |
| saasforge-app | Web DTO/API、必要跨模块 executor 桥接、追加 migration 和平台表清单 |
| platform-console | 配置编辑 feature、目录/API 类型、运行图和 Golden 展示 |

不为此次重构新增通用 Maven 图引擎模块，不迁移既有包名，不让 file-parsing 依赖业务模块、Agent 或 Workflow。file-parsing 增加对现有 saasforge-expression-core 的明确端口依赖，具体 Aviator Provider 继续由应用与已有表达式自动配置装配，不直接依赖其 SDK/内部类。可复用的底层工具优先使用 common 的现有实现。

演进分为有清晰验收边界的交付段，完整目标仍为本文全部能力：

1. 编译、冻结、图持久化和 Stage/ROOT 的真实等待/恢复协议。
2. 原子 Tool 适配与条件、逐页并行、备用、资源和 UNKNOWN 保护。
3. 纯投影/质量/构建采纳证明、Golden 及远程 Tool 接受协议。
4. 配置与运行界面、跨环境发布、完整回归与实际外部验收。

未完成证明或恢复的 Flow Host 不进入可发布目录；不以“先能运行”为由开放缺少结果验收的新图。普通 Processor 继续通过自己的原生路径运行。无新模块总开关。

既有 Profile 只有用户/管理应用显式创建新草稿并发布后才切换到 Flow。可提供确定性的“从当前阶段生成草稿”操作，但不能后台改写已发布内容或宣称任意 Processor 可以无损反编译。旧调用链内不可分的逻辑必须先完成能力拆分。

## 23. 验收矩阵

| 类别 | 必须验证的行为 |
| --- | --- |
| 编译与冻结 | 重复 ID、非法引用、分支 Schema、循环/深度/展开、未知版本/实现漂移、全部备用依赖、无运行身份的纯校验 |
| 条件 | 零/单/多命中、MISSING/null、精确数字、重启不重选、未选路径零外部调用 |
| EVAL | 显式类型、真实 Provider 能力、BOOLEAN/NUMBER/STRING 编译与运行校验、可用函数、上下文边界、非法表达式/超时不默认 false、不备用；计划/实现漂移和跨 App/Debug side 身份隔离 |
| 并行 | 最大活跃调用数受共同预算约束；逆序完成仍按 manifest 输出；跨文件同页号不冲突；嵌套无死锁 |
| 集合 | 展开与实例原子、重复项/变更 manifest 拒绝；REQUIRE_ALL 不丢页；COLLECT 不绕过完整组与硬错误 |
| 备用 | 质量不合格与内容失败事实不同；完整前缀、首个成功即停止；存证失败不切换；硬错误/未知不备用 |
| 重试与崩溃 | claim 前后、派发前后、返回后接受前、接受后子 Job 完成前、决策后激活前、阶段最终提交前的崩溃恢复 |
| UNKNOWN | 取消/期限/配额过期/新代次不重发；真实原生返回可恢复接受；晚回调不复活终态 |
| 围栏 | 双 worker、父/子代次、ROOT 等待监督、过期 token、变更输入、旧回调、请求取消/超时/权限撤销 |
| 来源 | 跨 App/租户/组/Profile、错误角色/摘要/几何、缺 RAW、错误原生身份全部拒绝 |
| 纯转换/质量 | 图重放与生产一致，保留 blocking/延期映射，effectiveStage 不补跳过阶段，NORMALIZE receipt 链合法 |
| 候选与采纳 | 有效证明加被替换候选仍拒绝；真实目标身份、幂等审核和业务事务回滚不变 |
| Golden | RULE_REPLAY 零供应商调用；PARSE_COMPARE 独立 owner/File/预算；取消续跑、pin、断言和复用链 |
| 持久化/删除 | 真 PostgreSQL 事务/唯一/CHECK、零外键、追加 migration、租户删除清单、Hold/UNKNOWN/pin 与删除竞争 |
| 主体与权限 | 同租户双 App、同 App 双租户、请求者/执行者分离、空 SYSTEM 正确来源、客户端伪造拒绝、无隐式中央审计 |
| 装配/API | ApplicationContextRunner、应用 smoke、真实 MVC 字符串 ID/分页/原文授权、不可用 target 不伪装就绪 |
| 前端 | 编辑/引用/校验定位、并发保存、失败留草稿、重复提交、迟到响应、键盘/小屏及真实后端运行视图 |

实施验收命令沿仓库约束：后端 Java 21 的 clean test，前端 lint/typecheck/test/build，设计规范门禁，python3 scripts/check_no_physical_foreign_keys.py，以及 git diff --check。实际测试结果、跳过与外部限制在独立验证记录登记，不在设计稿中预填通过。

真实 OCR/AI/远程执行、供应商超时/幂等能力、生产容量和实际文档准确率必须分别验收；本地 fixture、图编译成功或单元测试不能替代这些证据。

## 24. 本方案固定的取舍与留给实现的决定

本方案建议固定：Stage 守住必需动作；结构化无环图；六种节点；互斥 SWITCH；显式类型的 EVAL 复用现有表达式引擎；PARALLEL 只支持 ALL；有界页/组展开；类型化备用；原生效果事实源；UNKNOWN 阻断；Profile 唯一配置历史；六张技术表；生产和 Golden 独立 owner；全部复用原 AsyncJob/资源/File/留存机制。

实现者可以决定具体类的拆分、DAO 批量大小、纯控制节点 tick 的更小预算、X6 布局和组件组织；这些决定不能改变公开语义或扩大授权。描述符的完整实现清单生成方式必须与现有纯转换/原生 executor 清单能力一致，并有真实漂移测试。

本稿没有依赖“默认 App”、虚假生产请求、历史 migration 改写、强制重发未知调用或可删除的业务校验。若实施发现所属原生能力缺少必需的查询/回调/幂等契约，该 Tool 的相关目标保持不可用，不能临时降级。
