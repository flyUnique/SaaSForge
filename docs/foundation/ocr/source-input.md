# OCR 输入来源

日期：2026-10-26。同步和异步 OCR 支持文件引用与直接 URL；厂家选择和统一输出沿用[运行时路由](runtime-routing.md)及[版面与来源契约](layout-contract.md)。

## 直接 URL

调用方提供厂家能够访问的绝对 HTTP(S) 图片 URL、文件名、图片类型，可选完整正数宽高。支持 JPEG、PNG、WebP，不推断扩展名或主动探测远程内容。拒绝无 host、opaque URI、URL 用户名密码、fragment 和非法端口；签名查询保留原始编码、顺序和重复参数。

```java
// 同步：独立入口允许普通 HTTP(S) 和签名 URL。
var result = synchronousOcr.recognizeUrl(new SynchronousOcrCommand(
        OcrRecognitionType.GENERAL_TEXT, imageUrl,
        "page.png", "image/png", 1200, 1800, "volcengine"));

// 异步：context 来自可信入口，URL 与 fileCode 二选一。
var input = new OcrUrlInput(imageUrl, "page.png", "image/png", 1200, 1800);
var submitted = ocr.submit(SubmitOcrRecognitionCommand.fromUrl(
        context, input, OcrRecognitionType.GENERAL_TEXT, idempotencyKey, "custom-http"));
```

框架将图片地址直接交给已注册厂家，不在本地下载，不自动建立文件、上传对象或伪造文件引用。实际图片读取、DNS 与跳转属于厂家拉图边界，语法校验不等于本地下载的网络隔离。没有新增 HTTP Controller，业务仍通过上述应用服务接入。

只有 URL 输入的异步部署不需要文件服务或对象存储，但仍需 OCR 厂家、数据库、异步任务和可信 App 解析。未装配文件服务时，FILE 受理或执行返回不可重试 `OCR_FILE_SERVICE_UNAVAILABLE`，不会将文件引用改成 URL 或跳过 App/租户及绑定校验。

URL 不能依赖浏览器 Cookie 或自定义认证 Header。调用方负责图片访问授权及链接有效期，签名 URL 应覆盖排队与重试；已受理任务冻结原 URL、元数据和厂家，不自动续签、替换链接或换厂。失效响应按厂家既有错误分类处理；不能将所有厂家失效表现统一承诺为不可重试。

## 持久化和凭据

`ocr_recognition` 保持技术过程记录，可信 App/租户和原任务请求人继续溯源。FILE 保留非空文件引用；URL 使用独立来源类型、摘要和外部输入快照，不能同时提供文件引用。JSONB 仅保存该外部输入快照，领域和应用层使用类型化值对象。

普通无 query URL 按内容保存。任何带 query 的 URL（包括普通参数和空 query）均视为可能包含访问凭据，使用已有 AES-GCM 能力加密，认证数据绑定租户、App、识别记录和来源摘要。签名凭据应放在 query；URL userInfo 不接受，路径中的秘密无法自动识别。

异步提交这类 URL 前通过部署配置提供：

```yaml
saasforge:
  ocr:
    url-credentials:
      active-key-version: v1
      keys-by-version:
        v1: ${OCR_URL_CREDENTIAL_KEY_V1}
```

`OCR_URL_CREDENTIAL_KEY_V1` 由密钥管理注入，为 Base64 编码的 32 字节随机 AES 密钥；上述环境变量通过示例 YAML 引用，不是项目默认自动绑定项。轮换时增加新版本并切换 active，旧任务存续期间保留旧版本。配置为空不影响 FILE、同步 URL 或普通无 query 异步 URL；签名异步受理缺密钥返回不可重试 `OCR_URL_CREDENTIALS_UNAVAILABLE`。密钥配置不完整或非法时拒绝装配。

任务 payload 只保存识别 ID、来源类型/摘要、类型和冻结厂家，选择能力档时再保存配置 digest；完整服务器配置快照位于识别技术记录，不保存 URL、签名或密文到任务 payload；通用异步任务详情不能据此读取 URL。输入、快照及同步命令的 `toString` 隐藏 URL，正常应用日志不输出地址或 Token。

## 幂等与兼容

URL 自动幂等键包含可信请求人及精确 URL/图片元数据的 SHA-256 摘要，不包含 URL 原文；App/租户仍由 Repository 作用域隔离。同一显式键不能改变 FILE/URL 来源、URL、文件名、类型、尺寸或厂家。URL 复用还检查原任务请求人与当前主体一致；其他主体不能凭同租户同 App 的已知键复用任务。

原 `SubmitOcrRecognitionCommand` 四/五参数构造、FILE 自动键和历史任务 payload 保持有效。FILE 每次复用及执行仍检查原绑定、App/租户及资产状态，按原方式签发处理 URL；旧同步 `recognize` 保持 HTTPS/本机 HTTP 规则。文件解析继续使用其输入文件与预处理制品，Profile、审核、采纳和来源追溯流程不变。

当前回归与部署边界见直接 URL 验证记录（历史资料已从开源副本移除）。
