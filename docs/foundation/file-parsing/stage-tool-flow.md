# Stage Tool Flow 现行契约

日期：2026-11-03。本文描述当前实现；原生阶段、普通 Processor 和业务采纳边界见[完整流程](implementation-contract.md)。设计取舍及完整配置结构见[已批准设计](../../superpowers/specs/2026-10-30-file-parsing-stage-tool-flow-design.md)，实际执行范围见验收记录（历史资料已从开源副本移除）。

## 配置与发布

请求继续固定同 App 的已发布 Profile。Stage 仍按原生依赖顺序执行，选用 `flow.<stage>@1` 后，Stage 内部由 `safeParameters.flow` 声明 `file-parse-tool-flow/v1` 图。可以逐 Stage 混用普通 Processor 与 Flow Host。四个全局必需 Stage 不变；`native.extract@1` 输出持久单元候选，额外要求配置有效 AGGREGATE，将同组候选变成业务匹配/构建的输入。

配置只引用已注册 Tool 的精确 code/version、类型化端口和显式参数；没有自动发现/执行任意 Java 类、脚本、SQL 或任意 URL 的入口。发布校验所有分支、备用项、来源、Schema、实现闭包、预算和实际 Host 依赖；缺 owner、执行器、独立证明、留存链或具体外部目标时不能发布对应能力。基础机制默认装配，资源授权保持显式。目标 Profile、Tool、表达式提供者和原生软件均以精确版本及摘要冻结；不会按 latest 恢复历史执行。

可移植元数据只导出作者配置。目标 App 重新解析、校验并冻结自身依赖；不能把来源环境的 frozenFlow、App、运行 ID 或凭据作为目标的执行授权。草稿调试保存私有不可变定义和依赖摘要，不发布或修改原 Profile。

## 前端配置与运行入口

配置页按“输入策略 → 阶段处理 → 输出结构 → 质量与留存”分步展示，新建基本信息归输入页，最后一步创建草稿。阶段页在桌面使用侧栏，小屏使用阶段选择器，每次展示一个阶段。Flow 编排在独立弹框中打开，关闭和切页保留未完成输入；外层保存检查全部页面及隐藏 Flow，失败返回对应页面/阶段并重开弹框。只读模式可导航阶段和 Flow 节点。保存位于固定底部，刷新、版本历史及启停归“更多”；校验与发布在有未保存修改时要求先保存。确认刷新会重置未保存编辑状态，即使服务端版本未变。验证范围见分步布局记录（历史资料已从开源副本移除）。

Flow 弹框采用工作流式三栏：节点/工具库、自适应 X6 画布、属性与问题面板；小屏切换节点库/画布/属性。节点旁 + 与工具栏添加会直接弹出可搜索的节点选择器，选择后添加，Esc 只取消选择器并返回触发点。属性页直接展示节点配置，不放置前插、后插、上移、下移或删除按钮；画布 Delete 快捷键、顺序节点内部步骤排序、撤销重做、缩放、适应画布和自动布局继续使用同一作者状态。画布按实际顺序、分支及汇合投影，连线不隐式改变节点归属。新增顺序容器显式引用原正文输出，并更新外层类型化输出引用，保留备用验收语义；不改写参数或常量 JSON。编辑身份与节点 ID、分支正文分开，空 ID/重名及未完成输入可继续修正、撤销和定位。位置与作者身份不进入 wire，完整类型/来源/执行规则仍由后端编译确定。该轮验证见工作流式 Flow 设计器（历史资料已从开源副本移除）。

配置编辑使用当前注册 Tool 的精确版本 Schema：输入按声明端口添加，参数生成对象、数组、枚举、标量、可空值和 oneOf 控件，开放对象复用共享 JSON 编辑器。未知字段和不匹配的旧值明确提示并保留；数值以 JSON source token 保存，未完成草稿跨节点切换保留。目录翻页保留同会话、同 Stage 已读取的 Schema，不自动拉全量目录。

`GET /api/v1/file-parsing/catalog/flow-stage-schemas` 只读返回真实注册的 Stage 输入/输出 Schema，沿用 SYS_USER、Bearer 与 `file-parsing:profile:read`。引用选择只提供词法可见的前序节点和祖先循环；字段从 Schema 选择，数组位置显式填写。表达式的具名输入复用相同引用规则，备用质量验收额外可见所属尝试的输出。界面做基础校验，完整类型、来源、所有约束和实际发布资格仍由服务端编译确定。

展开生产时间线任意 Stage 时，按真实 request/receipt 分页读取 Flow，不以外层 Processor 名称推断；因此普通路由 EXTRACT、组转换以及 BUSINESS_MATCH 下的持久修复均有入口。没有 Flow 时展示空态，错误提供重试。BUSINESS_MATCH 的纯质量重放继续使用独立投影视图。

生产与 Golden 的 Flow 列表及选中详情显示真实执行用途、ROOT、UNIT（生产单元）、Case/side（Golden）、修复轮次和修复来源摘要，避免同一 ROOT 的不同执行混淆。正文、权限、分页及 UNKNOWN 恢复边界保持原生契约。该轮实际验证见前端架构对齐记录（历史资料已从开源副本移除）。

## 默认顺序的作者展示

新建 Flow 默认按步骤顺序组织。画布将根 SEQUENCE 与 FOREACH 正文中的 SEQUENCE 简化为“流程步骤 / 每项步骤”，标注“默认顺序”，省略这两类作用域的虚拟顺序输出卡片。点击入口可配置节点、步骤排序及显式输出；编辑时用入口的加号追加内部步骤。其他显式 SEQUENCE 以“步骤组”显示。

这是作者画布投影：原有定义、节点 ID、步骤顺序、yield、引用、循环并发和执行语义均保留。分支、并行、遍历、备用和对应汇合继续显式展示；循环正文和根仍可直接使用单个工具等其他节点。X6 HTML 画布中的作用域配置与加号采用原生 type=button，提供可访问名称、键盘焦点和点击隔离；只读模式可查看属性，禁用添加和编辑。该轮验证范围见默认顺序展示记录（历史资料已从开源副本移除）。

## 控制节点与类型

| 节点 | 执行语义 |
| --- | --- |
| TOOL | 调用精确注册 Tool，校验输入、参数与输出；重试受冻结契约约束 |
| SEQUENCE | 按 steps 顺序执行，必须显式 yield |
| SWITCH | 按配置顺序求 BOOLEAN 条件并冻结选择；未选中分支不执行 |
| PARALLEL | 独立分支在共享并发预算内执行，ALL 汇合 |
| FOREACH | 冻结有界集合、顺序及摘要，按页/项并发；REQUIRE_ALL 或显式 COLLECT_OUTCOMES |
| FALLBACK | 按顺序尝试；只对显式允许的内容失败或质量拒绝选择备用 |

COLLECT_OUTCOMES 的失败项使用真实事实引用：直接 TOOL 为 `attempt/<attemptId>`，组合正文为 `node/<bodyNodeId>`。节点引用定位当前 Flow 内持久化的失败控制节点、JOIN/failure 决策和完整子树，包含多个失败分支；控制节点不制造 Tool attempt。ID 为十进制字符串，消费者须在同一可信 App/租户/owner/Flow 下解析。HARD、UNKNOWN 和未允许的失败仍不收集。

绑定仅支持 `REFERENCE`、`CONSTANT`、`EVAL`。REFERENCE 的来源为 STAGE_INPUT、当前/显式外层 ITEM 或已可见 NODE_OUTPUT，使用 JSON Pointer；缺失不等同 null，optional 必须声明 default。禁止向后引用、跨未汇合分支引用、非法循环层级和隐式类型转换。

EVAL 使用已有表达式引擎及其注册的提供者、方言、可信策略和类型；definition 与 resultType 显式声明，发布冻结真实编译计划和实现依赖。条件必须返回 BOOLEAN；表达式失败、null 或类型不匹配均失败，不默认为 false。表达式只接收绑定输入，不能取得 SecurityContext、Repository、网络客户端或原生执行权。

后置修复的 `BUSINESS_MATCH.safeParameters.repair.rounds`（Flow 业务 Host 的原生策略放在 `contract`） 可使用独立 `flow.extract@1`。嵌套 Flow 仍走类型化编译校验；编译后的图保存在冻结 Profile 中，普通原生上下文只传递安全执行策略，不能把服务端 EVAL budget 的 tokenCount 误认为作者凭据。普通参数和同级凭据字段继续拒绝。

## 原生调用与恢复

图控制记录归文件解析，OCR、AI、受控函数、Sandbox、File 和异步任务仍是各自事实源。Flow 不增加独立扫描器或线程池；父协调 Job 冻结执行窗口，子节点使用既有 AsyncJob claim、资源准入和围栏。父 Job 多次 RESCHEDULE 不增加逻辑 Tool 尝试；旧物理 Job 失去当前完成权。

子节点使用 THREAD 模式，在当前 Job 引用与节点事实提交后进入既有执行路由；父 THREAD Job 正常续调度通过 AsyncJob 通用的一次性到期提示唤醒，扫描器保留持久恢复兜底。控制预算、节点期限、物理领取、逻辑尝试及原生调用身份均不因该加速机制变化。扫描等待放大的诊断与同文件回归见耗时修复验证（历史资料已从开源副本移除）。

每个调用身份包含真实 owner、页/项、Tool、输入/参数、尝试、原生目标与执行窗口。先持久 RESERVED，再允许一次实际派发。返回但本地接受丢失时，后续物理尝试读取原始原生事实及 File，不重复调用、不重新分配上传槽。多次 REUSE 仍追溯同一个原始 producing attempt；UNKNOWN 不自动重发，也不把取消当作回滚。

完成先在锁外读取有界字节、验证实际长度/SHA 和原生结果，再由当前 owner 的短事务完成 File/产物/节点发布。迟到回调只能细化原始所属事实，不能替代当前 Tool 接受。签名 URL、Header、回调密钥不进入持久快照；期限以原始原生调用 deadline 为上限。已知原始执行的既有字节可在上传 URL 过期后，经原始 attempt、绑定、执行来源和当前围栏证明接受，不延长上传授权。

REPAIR 的定义版本来自实际冻结修复策略，允许与路由抽取目标版本不同。原成功 ROOT、父 generation/attempt/resultDigest、策略轮次、当前 receipt/Job 和 deadline 分别验证；不会因 ID 不同误拒合法监督，也不能借此跨 App/租户复用。

## Tools 与扩展

流程工具有 17 个精确软件坐标：pdf.inspect、pdf.native-text、pdf.render、image.normalize、region.crop、zip.member；document.inspect-page、document.native-extract、document.ocr-extract、document.layout-extract、document.ai-extract、candidate.collect-pages；expression.eval、candidate.normalize、builtin.clean、builtin.map、builtin.aggregate，当前内置版本均为 1。正式 Flow、Golden 和单工具在线调试共用相同注册对象及精确版本/实现摘要，目录不再登记调试专用 v2。各运行模式继续使用独立 owner、记录与授权，不能将调试引用作为正式流程来源；历史冻结定义不改写。提供目录不代表每个环境都具备 OCR、AI 或远程目标。

控制台“文档与解析 → 文件解析工具目录”（`/platform/file-parsing/tools`）提供独立列表、阶段/依赖筛选、服务端分页、刷新、详情和[单工具在线调试](single-tool-debug.md)，配置页也有直达入口。目录复用 `file-parsing:profile:read` 和只读 `/api/v1/file-parsing/catalog/tools`；调试执行与读取使用独立权限和 owner，工具继续由代码注册。版本、阶段、输入/参数/输出 Schema、依赖和执行约束取自服务端；中文用途只匹配内置工具的精确版本，未知版本明确显示未提供说明。Schema 字段摘要按对象、数组项和分支树形展开/收起，原始 JSON 以两空格缩进格式化，保持数值与字符串 token；依赖声明不是运行就绪证明。原目录验证范围见工具目录报告（历史资料已从开源副本移除）。

扩展实现 `FileParseTool` 并声明精确版本、实现摘要、输入/参数/输出 Schema、允许 Stage/目标、effect class、端口授权、资源/重试/重放契约和产物角色。业务读取经只读端口由独立业务模块提供；不能通过 Tool 绕过 Handler 执行业务写入。

远程 Tool 使用独立 Tool-v1 SDK 协议及实际软件闭包；旧 Stage-v3 软件不自动取得 Tool 资格。Managed Function 必须匹配实际注册函数、精确 App/GLOBAL 路由、安装 transport、SDK 和预算；ASYNC 还要求真实回调基础地址与密钥配置。Sandbox 使用显式服务端软件 Profile 声明，绑定实际发布模板/Profile/Route 和原生能力；实际租户的 SYSTEM 执行策略在 prepare 时检查。未验收真实供应商的环境不能以本地 fixture 宣称外部生产可用。

每个输出角色只声明一种 MIME，File 槽固定 MIME/字节预算/期限；来源只从 Schema 标记的 ARTIFACT_REF 端口解析，同名业务 JSON 字段不变成文件能力。远端坐标不直接可信，媒体几何必须由服务端已注册软件提供并验证。

## 证明、Golden 与留存

构建和审核采纳独立读取真实 Flow、节点、尝试、决策、原生结果、来源和转换边界，拒绝完整证明配上替换候选。CLEAN/MAP/AGGREGATE 的原执行与质量修复后的纯图重放分别保存；NORMALIZE 中间边界按真实输入/输出衔接验证。纯重放不制造 FlowRun/Attempt，也不触发 OCR、AI 或业务写入。

Golden 的两侧、根、修复轮次、私有草稿计划和技术 File 使用各自完整身份。Run/Case 由真实父 Job 监督；取消后迟到工作不能发布，续跑复用有证据的成功事实。Flow PREPROCESS 可供普通提取器使用；普通 recipe 对选定字节生成真实子 File，保留父 File 与复合仿射坐标，不伪造 Flow attempt。Case 最终阶段租约不得超出原 Run/监督与当前父 Job 的持久期限，当前物理 Job 仍须有效。

生产、Golden 的运行视图分页读取实际 Flow/节点/尝试/集合/决策/依赖，正文单独做当前敏感权限与来源校验。质量历史投影挂在真实 BUSINESS_MATCH 回执下，提供 PURE_REPLAY 结构、正文及证据；无修复的原始 DURABLE_FLOW 证明不会冒充 PURE_REPLAY。所有外部 bigint ID 使用字符串，会话、App、owner 切换后的迟到响应不能更新当前编辑器/视图。

六张 Flow 表属于技术过程或不可变技术事实，运行时 tenant_id/source_app_id 非空。请求者与空 ID SYSTEM 的真实执行来源分开；没有物理外键。Run 首次定义/输入、不可变事实及结果摘要保持；清理由所属留存路径按真实依赖、Hold、Golden pin 和 File 引用执行，不能擦除仍被证明使用的来源。

## 固定平台预算

作者定义最多 256 KiB、静态节点 256、深度 8、FOREACH 嵌套 2、集合 10,000 项、动态节点 50,000、备用 4 项、Tool 尝试 3 次、共享并发 32、单节点输出 256 KiB、持久事实 64 MiB、表达式求值 100,000 次。实际 Tool/原生目标/资源策略可收紧；发布预算按所有可能分支和集合展开估算，运行时持久计数不能因恢复清零。

## 可运行参考

[内置 v12 原生 Flow 参考](demo-reference.md)提供实际注册 Tool、类型化 AVIATOR 条件、有界页并行、只在质量拒绝时执行的短文本备用，以及匹配真实结果的 Golden 断言。它保持正式任务与 Golden 分离，资源、来源和业务采纳边界不变。

参考定义的验收规则可以仅声明 `expression`；`requiredPaths` 为可选字段。前端保留缺省与显式空数组的区别，未编辑时不额外写入字段。
