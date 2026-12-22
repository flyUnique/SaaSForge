# 华为及本地 OCR 原生协议

日期：2026-11-04。厂家码分别为 `huawei`、`local`。两家与阿里、腾讯、火山及 `custom-http` 共用注册表，可以同时配置，通过同步/异步命令或文件解析 Profile 的 `ocrProviderCode` 选择。没有跨厂家自动降级。

## 华为

最小配置（示例占位值，密钥通过部署凭据注入）：

```properties
OCR_ENABLED=true
OCR_HUAWEI_PROJECT_ID=<project-id>
OCR_HUAWEI_ACCESS_KEY_ID=<access-key-id>
OCR_HUAWEI_SECRET_ACCESS_KEY=<secret-access-key>
```

`OCR_HUAWEI_ENDPOINT` 默认 `https://ocr.cn-north-4.myhuaweicloud.com`，应与已开通服务及 projectId 所在地域一致。原生接口使用 AK/SK 的 `SDK-HMAC-SHA256` 签名；临时 AK/SK 同时配置 `OCR_HUAWEI_SESSION_TOKEN`。只接受 HTTPS origin，允许本地回归的 loopback HTTP；不接受额外路径、query、片段或用户信息。发送请求时不跟随重定向。

| 框架 recognitionType | 原生 API | 输出 |
| --- | --- | --- |
| `GENERAL_TEXT` | 默认 `/v2/{projectId}/ocr/general-text` | 有序文本、原生坐标、置信度及来源路径 |
| `GENERAL_TEXT` 且所选执行档 `options.operation=BANK_RECEIPT`；未选择执行档时采用部署默认 | `/v2/{projectId}/ocr/bank-receipt` | 多回单 KV、回单整体区域及独立分组 |
| `ADDRESS_PROOF` | `general-text` | 原始文本；不推断地址证明业务字段 |
| `TABLE` | `general-table` | 文本区域、表格、合并单元格、坐标及来源 |

`ID_CARD`、`PASSPORT` 尚未接入，调用前明确拒绝。使用服务器注册的 OCR 执行档时，`operation`、`singleOrientationMode` 和 `eraseSeal` 来自所选的精确 code/version，不能由客户端提供任意 API 路径。可在同一 `huawei` 实例注册两个不同执行档，分别设置 `options.operation=GENERAL_TEXT` 和 `BANK_RECEIPT`；文件解析通过实际 App 下的执行档引用选择，冻结其配置和摘要。

未使用执行档的调用才采用 `OCR_HUAWEI_TEXT_OPERATION` 等部署默认值，更改后需重新加载应用。带执行档时，省略的 `operation` 明确为 `GENERAL_TEXT`，不会继承部署端的 `BANK_RECEIPT` 默认。操作选择只影响 `GENERAL_TEXT`，`TABLE` 和 `ADDRESS_PROOF` 仍分别使用表格与通用文字接口。

文件引用由既有文件服务授权后生成临时访问 URL，直接 URL 按既有输入协议校验；适配器将完整 URL 放入华为原生 JSON `url` 字段，保留签名 query。下载由华为执行，因此存储地址必须对华为可访问。本适配器不主动下载云端输入、不保存完整厂家响应或 URL。

同步 OCR 日志使用 `providerHttpStatus` 保留可安全提取的 HTTP 数字状态；没有明确状态时为 `UNKNOWN`。公开错误码、重试判定和调用结果围栏保持原契约。日志不记录厂家任意错误正文、签名 URL、认证头或密钥；单个 HTTP 状态也不能代替厂商具体错误码来断定拒绝原因。既有调用事实不事后补造，结果不明的调用不能自动重放。

文字识别请求开启方向检测；坐标已位于输入图像坐标系，不再按 direction 二次旋转。已知宽高才生成归一坐标，缺失坐标保持为空。厂家 PDF 页码/坐标限制仍适用；需要完整多页解析时走通用文件解析的预处理分页面链路。

表格请求显式开启 `return_text_location`、`return_confidence`。原生 `rows` / `columns` 转为从零开始的行列和跨度；兼容 `tables.rows` 把合并文本放在起始单元格，其余位置为空。`layout` 保留真实跨度和文字段到单元格的证据引用。非连续或重叠的行列、无效结构明确失败，避免静默拼错表。

回单通过 `layout.pages[].groups[]` 保留整体区域、成员字段 ID 和原生数组路径。同一回单内唯一标签继续使用 `receipts[i].<原始key>`；重复标签的每个值使用 `receiptPairs[i][j].<原始key>`，其中 i 是回单下标、j 是原始 KV 数组下标。两个命名空间互不冲突，即使原始标签含括号、斜线或类似生成键的文字，也不会覆盖其他值。字段顺序仍沿原生数组；原始标签和值在 `nativeEvidence` 中原样保留，字段来源路径始终指向实际 KV 的 `/value`。唯一标签的既有输出不变；重复标签从拒绝改为逐项保留。响应 Mapper 纳入原生执行依赖摘要，既有冻结绑定、历史调用和 UNKNOWN 状态不改写。

原生 KV 数组结构见[华为银行回单识别 API](https://support.huaweicloud.com/api-ocr/ocr_03_0172.html)；标签保留厂家原文，不根据付款方、收款方等业务含义重命名。

字符串、数字和布尔 KV 值转为文本，数字通过精确十进制解析，不先经过二进制浮点；空值不伪造；未给出的字段置信度和字段坐标均为空，不能把回单整体框充当字段框。分组是证据，不自动拆成文件解析业务候选、修正银行字段或直接采纳业务数据。

## 本地 tr-run

```properties
OCR_ENABLED=true
OCR_LOCAL_ENDPOINT=https://ocr.example.invalid/tr-run/
OCR_LOCAL_SOURCE_ALLOWED_HOSTS=files.example.com
OCR_LOCAL_PROTOCOL=BASE64_FORM
```

`OCR_LOCAL_ENDPOINT` 是完整固定 POST 地址，允许 HTTP/HTTPS；不带用户信息、query 或片段。`OCR_LOCAL_AUTHORIZATION` 可由部署方设置，原样写入本地服务请求头，不转发输入 URL 的认证信息。没有关闭 TLS 校验。

| OCR_LOCAL_PROTOCOL | 请求 |
| --- | --- |
| `BASE64_FORM`（默认） | `application/x-www-form-urlencoded`，`img=<原图Base64>`、`compress=0` |
| `MULTIPART` | `multipart/form-data`，二进制字段 `file`、`compress=0`；使用固定安全文件名 |

两种模式都读取 `{"code":200,"data":{"raw_out":[[[cx,cy,width,height,angle],"文字",0.98]]}}`。框使用图像坐标、角度为度，按中心点还原旋转矩形四角；保留相同文字的不同位置和原生阅读顺序，来源为 `/data/raw_out/{i}/1`。置信度按 0～1 映射；无有效置信度保持为空。该协议不提供原生 KV 或表格，不从文本猜造这些结构。支持 `GENERAL_TEXT`、`ADDRESS_PROOF`，其余类型在下载前拒绝。`raw_out=[]` 是合法空结果，不按文本数量自动切换协议或厂家。

这不是现有 `custom-http` 的统一 JSON 协议，也不是 Paddle `/api/ocr` 的 `success/data` 协议；服务需要提供上述 tr-run 契约。

### 文件和 URL 输入

本地 OCR 必须先取得原图字节，再上传到本地服务。文件引用仍经既有文件授权和临时 URL 机制；直接 URL 支持普通及签名链接。共享下载器与通用文件解析使用同一实现：

- `OCR_LOCAL_SOURCE_ALLOWED_HOSTS` 必须显式配置精确主机名，以逗号分隔，不接受通配符或端口。
- 默认拒绝内网、loopback 等地址；确需从私有 MinIO 下载时，同时设置 `OCR_LOCAL_ALLOW_PRIVATE_SOURCES=true` 并登记其主机名。该设置仅作用于本地 OCR，不放宽文件解析输入策略。
- 每次 DNS 解析都检查地址，并固定到实际连接；每次跳转重新校验，最多 3 次。不使用系统代理、Cookie、自动重试或压缩响应。
- `OCR_LOCAL_MAXIMUM_SOURCE_BYTES` 默认且最多 10 MiB；`OCR_LOCAL_SOURCE_TIMEOUT` 默认 30 秒，取值 1ms～120s，约束整个下载阶段。上传的连接及响应使用 `OCR_REQUEST_TIMEOUT`，是独立阶段的预算。
- 仅上传内容探测为 PNG/JPEG/WebP 的输入；HTTP MIME 为 `application/octet-stream` 时以内容探测为准，具体 MIME 和输入声明类型不得与探测结果冲突。超大、非图片、过期/未授权 URL 在调用 OCR 前失败。
- 原始签名 URL、公司号、业务任务号、请求 IP 等不混入本地 OCR 表单，也不写普通日志；异步 URL 继续使用既有加密来源保存机制。

## 错误与持久化

两家均复用 OCR 异步生命周期，单次适配器内部不重试。HTTP 429、5xx、网络错误和超时允许任务重试；参数、权限、错误结构、重复 JSON 键、尾随 JSON 值、响应超预算、未支持类型不可重试。本地来源 HTTP 429/5xx、网络/下载超时可重试，403、地址策略或内容校验失败不可重试。未知厂家业务错误按不可重试处理；本地业务 code 429 / 500～599 可重试。厂家原始错误消息可能包含 URL 或证件内容，因此只输出框架固定错误描述。

旧的 `fields/textBlocks/tables/warnings` 继续提供；`layout.groups` 为空时不输出，不改变旧页结构。分组与字段证据经过 JSON 往返及归一化校验，并沿 `OCR_RAW → EXTRACTED_JSON → candidate → review` 传递。未新增表、迁移、业务状态或银行字段修正规则。

## 协议依据和验证

- [华为通用文字 API](https://support.huaweicloud.com/intl/en-us/api-ocr/ocr_03_0042.html)
- [华为通用表格 API](https://support.huaweicloud.com/api-ocr/ocr_03_0031.html)
- [华为银行回单 API](https://support.huaweicloud.com/api-ocr/ocr_03_0172.html)
- [华为官方 SDK 签名](https://github.com/huaweicloud/huaweicloud-sdk-python-v3/blob/master/huaweicloud-sdk-core/huaweicloudsdkcore/signer/signer.py)

本地协议以 `BankReceiptPdfOcrHandle` 的 `third_picture_ocr` / `PicTextBox` 为依据；仅使用合成数据构造测试，没有复制其密钥或真实回单。验证范围与结果见验证记录（历史资料已从开源副本移除）。
