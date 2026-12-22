# 文件来源、原生格式和图像质量

日期：2026-10-23

## URL 来源

`POST /api/v1/file-parsing/requests/from-url` 使用可信登录 App、租户和 SYS_USER，要求 `file-parsing:request:submit`。请求字段为 `profileCode`、`bizType`、`bizId`、`idempotencyKey`、`safeFilename` 和 `sourceUrl`；文件绑定角色由业务 Handler 的 `authorizeSourceImport` 决定，不能由客户端指定。服务在下载之前校验业务访问，导入后仍走正式业务提交与文件绑定授权。

URL 在受理期间下载为 File 模块管理的业务绑定文件。请求、任务和阶段只保存文件引用和 SHA-256，不保存 URL、签名参数、任意请求 Header 或 URL 凭据。导入文件使用包含 App、租户、主体、Profile、业务引用和请求幂等键的稳定键；重试读取已有受控文件，签名 URL 过期后也无需再次下载。解析提交失败时，已导入文件仍保留真实业务绑定，作为可重试来源，而不是产生没有归属的临时文件。相同键复用第一次受理的内容；切换内容须使用新键。

服务端通过 `saasforge.file-parsing.source.allowed-hosts` 注册精确主机名，默认空集合拒绝所有外部 URL。`maximum-bytes` 默认 10 MiB，`timeout` 默认 15 秒，`maximum-redirects` 默认 3；硬上限分别为 64 MiB、120 秒和 5 次跳转。URL 最多 8192 个 ASCII 表示字符。仅允许 HTTP/HTTPS；拒绝 userinfo、fragment、非注册主机和默认私有/回环/链路本地地址。每次重定向重新检查主机与地址，实际 HTTP 连接使用已验证地址的固定 DNS 解析器，保留 HTTPS 主机校验，禁用代理路由、自动跳转、Cookie、认证缓存、自动重试和压缩。超限和跳转响应直接关闭连接，不继续排空响应正文。总截止时间同时限制整个下载与请求取消；异常不带原始 URL 或底层异常文本。独立 HTTP fixture 可以注入显式允许回环地址的测试策略，应用默认配置没有放开私网的开关。

## 原生格式

内置 `builtin.native-input` 支持 `text/plain`、`application/json`、`text/csv`。UTF-8 必须有效，支持 BOM，拒绝二进制 NUL；原生输入上限 10 MiB。JSON 对象映射为 `fields`，JSON 数组保留为 `items`；拒绝重复键、尾随文档、超过 64 层嵌套和过长数字；复用公共精确数字的 1 MiB 展开预算，防止短指数表达导致后续规范化膨胀。CSV 支持引号转义、引号内换行、CRLF，要求非空且唯一的表头以及一致列数；最多 10,000 个数据行、256 列。CSV 单元格保留字符串，不把编号或金额静默转为浮点数。

`builtin.document-preprocess` 保存原始 INPUT；原生输入输出有逐级来源关系的 `NATIVE_TEXT`，沿用 `PER_INPUT` / `PER_REQUEST` / `PER_PAGE` 分组契约，不强制栅格化。`builtin.native-preparse` 使用发布 Profile 的 `rules`（`contains`、`documentType`、`confidence`），最多 100 条规则、65,536 个探测字符；无匹配输出 UNKNOWN/零置信度，多匹配拒绝，不内置行业类型。`builtin.native-extract` 按确认后的组顺序读取授权制品，输出 `extractedCandidateGroups`，组 ID 为字符串，候选包含文本、字段、表格和源制品摘要引用，同时保存 `EXTRACTED_JSON` 与来源关系。多份原生文档同组时保持 `documents` 数组，字段合并交给后续明确配置的聚合规则。

Profile 可以选择 PREPROCESS → INITIALIZE → PREPARSE（`builtin.native-preparse`）→ ROUTE（`document.route`）→ EXTRACT（`document.routed-extract`，目标 Profile 为 `builtin.native-extract`）→ CLEAN / MAP / AGGREGATE → BUSINESS_VALIDATE → BUILD_CANDIDATE。规则选择、目标 Profile 的精确版本、Schema 和业务 Handler 仍由运行时重新授权与冻结；原生解析不覆盖这条边界。

Office/DOCX 不在本次内置支持范围。

## 图像质量与增强

现有 EXIF 旋转、源像素、尺寸、输出像素和字节限制继续生效。预处理页制品的 `safeSummary.imageQuality` 记录亮度均值、对比度标准差、Laplacian 能量 `sharpness` 及其反向归一化 `blurScore`。前三项亮度/对比度使用 0–1 灰度，blurScore 越高表示纹理越少；这些指标用于配置策略，不承诺等价于 OCR 识别准确率。

PREPROCESS 的 `imageEnhancement` 可显式配置 `denoise`（3×3 中值滤波）、`contrast`（0.5–2，默认 1）、`sharpen`（0–1，默认 0）。默认不增强，派生图像与原始 INPUT 分开保存。`imageMinimumBrightness`、`imageMinimumContrast`、`imageMaximumBlurScore` 均限定 0–1；`imageQualityPolicy=REPORT` 生成 WARNING，`REJECT` 生成阻断问题。无阈值配置维持原有正确业务流程。

## 验证边界

源码的本地 fixture 覆盖受控文件来源、签名不落任务、HTTP 地址/跳转/体积/超时、原生格式、来源关系和图像质量。外部真实签名下载站点、云 OCR/AI 和生产数据未由这些测试验收。准确命令和执行结果见本次验证报告（历史资料已从开源副本移除）。

单 ZIP 来源按现有路径与展开字节/成员预算校验后，逐个保存 `ARCHIVE_MEMBER`、派生输入项以及 PDF 页/规范图像/原生文本；分组顺序使用真实成员输入顺序，来源关系保留 ZIP → 成员 → 派生。JSON/CSV/TXT 后缀只选择待校验的原生格式，必须通过严格内容校验；不把扩展名当作可信 MIME。所有成员展开后的 PDF/图像页共享预处理总页预算。嵌套 ZIP 默认拒绝，即便显式允许其成为成员，也不会递归执行并重置总预算。

本地 WebP 通过 [TwelveMonkeys ImageIO](https://github.com/haraldk/TwelveMonkeys) 的 `imageio-webp:3.14.0` reader/SPI 解码，再复用同一 PNG/JPEG 输出与像素/字节限制；该库采用 BSD-3-Clause。真实 lossless WebP fixture 的解码及 PNG 输出验证属于本地测试，不代表所有厂家编码样本已验收。


预处理逐页持久恢复、PDFBox/Poppler 显式备用、HSV/缩放变体与可逆来源几何见[持久预处理契约](preprocessing-recovery.md)。这些变体保留真实来源 File，签名 URL 导入后失效不影响本地合法恢复；缺文件、来源摘要/几何变化、权限撤销仍拒绝继续。Golden 的 PDF/图像/原生文本来源与独立技术输出见[调试契约](golden-debug.md)，不把受控 PNG 集成用例当作真实多页 PDF 准确率验收。
