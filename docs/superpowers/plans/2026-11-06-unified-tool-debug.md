# 文件解析统一工具版本实施计划

Spec: `docs/superpowers/specs/2026-11-06-unified-tool-debug-design.md`

## Global Constraints

同一精确注册对象与 descriptor/digest 同时支持正式流程和 TOOL_DEBUG；目录仅 17 个内置 v1。独立 owner、记录、权限、保留及 UNKNOWN 语义不变。不得重标历史版本、伪造正式/Golden 引用、重派发未知调用、重写 migration 或冻结定义。所有操作限当前隔离工作树，禁止重启主服务、修改本地凭据和数据库。同一构建树的 Maven 通过当前任务的共享 backend-build.lock 串行执行；应用验收可使用逐文件校验一致的独立构建副本及独立锁，禁止并发写共享 target。

## Task 1: 统一后端执行契约与历史恢复

工作目录为仓库根目录。先读 spec 和本任务目录的 formal-contract-recon.md（如未生成，查看实际 owning source），以及 AGENTS 必读文档的相关章节。不得派生子代理。

采用测试先行：先新增证明当前目录34/调试v2不符合17个共享v1的失败测试，记录 RED；逐步实现 GREEN。

1. 删除 `FileParseStandaloneDebugTool`、调试 catalog wrapper、compiler 中专用拒绝和额外17个v2注册。BuiltinToolDebugOperations 接收真实 FileParseToolRegistry，绑定其17个内置工具的精确对象并调用真实 execute。扩展工具继续按精确版本适配，无fallback。
2. 增加封闭 TOOL_DEBUG artifact/target/projection/frame/source-ref schema 和 owner 校验，保持正式与Golden变体可编译；严禁 debug ID 占用生产/Golden字段。共享schema用户同步，原冻结定义不改写。
3. 新增最小可信 debug input/port adapter。文件输入可保留便捷pageIndex/memberOrder界面，由服务端准备真实工具输入。纯candidate/transform/collect工具执行真实工具逻辑；collector构造有序清单且生产sourceArtifactIds为空。expression使用现有Flow expression适配能力并调用真实ExpressionEvalTool，保留receipt验证。native/preprocess调用相同共享算法kernel，移除复制crop/page-projection逻辑；独立文件存储/原生identity/lease保持。
4. 同一注册 descriptor/digest 包含新适配/共享kernel实现闭包，capability直接返回其身份。不得只把原v2结果标成v1；工具输出按真实descriptor schema验证。保留FailureKind，UNKNOWN不转换成普通失败。
5. 引入不依赖可执行版本的原生事实reconciler，在ToolDebugService创建TEST_INPUT前检查精确可执行/digest；旧v2不存在时不能recoverReturned重执行或新建输出。旧幂等命令返回原Run，历史输出可读/复用。已知返回只核对并失败；未决与终态UNKNOWN继续保留且不重派发。
6. 更新受影响后台测试，不用删掉有意义的断言换取通过。增加：精确注册实例调用、17工具结果、正式/Golden/current schema与混合身份拒绝、老v2升级后历史/复用/停止执行、三维owner隔离与已知/未知原生恢复。
7. 使用 `.superpowers/sdd/2026-11-06-unified-tool-debug/run-recorded-backend.py` 或 `with-backend-lock.py` 串行运行聚焦测试（JAVA_HOME Java21），记录命令和数量；不要跑全量，最终统一验证由控制器执行。禁止改主checkout/数据库/服务。自审后提交本任务代码（不含敏感文件），写详细 task-1-report.md，包含RED/GREEN、修改、风险与命令。返回简报。

## Task 2: 前端当前v1与历史v2显示

依赖Task1后端契约，API DTO不变。工作目录同Task1；不得派生代理。

- 移除 catalogue model 的 independent-tool-debug/v2 特判，保留真实builtin v1文案与未知版本回退。预览当前17工具改用v1，不动expression dialect或其他profile版本。
- 更新调试入口、API、Drawer测试的当前工具为v1；保留历史v2 fixture与sourceToolVersion标签，证明新v1复用旧v2产物且原身份不重标。
- 覆盖same-code wrong-version polling拒绝、精确version/digest切换忽略晚响应、历史v2在当前不可执行时仍可读。保留无执行权限和跨owner通道隔离。
- 不可用提示改为能力/目标可用性引导，避免统一要求“换一个版本”。当前 expression.eval@1 是 BOOLEAN 契约；界面从所选工具 descriptor 的输出 value 类型限制结果类型和提供者，禁止为17个目录内未注册的其他类型自动造版本；历史v2表达式仍可读。
- 历史v2不可执行覆盖 capability请求拒绝（精确版本不存在）和supported=false两种状态，不仅是后者。
- 聚焦测试先RED后GREEN，运行lint、typecheck和相关测试。全量test/build由最终统一验证。自审提交并记录task-2-report.md。只改frontend，禁止后端/数据库/服务。

## Task 3: 整体验证与说明

- 审查前两任务，修正真实缺陷，更新当前功能文档，历史设计/验证记录保留时点。
- 固定源码后运行文件解析及依赖模块完整clean test、应用关键装配/权限/正式与Golden HTTP链路专项，前端lint/typecheck/test/build、设计门禁、零外键与diff检查；失败必须定位修复，外部环境限制准确记录。不将模块全量与应用专项称为全仓后端全量。
- 在受控独立本地服务验证目录17个v1、文件上传/参数/执行/输出/错误、跨Run产物复用、历史v2只读；验证同版本的正式Flow与TOOL_DEBUG两条实际路径。先原型后实际界面；不伪造API成功。
- 输出可复核验证记录，说明外部OCR/AI供应商未配时的边界。保留用户主服务直至实施验证需要的已授权操作，不擅自影响其他服务。

- 验证通过后，沿用本对话此前明确的提交、合并 master、推送及本地服务重启要求；先核对主工作树与远端状态，保留现有配置和历史记录，再验证升级后的真实 v1 执行及 v2 历史复用。
