# AI 模型选择契约

日期：2026-10-15

## 模型来源

模型选择使用带可信 App 的 `AiModelProfileRegistry`。后台在 `/platform/ai/models` 维护 App 模型目录，每个档案包含稳定编码、网关模型名称、输入模态、输入／输出 Token 上限和启停。网关标识由 `saasforge.ai.provider` 指定，路由、协议及凭据由服务端配置；模型管理不接收供应商连接、网关地址、Header 或密钥。

有效目录按编码依次读取当前 App 管理配置、`saasforge.ai.model-profiles` 部署预置和全局网关模型。App 同编码模型停用会屏蔽共享条目，未知或停用编码明确拒绝。后台新增的编码无需在部署配置中再登记。同编码的 App A 与 App B 私有模型独立；业务场景继续使用原有 App 共享配置和租户覆盖。

`GET /api/v1/ai/model-profiles?pageNo=1&pageSize=20` 需要 SYS_USER Bearer 登录与 `ai:use-case:read` 权限，并要求可信 App 和租户上下文。响应使用统一 `PageResult`，条目字段为 `code`、`providerCode`、`modelName`、`inputModalities`、`maxInputTokens`、`maxOutputTokens`，不返回 API Key、认证 Header、Base URL 或原始配置对象。Agent 的 `/api/v1/agent-model-profiles` 同样分页，保留原条目契约及 Agent 权限校验；前端完整遍历分页并验证会话未改变，用例选择器在加载完成后本地搜索选项。

## 后台模型管理

管理列表与历史分页读取，最大页大小 100；权限为 `ai:model:read`、`ai:model:write` 和 `ai:model:disable`，资源 `ai:model`。菜单级授权使用显式 App 的 `MENU` 聚合权限 `ai:model:*`，不自动授予任何角色。写入只允许 ADMIN 管理租户中的真实 SYS_USER Bearer 主体并校验当前 App 的 ALL 数据范围；后台不发送 App/租户或操作主体覆盖值。创建停用模型也要求停用权限，避免通过同名配置屏蔽部署预置来绕过授权。

| API | 用途 |
|---|---|
| `GET /api/v1/ai/models` | 当前 App 管理目录，支持分页及搜索 |
| `GET /api/v1/ai/models/deployment-defaults` | 只读部署预置，不复制到每个 App |
| `GET /api/v1/ai/models/gateway` | 分页读取当前网关的全局同步模型 |
| `POST /api/v1/ai/models/gateway/sync` | 平台超管一键导入，返回新增与跳过数量 |
| `POST /api/v1/ai/models` | 创建当前 App 模型，可与部署预置同编码 |
| `PUT /api/v1/ai/models/{code}` | 修改配置，携带 `expectedVersionNo` |
| `POST /api/v1/ai/models/{code}/enable`、`disable` | 显式启停，携带 `expectedVersionNo` |
| `GET /api/v1/ai/models/{code}/revisions` | 分页读取不可变完整修订与真实动作主体 |

模型编码创建后不改名。保存没有实际变化时不增加版本或修订；有变化时在同一事务内保存 `ai_model_profile` 和 `ai_model_profile_revision`，创建主体不变，修订记录真实 SYS_USER 与 Clock 时间。版本冲突返回明确错误，前端保留输入并要求取得最新版本后重试。

管理页面复用共享交互组件：同步防重复提交、失败保留输入、未保存关闭确认、只读权限、会话变化和迟到响应隔离。部署预置只有查看和作为新 App 配置起点的作用，编辑模型不会更改部署文件或网关凭据。

## 从模型网关同步

ADMIN 管理租户中的 `SUPER_ADMIN` 可在「AI 模型管理」点击「从模型网关同步」。目录读取需 `ai:model:read`，同步需 `ai:model:write` 与 ALL 数据范围。服务端用当前会话请求部署选择的 OpenAI 兼容网关，只读取 `GET <base-url>/models`。请求体和查询参数均无需提供字段。

- 环境变量直连使用同一基地址和 `AI_OPENAI_COMPATIBLE_API_KEY` 读取模型目录。
- 使用通用凭据时，在「平台配置 → 凭据与外部账号」登记全局 HTTP 服务商，协议选择「OpenAI 模型目录」，服务商编码与 `AI_PROVIDER` 一致，填完整模型列表地址，例如 `https://gateway.example.test/v1/models`，绑定可读模型目录的 API Key 或 Bearer 凭据。
- 将登记 ID 配置为 `AI_OPENAI_COMPATIBLE_MODELS_PROVIDER_ID`。非首个修订同时设置 `AI_OPENAI_COMPATIBLE_MODELS_PROVIDER_REVISION`。推理与目录读取分别授权各自的 HTTP 方法和精确地址。
- 新模型按文本输入、16,000 输入 Token 和 2,000 输出 Token 启用，所有 App 的有效模型目录立即可见。适合做编码的网关模型 ID 直接使用，其他有效 ID 使用稳定散列编码，推理仍发送原始模型名。
- 同步按模型 ID 去重，跳过已有全局模型、部署预置冲突及无法存储的 ID。已登记条目保留，包括网关后来省略的条目。App 可创建同编码配置调整本 App 的模态、额度或状态。
- 同步的全局配置和首次修订在同一事务内写入现有模型主表及修订表，显式使用 `GLOBAL` 作用域和空 `app_id`。修订记录同步操作人、时间和完整配置。

## 部署预置

默认初始化文件声明的档案为 `structured-default` 和 `multimodal-default`，实际模型通过 [AI 环境变量](../../scope/environment-variables.md) 配置。新增档案可以通过 Spring 外部配置声明，例如：

```yaml
saasforge:
  ai:
    model-profiles:
      text-large:
        model: your-text-model
        max-input-tokens: 32000
        max-output-tokens: 4000
        input-modalities: [TEXT]
      vision:
        model: your-vision-model
        max-input-tokens: 64000
        max-output-tokens: 8000
        input-modalities: [TEXT, IMAGE]
```

这些名称仅示意可选部署预置的结构；修改预置需重启，而后台模型维护不需重启。管理员填写网关实际支持的模型名和限额。网关配置完整时允许没有任何部署模型，模型由后台创建；未配置网关时管理目录仍可维护，有效选择目录不冒充可用的推理能力。

`input-modalities` 缺省为 `[TEXT]`；档案编码含有 `multimodal` 不会自动开启图片或音频。管理员应按模型实际支持能力显式声明模态。

## 用例模型配置

AI 用例详情的租户覆盖提供独立模型选择器。可以按网关模型名称或编码搜索，查看输入能力和 Token 上限。没有模型时显示配置提示；已选择的档案下线时保留原编码并明确提示，不自动切换到首个可选模型。目录加载失败不会阻止查看用例，错误目录不会继续作为可保存选项。

```http
PUT /api/v1/ai/use-cases/{useCaseCode}/model-profile
Content-Type: application/json

{
  "modelProfileCode": "vision",
  "expectedUseCaseVersionNo": "3"
}
```

更新需要 `ai:use-case:write` 权限。服务端从可信安全上下文解析 App、租户与 SYS_USER 操作人，只更新当前租户覆盖的模型编码及修改主体／时间／版本，不修改 App 共享配置或其他租户、App。缺少租户覆盖需先创建覆盖；切换不要求存在提示词草稿。缺少版本号、未知模型或版本冲突会拒绝更新；不接受客户端提供路由、密钥或操作主体。

模型保存后用于后续调用；已经创建的结构化调用及异步任务继续使用创建时的模型名和请求快照，实际执行仍检查模型当前可用性，停用不会绕过。提示词草稿仍单独保存和激活，模型保存不会清空未保存的提示词输入。保存失败保留选择，重复点击只发起一次提交，保存中禁止退出与编辑；未保存选择在退出时需要明确放弃。

已受理请求的重复提交和可恢复模型重试保留原模型、有效输出预算和超时；目录修改本身不会使相同输入变成幂等冲突。调用方的原始输出预算和显式超时独立进入请求身份，改变消息、变量、schema、工具、温度或模型编码等实际输入仍拒绝复用原幂等键。

## 调用与证据

结构化 AI 服务通过当前 App、租户的有效用例解析模型档案，生成同步请求或异步调用快照。模型名称、档案编码和实际输出限额进入请求与调用记录；实际输出上限为提示词上限与模型档案上限的较小值。输入模态由档案声明，相关调用入口继续执行原有模态与能力准入。

模型配置和提示词版本具有不同生效边界：用例配置保存即改变后续模型选择，提示词激活才改变运行模板。调用日志按实际使用的模型记录；不能把当前档案映射解释为历史调用当时的模型。

请求和响应普通内容以 JSON 文本按保留策略保存；原文查看需要当前敏感信息权限；中央访问摘要已取消，后续按[明确用例](../audit/integration-design.md)接入。模型选择目录不包含调用原文。密钥仍遵循 [现行存储与审计规范](../../scope/coding-standards.md#日志安全和审计规范)。Agent Studio 的模型选择继续由 Agent 模型目录与已发布 Release 控制，普通用例切换不会重写 Agent Release。Agent 在组装一次运行时固定 SDK 模型及上下文压缩预算，该次运行的多轮调用和证据共同使用这个快照，并在每次实际调用前复核当前目录可用性；新启动的运行读取最新目录，避免在已有运行中途更换模型或预算。

元数据发布绑定区分 App 管理模型与显式 GLOBAL 模型。全局网关模型和部署预置都按 GLOBAL 绑定。完整能力、Token 限额与部署网关指纹共同参与校验，App 管理模型另外校验 App 与修订版本。App 模型改名后再改回相同内容仍会推进修订，使旧绑定证据失效。

## 验证边界

跨环境元数据发布通过所属 AI 安装服务准备和生效：准备只校验完整提示词、变量与输出 schema、精确温度、输出预算和目标模型，不调用会保存用例配置的草稿接口。正式应用在同一事务内推进提示词与 UseCase 配置的真实行版本，并切换实际运行选择。模型及敏感权限使用目标环境的显式绑定；部署配置、权限定义和租户授权发生变化后必须重新准备与预览。

导出精确历史提示词时，提示词正文和导出时当前 UseCase 配置分别冻结摘要，配置边界固定标记为 `CURRENT_USE_CASE_AT_EXPORT`。当前配置不能解释为该提示词发布时的配置。已发布与退役正文保留且不可改写或删除；恢复既有内容生成新的实际发布版本，不把 RETIRED 行重新激活。首次安装的撤回保留历史与真实撤回动作，运行选择按合格撤回记录恢复逻辑缺省；租户覆盖撤回后恢复 App 共享选择，普通禁用覆盖仍屏蔽共享选择。完整契约见[统一元数据发布](../metadata-release/publication.md)。

回归覆盖模型目录、可信权限上下文、两个 App 与两个租户隔离、未知档案、乐观锁冲突、独立于提示词的模型切换、同步／异步快照和前端保存交互。外部模型服务的实际可用性取决于部署网关、模型和凭据，不能由目录选择或本地 fixture 测试代替。

2026-10-02 历史验证（不代表本次后台目录改造的验收结果）：

| 层级 | 结果 |
|---|---|
| 后端 AI 应用服务／HTTP／调用／目录／生命周期回归 | 65 项通过，0 失败、0 错误 |
| PostgreSQL 真实持久化与版本 CAS | 6 项通过，包括模型切换、跨 App 隔离、动作主体和同模型无变更保存 |
| 前端 AI API 与用例／调用页面 | 36 项通过，覆盖选择、空目录、未知模态与 Token 限额、保存失败、重复点击、草稿保留、退出确认 |
| 类型检查、生产构建、ESLint、前端设计门禁 | 通过；构建保留现有大分包提示 |
| 本地服务 | 已重启，健康检查 UP；真实模型目录与用例列表均返回空数组 |
| 浏览器交互夹具 | 1280px／320px 验证选择与保存、提示词保留、退出确认；320px 无页面水平溢出。未调用外部网关 |

后端回归通过 Maven `saasforge-app -am` 执行上述 AI 测试类；数据库验证使用 `AiMetadataConcurrencyPostgresTest` 的独立 PostgreSQL Testcontainers。前端通过 `admin-web/vitest.config.ts` 执行 `aiUseCaseApi`、`aiInvocationApi`、AI 用例页与 AI 调用页测试，构建命令为 `corepack pnpm build`。

跨环境提示词发布保留源模型的输入模态与输入预算，输出预算至少满足冻结提示词的 `maxOutputTokens`。目标模型还必须提供文本和多消息能力；接收端从实际提示词内容校验最低要求，不能仅信任包内可被弱化的能力声明。App 级敏感权限引用不能解析为租户私有权限。

发布检查在数据库中计算全部原生历史行的稳定有序摘要，并读取当前精确选中的提示词正文。历史草稿的正文、归属、状态、计数器和操作事实变化都会使原有准备失效；历史数量增长不会导致全部正文被搬入 Java 发布状态。缓存只承载精确版本内容，运行时选版与发布检查仍读取真实数据库事实。

已有作者配置但尚无 ACTIVE 提示词，是独立的未发布状态。首次发布保留原有草稿；撤回恢复原配置、原选版序号和启停设置，不把这个状态等同于资源原先不存在，也不重新激活 RETIRED 历史正文。

### 2026-10-15 后台模型目录验证

| 层级 | 本次结果 |
|---|---|
| 后端完整覆盖与失败项复验 | 11588 项：11584 通过、4 项外部集成按条件跳过；复验后无剩余失败或错误 |
| 模型目录与运行时聚焦回归 | 覆盖两 App 隔离、停用覆盖、真实 SYS_USER、版本冲突、不可变修订、空部署预置及缺失 Provider；快照与生命周期聚焦 60 项通过 |
| 真实 PostgreSQL 与受控统一网关 | 4 项通过；原生登录后维护模型、不同场景发送不同模型名、修改后同步重放与异步重复提交、排队快照、租户覆盖及停用拒绝；初始化在 PostgreSQL 16／18 验证 |
| 前端完整回归 | 379 个文件、3253 项全部通过 |
| 前端静态门禁 | lint、typecheck、build、设计检查通过；保留现有大分包提示 |
| 浏览器 | 1280px／320px 两项完整流程通过；创建失败保留输入、重复提交保护、编辑、历史、启停及场景选择保存，无页面水平溢出 |
| 工作区 | 独立工作区完成验证，未修改主干服务、实际环境配置或现有数据库；未提交、合并或推送 |

后端执行 Java 21 Maven `clean test`，使用完整临时源码副本；仅在验证副本把 App 测试 `forkCount` 从 1 改为 4，保留 `reuseForks=false`，仓库 POM 未改。原始全量记录 11548 项、3 个断言失败和 1 个基础设施错误：两处旧基线分别未计入新增的 4 个权限和 1 条迁移；知识库测试在连接 Testcontainers Ryuk 时尚未执行测试正文。更新基线及真实迁移来源断言后，权限审计 3 项、钉钉升级 4 项、知识库 41 项完整复验均返回 `BUILD SUCCESS`。表中完整覆盖按这三个测试类的成功复验替换原失败记录，保留原始日志，不表示原始全量命令一次通过。

前端在 `admin-web` 使用 `VITEST_MIN_THREADS=1 VITEST_MAX_THREADS=2 corepack pnpm test` 保持默认线程隔离，再执行 `corepack pnpm lint`、`typecheck`、`build` 和 `check:design`。浏览器使用受控 API fixture；后端网关验证实际发送本地 HTTP 请求。这些结果不代表真实公司网关或生产环境验收。

### 2026-10-15 Agent 真实公司网关补充验证

后续使用用户已配置的公司网关完成 Agent 文本、多轮、压缩、图像、音频、工具、审批与重启恢复，并修复 Studio Web 字段、预览版本关联和窄屏布局问题。详见 本地真实网关验证报告（历史资料已从开源副本移除）。该报告单独记录真实网关、受控本机 MCP、回归复验及单一有效模型的验证边界，不改变以上历史记录。
