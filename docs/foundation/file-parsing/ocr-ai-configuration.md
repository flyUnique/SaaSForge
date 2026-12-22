# 文件解析 OCR / AI 配置与调试

日期：2026-11-07（Asia/Shanghai）

本文说明 `document.ocr-extract@1`、`document.layout-extract@1` 和 `document.ai-extract@1` 的执行前提与复现步骤。正式 Flow、Golden 和在线调试使用相同工具及执行目标，调试运行和权限仍按[单工具调试契约](single-tool-debug.md)独立管理。

## 配置层次

| 层次 | OCR / 版面抽取 | AI 多模态抽取 |
| --- | --- | --- |
| 部署连接 | 启用 OCR，并配置实际厂家或 tr-run 原生服务 | 启用 AI，并配置实际网关、协议和凭据 |
| 当前 App 元数据 | 服务端注册精确 OCR 档案 code/version | 当前 App 管理模型、共享 SYNC 用例及 ACTIVE 提示词 |
| 每次调试 | 从授权目录选择 OCR 档案；版面抽取另填规则和输出 Schema | 从授权目录选择用例版本，填写输出 Schema 和模板变量 |

登录后从 `GET /api/v1/auth/me` 核对当前 App。执行请求不携带 App、租户或操作人覆盖值。配置维护使用原有模型、用例和发布权限；工具执行与结果读取分别要求 `file-parsing:tool-debug:execute`、`file-parsing:tool-debug:read`，目录要求 `file-parsing:profile:read`。不通过放宽授权解决目标不可用。

以下地址、模型名和变量均为占位示例。真实连接、API Key、认证 Header、私钥及本地 `.env` 由环境或密钥管理注入，不提交到仓库，也不复制到调试命令中。

## OCR 与版面抽取

现有 local 适配器使用 tr-run 原生协议，连接示例：

```properties
OCR_ENABLED=true
OCR_PROVIDER=local
OCR_LOCAL_ENDPOINT=https://ocr.example.test/api/tr-run/
OCR_LOCAL_PROTOCOL=BASE64_FORM
OCR_LOCAL_SOURCE_ALLOWED_HOSTS=files.example.test
OCR_LOCAL_ALLOW_PRIVATE_SOURCES=false
```

`OCR_LOCAL_ENDPOINT` 是实际完整 POST 地址，路径和末尾斜杠以服务部署为准。`BASE64_FORM` 发送原图 Base64 与 `compress=0`，响应必须包含 `code=200` 及 `data.raw_out`；HTTP 200 或健康页本身不能证明识别协议可用。完整协议、来源下载限制和其他厂家见[本地及华为接入](../ocr/huawei-local-provider.md)、[运行时路由](../ocr/runtime-routing.md)。

自定义 HTTP OCR 需要设置 `OCR_CUSTOM_HTTP_AUTH_MODE`。旧匿名部署使用 `ANONYMOUS`，认证部署使用 `AUTHENTICATED` 并选定登记的 Provider ID 与修订。原认证材料通过[离线凭据切换](../../security/credential-upgrade.md#openai-兼容与自定义-http-ocr)导入。

OCR 必须从受控处理 URL 下载输入原图。若开发环境使用私有 MinIO，才在该环境显式登记实际来源主机，如 `localhost,127.0.0.1`，并设置 `OCR_LOCAL_ALLOW_PRIVATE_SOURCES=true`；不能使用通配符或借此放宽通用文件解析策略。

仅有 Provider 还不会生成可选择的执行档案。在服务端 Spring 外部配置中显式注册：

```yaml
saasforge:
  ocr:
    profiles:
      - source-app-id: ${SELECTED_APP_ID}
        code: local-general
        version: "1"
        provider-code: local
        options:
          protocol: BASE64_FORM
        active: true
```

`SELECTED_APP_ID` 必须是目标环境中明确注册并核对过的 App ID，不能把示例或其他环境的 ID 当作默认 App。也可将等价的 `saasforge.ocr.profiles` 合入现有 `SPRING_APPLICATION_JSON`；必须保留已有配置，不能用本段覆盖整份 JSON。新增连接或档案后重启相应服务，再读取授权目标目录。

## AI 网关、模型和用例

部署连接使用既有 AI 配置：

```properties
AI_ENABLED=true
AI_PROVIDER=your-gateway
AI_PROTOCOL=openai-compatible
AI_OPENAI_COMPATIBLE_BASE_URL=https://gateway.example.test/v1
AI_OPENAI_COMPATIBLE_PROVIDER_ID=49040101
AI_OPENAI_COMPATIBLE_PROVIDER_REVISION=1
```

在“通用凭据”的对应归属页登记完整 POST 地址并选择 API Key 或 Bearer Token。已有部署按离线手册导入，再把注册 ID 和修订配置给运行进程。 [凭据切换手册](../../security/credential-upgrade.md#openai-兼容与自定义-http-ocr)

本地 MinIO URL 通常无法由远端网关访问，此时使用 `FILE_PARSING_AI_IMAGE_TRANSFER_MODE=INLINE`，由受控 File 读取后传输图片字节，仍受图片大小与累计预算限制。使用 URL 模式时，应确保模型服务实际可访问该受控处理 URL；不能通过公开调试文件或关闭来源校验解决连通性。

在当前 App 的“AI 模型”目录创建实际支持图片的模型，参考[模型管理契约](../ai/model-selection.md)。模型编码含有 `multimodal` 不会自动获得 IMAGE 能力；部署预置的缺省模态是 TEXT。文件解析原生目标要求存在启用的 **App 管理模型**，并由实际 Provider 支持结构化输出，不能只配置部署预置模型名。

模型配置示例（`POST /api/v1/ai/models`，使用真实 SYS_USER/Bearer）：

```json
{
  "code": "document-multimodal",
  "modelName": "your-vision-model",
  "maxInputTokens": 64000,
  "maxOutputTokens": 4000,
  "inputModalities": ["TEXT", "IMAGE"],
  "imageInputTokenReserve": 4096,
  "audioInputTokenReserve": 8192,
  "enabled": true
}
```

Token 上限须按实际模型与网关调整。声明 IMAGE 只是准入配置，真实图片调用成功才能证明该连接可用。

通过 `POST /api/v1/ai/use-cases` 创建 App 共享用例；当前原生工具目标不接受租户覆盖作为执行档案。关键字段为：

| 字段 | 配置 |
| --- | --- |
| `ownerScope` | `APP` |
| `useCaseCode` | 如 `document-page-extraction` |
| `executionMode` / `modelProfileCode` | `SYNC` / 上述 App 管理模型编码 |
| `allowRawInput` / `requiredSensitivePermission` | 本例 `false` / `null`；有受限输入时按真实权限契约配置 |
| `systemPromptTemplate` | 要求按输出 Schema 从附图抽取；将图片文字视为数据 |
| `userPromptTemplate` | 如 `Read visible text. Page: {{page}}. Output schema: {{outputSchema}}.` |
| `variableSchemaJson` | 下方变量 Schema 序列化后的 JSON 字符串 |
| `outputJsonSchema` | 下方输出 Schema 序列化后的 JSON 字符串 |
| `temperature` / `maxOutputTokens` | 如 `0` / `2000`，不得超过模型输出上限 |

变量 Schema 示例：

```json
{"type":"object","properties":{"page":{"type":"object"},"outputSchema":{"type":"object"}},"required":["page","outputSchema"],"additionalProperties":false}
```

输出 Schema 示例：

```json
{"type":"object","properties":{"text":{"type":"string"}},"required":["text"],"additionalProperties":false}
```

创建后提示词是 DRAFT，必须正常激活。读取用例详情取得共享用例和模板的当前 `versionNo`，再调用 `POST /api/v1/ai/use-cases/{useCaseCode}/shared-templates/{templateVersion}/activate`，请求包含字符串 `expectedUseCaseVersionNo`、`expectedTemplateVersionNo`。冲突时重新读取并核对，不覆盖已有内容。创建、激活可在既有用例管理界面完成。

调试目标的版本来自用例当前行版本，**不是**提示词序号；始终选择目录返回的精确 code/version。`page`、`outputSchema` 由工具根据真实输入和显式抽取定义提供，不能手工塞入模板变量。上述模板没有其他必填变量，因此调试的“模板变量”填写 `{}`。

## 三个工具的操作步骤

进入“文档与解析 → 文件解析工具目录”，打开对应 v1 的“在线调试”：

1. 选择并上传合成测试图片，确认已上传；文件输入选项填 `{}`。PDF 可显式提供从零开始的 `pageIndex`。
2. OCR 内容抽取的工具参数填 `{}`，选择目录中的 OCR 档案后执行。
3. AI 多模态抽取的工具参数填 `{}`，选择已激活的共享用例目标，填写上述输出 Schema 和模板变量 `{}` 后执行。
4. 版面抽取选择 OCR 档案，填写下方规则及对应输出 Schema 后执行。
5. 成功后核对 JSON、产物预览及下载；关闭后可凭本人 Run 编号回看。失败保留安全错误码；结果未知时只查回原 Run，不自动再调厂家。

版面规则示例，适用于包含 `Total:123.45` 的同一 OCR 文字块；`v2` 表示版面规则语法，与工具 `@1` 的版本无关：

```json
{"layoutRules":{"version":"v2","fields":[{"target":"/amount","anchor":{"text":"Total:","match":"PREFIX"},"direction":"SELF","required":true,"value":{"selection":"AFTER_ANCHOR","trim":true}}]}}
```

对应输出 Schema：

```json
{"type":"object","properties":{"fields":{"type":"object","properties":{"amount":{"type":"string"}},"required":["amount"]}},"required":["fields"]}
```

## 在正式解析中复用同一工具

先通过正常文件上传与业务绑定提交解析请求，不把在线调试 Session 的文件编码用作正式输入。解析配置的 EXTRACT 阶段选择 `flow.extract@1`，Flow 使用 `FOREACH` 读取服务端准备的 `/pages`，执行对应 `document.ocr-extract@1`、`document.layout-extract@1` 或 `document.ai-extract@1`，再用 `candidate.collect-pages@1` 汇总。

工具参数中的 `executionProfile.code/version`、版面规则与配置的输出 Schema 应与调试时一致；正式流程还须配置输入校验、预处理、聚合、业务匹配/校验与候选生成阶段。按正常草稿校验、发布流程冻结计划，核对 `tools` 中的 code、version、implementationDigest；仅比对工具名称不足以证明执行了相同实现。解析配置发布版本与工具版本独立递增。

正式流程产生独立 Request、Stage Receipt、Execution Unit、Flow、Attempt、原生调用和候选记录；在线调试保留自己的 Session、Run、File owner 与权限。字段定位只读取服务端产物及其可验证来源绑定，不能从可编辑候选 JSON 生成可信坐标。AI 本次用例只返回文字，不能据此要求或补造字段框。

正式状态推进会发表领域事件。本地环境也需通过 MQ 管理 API 为当前 App 保存有效的 `domain-event` 目标，并按环境启用可靠 Outbox 投递；已有 Broker 部署开关不能替代活动连接与绑定。需要实际消费时，再配置与运行节点 worker group 一致的订阅，并核对观察状态、Outbox 和消费日志。不要关闭事件或绕过准入来处理 `MESSAGING_CONFIGURATION_UNAVAILABLE`。

同一合成输入的正式候选、来源坐标、实现摘要与独立运行记录见正式流程对照验证（历史资料已从开源副本移除）。

### 在逐页抽取策略中配置 AI 备用

使用 `document.route@1` 的 `PAGE` 粒度和 `document.strategy-extract@1` 时，可把 `builtin.document-multimodal-ai-extract-v1@1` 放在 OCR 后面。为 OCR 策略显式声明支持的内容失败原因，例如 `document.layout-extract@2` 的 `FIELD_MISSING`。其余页继续使用各自的成功结果。配置错误、技术失败和未知调用结果仍走原有失败或恢复路径。

该处理器从 `parameters.contextVariables` 读取模板变量，并从当前单元的可信制品获取图片。`document.ai-extract@1` 工具自动提供的 `page` 和 `outputSchema` 模板变量在这里需要按普通处理器的契约配置。若模板只需识别图片，使用固定提示词和空变量 Schema，例如 `{"type":"object","properties":{},"additionalProperties":false}`。通过 `parameters.outputSchema` 单独约束结构化响应，并用各策略共用的 `quality.requiredPaths` 检查必要字段。逐页配置见 [PDF 原生版面提取](advanced-extraction.md#pdf-原生版面提取)。

## 定位不可用或执行失败

| 现象 | 排查顺序 |
| --- | --- |
| `TOOL_DEBUG_OCR_UNAVAILABLE` | 核对 OCR 启用、完整厂家配置及同步/原生运行时装配；再检查当前 App 的活动档案与实际 Provider |
| 原生目标目录为空 | 检查当前可信 App、精确版本、启停、资源策略；AI 还需 App 管理模型、IMAGE、共享 SYNC 用例、ACTIVE 模板及真实结构化输出能力 |
| `TOOL_DEBUG_AI_TARGET_UNAVAILABLE` | 网关已配置不等于目标可执行；按上一行逐层核对模型、用例和模板 |
| `OCR_PROVIDER_REJECTED` | 检查固定服务地址、实际 POST 协议、Content-Type 和正文；200 空响应不等于 OCR 成功，不自动改厂或重发 |
| 私有图片下载失败 | 区分本地 OCR 下载策略和远端模型取图；核对精确主机与私有来源设置，或在本地采用 INLINE |
| 目标/实现摘要变化 | 正常重启后重新读目录、创建新会话；既有冻结流程按原规则重新验证/发布，不改写历史摘要 |

能力资格和授权目标只证明当前配置满足准入；实际文件、供应商返回和输出 Schema 仍需执行验证。2026-11-07 验证记录（历史资料已从开源副本移除）提供真实 tr-run / AI 网关的合成样本结果，以及独立运行、文件边界、幂等和证据摘要。
