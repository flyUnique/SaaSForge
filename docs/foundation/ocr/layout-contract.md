# OCR 版面与来源契约

日期：2026-10-26。适用于统一 OCR 结果和文件解析 OCR 产物。

## 兼容与边界

保留 `fields`、`textBlocks`、`tables`、`warnings` 的类型、值和顺序。新增可选 `layout`；未提供时 JSON 不输出该属性，已有六参数 Java 构造和旧 JSON 均继续可用。旧字段中的置信度不改变；版面置信度统一为 0～1，未知为空。

`layout.version = 1`，包含 providerCode 和 pages。每页拥有独立的 blocks、fields、tables 和局部稳定 ID。文本块记录原始响应 JSON Pointer、类型及厂家返回顺序。KV 字段引用其值文本块；统一字段别名用 derivedFrom 指向原字段，复用相同来源。只返回文本时不推断业务 KV。

表格单元格显式保存零基 row/column、正 rowSpan/columnSpan、文本、置信度、来源块和区域；原二维数组仍将合并文字放在左上格。厂家行列结束下标的差异由适配器消除。

阿里云结束下标为含尾，跨度按 end-start+1；腾讯当前表格接口按原有排尾契约计算 end-start。来源块关联只使用明确的厂家块引用或对应原生值，不按相同文本猜测关联。重复 key 在 layout.fields 中完整保留独立来源；旧候选 fields Map 继续按原顺序取最后一个值。

## 坐标

Region 同时保存 pixelPolygon 和 normalizedPolygon，标明 INPUT_IMAGE 或 DESKEWED_IMAGE。输入图指实际提交给 OCR 的页面，文件解析中即 PREPROCESS_PAGE，并非原始 PDF。

仅有可靠宽高且坐标属于 INPUT_IMAGE 时计算 x/width、y/height。左上为原点，x 向右、y 向下；不裁剪越界坐标，不改变厂家点的顺序，不重复应用图片角度。缺失尺寸或纠偏矩形保留像素点，normalizedPolygon 为空；不能用最大文字坐标猜页尺寸。页面角度只作厂家观测元数据。原图多边形优先于矩形，不用纠偏矩形冒充原图坐标。

阿里云请求 points 和 OutputOricoord=true；腾讯使用原图 Polygon，只有 ItemPolygon 时标为 DESKEWED_IMAGE。工作区宽高通过同步命令传给适配器；独立调用可提供宽高，无法提供时明确保留未归一的像素证据。

火山 `OCRNormal` 优先读取原图 polygons，缺失时使用同索引 line_rects；其 0～1 概率直接对应统一版面置信度。`IDCard` v3 的 KV 使用 card_front/card_back 原生路径追溯；未提供字段级坐标时保持为空，不将整卡或人脸框用于字段定位。支持类型、鉴权和配置见[火山接入说明](volcengine-provider.md)。

无坐标、无置信度或可选几何数据不完整时，内容识别仍可成功；不能伪造位置。KV/文本/单元格均保留来源路径。自定义 HTTP 接口可返回相同 layout；缺失 layout 的原响应继续受支持，显式无效的版面或悬空来源引用拒绝接受。

自定义 HTTP 仍要求统一结果 JSON，不猜测任意厂家的私有 JSON。可只在 layout 中提供像素证据；页面尺寸已知或单页请求携带可靠尺寸时，适配器补算归一化多边形。显式返回尺寸与实际输入尺寸冲突时拒绝响应。多页响应只使用各页自己的尺寸，不把单页输入尺寸套给所有页。旧 HTTP 请求体保持原样，不新增尺寸参数要求。

独立同步调用可使用 `new SynchronousOcrCommand(type, url, filename, contentType, width, height)`；原四参数构造继续有效。未提供完整尺寸时不额外下载文件。预处理产物只带宽或高时按未知尺寸传入 OCR，仍保留已有单边尺寸作为来源元数据。

## 读取来源示例

候选 `fields.name` 对应 `layout.pages[0].fields` 中 key 为 name 的项；重复 key 按上述原顺序选择。沿该项的 sourceBlockIds 查找同页 blocks，即可取得值文本、置信度、原生响应路径和 region。字段别名的 derivedFrom 指向同页直接字段，值、置信度、路径和来源块必须一致，禁止悬空、循环或伪造来源。

例如页面宽 200、高 100，像素点 `(20,10)` 对应 normalizedPolygon 点 `(0.1,0.1)`。若 region.frame 为 DESKEWED_IMAGE，即使知道输入图大小也不据此归一化。页面观测角度为 90° 时，不再旋转厂家已经给出的原图点。

## 文件解析与持久化

OCR_RAW 保存统一结果及 layout，不保存完整厂家响应。EXTRACTED_JSON 保留旧字段，并增补 layout 和 ocrSource；来源含 PREPROCESS_PAGE 和 OCR_RAW 的字符串 ID、页索引/标签及尺寸。多页组将版面保留在各自 pages 中，不混合不同页的局部 ID。Normalize/BuildCandidate 继续传递该证据；仍由既有 App/租户/请求授权和工作区写入栅栏保护。

不新增表、迁移、额外文件读取或云调用，文件引用仍校验 App/租户和原绑定。几何归一不承诺恢复厂家未提供的裁剪/透视变换，也不把预处理图坐标冒充源 PDF 坐标。

原有输出字节预算继续生效；版面及来源作为受授权 OCR 产物保存，不进入普通日志或摘要。框架不通过丢弃坐标、截断字段或放宽预算来掩盖超限结果。

## 验证

覆盖旧 JSON 和构造、阿里云/腾讯原生 SDK 响应及火山 JSON 响应、尺寸缺失、矩形/多边形、旋转、越界点、同值不同来源、字段别名、合并单元格、非法来源引用、自定义 HTTP、异步结果持久化，以及双 App 的多页工作区候选链路。真实云准确率和真实 PDF 原图定位另行验收。

供应商契约参考：[阿里云 RecognizeAllText](https://help.aliyun.com/zh/ocr/developer-reference/api-ocr-api-2021-07-07-recognizealltext)、[腾讯文字识别数据结构](https://cloud.tencent.com/document/product/866/33527)。

## 原生文档区域分组

华为回单等包含多个文档区域的响应可增加 `pages[].groups`（为空时省略）。每个分组有页内 `id`、原生 `kind`、整体 `region`、成员 `fieldIds` 和 `providerPath`。分组引用必须指向同页字段，整体坐标独立于字段证据，不虚构字段级坐标。分组计入现有版面节点预算；缺省分组与旧 JSON 往返一致。详见[华为及本地原生协议](huawei-local-provider.md)。

## 原生响应证据

六个内置厂家在 `OcrProviderResult.nativeEvidence` 中提供 `adapterCode/adapterVersion/operation/payload/digest`。payload 是有尺寸、深度、节点和数字展开预算的规范 JSON；SDK 厂家使用其类型化响应体的原生键结构，不是网络抓包或响应 Header。digest 为清理传输凭据后的规范 payload 的 SHA-256，反序列化校验摘要，`resolve(providerPath)` 返回独立 JSON 节点供回放。

传输凭据键/容器只在响应根边界清理；OCR 业务识别树中的同名 KV（如 `authorization`）保留，不能按字段名递归误删。精确源 URL 回显仍递归清理，普通识别 URL 保留。`toString` 不展示原文；源链接、认证 Header 和请求凭据不作为业务证据加入。

文件解析的 `OCR_RAW` 保存包含 nativeEvidence 的完整技术结果；可编辑候选继续只取规范 KV/文本/表格/版面及明确的派生字段。`document.layout-extract` 将字段证据绑定到真实 OCR_RAW 制品和原生 JSON pointer，先验证可回放再生成候选，见[进阶提取契约](../file-parsing/advanced-extraction.md)。摘要证明本次保留证据的内容一致，不证明 OCR 文本准确率。
