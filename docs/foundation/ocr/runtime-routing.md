# OCR 运行时厂家路由

日期：2026-10-26。OCR 厂家可以同时注册；业务在每次调用或已发布的文件解析 Profile 中选择厂家，结果仍遵循[统一版面与来源契约](layout-contract.md)。

## 注册与默认值

启用 `OCR_ENABLED=true` 后，各厂家凭据可同时配置。阿里云、腾讯云、火山引擎、华为、本地 tr-run 和自定义 HTTP 分别在自身凭据或连接配置非空时注册；已配置但不完整的凭据在启动时拒绝。默认 endpoint、region 和空环境变量不触发注册。华为与本地的原生协议、支持类型和来源下载策略见[接入说明](huawei-local-provider.md)。

`OCR_PROVIDER` 仅指定省略路由时的默认厂家，不排斥其他厂家。只有一家时可以省略默认值；多家且无默认值时必须在请求中指定。显式指定未知或未注册厂家直接失败，不自动降级或换厂。厂家码规范为小写的 1～40 位 `[a-z0-9][a-z0-9._-]{0,39}`，Java 调用会先去除首尾空白并转小写。

业务也可提供多个 `OcrProvider` Spring Bean。相同规范码的重复扩展拒绝启动；外部扩展可覆盖同码内置适配器。为兼容原单扩展接入，仅有一个外部实现且没有内置厂家凭据时，原 `OCR_PROVIDER` 提示仍可沿用该扩展作为默认。扩展及内置实例统一由 `OcrProviderRegistry` 管理；业务不再注入单个全局 `OcrProvider`。

运行时选择面向已注册实例；新增厂家凭据或轮换启动配置后仍需重新加载应用，不提供凭据热更新。

## 调用入口

同步识别在命令中增加可选 `providerCode`，原四参数和六参数构造继续有效：

```java
new SynchronousOcrCommand(type, url, filename, contentType, "volcengine");
new SynchronousOcrCommand(type, url, filename, contentType, width, height, "aliyun");
```

异步受理在原命令后增加可选厂家码，可信 `context`、原文件绑定和 App/租户边界保持原流程：

```java
new SubmitOcrRecognitionCommand(context, fileCode, type, idempotencyKey, "tencent");
```

同步 `recognizeUrl` 和异步 `SubmitOcrRecognitionCommand.fromUrl` 也支持直接 URL，无需文件引用；签名 URL 的异步加密配置、来源冻结与有效期边界见[输入来源](source-input.md)。

文件解析在 OCR 阶段的 `safeParameters` 中配置，不从上传内容或上游 `safeInputs` 选择厂家：

```json
{"ocrRecognitionType": "GENERAL_TEXT", "ocrProviderCode": "volcengine"}
```

Profile 发布校验厂家码格式；该值随已有 Profile 版本冻结，部署不含该厂家时执行失败。未填写的旧 Profile 保持默认路由行为，跨部署重试不保证默认值不变；需要稳定业务路由时显式填写该参数。每个厂家的实际支持类型仍由适配器校验，选择路由不扩展其支持范围，火山范围见[接入说明](volcengine-provider.md)。

## 异步任务与幂等

新任务受理时将实际厂家写入既有 `ocr_recognition.provider_code` 和任务 payload，后续执行、重试及完成均核对该记录。默认值调整不会改变已受理任务；payload 与记录不一致时拒绝调用厂家。厂家下线后未完成任务失败，不切换到另一家。

未提供自定义幂等键时，省略厂家的原调用保留旧键；显式路由将规范厂家码纳入自动键，因此同文件、同类型可以分别提交给不同厂家。调用方自定义同一个幂等键不能改厂；省略厂家重提已有任务时复用原厂家，不按新默认值重新选择。已受理结果的幂等复用仍校验原文件绑定及 App/租户，不要求历史厂家继续在线。

历史 payload 没有厂家时优先使用记录中已有厂家。两者都为空时，仅在注册表只有一家时允许在原受理锁和事务内补齐记录；多厂家即使有默认值也拒绝猜测历史路由。补齐后重启或重试继续使用已保存厂家。

历史厂家码在身份比较时去除首尾空白并转小写，同厂重放和完成可以识别旧码，历史记录仍保留原存储文本。

厂家路由本身不新增表或迁移；直接 URL 来源使用[独立追加迁移](source-input.md#持久化和凭据)。KV、文本、表格、坐标和字段来源输出保持不变，不同请求之间不修改共享默认值。路由验证见运行时路由验证（历史资料已从开源副本移除）。

## 按 App 注册运行时能力档

同一厂家可同时使用多个操作/协议，无需重建互斥的全局实例。服务器通过 `saasforge.ocr.profiles` 注册能力档，客户端只选择 code/version：

```yaml
saasforge:
  ocr:
    profiles:
      - source-app-id: ${BUSINESS_APP_ID}
        code: text
        version: v1
        provider-code: huawei
        options:
          operation: GENERAL_TEXT
          singleOrientationMode: false
          eraseSeal: true
      - source-app-id: ${BUSINESS_APP_ID}
        code: local-text
        version: v1
        provider-code: local
        options:
          protocol: BASE64_FORM
```

选项为字符串映射并在注册时校验。华为仅接受 `operation=GENERAL_TEXT/BANK_RECEIPT`、`singleOrientationMode`、`eraseSeal`；本地仅接受 `protocol=BASE64_FORM/MULTIPART`。能力档省略选项时，华为规范化为 GENERAL_TEXT、singleOrientationMode=false、eraseSeal=true，本地为 BASE64_FORM；这些值纳入冻结摘要。未选择能力档的原调用继续使用原部署配置。不允许覆写 endpoint、Header 或凭据；配置不包含业务修正规则。相同 App/code/version 不能重复注册，不同 App 的同名档独立。未指定能力档时沿用既有厂家和部署配置。

同步内部调用从可信来源 App 执行 `registry.freeze(appId, new OcrProfileSelection(code, version))`，将所得 `OcrExecutionProfile` 放入 `SynchronousOcrCommand.executionProfile`；App 必须由可信上下文提供。异步 `SubmitOcrRecognitionCommand.executionProfile` 为 `OcrProfileSelection`，应用服务在受理时冻结，写入既有 `ocr_recognition.execution_profile_payload`，任务只携带 digest。

已受理任务的配置和厂家不能替换；幂等复用、Worker 执行及重试校验来源 App、实际任务、配置摘要与当前注册状态。版本内容变化、停用或缺失会拒绝执行，不改用新配置或另一厂家。文件解析用 `safeParameters.executionProfile={code,version}`，首次调用前保存技术快照，后续拒绝漂移，见[区域与质量策略](../file-parsing/advanced-extraction.md)。版本号代表受治理配置，更新操作/协议应注册新版本。
