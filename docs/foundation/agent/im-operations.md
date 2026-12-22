# IM 反馈与运行诊断契约

日期：2026-09-09。

## 当前授权与可见范围

所有接口只接受真实 `SYS_USER`、Bearer、当前 App/租户和非空 session。每次应用服务调用都通过当前 IAM
解析器重新加载 session、权限与数据范围，并同时要求 `im` 的 `ALL` 数据范围。可用性响应也使用这份当前权限，
返回 `canReadFeedback`、`canWriteFeedback` 与 `canReadDiagnostics`。

反馈读取和写入先沿用消息服务的当前成员、recipient/public 与当前 HUMAN handler 可见性。只有已发布且正文当前
可读的 BOT 答案和实际 HUMAN 回复可以反馈；USER 输入、held draft、审批/动作卡和不可读附件消息均拒绝。
诊断的可见性更宽：当前用户可见的 USER 输入即使还在排队、失败或没有 Run 也可诊断；当前指派 HUMAN handler
可以诊断 held 输出。单条诊断从可见消息反向关联 scoped dispatch、Run、tool、AI invocation、usage ledger、
reservation、delivery，接口不接受任意 Run ID。会话聚合只允许当前实际指派的 HUMAN handler。

## 反馈事实

`im_feedback_revision` 是不可变动作事实。每行保存 App、租户、会话、消息、真实提交用户、当前 session、
操作键、请求摘要、rating、reason、revision 与时间。同一用户的相同操作键和相同请求返回原 revision；不同请求
冲突。同一消息允许后续 revision。列表只返回调用者自己的历史。会话反馈分布只计算每个用户与消息的最新
revision，`feedbackRevisionCount` 另行报告历史总数，主观反馈不改变 Run 或 delivery 状态。

## 机械事实与资源

单条响应明确区分 `DISPATCH_ONLY`、`ASSOCIATED`、`ASSOCIATION_UNAVAILABLE` 与 HUMAN 的
`NOT_APPLICABLE`。模型 invocation 分开报告 pending、failed、measured、unknown 和已测零；usage ledger 与预算
reservation 按原始 unit/status 分组，不把不同单位相加。模型 token 同时识别完整响应字段和实际
`streamAccounting.usage` 字段；终态 SQL null 或缺失测量保持 unknown。货币金额没有权威价格或收据来源，固定返回
`NOT_RECORDED`，不会把空值或资源零冒充零金额。

知识与 embedding 用量由外部服务拥有，SaaSForge 没有其与 Agent Run 或 IM message 的精确用量关联。
IM 诊断保留 `NO_EXACT_USAGE_ASSOCIATION` 和 null 测量字段，禁止按用户或时间猜测关联。
外部服务接入边界见[外部服务契约](./external-services-contract.md)。

TTFT 只读取实际 `im_stream_attempt.first_text_at - started_at`；final-only 或没有实际文本 delta 时为 null。
`im_delivery.terminal_at` 是本版本起服务端观察到 ACCEPTED、REJECTED 或 UNKNOWN 结果的时间，旧数据和非终态为
null。UNKNOWN 仍表示接收结果未决，不是外部系统完成证明。投递延迟只统计具有该实际时间的记录。

## API 与指标

- `POST /api/v1/im/messages/{messageId}/feedback`
- `GET /api/v1/im/messages/{messageId}/feedback?after=&limit=`
- `GET /api/v1/im/messages/{messageId}/diagnostics?afterTool=&limit=`
- `GET /api/v1/im/conversations/{conversationId}/operations`

内部 Long ID 按字符串输出。权限目录为 GLOBAL 元数据：`im:feedback:read`、`im:feedback:write`、
`im:diagnostic:read`；migration 不自动授予角色。Micrometer 只使用固定 rating/outcome/query-kind 标签。
共享 Agent provider/capability 标签收敛为 `configured|unknown`，不把调用者提供的名称、ID、内容或 URL 放入标签。

## 完整历史 SQL 聚合

三个延迟总体保持原有精确 App/tenant/conversation 与端点非空条件，数据库返回 count/avg/min/max，不把所有历史时长物化到 Java。每个 duration 先 trunc 至整数毫秒，平均值再向零截断；负值不夹到零，空总体 count=0 且其余值 null。数据库 numeric 累加避免 long sum 溢出；不使用 numeric::bigint 的四舍五入，也不截短总体。

逐消息诊断显示 invocation total、pending/failed 状态和 measured/knownZero/unknown 用量观察。状态与用量维度重叠，不能相加。只按实际 settled unit amount=0 显示已测零。金钱事实继续是 NOT_RECORDED。


UI 的 average/minimum/maximum/TTFT 毫秒字段使用有界 signed Long 字符串（−9223372036854775808 至 9223372036854775807），保留负值、零与 null。ID、count、cursor 仍使用原非负/正数契约。`JdbcImOperationalQueryTest.negativeSqlMetricsMatchTheActualWebWireFixture` 将实际负值 SQL 聚合经 WebJsonMapper 对照共享 fixture；`ImConversationOperations.test.tsx` 把同一 fixture 经 HTTP API parser 渲染，不能因负延迟丢失其他计数。
