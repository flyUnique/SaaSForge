# Agent 到 IM 的真实流与恢复协议

日期：2026-09-08。权威范围：[当前契约参考](./im-agent-integration.md) 的流式与安全约束。

## 当前原生执行与发布（2026-09-27）

AgentScope Java 2.0.5 已接管 Agent 调用。生产原生模型明确 `stream(false)`，最终传输对象为 `{"output": ...}`，由平台按冻结输出 Schema 解包和校验。字符串结果可投影为聊天文本；工具参数和结构化 JSON 不作为聊天增量。共享 AI 的真实 streaming parser / `AiGovernedStream` 仍服务独立 AI 调用，不再承担 Agent 推理。

`ImNativeOutputObserver` 在原生最终完成、规范结果接受前写入 START/DELTA/VALIDATED 持久事件。它关联真实 Run、最后 PRIMARY observation 与 AI invocation；一次事务分配整批 cursor 后写入有界 JSON 文本块。此前实现逐块更新 cursor 会造成锁顺序冲突，现已移除。无 token 到达即发布或首字延迟承诺，`first_text_at` / TTFT 保持 null。

## 网络与持久化边界

原生模型、工具及来源网络调用均在数据库事务外执行；宿主取消可中断无首包响应和阻塞准备。最终输出事件写入、审批暂停及规范消息接受分别验证当前 session fence、App/tenant、Run/job、原身份和来源授权。失效 attempt、晚到输出、重复回调不能新增可见答案。

`im_event_cursor` 是会话技术序列，`im_stream_attempt` 是真实模型调用过程，`im_event` 是不可变事件事实。正文通过 `ImContentCodec` 保存直接 JSON，Repository 限定 App/tenant/invocation/attempt/sequence，按期限拒绝读取并保留正文。客户端断连只释放订阅，不取消执行。

## HTTP 与客户端消费

- `GET /api/v1/im/conversations/{id}/events?after=0&limit=50`：返回 `WebResponse<ImEventPage>`，最大页 100。
- `GET /api/v1/im/conversations/{id}/stream?after=0`：SSE，`Last-Event-ID` 优先于 after；数字游标以字符串传输。
- 仅真实 SYS_USER/BEARER，要求 `im:conversation:read`、当前 IM ALL 数据范围与活跃成员。
  只读者无需 send 权限。每次 SSE poll 恢复真实 session/IAM，重验权限、数据范围、成员和当前 HUMAN 指派。
- SSE 每次最多读 10 项，每 250ms poll，10 秒 heartbeat，连接 60 秒后由客户端续接。
  每进程最多 64 连接、每 App/tenant/principal 最多 4；每客户端最多 16 项/64 KiB 待写队列，
  2 秒未能写出关闭该客户端。Servlet 非阻塞写隔离慢客户端，应用关闭清理全部订阅与配额。
- 浏览器应使用可带 Bearer header 的 fetch streaming；原生 EventSource 不能自定义此 header。
  断线、超时、慢客户端关闭都不取消 Run；显式取消沿用已有 IM cancel 命令。

`ImEventPage` 包含 `items`、`nextCursor`、`hasMore`。`ImStreamEvent` 字段：
`cursor, kind, referenceId, runId, state, invocationId, attemptNo, sequence, text, lifecycle, occurredAt, bodyExpiresAt, ttftMillis, authority`。
所有 Long/long 对外为字符串，attemptNo 为整数，时间沿用实际 WebJsonMapper 的本地日期时间字符串（不承诺时区偏移，客户端不据此计算权威 expiry），未知/不适用字段为 null。
STREAM_* 的 sequence 是持久批次序列；MESSAGE 的 sequence 是引用消息的会话序号，供最新消息窗口过滤旧事件；cursor 是整个会话事件序列，不能与 sequence 混用。页面过滤私密项也会推进 nextCursor，
SSE heartbeat 携带当前游标，客户端须保存该游标并按 cursor 去重。

MODE 的 `authority` 是查询时当前会话的 `mode:handlerId` 投影（无人接管使用 `null` 字面量），其历史 `state` 保持不变；其他事件的 authority 为 null。所有事件都必须提供该字段，客户端拒绝缺失字段的响应。标识变化时立即撤下旧权限窗口并重新读取，同态 MODE 不清空已加载历史。此标识不授予权限，所有查询仍执行服务端授权。

| kind | 客户端处理 |
|---|---|
| MESSAGE | 使用 referenceId 通过已有授权消息查询刷新；最终持久消息是事实源 |
| QUEUE / MODE / DELIVERY / ACTION | 刷新对应队列、模式、投递或审批数据；事件不携带敏感正文 |
| STREAM_STARTED / STREAM_DELTA | 按 invocation/attempt/sequence 合并 provisional 文本 |
| STREAM_VALIDATED | governed 输出有效，仍然等待 IM canonical MESSAGE |
| STREAM_ABORTED | 清除失败 attempt 的临时显示，不能视为最终答案 |
| RUN_TERMINAL | 运行终态；SUCCEEDED 可能早于 IM 消息落库，继续订阅或刷新消息 |
| heartbeat | 保持连接、推进重放游标，不产生业务状态 |

lifecycle 为 ACTIVE / VALIDATED / ABORTED / CANONICAL；正文期限已过时投影 EXPIRED。
失败、取消、过期、旧 attempt、canonical 已脱敏/过期均不再返回临时正文。
HUMAN 模式下临时正文只给当前被指派且仍具处理权限的成员；普通发起人在 BOT 模式可读自己 Run 的进度。
TTFT 从 attempt 开始到真实可发布字符串首次到达；无文本和非流式 Provider 都是 null，不能填零或模拟首字。

## 计费与崩溃恢复

新增 reservation 状态 `UNCERTAIN`：真实 claim 后、网络调用之前将本组 RESERVED 转为保留。
它是现有 **Run** 预算窗口的保守占用，不是实测费用、跨 Run 配额、租户月限额或付款金额。
进程在真正发出请求前崩溃也可能留下保留。UNCERTAIN 的既有 settled_at 列表示声明保留的时间，不表示费用已结算。聚合 committed 按保留上限计算，release、取消、renew、
expired invocation 恢复不能释放或重新发出这笔模型调用。流式 invocation 过期变为明确终态失败，不能免费重试。
现有非流式调用保持其原完整响应契约，工具调用的已知计数保留原语义。

`AiUsageEvidence` 以 null/null 表示未知，0/0 表示权威的零。`AiStreamAccounting` 另存 dispatched，
已知调用次数与未知 token 分开。aggregate 到达即独立持久化到真实 invocation 的安全 summary，
包含 exact usageAttemptNo，迟到旧 attempt 不得覆盖当前证据。正文、工具参数和凭据不进入 summary。
最终答案/schema/stop 校验失败也结算已测事实；未知 token 不进入 measured ledger，不得用 reservation 上限冒充用量。
`SettleAgentModelTurnCommand.measuredUnits` 必须显式传入，以区分权威的零与未测事实。

`ImStreamUsageReconciliation` 和 `ImStreamLifecycleReconciliation` 均接已有 `AsyncJobReconciliationContributor`。
复用实际 AsyncJobScheduler 的有界、各 contributor 失败隔离调度，不另起 IM 扫描线程或定时器。
用量恢复从 scoped/current invocation 与真实 reservation 关联读取，支持 RUNNING、SUCCEEDED、FAILED invocation，
包括终态 Run；按原 idempotencyKey/单位幂等结算。证据落库后未结算，以及已结算但 Run 未完成两种崩溃均可重放，
同一单位只产生一份 ledger；实测零结算为 SETTLED/0 而不写正数 ledger。

## 敏感数据期限

临时正文期限固定为 `min(pinned release messageContent retention, 24h)`，从真实 stream attempt 开始计算。
读取 SQL 先检查期限、当前 attempt/Run 和 canonical Agent message 的过期/脱敏状态，才返回正文供授权读取；
不依赖后台清理已运行。失败且无 finalMessage 也有期限。
已取消 `ImStreamRetentionReconciliation` 与 `ImEventService.cleanup`。过期 `im_event.body` 继续保留，读取 SQL 仍按期限和当前授权拒绝返回正文。集中目录仅保留删除类目标，本链路不会自动转为新的删除目标。验证码和 Token 等秘密的失效、销毁不受影响。

## 审查修复：锁序与 canonical 恢复

当前完整 Flyway 链在两份已交付基线之后移除全部物理外键，见[数据库初始化](../../scope/database-initialization.md)。
新会话 INSERT trigger 在任何事件前创建 cursor。运行时 append 只 UPDATE 非 key 的 cursor 字段，
不再懒创建/upsert；缺 cursor 明确失败。`im_event`、`im_stream_attempt`、cursor 与 conversation
使用完整 App/tenant/conversation 的逻辑引用，所属服务、SQL 条件和既有领域保护维护作用域与运行资格。
不再从 Run/attempt/cursor 反向取得 conversation 锁；锁序依赖下述显式事务协议，不依赖外键 KEY SHARE。

锁图：普通 IM 写入以 conversation 开始，再到业务行/cursor；stream 以 Run/step/invocation 开始，
再到 attempt/cursor；Run 终态以 Run 开始，再到 attempt/cursor。提交 guard 的 conversation→Thread/Run
发生于 dispatch event 之前；显式 IM cancel 与 Agent cancel 分属既有独立短事务。
MESSAGE trigger 不再更新 attempt，避免持有 cursor 后反向等待 attempt。
所有运行路径仍由同一 cursor 行的事务锁维持提交可见顺序，无死锁捕获/忽略补丁。

`im_canonical_stream_run` 是元数据视图：以同 App/tenant/conversation/Run 的实际 BOT 消息，
通过 `agent_run_result` 关联成功 Run 的 finalMessageId、真实 ASSISTANT 消息、原 AsyncJob 与 result_key。
只有 Run SUCCEEDED 而没有 IM 消息不满足此事实。held draft 同样是 canonical，消息正文仍遵循原 HUMAN/recipient 可见性。
读取立即以该事实投影 CANONICAL 并屏蔽旧 delta，无需等待 finished 回调或后台任务。
`ImStreamLifecycleReconciliation` 单独有界收敛仍为 ACTIVE/VALIDATED 的成功当前 invocation attempt，
只获取 attempt 更新锁，不获取 cursor/conversation/Run 行锁；0 limit 不动作，重复执行幂等。
因此 invocation 已成功、finished 前进程崩溃也能由原 Run replay 和 canonical 消息完成收敛。


## 外部来源的当前读取边界

外部上下文接入后，实际 Run 的完整来源集合在 producer flush/取消与 replay 正文读取前重新授权；明确撤源、换版、到期或授权撤销投影 `SOURCE_UNAVAILABLE` 且无 text。校验器缺失时明确拒绝，不把外部服务故障伪装成来源已撤权。SSE 缓冲只保存事件 cursor，真正 write 前再获取当前授权事件，堵住慢客户端排队明文的撤权窗口。检查在原 Agent/stream/cursor 行锁之前，保持本节原锁序和 canonical-before-finished 事实。

已经 IM canonical 的消息按原 message audience/held/HUMAN 可见性读取；新 CITATION 的详情独立复验原输出用户及当前来源权限，明确来源失效只移除该引用，历史正文仍保留，FILE/ACTION 和瞬时故障语义不变。IM 移除成员会撤销其会话访问，但外部服务自己的内容生命周期仍由外部服务管理。引用投影和详情通过 `AgentOutputReferencePort` 接入，实际边界见[外部服务契约](./external-services-contract.md#im-引用)。

## 平台控制台共享传输

`packages/platform-console/src/shared/api/httpClient.ts` 提供单次连接
`requestEventStream(path, onEvent, {signal?, lastEventId?})`。它在 API origin 使用 Bearer header，
连接前共用 JSON/blob/multipart 的暂停、刷新锁和会话版本校验；连接被接受后不自动重试正文。
`onEvent` 同步接收 `{id,event,data}`，其中 `data` 仍是待领域客户端严格解析的原始字符串。
调用方应先验证并应用该事件，再保存其游标；重连显式传入最后已应用的 `lastEventId`，心跳同样需要处理。
未完成帧和旧会话的缓冲事件不会传给调用方，流中断不会调用 Run cancel。
组件还必须在卸载、选择改变时取消传入的 AbortSignal，并在后续异步消息查询中校验选择 generation。
`AbortError` 表示本地取消，`StaleAuthSessionError` 表示旧会话；权限/认证错误应停止重连并重新授权。

上传使用 `requestMultipart(path, FormData, init?, options?)`，保持浏览器生成的 multipart boundary。
File 的 upload/access/get/list 均通过共享传输；四个既有导出函数最后一个参数兼容接受 AbortSignal。
File 返回的短期对象存储访问 URL 是下载/预览目的地，不由这些 API helper 再附加用户 Bearer 请求。

嵌入宿主通过公开 `pausePlatformAuthenticatedRequests()` 暂停平台包，并同时暂停自己的请求 gate。
返回的恢复函数幂等，嵌套暂停必须全部恢复才放行。admin-web AuthProvider 已桥接两个 gate：
登录/选租户 bootstrap 在 finally 恢复，切租户成功保持暂停到页面卸载，异常时释放；
初始化的 auth/me 使用既有显式 bypass，避免与 bootstrap 相互等待。
其他嵌入宿主须采用相同的桥接契约；没有第二套 token/session 存储。
领域 DTO、事件解析和重连由 `shared/api/im`、`entities/im` 与 `features/im-console` 承担，页面复用这套共享传输；部署验证仍需实际构建和浏览器验收。


## 当前已读投影与人工操作历史

普通 BUSINESS 会话客户端可使用两个只读接口，均沿用当前 Bearer/App/tenant、`im ALL` 和已有成员授权：

- `GET /api/v1/im/conversations/{id}/read-state` 需要 `im:conversation:read`，返回 `{conversationId, readSequence, latestVisibleSequence, unreadCount}`；四个 Long 字段在 HTTP 中均为十进制字符串。`readSequence` 是当前成员持久化水位；其余两项通过现有消息可见性谓词的同一次 SQL 聚合得到，不读取消息正文。当前实际 HUMAN 指派人由 `ImAccess.handler` 判断，成员的 handler 标志本身不授予私密/held 消息读取权。
- `GET /api/v1/im/conversations/{id}/history?after=0&limit=20` 需要 `im:conversation:handle` 和当前已指派 HUMAN 身份，返回既有 `ImHistory[]`：`id, tenantId, sourceAppId, conversationId, action, actorId, targetId, occurredAt`。`targetId` 可为 null，时间沿用配置的 Web 日期格式。`after` 是最后一行的 **id**，limit 为 1–100；不提供虚构的 page/hasMore。转交、恢复 BOT、撤销成员后，不再允许旧指派人读取详细历史。

未读表示“当前可见且 sequenceNo 高于既有已读水位的消息行数”，包含谓词允许的本人消息与 held 消息，不另建通知计数语义。指派或收件可见性变化后，`readSequence` 可以大于 `latestVisibleSequence`，必须保留原水位，此时未读可为真实的 0；客户端不得钳制水位或把序号差当数量。新增可见但序号低于既有水位的旧消息不会自动成为未读。

客户端为 `imApi.readState(id, signal?)` 与 `imApi.history(id, {after?,limit?}, signal?)`。页面显示获授权的实际消息后，再调用既有 `markRead` 并刷新读状态；切换会话/会话身份/指派变化时丢弃过期查询并清空不再授权的历史。普通成员继续通过已有 MODE 事件与当前会话模式了解安全状态。

## IM 工作台与当前成员名称

平台包导出 `ImConsolePage`，路由为 `/platform/im`，要求 `im:conversation:read`。
它使用既有平台配置/租户运行中心区域规则；普通租户可进入运行中心，实际 App/tenant 是否启用及当前权限仍由
`/im/availability` 和每次业务请求校验。旧 `/platform/agents` 保持 ADMIN 限制。
只读成员不请求 `/im/channels/native`、`/im/users` 或 `/im/member-candidates`；原生渠道在有发送能力且主动新建时才加载。
会话、成员、渠道及队列分别按实际 `id` 续页，消息按 `sequenceNo` 续页，默认每页 20，空的后续数组确认结束。
UI 展示服务端未读数量，不从已加载页面、全局序号差或可见队列行数推算总量/全局队列位置。

`GET /api/v1/im/conversations/{id}/members` 保持既有成员字段和成员记录 id 游标，新增 nullable `displayName`。
这是 app 层 `ImMemberView`，不改变 `ImParticipant` 领域对象或成员生命周期。
应用服务先验证当前读取权限、im ALL 和会话成员身份，取有界成员页，再对该页的实际 principal IDs 作一次同 App/tenant、
有效用户/用户租户/租户应用关联的名称查询；返回前再次检查当前权限和原成员页。
未加入当前页的 principal 不触发目录查询；失效身份/非活跃成员的名称为 null，不返回登录名、联系方式或会话信息。
客户端区分尚未加载的成员信息与已返回的空名称，允许继续加载；重名仅用已返回 ID 的短后缀辅助区分。
名称是当前元数据，不能当作历史身份快照。

发送前将原始 `messageKey`、完整序列化正文及附件引用保存为当前 auth version/conversation 的 sessionStorage 记录。
未知响应保留精确原请求，允许独立后续输入；重试后的权限拒绝不能证明原请求未接受，也不能解锁原附件。
同一版本的令牌刷新和页面重载保留恢复记录；实际退出/替换会话清除旧版本的本地敏感记录，即使已经离开聊天页面，
也不因此发起服务端附件 discard、Run cancel 或新请求。记录仅提供当前浏览器标签页/当前会话恢复，不承诺跨标签页或新登录恢复。

附件在 multipart 上传前保存服务端原 draft binding。丢失上传响应后按这个 binding 查询已上传文件，不自动重传。
尚未确认的上传留在独立待查记录中，不加入新消息；用户可继续发送文本或其他已就绪附件。
取得真实 fileCode 后才提供服务端放弃操作；DELETED/cleanupComplete=false 表示逻辑删除生效、物理清理仍待完成。
丢弃响应未知同样冻结该附件并保留原处置参数重试。已接受或可能接受的发送关联不执行放弃。
当前 discard DTO 虽允许 nullable fileCode，下游 `DiscardFileUploadCommand` 实际要求非空；没有空 draft 删除/上传是否未接受的确认接口，
因此尚未发现文件不能宣称已删除或未接受，也不能向 discard 传 null。

流使用共享认证连接、最后已应用 cursor、退避重连和选择/会话 generation。RUN_TERMINAL/STREAM_VALIDATED 不生成正式消息；
只有授权的实际 MESSAGE 读取进入消息区，并覆盖临时内容。较早的初始分页响应不能降级后来读取的正式消息。
MODE/权限或成员撤销会清空过期视图；连接断开、切换及关闭页面不调用 Run cancel。
引用仅从实际结构化 CITATION 读取；来源明确不可用时保留已授权的历史正文，普通服务错误不伪装为来源删除。

接管、成员、审批、反馈与渠道操作遵循[集成契约](./im-agent-integration.md)和当前装配；流式连接本身不授予这些动作权限。

临时输出另以最后一次尝试事件 cursor 作当前授权复查：心跳、重连及前台10秒看门周期通过既有
`events?after=cursor-1&limit=1` 查询原事件，最多保留16个显示中的尝试，同一时刻只有一个复查批次，每批5秒超时。
游标同时绑定原 Run/invocation/attempt 和当前选择，不代替 SSE 的最后已应用游标。
ACTIVE/VALIDATED 复查只恢复显示资格或更新标签，不追加重放文本；缺失/过期/来源不可用/中止撤回临时正文，
CANONICAL 撤回临时显示并触发真实消息读取。一般网络/认证/服务错误或超时以本地重新验证失败状态隐藏缓存，不冒称来源撤销。
标签页恢复可见时先隐藏缓存再复验；旧请求不影响新尝试或新会话，已授权的正式历史消息不由此推断删除。
这是一项有界周期授权检查，不是精确墙钟到期保证；浏览器后台定时器可能节流，因此恢复可见时的复查不可省略。
未根据不带时区的 Web 日期字符串推算本地剩余期限，未新增服务端时间字段或来源撤权接口。

## IM 处理与渠道工作台

`/platform/im` 复用普通会话、真实 read-state 和独立事件游标。成员管理只在有
`im:member:manage` 且打开面板后访问 `/im/member-candidates`；当前成员显示仍用 scoped members。
空姓名只表示姓名暂不可用，未加载的成员页不代表账号失效。候选用户按 principal id、成员按成员记录 id 分页。

人工请求按 BOT → WAIT_HUMAN，具备当前成员 handler 能力和处理权限者可认领为 HUMAN；当前指派人可恢复 BOT、
查看 bounded history、对实际已授权 dispatch 人工回复、发布 held 消息。转交选择实际已加载的活跃 handler 成员，
保留“加载更多成员”入口，服务端再次验证成员、目标身份和 conversation version。MODE/转交/恢复会清除旧私密
页面与游标，静默流时定期刷新当前 assignment；当前 handler 的历史授权也定期重新核验。formatted web time
只用于显示，不用于本地计算精确过期时间。人工回复、反馈和审批未知结果按当前 auth session 保留原序列化请求；
退出页面后可恢复，登出或真正替换会话时随原 IM 草稿生命周期清除，不能跨登录重放。

工作台按当前授权范围管理读取请求。接管、转交或权限变化会立即取消旧范围的会话、成员、队列、历史和已读查询，
保留当前会话的实时订阅。旧响应不能覆盖新版本。详情和已读并行读取时，任一接口的权限拒绝都会清空私密视图。
同一轮到达的队列等事件合并刷新详情，消息仍按标识单独处理。标签页隐藏时撤下权限与审批预览，恢复可见后重新核验。
处理历史、审批和投递面板关闭时取消未完成的查询，重新展开从首批开始。游标保留字符串精度，收到空页后结束。

审批使用 IM actions/list/discover/preview/decision，读权限同时要求 `im:action:read`、`agent:approval:read`；
决定还需 `im:action:decide`、`agent:approval:decide` 及当前指派/审批 eligibility。预览每 10 秒重新读取，单次
5 秒超时，页面可见性变化撤下缓存并重新核验；提交前再次读取服务端资格。未知决定保留原 decision/reason，按
原 action id 精确读取列表（after=actionId−1,limit=1）。已使用卡只能确认卡已使用，现有契约不能恢复其决定详情，
UI 不伪造“批准成功”；未使用卡重新预览后只允许原字节请求重试。不会创建替代动作或调用 raw ADMIN Agent API。
“核对原审批”只查询卡片和预览。审批人查看原决定及理由后，需单独选择重试，并在提交前再次核验资格。
选择“稍后核对”可以退出预览，原决定仍受保护。只读用户可核对卡片状态，无法重试提交。

单消息评价只对可读已发布回答开放；诊断使用 message id 的 IM scoped facade。工具分页使用返回 nextCursor，
feedback/history/delivery 数组分别用实际记录 id。投递记录区分 HELD/PENDING/CLAIMED/ACCEPTED/RETRYABLE/
REJECTED/UNKNOWN 和未决接受事实，接收状态不代表已读。当前处理人且有 `im:delivery:manage` 可请求投递重试，
只调用 delivery retry，UNKNOWN 的接收方去重资格仍由服务端裁定，绝不启动新 Run。
重试前按登录会话、会话 ID 与投递 ID 保存待核对标识，恢复记录仅包含投递 ID。成功后按原 ID 单条回读，
保留其他已加载页。结果未知时，刷新列表、关闭面板或重新进入均不会自动重试或解除待核对状态。
“核对本条投递”只读取 `after=deliveryId−1,limit=1`，必须精确匹配 ID。核对后可明确选择使用当前状态，
该选择只清除本地待核对标识，不能证明上次重试是否受理。

`/platform/im/channels` 独立要求 `im:channel:manage`；Definition/alias/current release 选择来自 `/im/routes`，
数组以 aliasId 翻页。已建 channel 的 Definition/alias 不可编辑；SIGNED_HTTP 只提交已有服务端密钥引用和投递地址，
不接收密钥值。配置管理员可为实际用户选择器返回的目标提议 PENDING binding；有 binding 权限才可查看渠道绑定和
撤销，管理员不能代目标激活。创建渠道无幂等键，未知结果锁定配置，必须查询并明确核对匹配记录，不自动重复创建。

`/platform/im/bindings` 独立要求 `im:binding:manage`，不要求 conversation read/send 或 channel manager。
本人列表 own=true，目标本人可激活提议、撤销本人绑定，或使用渠道签发的 proof 自助绑定。新增
`GET /api/v1/im/binding-channels?after=0&limit=20` 返回仅 `{id,name}` 的有序数组：当前 binding 权限、im ALL、
已启用 App/tenant；只含 ACTIVE SIGNED_HTTP 且实际选中 Definition/alias/release 均 ACTIVE 的渠道。
其共享 SQL 与 nativeChannels 一致，过滤发生在 LIMIT 前；查询后重新验证当前绑定权限。id 是字符串 channel id，
limit 为 1–100，不返回 destination/publicKey/secret/route ids 或他人信息。绑定证明仍由
SignedImBindingProofVerifier 校验，前端不签发证明、不绕过当前身份。

现有 `agent_alias` 数据库约束要求 alias/Definition/release 使用同一 tenant scope，禁止为共享 Definition 构造
租户 shadow alias。真实 PostgreSQL 测试保留此拒绝证据，并以合法各自闭合的 tenant/shared 配置验证停用 alias、
retired release、停用 channel、两作用域隔离及过滤后分页；没有为测试绕过触发器。

无幂等键创建的 UNKNOWN 也按同一浏览器 auth session 保存恢复元数据：channel 保存完整原配置和选定路由，
proposal 保存原 channel/subject/target，self-binding 仅保存 channel/subject、不持久化签名 proof。
这些记录在卸载/重载后继续锁定原提交，后续 403 或空列表不表示原请求被拒绝。用户可以明确选择“使用匹配的已有”
可用配置或绑定；匹配行可能早于原请求存在，因此这不是原请求的接受回执。只有 channel 权限、没有 binding
权限的管理员可提议却不能读取绑定列表，其未知提议持续保留待核对，不自动重复提交或临时扩大读取权限。

## Replay 与关闭期限

每次 SSE poll/准确帧复验使用新的只读 READ_COMMITTED、REQUIRES_NEW 事务，事务/statement timeout 为 5 秒；事务不包围 servlet 输出。当前 session/IAM/source metadata 每次重新读取，未改全局 datasource 或 REST replay 政策。该超时不等于端到端 5 秒：连接获取仍遵循 datasource 的独立策略（未覆盖时 Hikari 默认 30 秒），自定义回调也不自动获得墙钟上限。

关闭拒绝新订阅、停止后续 replay/输出并合作唤醒 reader，不 interrupt 正在 JDBC IO 的虚拟线程。应用共享 10 秒 drain 期限；成功只在被捕获 reader 实际退出后返回。超时抛出 `IM_STREAM_SHUTDOWN_INCOMPLETE` 并保留仍活动 reader 的所有权，不能记为干净关闭；读结束后才释放配额。慢查询可能关闭临时流，客户端需重新授权连接，Agent Run 不被取消。实际 PG pg_sleep 的正常关闭与 SQLSTATE57014 timeout、阻塞回调的明确未完成关闭均有回归。

客户端保留最多 16 个临时 attempt，通过既有 exact-event replay 在 heartbeat/reconnect、可见性恢复和 10 秒定期检查中复验；每批 5 秒超时、最多一批在途。故障保守隐藏临时文本并显示复验状态，不推测撤权或取消 Run；CANONICAL 只触发实际消息刷新。周期复验不是精确墙钟到期保证。


## 原始 dispatch 安全与观察器变化

`ai_invocation.expired_reclaim_allowed` 在实际流式请求前持久化为 false，并在 usage、完成、失败、清理和重试副本中保留；后续 observer 缺失、IM 关闭或 provider 仅支持 final-only 均不能放宽。过期 RUNNING 仍返回 `AI_STREAM_OUTCOME_UNKNOWN`，未测 token 保持 UNCERTAIN。该属性不加入请求 fingerprint，因此当前授权下的 SUCCEEDED 保存结果仍能跨模式回放。

Agent 对每次新 provider dispatch 都提供独立预算准入：原 RESERVED final-only 允许既有重试；原 UNCERTAIN 拒绝再次请求；首次 streaming 原子地 RESERVED→UNCERTAIN 后才通知观察器与调用 provider。保存结果回放不调用 dispatch 准入。数据库锁只覆盖本地持久化操作，模型网络调用在事务外。

IM 流式请求保存精确 tenant/sourceApp/invocation 的 `im_stream_attempt`，每次实际 dispatch 同时固定禁止过期重发标志，并使用独立 UNCERTAIN 准入保护。`ImObserverLossRecoveryTest` 以自有 loopback HTTP 首片段后的 Error 模拟观察器丢失，完整关闭 A 后在 IM disabled 的 B 调用真实 Agent resume，验证模式变化不会触发重复模型请求。

## 浏览器会话 AG-UI 1.0

`/platform/im` 的会话区使用 Harness 同版的 `@assistant-ui/react` 0.15.29。
Thread 和 Composer 接入外部存储 Runtime，消息状态继续来自 IM 已授权的快照和事件。
浏览器使用 `@ag-ui/core` 1.0.3 校验协议结构。

工作台按当前会话维护消息与运行记录索引。消息编号和顺序号始终保留为十进制字符串。
已存在的暂存回复会阻止重复显示流式预览，只有已发布回复才会按回复事实清除等待提示。
首批消息在界面挂载后定位到最新一条。向前翻页时保留当前阅读位置，读到首条可见消息后原位显示边界提示。
阅读历史时新消息不会强制跳转。使用“回到最新消息”可恢复自动跟随，授权变化后重新加载当前可见窗口。

会话地址以 `/api/v1/im/conversations/{id}/ag-ui` 为前缀。

| 请求 | 传输与语义 |
| --- | --- |
| `POST /runs` | 提交 AG-UI `RunAgentInput`，`threadId` 须与路径一致。`messages` 的末项为本次提交的 `user` 消息，正文支持字符串或文本 part。服务端以上下文的持久化记录为准，`runId` 作为原发送幂等键。响应使用 SSE。 |
| `POST /human-replies` | 采用同样的输入和 SSE 受理协议，`forwardedProps.saasforge.recipientDispatchId` 指定当前获授权的队列输入。终态确认的是人工回复已持久化，送达结果由投递状态提供。 |
| `GET /stream` | 按会话订阅 AG-UI SSE。以 `Last-Event-ID` 或 `after` 继续重放，游标是十进制字符串。 |
| `GET /messages` 和 `GET /messages/{messageId}` | 返回 `MESSAGES_SNAPSHOT`。分页复用 `before` 或 `after` 的消息序号，点查校验消息所在会话。事件位于框架 JSON 响应的 `data`。 |
| `GET /events` | 返回有界重放页。每项包含 SSE 游标 `id` 和对应的 AG-UI `event`。用于重新校验已显示的临时内容。 |

提交成功后以 `RUN_STARTED` 确认受理。浏览器使用 `follow=false` 领取受理回执，并通过会话级订阅接收后续事件。
保留 POST 连接的客户端在运行终态收到该次运行的获授权正式文本，以及 `RUN_FINISHED` 或 `RUN_ERROR`。
正式回复使用持久化消息 ID，重放可按此 ID 去重。实时预览从会话级订阅获取。
暂时断线或关闭连接时，客户端可用原 `runId` 和原发送内容重新取得受理结果。
继续执行与取消由既有持久化队列管理。

临时回复使用 `TEXT_MESSAGE_START`、`TEXT_MESSAGE_CONTENT` 和 `TEXT_MESSAGE_END`。
消息身份按 attempt 区分。当前处理人变化、临时内容失效、消息引用等 IM 事实使用 `saasforge.im.*` 自定义事件。
消息的可见范围、角色细分、附件和引用沿用服务器提供的 `metadata["saasforge.im"]`。
发送时 `forwardedProps.saasforge` 可携带 `visibility`、`replyToId` 和已有附件草稿的受控引用。
客户端提供的执行工具、上下文和状态须为空，服务端从认证会话恢复 App、租户和操作者。
文件传输、取消、审批、人工接管、已读和签名渠道仍调用各自的业务接口。
