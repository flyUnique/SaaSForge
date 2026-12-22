# 文件解析单工具在线调试设计

版本：proposal-v2

日期：2026-11-06（Asia/Shanghai）

范围：文件解析工具目录、独立单工具调试、文件及原生能力接入。

状态：2026-11-06 用户已批准，进入原型、实现与验证；本文描述目标行为，不代表已完成。

## 需求与现状

用户要求在文件解析工具目录提供调试入口，支持选择文件、填写参数、执行并查看输出和错误。

现有目录只读，工具由代码注册；`FileParseToolDetail` 展示精确身份和三个 Schema。`FileParseTool.execute` 接收输入、参数及可信执行端口。文件预处理、OCR、AI 的现有端口绑定到真实生产或 Golden owner、原生调用记录及任务围栏。Golden 提供规则回放与两侧解析对比，不能作为无需样本和 Profile 的单工具执行接口。

当前依据：[Stage Tool Flow 契约](../../foundation/file-parsing/stage-tool-flow.md)、[Golden 调试契约](../../foundation/file-parsing/golden-debug.md)、[工具详情](../../../packages/platform-console/src/features/file-parsing/tool-catalog/FileParseToolDetail.tsx)、[工具执行契约](../../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/port/toolflow/FileParseTool.java)、[可信工具端口](../../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/port/toolflow/FileParseToolExecutionContext.java)。

用户明确要求上述功能，并已批准本文的独立运行、权限、异步执行、留存和界面方案。

## 方案比较与建议

| 方案 | 行为 | 取舍 |
| --- | --- | --- |
| 独立单工具调试运行（建议） | 从目录直接选择文件或结构化输入、参数和必要目标，只执行指定精确工具 | 符合单工具操作；需增加独立技术 owner、持久运行和原生适配 |
| 跳转 Golden 并构造最小 Flow | 选择生产来源、Golden 样本及 Profile 后运行工具所在阶段 | 能复用更多既有流程，但引入额外配置及来源要求，无法满足从新文件直接调试的主要路径 |

不采用 Controller 同步裸调 `execute`：这不能提供文件授权、长调用恢复、配额和 UNKNOWN 保护。

建议采用独立运行。它复用既有 Tool、原生服务、File、AsyncJob 和资源准入机制；不会伪造生产 request、unit、artifact、Golden Case 或评估目标。

## 功能范围

- 目录行及详情中提供“调试”入口；打开即固定所选工具 code/version/implementationDigest。
- 当前 17 个内置工具代码均纳入适配与验收范围。需要独立 owner 引用或输入协议变化时，增加明确的新精确版本，不给旧版本伪造其不接受的输入。纯转换和集合工具接受符合调试输入契约的结构化输入；文件工具接受受控文件；OCR/AI 工具使用当前授权的原生目标。每个精确工具版本所需内容由服务端调试能力描述提供。
- 扩展工具通过显式调试适配器注册获得资格；没有适配器、原生目标或必要能力时，入口说明具体原因，不因出现在目录就宣称可执行。
- 无需先创建 Profile、生产解析任务或 Golden 样本。调试只生成自己的技术运行、原生调用事实和 File 产物，不执行候选入库、业务审核、采纳或通知。
- 不增加任意 URL、Java 类、脚本或 SQL 执行入口，不允许从参数提供凭据或安全上下文。

## 页面与交互

沿用 React、Ant Design、共享 DetailDrawer、JsonEditor、Schema 表单与认证传输，不新增依赖。

点击“调试”打开宽屏调试抽屉；顶部显示中文用途、精确工具版本和能力状态。桌面输入区与结果区并排，小屏纵向排列，320px 下正文可重排，JSON 和表格局部滚动。

输入区直接展示：

1. **文件**：文件工具提供“选择文件 / 上传文件”；根据所选工具限制 MIME、字节、页及像素。使用现有 File 上传协议、专用 purpose 和真实调试会话绑定，不接受任意文件码作为读取授权。非文件工具不要求上传无关文件。
2. **输入**：按 inputSchema 提供业务输入和页码、ZIP 成员顺序等必要字段。受保护的文件、页面和区域引用由服务端根据真实文件建立，不能由 JSON 伪造。高级结构复用共享 JSON 编辑器，并保留数值 token 精度。
3. **参数**：复用已有 Schema 参数编辑机制；对象、数组、枚举、标量、oneOf 和开放对象遵循同一契约。初始值只采用真实 Schema 默认值，不编造必填配置。
4. **执行目标**：只在工具需要时显示 OCR/AI/受控执行目标选择，候选来自当前可信 App/租户的授权目录。目标选择失败或空目录提供原因和刷新；不要求粘贴内部 ID 或密钥。
5. **抽取定义**：AI/版面等依赖输出定义的工具显式提供输出 JSON Schema 及对应规则。AI 的用例/提示词模板从已有授权目录选择，变量按实际模板契约填写；不依赖不存在的 Profile，也不从文件名猜输出结构。完整定义与精确模板、模型和路由一起冻结。

底部提供明确的“执行调试”和“关闭”。文件上传与执行分别显示状态；输入校验失败保留内容并定位字段。真实 OCR/AI 调用在操作区域说明会调用对应服务，点击执行即提交本次真实调用。

结果区区分待执行、已受理、等待资源、运行中、成功、失败、结果未知。显示运行编号、开始时间、耗时、格式化 JSON 输出、受控产物预览/下载，以及安全错误码、可公开错误说明和现有 trace 标识。错误信息作为文本渲染，不展示 Java 堆栈、密钥或供应商完整响应。

执行中冻结本次命令并阻止重复提交。接受后轮询同一 run；网络响应丢失只用同一幂等键查回或重试受理命令。用户明确再次执行才创建新 run。改动参数后，上次结果仍标为“上次运行”，不把它显示为当前配置结果。

关闭、卸载、工具切换和可信会话切换使旧请求、错误、finally 与轮询失效。关闭只结束查看，不声称取消后端任务；重新打开默认是新的编辑会话，可以通过已受理的运行编号继续查看。提交中禁止误关闭，其他未提交输入使用现有 dirty 提示。

## 服务端契约

增加独立 `/api/v1/file-parsing/tool-debug` 入口，最终 DTO 随实现固定：

- `GET /capabilities?toolCode=...&toolVersion=...`：返回实际调试适配资格、输入方式、约束和必要目标种类。不调用供应商，不把注册事实当作连接就绪。
- `POST /sessions`：固定精确工具、实现摘要和当前请求者，创建有期限的技术输入会话及真实文件绑定 owner。
- `POST /sessions/{sessionId}/runs`：携带幂等键、已上传受控文件选择、结构化输入、参数及明确目标选择。重新校验当前权限、作用域、版本、文件、Schema 和目标后，事务性保存不可变命令并提交 AsyncJob。
- `GET /runs/{runId}`：返回当前状态、耗时及安全错误。输出是否可读以服务端 `resultAvailable` 为准。
- `GET /runs/{runId}/output` 和 `GET /runs/{runId}/artifacts/{artifactId}/content`：独立正文准入，核对原始绑定、摘要、当前权限及真实 File 状态，返回 no-store/nosniff。产物列表有界分页。

所有入口只允许 SYS_USER/Bearer。新增 `file-parsing:tool-debug:execute` 与 `file-parsing:tool-debug:read`，目录沿用 profile:read；配置读取权不隐含真实执行权。新增权限只登记当前 App 的目录，不自动授予角色。首版调试会话及运行仅请求者本人可读取和执行，额外权限也不能跨请求者读取。

命令和 Repository 均显式携带可信 tenantId/sourceAppId/requestedBy。客户端不能提交 App、租户或操作主体覆盖值；所有 ID、long 修订号均使用十进制字符串。幂等键作用域为 App/租户/请求者/会话；同键不同正文返回冲突，同键同正文返回原 run。

## 执行边界与工具适配

单工具调试拥有独立类型化 owner 和执行上下文。提取公共的 native 调用及技术文件机制时仍保持原生产和 Golden 的所属校验，不让调试 owner 自动取得它们的读取或完成权限。

### 精确版本与独立引用

现有 artifact/target Schema 只接受生产或 Golden 身份。独立调试新增显式 `toolDebugSessionId` / `toolDebugRunId` / `toolDebugArtifactId` 引用变体，所有引用由服务端根据真实所属记录生成。Compiler、Schema 标签、原生适配、输出投影和 proof 根据明确 owner 分支处理，不能将这些 ID 填入生产 artifactId、Profile 或 Golden Run/Case 字段。

协议或实现闭包变化的工具注册新精确版本，首批建议为受影响工具的 v2；v1 既有定义、实现选择和历史冻结事实不改写，也不添加 v1 自动转 v2 的适配。新版本具备独立调试资格后在目录中显示。旧精确版本不具备资格时保留可见入口和明确原因，可以由用户显式选择具备资格的新版本；不得执行新版本却显示旧版本。对无需协议变化的工具，是否继续原版本由实际 Schema 和实现闭包验证决定，不能仅凭工具代码判断兼容。

实施核对确认现行 `FileParseFlowImplementationManifest` 固定整个模块构建产物，而非只固定工具类。因此新增类也会改变构建 manifest；旧冻结执行在新构建部署后仍按现有漂移门禁拒绝，须由操作者按正常流程显式重新验证/发布。此设计不提供跨构建的旧代码装载或摘要兼容，不改写旧冻结正文和结果，不绕过或硬编码 manifest；历史读取仍独立于当前重新编译。尽量隔离旧工具的显式实现闭包，避免无关协议放宽。

### 结构化测试输入与来源

候选工具的用户输入是普通候选/页面候选 JSON，而非要求用户拼完整内部 projection frame。服务端先将测试输入按无损 JSON 保存为所属调试会话/运行的真实技术 File，生成独立测试来源、root、页序、candidate sourceRefs 和必要 frame；工具实际接收的完整输入及摘要随 run 冻结，可在高级视图查看。

输入准备不宣称这些候选来自 OCR、生产请求或 Golden。独立来源的引用变体随新精确工具协议演进，sourceRefs 指向实际测试输入 File 的路径；禁止客户端把已有生产/Golden sourceRefs 混入测试输入。也允许选择同一用户、App/租户下尚可读且摘要匹配的既有单工具调试产物，来源仍经过服务端解析。`candidate.collect-pages` 的页面元数据使用真实上传页或显式测试页记录；两者来源类型分别展示。

AI 请求构建提取接受完整显式抽取定义的公共机制；原生产/Golden 调用方继续从自身冻结 Profile 提供该定义，独立调试从本次不可变命令提供。请求准备、当前模板/模型授权、原生调用事实和预算机制共享，但 owner 授权分别验证。

| 工具组 | 调试输入与执行 |
| --- | --- |
| pdf.inspect、pdf.native-text、pdf.render、image.normalize、region.crop、zip.member | 选择真实上传文件，按工具 Schema 选择页/成员/矩形；绑定同一已注册原子预处理操作，只执行本工具对应操作 |
| document.inspect-page | 从所选受控文件建立真实页面元数据，读取页面信息 |
| document.native-extract、document.ocr-extract、document.layout-extract、document.ai-extract | 从真实页面/原生文本建立所需输入；OCR/AI 固定授权目标、参数及输出结构，原生事实归所属模块；必要的文件格式准备显式列入输入准备，不暗中执行其他抽取工具 |
| candidate.collect-pages、candidate.normalize、builtin.clean、builtin.map、builtin.aggregate | 按 Schema 输入页面候选或候选集合与规则，调用原注册实现；文件仅在输入声明需要时出现 |
| expression.eval | 复用现有类型化表达式编译/求值契约和已注册提供者，不能将用户 JSON 布尔值冒充实际表达式求值事实 |

服务端验证 inputSchema/parameterSchema，输出再验证 outputSchema 和预算。禁止输入的安全字段沿用现有契约；允许字段不能因与某敏感字段同名就被静默删除。对开放 JSON 的失败必须明确给出原因。

外部及本地产物调用使用独立持久的 reserve/dispatch/returned/accept 状态和真实原生引用。派发前记录原始调用身份；失败恢复只读取原始事实。已返回但本地接受丢失时验证并复用原返回，不重发。UNKNOWN 保存未知事实，不自动重试，即使资源租约到期也不清除未知调用。

复用现有 AsyncJob、资源池、固定 deadline 和租约围栏，不建立线程池或内存生产仓储。工具超时及所有字节/像素/输出预算取平台与工具声明中的更严格值；源文件超过预算在执行前拒绝。Worker 从持久 owner 及独立 IAM resolver 重新校验当前请求者和能力，不伪造登录 session。长外部调用在数据库事务外，最终结果由当前 run/job/attempt 短事务接受。

## 数据、审计与留存

建议新增 `file_parse_tool_debug_session`、`file_parse_tool_debug_run`、`file_parse_tool_debug_artifact` 和必要的原生调用关联表；实际字段和复用范围由实现计划固定，不能将状态或关联塞入无结构 JSONB。

- Session/Run 为技术过程，保存非空 tenant_id/source_app_id、可信 requested_by、真实 async_job_id/execution_reference、不可变工具/目标/输入摘要和明确状态。SYSTEM 无注册 ID，执行来源与请求者分开。
- Artifact 为不可变技术事实，保存真实 File 及父来源、角色、MIME、长度、SHA-256、所属 session/run/native call；绑定/解绑动作由 File 原生协议记录。
- 原生调用关联为技术过程，保存独立原生引用和单次派发身份，不伪造生产 request/artifact 或 Golden Run/Case。
- 所有新增表均为零物理外键，使用 ASSIGN_ID/Long/bigint，设计唯一键、作用域/幂等/状态索引及 CHECK。追加 Flyway migration，不改历史基线。
- 上传会话与终态运行由服务端保留策略确定期限；过期关闭新的输入/执行授权。清理使用已有 AsyncJob 和 File 生命周期机制，先做 owner/状态及 Hold 校验，再显式解绑/删除。活动运行、UNKNOWN 调用及未确认产物不得因普通到期清理丢失必要事实。未被 run 使用的上传有独立过期清理路径。
- 同一事务内核对 run 和 File 绑定，清理与受理/完成使用同一锁顺序；清理失败保留可重试意图，不删除仍有其他活动绑定的对象。

实现时在 AUDIT-ACTOR-001 与数据库表目录登记类型、允许主体和实际测试证据；不新增或扩大主体缺口。

## 验收条件

1. 从目录及详情打开固定版本工具，完成选择文件/填写参数/执行/查看输出与错误，明确区分文件工具和候选工具输入；全部 17 个内置工具代码至少有一个具备资格的新/现有精确版本完成闭环。历史版本不自动切换，旧 Flow 的版本与结果读取回归通过。
2. 参数错误、错误 MIME/大小、页越界、源文件改变、工具实现漂移、未授权目标和依赖缺失，在实际调用前拒绝且保留可修改输入。
3. 双击、超时重提、同键不同正文和同键并发正确；已返回接受丢失和实例重启不重复外部派发；UNKNOWN 不重发，迟到工作不能越过围栏发表结果。
4. 两个 App、同 App 两个租户、不同请求者，以相同工具/文件名/幂等键验证 session、run、文件、输出和错误不串读写；缺少可信 App 必须拒绝。
5. 请求者撤权、权限仅目录读取、仅执行或仅结果读取分别验证；客户端伪造 actor/App/租户和 File 引用无效。
6. 源文件、输入准备、原生调用及产物留存/清理、Hold、并发删除、结果读取与摘要验证形成闭环，不影响既有正式解析和 Golden。
7. 后端领域/应用/Repository/Flyway、自动配置 ApplicationContextRunner 和应用 context smoke test；前端交互/API 严格解析测试。最终运行 Maven clean test、前端 lint/typecheck/test/build、设计门禁、零外键/基线校验与 diff 检查。
8. 真实后端浏览器验证桌面、320px、键盘与 reduced-motion；控制供应商协议测试与真实 OCR/AI 服务验收分别记录，不能将 mock 结果写成真实供应商可用证明。

## 交付顺序与可由实现者决定的事项

先提供可运行的目录/调试抽屉原型，覆盖成功、参数错误、执行失败、资源等待及 UNKNOWN 展示；确认交互后完成独立持久执行和各工具适配，最后联调与全量验证。原型数据必须明确标注，不能替代后端实现。

实现者可以依既有代码决定类名、DTO 分包、共享辅助件提取和具体布局尺寸；这些不得改变独立 owner、全部内置工具代码适配、精确版本不冒用、真实调用、权限隔离、UNKNOWN 不重发和来源/留存边界。

## 可实施性审阅

只读 Builder Check 提出三项重要问题：现有封闭引用协议不能接受独立 owner、候选工具需要完整来源 frame、AI 输出 Schema 目前来自 Profile。上面的“精确版本与独立引用”“结构化测试输入与来源”和“抽取定义”已分别明确决策；用户已批准，实施证据另行记录。
