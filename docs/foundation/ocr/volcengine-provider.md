# 火山引擎 OCR 接入

日期：2026-10-23。适配器码：`volcengine`。采用智能视觉 OpenAPI，通过现有 `OcrProvider` 接入同步识别、异步识别和文件解析 OCR 阶段。

## 启用

```bash
OCR_ENABLED=true
OCR_PROVIDER=volcengine
# 凭据通过运行环境或密钥管理注入，不写入仓库。
OCR_VOLCENGINE_ACCESS_KEY_ID=<access-key-id>
OCR_VOLCENGINE_SECRET_ACCESS_KEY=<secret-access-key>
```

这里的 `OCR_PROVIDER` 只设置默认厂家。火山引擎可以和阿里云、腾讯云及自定义 HTTP 同时配置，业务在同步/异步命令或文件解析 Profile 中指定路由，详见[运行时厂家路由](runtime-routing.md)。

默认 `OCR_VOLCENGINE_ENDPOINT=https://visual.volcengineapi.com`、`OCR_VOLCENGINE_REGION=cn-north-1`。使用 STS 临时 AK/SK 时同时设置 `OCR_VOLCENGINE_SESSION_TOKEN`；凭据由启动配置加载，轮换后需要重新加载应用。账户应事先开通对应 OCR 服务及访问权限。配置变量见[环境变量说明](../../scope/environment-variables.md)。

接口 origin 仅允许 HTTPS（本地回归允许 `127.0.0.1` / `localhost` HTTP），不得带额外路径、用户信息、查询或片段；请求禁止自动跳转。连接和单次请求均使用 `OCR_REQUEST_TIMEOUT`。没有新增供应商内部重试，重试继续由现有 OCR 任务生命周期管理。

## 支持范围

| 统一类型 | Action / Version | 请求与返回 |
| --- | --- | --- |
| `GENERAL_TEXT` | `OCRNormal` / `2020-08-26` | `image_url`；读取 `line_texts`、`line_probs`、`polygons`、`line_rects` |
| `ADDRESS_PROOF` | 同上 | 沿用框架现有通用文字提取语义，不推断地址、姓名等 KV；`documentType` 仍为 `ADDRESS_PROOF` |
| `ID_CARD` | `IDCard` / `2020-08-26` | 显式传 `version=v3`，读取中国身份证正反面的 KV 和 `quality_codes` |
| `TABLE`、`PASSPORT` | 未接入 | 调用前返回不可重试的 `VOLCENGINE_UNSUPPORTED_TYPE`，没有网络请求或类型降级 |

本次没有采用 AI MediaKit、大模型文档解析或把未核实的表格格式当作已支持；后续新增 Action 必须先确认真实请求/返回契约。输入遵循框架图片校验，文件引用保留 App/租户、原绑定及资产状态校验，直接 URL 由调用方提供厂家可读取的链接，详见[输入来源](source-input.md)。文件解析继续使用预处理图片，不增加对原始 PDF 的直接识别入口。

请求采用表单 POST、`HMAC-SHA256` V4 签名，签名服务固定 `cv`。正文 URL 编码后按实际发送字节计算摘要，不拆解或重写预签名 URL。普通 AK/SK 与 STS 签名均有官方 Java SDK 1.0.289 生成的独立固定向量回归；生产实现复用框架摘要、HMAC 和受限 HTTP 响应工具，没有引入完整供应商 SDK 依赖。

## 统一输出与来源

保留 `fields`、`textBlocks`、`tables`、`warnings`、`documentType` 和 `providerRequestId`，附加既有 `layout` v1，详见[统一版面契约](layout-contract.md)。

- 通用文字按 `line_texts` 原索引关联概率和坐标，优先 `polygons`，无有效多边形时使用对应 `line_rects`。缺少坐标不丢弃文字。每个块保存 `/data/line_texts/{index}` 来源路径。
- 火山概率为 0～1；统一版面也为 0～1，旧 `textBlocks.confidence` 保留该厂家原生概率。无有效概率则为空，不推算置信度。文字不猜测为 KV。
- 像素坐标使用 `INPUT_IMAGE`；只在请求提供完整图片宽高时生成归一坐标，未知宽高保留像素，不从最大文本坐标猜测图片尺寸。
- 身份证 `name/gender/ethnicity/date_of_birth/domicile/id_number` 映射为 `name/sex/ethnicity/birthDate/address/idNumber`；背面 `issue_authority/valid_period` 映射为 `issueAuthority/validPeriod`。沿用 `dateOfBirth/issuingAuthority/validDate` 别名，别名通过 `derivedFrom` 和相同源块引用追溯到原字段。
- 身份证字段保存对应 `/data/card_front/{field}` 或 `/data/card_back/{field}` 路径。接口没有字段级坐标和置信度时保持为空，不使用整卡或人脸框冒充字段坐标；不保留 `card_img` / `face_img` 等裁剪图像。
- 正反面可独立识别，空识别保留为合法空输出；非零质量码作为 `volcengine:quality:{code}` 警告保留，未来未知整数质量码同样保留，不用质量码直接推进业务审核状态。

## 失败边界

网络错误、超时、HTTP 429/5xx 为可重试错误；明确返回图片过大 `code=50205` 的 HTTP 502 除外，该输入错误不可重试。中断恢复线程标记。HTTP 200 仍检查网关 `ResponseMetadata` 和服务 `code=10000`，限流/服务内部错误按已知码重试，输入、鉴权、未知业务错误以及非法成功结构均拒绝。错误消息为固定安全文本，不传播响应正文、文件 URL 或凭据。

成功和错误响应都限制为 16 MiB，超限不可重试；不绕过现有 App/租户、文件绑定、同步门禁、候选生成或保留策略。

## 官方依据与验证范围

核对日期：2026-10-23。以下资料用于接口和签名核对；合成样例回归不等于真实云端调用通过。

- [通用文字 OCRNormal 调用方式](https://docs.volcengine.com/docs/Largemodelofimagegeneration/Callingmethod?lang=zh)
- [身份证 IDCard v3 调用方式](https://docs.volcengine.com/docs/Largemodelofimagegeneration/Callingmethod-3?lang=zh)
- [通用返回字段及错误码](https://docs.volcengine.com/docs/AIGCAIzhongtaigongyongwendang/69728?lang=zh)
- [官方 Java SDK 签名实现](https://github.com/volcengine/volc-sdk-java/blob/main/volc-sdk-java/src/main/java/com/volcengine/auth/impl/SignerV4Impl.java)
- [官方 Java SDK Visual Action 配置](https://github.com/volcengine/volc-sdk-java/blob/main/volc-sdk-java/src/main/java/com/volcengine/service/visual/VisualConfig.java)

本次回归和边界见接入验证记录（历史资料已从开源副本移除）。
