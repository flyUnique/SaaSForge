# 自动区域检测契约

日期：2026-10-26。对应 `builtin.document-preprocess@1` 的 `safeParameters.regions`。后续字段提取见[组合版面](advanced-extraction.md)，加工后的选择性补偿与采纳证明见[后置质量修复](post-quality-repair.md)。

自动检测只产生区域建议，随后由统一 `FileParseRegionCropper` 校验预算、重叠和身份，编码真实裁片，并保存根输入、规范原页、归一化边界、实际像素边界及双向平移关系。空结果使用现有显式 `emptyResultPolicy=REJECT|KEEP_PAGE`；KEEP_PAGE 保留原页，不伪造区域成功。

## 选择机制

现行检测器包含 `configured.rectangles`、`configured.grid`、`ocr.layout-groups`，以及本次新增的：

| code | 输入与输出 |
| --- | --- |
| `local.whitespace` | 规范原页像素沿显式轴向的内容投影，输出内容带 |
| `local.qr-anchor` | ZXing core 3.5.3 的真实二维码位置，加显式分带或偏移规则 |
| `strategy.chain` | 按声明顺序执行检测器，用通用区域数量和覆盖率选择 |
| `service.http` | 当前 App 内服务器登记的指定版本 HTTP 服务 |

本地机制默认装配，无连接、模型或凭据要求。HTTP 和检测链通过已有制品存储端口保存私有证据；服务选择另需服务器登记。Spring 使用 `FileParsingRegionAutoConfiguration` 和 `FileParsingRegionServiceAutoConfiguration`，分别在 Runtime 前注册本地机制、在 Runtime 后组合制品端口。全局 registry 同时接收已注册的扩展检测器。直接构造预处理处理器时，也注册本地、检测链及无服务登记的 HTTP 机制。

## 空白分隔

```json
{
  "regions": {
    "detectorCode": "local.whitespace",
    "options": {"axis": "Y", "minimumGapPixels": 20, "minimumContentPixels": 10},
    "emptyResultPolicy": "REJECT",
    "overlapPolicy": "REJECT",
    "maximumRegions": 16
  }
}
```

`axis=Y` 检测上下内容带，区域横向覆盖原页；`axis=X` 检测左右内容带，区域纵向覆盖原页。透明像素按白底合成后判断亮度。不识别单据类型或业务内容。

| options 字段 | 默认与边界 |
| --- | --- |
| `axis` | 必填，`X` 或 `Y` |
| `sampleStep` | 自动按采样预算选择横穿每个内容带的采样间隔；显式值为 1–4096 整数 |
| `maximumSamples` | 默认 2,000,000，最多 4,000,000；执行前拒绝超预算组合 |
| `whiteThreshold` | 默认 245，0–255；低于阈值计入墨色 |
| `minimumInkFraction` | 默认 0.001，0.000001–1；一条采样线达到比例才视作内容 |
| `minimumGapPixels` | 默认 10，1–100000；达到该长度的空白分隔区域 |
| `minimumContentPixels` | 默认 1，1–100000；区域内至少包含的内容线数量 |
| `minimumRegionWidth` / `minimumRegionHeight` | 各默认 1，1–100000 像素 |

输出从首条内容线到末条内容线；短于最小间隔的内部空白保留在同一区域内。空白页返回空列表。最多输出 64 区域，超过上限直接拒绝。像素到归一化坐标的转换保持原图的 floor/ceil 裁片边界，避免浮点误差引入额外边缘像素。

## 二维码锚点

```json
{"detectorCode":"local.qr-anchor","options":{"axis":"Y","policy":"BANDS"}}
```

二维码正文不写入证据、日志、区域 code 或候选。相同正文的两个真实二维码仍按各自位置处理。二维码符号自身的范围不被当成单据范围。

`axis` 和 `policy` 必填。`BANDS` 将锚点按轴向排序，以相邻锚点中心的中点分隔，首尾延伸到原页边界。单锚点在此显式策略下形成整页带。`OFFSET` 必须额外提供 `offset={x,y,width,height}`：四个值均使用规范原图归一化坐标，`x/y` 是相对于锚点中心的偏移（-1–1），`width/height` 是区域大小（0.000001–1）。区域越界直接拒绝，不裁掉越界部分。OFFSET 参数在扫描前校验，不能以未检测到二维码跳过配置错误。

可选 `maximumPixels` 默认及上限均为 4,000,000；超过预算不下采样或猜测坐标。`minimumAnchorSeparationPixels` 默认 4，范围 1–100000；同轴锚点过近或重叠排列时拒绝歧义。最多 64 个锚点，不存在二维码时返回空列表。

## 检测链

```json
{
  "detectorCode":"strategy.chain",
  "options":{
    "minimumRegions":2,
    "minimumCoverage":0.3,
    "steps":[
      {"detectorCode":"local.qr-anchor","options":{"axis":"Y","policy":"BANDS"}},
      {"detectorCode":"local.whitespace","options":{"axis":"Y","minimumGapPixels":20}}
    ]
  }
}
```

`steps` 为 1–4 项，每项只允许 `detectorCode` 和可选 `options`。所有 code 必须已注册，不允许递归链或重复 detector code。`minimumRegions` 默认 1，`maximumRegions` 默认 64，均为 1–64 整数；`minimumCoverage` 默认 0，`maximumCoverage` 默认 1，均为 0–1。上下限必须一致。

只有当前检测正常返回合法建议、但区域数或覆盖率不合格，才执行下一项。返回空列表也属于可评估结果。重复身份、重复像素矩形、重叠建议和超出 64 区域都直接阻断；不将协议、鉴权、配置、网络或作用域异常转成回退。覆盖率是合法非重叠区域面积之和。

私有 EVIDENCE 保存配置摘要、每次尝试的 code、区域数、覆盖率、是否选中、最终选择和区域建议，关联原页。全部质量不合格时仍保存判断证据并返回空列表，由外层空结果策略处理。

## 标准 HTTP 服务

服务器登记位于 `saasforge.file-parsing.regions.services`。每个条目必须显式提供 `app-id`、`code`、`version`、`endpoint`、`connect-timeout`、`request-timeout`、`maximum-request-bytes`、`maximum-response-bytes`，可选 `bearer-token`。凭据由部署环境注入；不得写入 Profile 或提交到仓库。

- App ID 必须为正数；登记以 `(appId, code, version)` 唯一。
- endpoint 只接受服务器登记的 HTTP/HTTPS 地址，禁止 URL userinfo、query、fragment，不跟随重定向。
- 连接超时为 1ms–30s；完整响应时限为 1ms–60s，覆盖响应正文读取，超时取消请求。
- 请求预算最多 32 MiB，响应最多 2 MiB；PNG 编码和响应流均在分配/追加前检查预算。
- Profile options 只允许 `serviceCode` 和 `serviceVersion`，不能覆盖地址、Header、App、凭据或预算。

```json
{"detectorCode":"service.http","options":{"serviceCode":"registered-detector","serviceVersion":"1"}}
```

POST 请求 `Content-Type: application/json`，字段全部由可信执行上下文和规范原页产生：

```json
{
  "version":1,
  "coordinateSpace":"INPUT_IMAGE",
  "width":1000,
  "height":2000,
  "sourceArtifactId":"100",
  "requestReference":"301:100",
  "contentType":"image/png",
  "imageBase64":"<规范原页 PNG 的 Base64>"
}
```

成功响应必须为 HTTP 200 和 `application/json`，只包含一个 JSON 文档：

```json
{
  "version":1,
  "coordinateSpace":"INPUT_IMAGE",
  "width":1000,
  "height":2000,
  "regions":[{"code":"region-1","x":10,"y":20,"width":800,"height":500,"confidence":0.9}]
}
```

所有示例响应字段必填，唯 `confidence` 可省略。`width/height` 必须为与输入完全相同的整数，坐标为原图像素，最多 64 区域。区域 code 是 1–64 字符的技术标识，坐标及置信度必须为有限数，区域面积必须为正且完整位于输入图内，真实置信度范围 0–1。未知字段、重复 JSON 属性、重复身份/像素矩形、无效 JSON、错误尺寸或纠偏图坐标都拒绝。适配器不发明置信度。

经过严格字段与坐标校验的完整响应以 `nativeResponse` 放入受限 EVIDENCE，同时记录服务 code/精确版本、规范摘要、原页关系及区域建议；不存响应 Header、地址、认证或错误正文。401/403 是不可重试的安全授权失败，即使错误正文超出预算也不改变该分类。429/5xx 状态可重试；网络/超时保留可重试语义。对外异常仅包含固定安全 code，不携带原始网络异常原因。

## 验证边界

测试使用真实生成的图片与二维码、真实 PNG 裁片及本地 HTTP 协议夹具，覆盖空白/单区域/多区域、双 App 服务登记、来源关系、配置绑定、预算、慢响应正文、鉴权、安全异常和严格坐标协议。它们证明算法、边界和装配行为；没有提供真实外部目标检测服务或模型，不代表外部模型在线可用或对实际文档的检测准确率。
