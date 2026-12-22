# AgentScope 来源与输出契约

适用 SDK：AgentScope Java 2.0.5。本文描述原生运行时适配边界；完整产品入口切换和最终结果接受由运行宿主完成。

## 会话来源

`AgentSessionSourcePolicy` 按 tenant、App、发起主体、Thread、Release 保存来源版本的保守并集。来源关联只保存种类、ID、版本、消费 Run 和到期时间，正文仍在受保护的来源存储中。来源不支持验证、版本改变、撤权或到期时拒绝继续。

SDK 压缩、替换状态和转存工具大结果不会删减这个集合。所有 state/workspace 记录继承所属 SESSION 的完整集合；新增来源会缩短已有记录的到期时间，新记录的到期时间不能晚于来源最早期限。来源检查失败时，短事务先锁定会话、增加 fence、标记 invalidated 并释放执行租约，保留派生正文，提交后再返回拒绝，避免异常把失效动作一起回滚。

执行侧来源检查必须在自己的状态/模型/工具事务之前调用，不能嵌入持有会话锁的外层事务。来源验证器只能做当前权限和来源元数据读取，不能在锁内调用模型、Embedding 或外部工具。读者身份与会话主体不符时直接拒绝，不使其他主体的会话失效。

外部上下文适配器必须固定检索来源、内容/授权修订、摘要和期限，由 `AgentSessionSourceValidator` 核验当前授权。验证旧来源不重新检索，也不复用旧执行会话作为读者权限；无法验证的来源必须拒绝，见[外部服务契约](./external-services-contract.md)。Skill 和 Capability 的已冻结版本也必须注册为来源；Skill 的传递依赖由只读仓库返回，Capability 同时验证完整冻结描述和当前权限。

`AgentScopeContextMiddleware` 只注入本次授权来源，不拼装历史。非空补充内容必须提供来源依赖，补充内容合计受字节上限限制。外层调用和工具执行经过来源检查；受治理模型的每次订阅（含压缩）同样检查。状态和工作区接受绑定的来源检查器，在读取派生内容前执行。

## 输出事件

Harness 安装 SDK 的 `FinalAnswerFilterMiddleware`。本地投影进一步只接受顶层 `AgentResultEvent` 中正常结束或结构化结束的显示文本，排除 thinking、工具参数、工具结果、中间文本、暂停结果和子 Agent 事件。当前原生模型使用同步协议，因此显示文本在最终回答生成后成为 `ANSWER_DELTA`；它不表示 Run 已成功。

`ANSWER_COMPLETE` 只能由最终结果接受事务产生。原生投影器和临时输出写入器不能生成它。

临时输出复用 `agent_run_event` 的持久游标。正文直接保存在事件 JSON 的 `body` 字段，`bodyDigest` 为规范内容摘要；事件同时保存观察 ID、attempt、局部序列、租约版本及期限。Repository 按 tenant/App/事件和 Run 关联限制读取。作用域、Run、观察、attempt、局部序列和事件类型组成唯一输出标识，重放不会重复追加。写入前验证当前租约、Run 状态和最后一次成功的原生模型观察；取消后或旧观察到达的事件不能写入。

查询投影在正文读取前验证当前读者及整个来源集合。SSE 每批重连读取沿用原游标；慢连接在发送每个答案事件前重新读取并验证权限。连接关闭仅取消自己的轮询任务，不持有模型/Run 的订阅。来源失效或保留期到期时拒绝读取，输出正文继续保留，不注册独立擦除或替代删除目标。

规范 assistant 消息的正文读取同样检查消息自身 TTL 和会话全部来源；检查发生在正文读取之前。即使正文仍保存，过期消息也返回 `AGENT_PAYLOAD_EXPIRED`；来源撤权返回 `AGENT_SESSION_SOURCE_UNAVAILABLE`。来源守卫缺失时拒绝 assistant 正文读取。规范 assistant 的审计主体为 `SYSTEM`、ID 为空，执行来源由非空 Run 关联提供，不伪造用户。

## 宿主接入要求

原生宿主负责在恢复状态之前注册和检查冻结发布依赖，并将同一检查器传入模型、工作区、StateStore、Context middleware 和输出写入器。外部上下文通过 `AgentContextSupplementPort` 接入；最终接受使用 `AgentOutputAcceptancePort`，引用使用 `AgentOutputReferencePort`。IM 原生输出消费继续接入统一宿主；不能把旧 checkpoint 或旧 `AiGovernedStream` 当作原生状态。

来源失效会阻止继续使用该会话；重新建立上下文必须创建新的受授权会话，不允许清空来源表后恢复旧摘要。

## 审计分类

`agent_scope_source_dependency` 是关联动作，来源于可信 Run，记录消费时刻与期限。输出事件是不变观察事实，沿用所属 Run 的可信发起人、模型观察和执行来源；不新增客户端提供的 actor，也不伪造 SYSTEM ID。普通正文不执行按年龄擦除；到期读取拒绝、来源失效及显式删除仍按所属契约处理，不制造业务操作主体。
