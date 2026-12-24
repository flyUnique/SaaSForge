# 文件解析单工具在线调试

版本：v1

日期：2026-11-07（Asia/Shanghai）

范围：工具目录中的独立单工具调试；正式阶段编排见 [Stage Tool Flow](stage-tool-flow.md)，样本评估见 [Golden 调试](golden-debug.md)。

## 入口与使用

进入“文档与解析 → 文件解析工具目录”，选择具备在线调试资格的精确工具版本，点击列表或详情中的“调试”。当前 17 个内置工具均使用 v1；正式 Flow、Golden 和在线调试共用同一个注册工具及其 code、version、implementationDigest。目录不再注册调试专用版本，扩展工具仍需显式提供对应的调试适配。

文件工具先选择并上传文件，再填写页码、成员序号、矩形或其他参数；候选工具填写候选 JSON 和转换参数；表达式工具选择注册提供者并配置实际表达式。输入和参数均可使用现有 JSON / Schema 编辑器。OCR/AI 从当前授权目录选择精确执行目标，AI 与版面抽取显式填写输出 Schema；AI 变量按所选模板契约提供。服务器最终验证 Schema、文件、目标、权限与预算。

OCR/AI 的部署连接、App 执行档案、图片模型与共享提示词、私有 MinIO 取图及三个工具的操作示例，见 [OCR / AI 配置与调试](ocr-ai-configuration.md)。实际真实服务结果与访问隔离检查见 2026-11-07 验证记录（历史资料已从开源副本移除）。

表达式结果类型以所选工具的真实输出契约为准，当前 `expression.eval@1` 为 BOOLEAN；提供者支持 NUMBER 或 STRING 不代表该工具版本也支持。工具可在目录中注册其他精确类型版本，但调试入口不会自行创建或替换版本。

点击执行后显示实际受理编号，并按权限读取等待资源、运行、成功、失败或结果未知状态。成功可查看格式化 JSON 和受控产物预览/下载；失败显示安全错误码和说明。数值正文按源 token 编辑和展示，不经过 JavaScript Number 重建。

提交响应丢失时保留同一幂等键和完整命令；重提只查回原运行。参数改变或再次执行必须明确开始新运行。关闭只结束查看，不表示取消任务。可用本人已受理的运行编号继续查看；会话、工具或输入切换后，旧请求与轮询不能覆盖当前界面。

原调试专用 v2 不再接受新会话或新执行。保留期内，已有运行、输出和产物仍按原始版本读取；兼容产物可以作为新的 v1 运行输入，来源版本不会改写。旧会话使用原幂等键重提同一命令仍查回原 Run，不会将命令迁移到 v1。

## 权限与独立归属

- 目录沿用 `file-parsing:profile:read`。
- `file-parsing:tool-debug:execute` 控制创建会话、上传与执行。
- `file-parsing:tool-debug:read` 控制状态、正文和产物读取；仅有执行权不授予结果读取权。
- Session、Run、输入和产物都限定当前可信 App、租户及原请求者本人。新增 API 权限只登记到显式平台 App，不自动给角色授权。

所有入口只允许 SYS_USER/Bearer。Worker 从持久记录恢复请求者，并重新检查 IAM；不创建登录会话，也不把请求者当作实际 SYSTEM 执行者。调试使用真实独立技术 owner，不创建生产解析请求、候选、审核、采纳、通知或 Golden 样本。

调试 File 使用 `OWNER_API` 传输方式：通用文件列表、元数据、下载和签名 URL 入口不能暴露它们。所属调试服务先检查自身 owner，再使用精确 File 绑定、真实状态、长度和 SHA-256 验证内容。该传输限制不恢复 FileBusinessAccessPolicy 或文件权限码。

## API 与执行

统一前缀 `/api/v1/file-parsing/tool-debug`：

| 路径 | 用途 |
| --- | --- |
| `GET /capabilities?toolCode&toolVersion` | 精确版本的实际调试资格、输入方式、Schema 和约束 |
| `GET /targets?kind&pageNo&pageSize` | 当前授权 OCR/AI 目标，最大页长 100 |
| `POST /sessions` | 创建固定工具/实现摘要的输入会话 |
| `POST /sessions/{sessionId}/files` | 检查实际会话 owner 后上传文件 |
| `POST /sessions/{sessionId}/runs` | 幂等受理不可变输入、参数和目标快照，并创建真实 AsyncJob |
| `GET /runs/{runId}` | 当前运行状态、输出可用性及有界产物摘要 |
| `GET /runs/{runId}/output` | 无 envelope 的原始 JSON 正文 |
| `GET /runs/{runId}/artifacts` | 有界分页的实际产物 |
| `GET /runs/{runId}/artifacts/{artifactId}/content` | 独立授权后的原始字节 |

内部 ID、long 字节值使用字符串；elapsedMillis 为有界整数。请求不接受 App、租户、操作主体或 traceId 覆盖值；JSON 正文与参数保留精确十进制。正文响应使用 no-store/nosniff，错误不返回堆栈、凭据或供应商完整响应。

调度使用现有 AsyncJob 与文件解析有界 HEAVY 执行通道，资源准入使用独立 `TOOL_DEBUG_RUN` owner；不新增线程池。OCR/AI 先记录真实原生调用，再允许一次实际派发。明确返回后本地接受失败时复用原事实；UNKNOWN 不自动重发，也不会因资源期限结束就改为已知失败。输出发表始终核对当前 Job、attempt、run、权限和固定 deadline。

在线调试的文件选择、页面选项和测试 JSON 由服务端适配成真实工具输入，再调用目录中的精确注册对象。内部引用使用明确的 Tool Debug session/run、`toolDebugArtifactId` 和校验摘要，不占用正式 artifact/group 或 Golden run/case 身份。候选转换保留工具自身的来源、问题与转换轨迹；分页收集使用有序的测试输入清单，共用分组算法，不制造抽取成功记录，正式 `sourceArtifactIds` 保持为空。

可执行版本和原生事实核对分别处理。版本已移除或实现摘要变化时，Worker 在创建测试输入前拒绝执行；仍可按原持久 identity 核对已经发起的原生调用，不重新派发或发表输出。无未决调用的旧运行收敛失败；仍有未决调用时收敛 UNKNOWN，既有终态 UNKNOWN 保持不变并继续保留相关引用。

原生 Flow 的现行实现 manifest 和内置工具实现摘要均绑定整个文件解析模块构建产物，并保留原操作、转换及外部依赖摘要；调试适配代码也纳入闭包。模块内任意实现变化都可能使原冻结执行失效。部署新构建后，旧冻结执行继续按漂移门禁处理，需正常显式重新验证/发布或开始新调试会话，不能自动换版或改写旧摘要。历史结果读取不重新编译，也不改写原计划。进程硬退出的运行沿原 AsyncJob timeout 收敛，不为恢复伪造额外 claim 或重新派发未知调用。

会话默认 15 分钟；命令最多 256 KiB、上传最多 20 MiB、运行技术文件累计最多 64 MiB。工具、平台、具体执行目标可收紧这些预算。终态技术文件默认保留一天，活动运行、未确认调用和 Hold 仍阻止普通清理。原始预留、上传中与已发表文件有各自的持久 staging 和清理来源，不依赖进程内补偿。

整体 Run 的排队与输入准备使用冻结的运行策略时限；真正调用工具时还单独应用该精确 descriptor 的执行时限，两者都不能延长原 Run deadline。独立 TEST_INPUT、OUTPUT 和 EVIDENCE 属于调试技术文件预算，不占用纯工具所声明的产物预算。

## 数据与验证边界

Session、Run、file staging、native call 为技术过程；accepted Artifact 为不可变技术事实。tenant_id/source_app_id/requested_by 非空，真实 SYSTEM/NULL 执行引用、AsyncJob 和 File 身份独立保存。五张表及新权限由增量 migration 建立，历史基线不改写、无物理外键；分类见[表目录](../../scope/database-table-inventory.md)与 [AUDIT-ACTOR-001](../../scope/quality-gates-scope.md#审计主体基线-audit-actor-001)。

本次统一工具版本沿用这些记录与权限，不新增迁移，也不修改旧 Session、Run、Artifact 或冻结定义。

逐页验收请从[交互原型登录页](../../prototypes/README.md)进入，选择“演示租户”，打开用户菜单中的“平台配置 → 文档与解析 → 文件解析工具目录”。点击列表中的“调试”，或从详情进入“在线调试此版本”。选用本地演示数据，关闭抽屉后可凭运行编号查看结果。示例 PDF 固定为两页，OCR 和 AI 使用模拟结果，不会向外部服务传送文件。

需要单独复现等待资源、失败或结果未知时，可在 admin-web 的 Vite 开发服务上访问 `/preview/file-parsing-tool-debug.html`。这个开发用页面使用独立的测试数据。两种方式都复用生产调试抽屉，真实服务的处理结果与权限需要另行验证。
