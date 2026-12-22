# File Parse Tool SDK

`saasforge-file-parse-tool` 是 Managed Function / Sandbox 程序处理
`file-parse-tool/v1` 的无第三方依赖 Python SDK。它保存收到的完整原生执行身份，
只使用预留下载/上传地址，不创建 Flow、Node、Attempt、File 或审核身份。

```python
from saasforge_file_parse_tool import Invocation

invocation = Invocation.from_json(request_body)
source = invocation.download(0)
statement = invocation.upload("result-json", transform(source), "application/json")
response_body = invocation.complete({"processed": True}, [statement])
```

程序也可调用 `fail("UNKNOWN", "REMOTE_EFFECT_UNKNOWN")` 返回类型化失败。
`CONTENT` 失败必须明确提供 `FIELD_MISSING` / `AMBIGUOUS_LAYOUT` 分类及实际预留输出槽
中的证据。未知结果不能转成成功、普通重试或内容备用。

下载验证实际长度和 SHA-256；上传验证预留槽、MIME 和字节上限。网络操作使用剩余原始
截止时间，拒绝重定向。SDK 不打印请求、签名 URL、Header 或正文。SDK 的异常文本和
对象表示不包含这些传输数据。

已开始执行的程序在截止后仍可序列化原始完成事实，但不能继续下载或上传。平台原生账本
负责认证和保存事实，当前 Flow 执行权负责接受输出；SDK 返回值不授予发布权限。
JSON `null` 可作为显式成功值，由对应 Tool 输出 Schema 决定是否合法。

所有原生 ID 与 Long 使用十进制字符串，业务 `values` / `parameters` 不进行 ID 替换。
旧 `file-parse-stage/v3` 不是本 SDK 的输入。安装 SDK 本身也不使远程目标进入可发布目录：
实际服务器 Tool 注册、目标冻结、所属 InvocationFactory、资源准入、File 发表和独立证明
仍必须齐备。

本地验证：

```bash
PYTHONPATH=functions/file-parse-tool-sdk/src python3 -m unittest discover -s functions/file-parse-tool-sdk/tests
```

Java `FileParseRemoteToolContractTest` 另启动实际 Python SDK，验证 Java Tool-v1 编码、
SDK 完成回执和 Java 解码的互通；它使用受控元数据，不代表真实远程供应方验收。
