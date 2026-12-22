# AgentScope 原生模型接入契约

本契约对应 AgentScope Java 2.0.5。SDK Model、GenerateOptions 和消息类型只存在于 `agent/adapter/agentscope`；发布、预览依赖不含 SDK 类型的 `AgentModelProfileCompatibilityPort`。

## Provider 与发布约束

当前原生引擎只接受服务端明确配置的 `openai-compatible` 路由。Profile 的 provider 必须与该路由一致，endpoint、凭据和 modelName 从服务端配置及 Profile 解析。SDK 不读取默认模型或环境凭据，调用参数不能覆盖路由、认证 Header、额外请求参数或重试次数。

原生模型要求 MULTI_MESSAGE、NATIVE_TOOL_CALLING、STRUCTURED_OUTPUT。缺少受支持 extension、ManagedFunction Profile、缺少显式凭据等情况返回 `AGENT_MODEL_PROFILE_UNSUPPORTED`，需要选择兼容 Profile。新 Release、发布现有 Release、Studio 已发布版本的重复发布以及预览提交前都会校验。普通 AI 和文件解析继续使用共享 AI 服务，不受原生 Agent Provider 限制影响。

生产装配显式使用 `stream(false)`，原生能力目录与准入不声明 TOKEN_STREAMING。响应仍通过响应式 Model SPI 传递；HTTP fixture 另外验证 SSE 文本、工具调用和 usage。此协议测试不等于真实生产网关已经支持所有原生能力，部署前仍须使用目标路由验证。

## 每次订阅的治理边界

创建 Flux 不产生调用。每次订阅在短事务内锁定当前 session fence，重新恢复当前身份，检查 Run、Release 状态、当前执行策略、截止时间和预算，然后创建 MODEL observation、AI invocation/attempt 和预算占用。原生主推理及 COMPACTION 历史压缩使用同一边界，并区分调用目的。

`agent_run_step.id` 只作为 observation ID 和排序字段，模型适配器不选择下一执行动作。AI 调用通过受作用域约束的 `AGENT_RUN` 业务引用、受保护 request 内的 Run/observation/fence 和预算记录关联。`ai_invocation.async_job_id` 保留其“一次 AI 调用自己的任务”语义，不复用为 Agent 父任务。

Provider 在事务外执行；SDK 内部重试固定为一次。允许重试必须新建订阅，重新获取预算并形成新的调用事实。订阅收到的路由和重试覆盖参数不传给 Provider。调用总时限按一个注入的单调时钟起点计算，收到新 chunk 不延长截止时间；超时和取消向上游传递。

## 用量与未知结果

调用前持久化 UNCERTAIN 占用，避免进程退出后把已派发调用当作未发生。终止时用实际 observation/attempt 幂等键结算，记录受保护的请求与响应。实测零可以结算为零；usage 缺失、字段不完整、调用取消或异常且没有完整 token 用量时，token 占用继续保持 UNCERTAIN。不会用 SDK 对缺失字段生成的默认零值消除未知用量。

重复累计 usage 事件只按最终完整累计值结算一次；累计值回退会拒绝。超出预算仍保留实际用量事实，并阻止这次结果进入后续正常执行。租约失效后的实际调用计量可以补记，但它不能授权旧 Worker 保存 SDK State 或接受最终结果。

## 压缩与敏感内容

生产模型将 Profile 的 `maxInputTokens + maxOutputTokens` 作为 SDK 可用上下文预算，且在切换 PRIMARY / COMPACTION、复制来源检查器和输出 Schema 时保留。它表示服务端配置的使用上限，不表示自动探测到的厂商物理窗口。

压缩触发与原生准入共用请求序列化口径：UTF-8 字节数作为输入 token 的保守上界，包括系统提示、历史、工具 Schema、最终响应 Schema 和调用元数据。达到 Profile 输入上限的 75%，或达到 50 条 SDK 历史消息，就交给 SDK 压缩；不再依赖未知窗口时的 160,000-token 默认阈值。保留最近最多 20 条消息，并尽量将保留部分控制在输入预算的 25% 内，为摘要和下一轮留出空间。最新消息始终保留；工具调用与结果的完整边界由 SDK 处理，因此实际保留量可能超过目标。

AgentScope `CompactionMiddleware` 负责摘要生成、历史替换和工具消息配对。SDK 在摘要失败或为空时保留原历史，平台将错误传递给宿主并停止后续模型派发。平台关闭摘要前的工具结果裁剪，保留受保护会话历史及媒体引用。压缩模型的推理块在用量观测后移除，SDK 继续校验摘要文本及结束状态。压缩仍消耗本 Run 的模型轮次与 token 预算。

单条消息、系统提示或工具 Schema 过大，或压缩后仍超限时，继续由原有准入边界返回 `AGENT_CONTEXT_LIMIT_EXCEEDED`，不静默截断用户输入。该策略不保证任意大输入都可压缩；实际 token 用量仍以 Provider usage 结算。

SDK 默认的 compaction offload 会通过 SessionTree 直接写宿主 JSONL，绕过远程文件系统。本装配显式关闭 `flushBeforeCompact` 和 `offloadBeforeCompact`，同时关闭 transcript、memory hooks、host context 与默认工具。压缩后的上下文仍由 SDK 管理并存入平台JSON 状态；不保留宿主明文副本。

模型响应正文仅进入经授权的 AI 调用证据与 JSON SDK 状态。平台安全摘要只包含 observation/attempt、调用目的和用量状态，不记录 Provider 原始异常文本。

原生最终响应的传输格式为单字段对象 `{"output": <按发布 Schema 生成的值>}`，`response_format.json_schema.strict=false`。平台允许字符串根节点及开放对象；不能声称这些 Schema 满足 [OpenAI 严格结构化输出的子集限制](https://developers.openai.com/api/docs/guides/structured-outputs)。包装只发生在 provider 边界，当前 release 的原始 Schema 仍负责最终接受验证；外层必须恰好包含一个 `output`，拒绝重复键、额外字段和尾随 JSON，不追加回退调用。仅调整 Schema 位置中的本地根引用，不改写 `default`、`const` 等实例值。SDK 历史保存实际模型响应；平台消息及展示事件保存解包后的值。此协议已由本地 HTTP fixture 验证；仍须针对实际配置的兼容服务验收。


## 多模态输入（2026-09-30）

Profile 的 `input-modalities` 缺省为 `[TEXT]`，可显式加入 `IMAGE`、`AUDIO`。原生 Skill 媒体通过当前会话的内部引用传递；每次订阅均先检查来源，再解析媒体，之后再次检查来源并进行模型准入。禁止任意外部媒体 URL、DataBlock 宿主文件落盘和未声明模态的静默降级。

Provider formatter 保留整组 tool call/result 的配对和文本，然后把这组工具的媒体转为带 tool call 来源标记的 user 媒体消息。SDK 将图片序列化为 `image_url` data URI，将音频序列化为 `input_audio`。内部 URI 仅存在于 JSON 状态和受保护的调用证据，Base64 仅在单次派发过程中临时解析。

预算估算使用引用请求的 UTF-8 字节数，加每次媒体出现对应的预留值：`image-input-token-reserve` 默认 4096，`audio-input-token-reserve` 默认 8192。这些是部署配置估算，不是按所有图片像素或音频时长计算出的 token 上界；实际用量仍按 Provider usage 结算，超额由现有治理拒绝。引用审计请求最多 256 KiB，单次派发最多 16 项／1 MiB 媒体，含媒体的原生消息序列化最多 2 MiB。

压缩使用同一预算估算。SDK 用文本构造摘要输入，平台在摘要模型入口补入带来源标记的媒体引用并去重。因 SDK 未暴露安全切分点，集合包含本轮全部唯一媒体，也可能包含保留尾部的媒体。摘要同样经过权限、模态、附件、轮次与 token 准入，失败时 SDK 保留原历史。
