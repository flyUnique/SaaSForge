# IM 原生与签名 HTTP 集成契约

日期：2026-09-09。当前接口与安全边界；部署见 [集成指南](./im-agent-integration.md)。

## HTTP 与权限契约

所有原生路径以下均相对 `/api/v1/im`，SYS_USER + BEARER；所有带 `RequirePermission` 的入口要求资源 `im` 的 ALL 数据范围，并继续执行应用层真实成员/操作授权。内部 Long/long 在 JSON 中为字符串。body 严格拒绝未知字段，限 65536 bytes；列表 after 为字符串游标、limit 1–100，按稳定 ID/消息 sequence 翻页，空页结束。原生响应 `Cache-Control: no-store`。现有 raw Agent ADMIN-only HTTP API 未改变。

| 方法与路径 | 请求 DTO / 查询 | 权限与响应 |
| --- | --- | --- |
| GET /availability | 无 | 当前可信 App 和租户的 enabled/canSend/canRead/canManageChannels/canManageMembers/canHandle/canManageBindings/canDecide/canReadFeedback/canWriteFeedback/canReadDiagnostics |
| GET /channels/native | after,limit | im:message:send + agent:thread:run；最小 id,name,definitionId,alias |
| GET /routes | after,limit | im:channel:manage；实际 ACTIVE definition/alias/release，aliasId,definitionId,definitionName,alias,releaseId,releaseNo |
| GET /users | after,limit | im:channel:manage；仅当前有效 App/tenant ACTIVE user 的 id,displayName |
| GET /member-candidates | after,limit | im:member:manage；相同最小用户投影 |
| GET /channels | after,limit | im:channel:manage；按权限投影两个凭据 ID 与配置状态 |
| POST /channels | CreateChannel(type,definitionId,alias,destination,receiverDedupe,ingressCredentialId,outboundCredentialId) | im:channel:manage，签名渠道另校验凭据绑定与使用权限；路由和目的地创建后固定 |
| POST /channels/{id}/status | ChannelStatus(status,version) | im:channel:manage；版本受控状态，激活时重新验证路由/目的地 |
| POST /channels/{id}/credentials | version,ingressCredentialId,outboundCredentialId | im:channel:manage 与凭据绑定、使用权限；原子换绑两个用途 |
| GET /channels/{id}/bindings、GET /bindings | after,limit,own；后者可选 channelId | im:binding:manage；own=false 另需 im:channel:manage；Binding(id,channelId,externalSubject,principalId,status,boundAt,activatedAt,revokedAt)，无 session/identity reference |
| POST /channels/{id}/bindings/propose | ProposeBinding(externalSubject,targetId) | im:channel:manage；真实当前有效目标，PENDING |
| POST /channels/{id}/bindings/self | BindSelf(externalSubject,proof) | im:binding:manage；scope/principal-bound 签名 proof |
| POST /bindings/{id}/activate、/revoke | 无 | im:binding:manage；真实目标本人激活，撤销立即生效 |
| GET /conversations、GET /conversations/{id} | 列表 after,limit | im:conversation:read + 当前成员；ImConversation |
| POST /conversations | CreateConversation(channelId) | im:message:send + agent:thread:run；只接受 NATIVE 配置 |
| GET /conversations/{id}/members | after,limit | im:conversation:read；ImParticipant |
| POST /conversations/{id}/members | Member(principalId,active,handler) | im:member:manage；客户端 target 是业务目标，实际 actor 来自可信 context |
| GET /conversations/{id}/messages、GET /messages/{id} | 列表 after 或 before、limit | im:conversation:read + 消息实际可见性；View，完整字段见下文 |
| POST /conversations/{id}/messages | Send(messageKey,content,visibility,replyToId) | im:message:send + agent:thread:run；Acceptance(messageId,dispatchId,sequenceNo,state,mode,automaticExecutionPaused,replayed) |
| GET /conversations/{id}/dispatches | after,limit | im:conversation:read；Dispatch(id,messageId,requestedBy,state,threadId,runId,cancelRequested,failureCode,createdAt,agentState)，本人或真正接管者 |
| POST /conversations/{id}/read | Read(sequence) | im:conversation:read；单调已读序号 |
| POST /conversations/{id}/dispatches/{dispatchId}/cancel | 无 | im:message:cancel + 关联和发起人/接管授权；取消既有 Run |
| POST /conversations/{id}/mode | Mode(mode,version) | im:conversation:handle；ImConversation |
| POST /conversations/{id}/transfer | Transfer(handlerId,version) | im:conversation:handle + 有效目标；ImConversation |
| POST /conversations/{id}/human-replies | HumanReply(recipientDispatchId,messageKey,content) | im:conversation:handle + 当前 HUMAN；HumanAcceptance；私密接收者从原 dispatch 派生 |
| POST /conversations/{id}/messages/{messageId}/publish | 无 | im:conversation:handle；发布 held 消息 |
| GET /conversations/{id}/deliveries | after,limit | im:conversation:read；Delivery(id,messageId,dispatchId,state,attempts,unresolvedAcceptance,failureCode,nextAttemptAt,receipt) |
| GET /conversations/{id}/delivery-diagnostics | after,limit | im:delivery:manage；脱敏恢复诊断 |
| POST /deliveries/{id}/retry | 无 | im:delivery:manage；只推进原 delivery，不重新提交 Agent |
| POST /conversations/{id}/actions/discover | 无，服务器上限 20 | im:action:read + agent:approval:read + im:action:decide + agent:approval:decide + 真实审批资格；实际私密 Card |
| GET /conversations/{id}/actions | after,limit | im:action:read + agent:approval:read；可见卡片 |
| GET /actions/{id}/preview | 无 | im:action:read + agent:approval:read + 实际 approval preview 授权；AgentApprovalPreview |
| POST /actions/{id}/decision | Decide(decision,reason) | im:action:read + agent:approval:read + im:action:decide + agent:approval:decide；一次 claim+真实 ApprovalDecisionResult |
| POST /conversations/{id}/attachment-drafts | 无 | im:message:send + agent:thread:run + 成员；Draft(id,conversationId,bizType,bizId,bizRole,visibility,sensitivityLevel,expiresAt) |
| POST /attachment-drafts/{id}/discard | DiscardAttachment(fileCode) | im:message:send + agent:thread:run + 当前 owner/未关联；Discard(draftId,fileCode,state,cleanupComplete) |
| POST /conversations/{id}/reply-attachment-drafts | 无 | im:conversation:handle + 当前已指派处理人；返回 Draft |
| POST /attachment-drafts/{id}/reply-discard | DiscardAttachment(fileCode) | im:conversation:handle + 当前已指派处理人 + 当前 owner/未关联；返回 Discard |

消息历史支持两个互斥的字符串 sequence 游标：`after=N` 从 N 后按时间正序读取，保留原有接口语义；`before=0` 读取当前可见的最新一批，`before=N` 读取 N 之前最近的一批。反向查询先按租户、App、成员/接管身份和消息可见性过滤，再倒序限量，响应仍按 sequence 正序展示。两种游标同时传入返回 `IM_CURSOR_INVALID`，limit 仍为 1–100。聊天页首屏与向前分页每次 20 条，断线补读使用独立 after 游标。

View 字段为 `id,conversationId,sequenceNo,role,senderId,recipientId,visibility,draft,replyToId,runId,content,createdAt,contentStatus`；HumanAcceptance 为 `messageId,deliveryId,sequenceNo,state,replayed`。`content` 使用既有 ImContent/Part；原生输入只接受 TEXT/ATTACHMENT，不允许冒充 ACTION/CITATION 或注入 external binding/session。View 的 `contentStatus=UNAVAILABLE` 时 `content=null`；先验证消息本身可见，再对权威文件删除、绑定失效或 action 不可用做安全投影，不保留文件名、URL、正文，稳定 sequence 仍可翻页。临时 DB/服务失败不伪装成永久不可用，整次请求明确失败。

IM API permission catalog 使用显式 GLOBAL 元数据，API Key forbidden，不自动给任何 role 授权。业务部署需显式给相应角色 IM 权限、`im:ALL` 数据范围，以及发送的 `agent:thread:run`、审批的 `im:action:read`、`agent:approval:read`、`im:action:decide`、`agent:approval:decide`。attachment 上传/预览要求登录和 File App/租户、绑定及状态校验，不再要求 File 权限。普通 BUSINESS Bearer 测试真实 IAM 角色/数据范围，撤掉 Agent run grant 后 canSend=false 且 HTTP403。

## 原生附件上传、选择、预览与放弃

1. 在目标 NATIVE 会话创建 draft，服务器返回 `bizType=IM_ATTACHMENT_DRAFT`、bizId、`bizRole=IM_ATTACHMENT`、INTERNAL 可见性/敏感级别以及 24 小时 expiresAt。
2. 用服务器返回引用调用 File 上传 API/`FileApplicationService.directUpload`，保持真实 App/租户与业务绑定；发送使用上传返回的 fileCode/fileId。File 引用查询/选择按 App/租户和业务引用查询，预览/下载由 File 校验资产可用及绑定。
3. File 不再根据草稿 owner、消息可见性或当前参与者授权决定文件读取。IM 接受附件仍验证 draft owner、会话与有效期，唯一 association 不可覆盖；其他用户不能借用原 draft 发布消息。IM 消息历史和发送继续独立校验成员及业务权限。
4. 放弃未发送上传调用 discard。锁序为 conversation→draft→file；同事务重新验证可信 scope、成员、owner、尚无 message association，再由 File 应用服务执行唯一 active binding 校验、业务删除守卫、逻辑删除和解绑，并保留实际用户来源。当前不追加中央 `discard_upload` 摘要，后续按[明确用例](../audit/integration-design.md)接入。IM 不直接改 file 表，不调用历史 SYSTEM/0 的 deleteInternal。
5. 发送前校验后，在同事务持有 draft 锁时再次读取真实 File 元数据并校验 App/租户、绑定、状态和类型。删除先提交则发送拒绝；发送先提交则 discard 拒绝；并发不能生成引用已删除 draft 的成功消息。
6. 逻辑删除提交后才调用 object storage delete。返回 `state=DELETED`；物理清理异常为 `cleanupComplete=false`，不会把已提交删除表述为“未发生”。保留同一 owner/draft/fileCode 可在后续请求或进程重启后再次校验草稿生命周期并清理；不依赖一次 afterCommit 回调。客户端保留这组身份用于重试。
7. `FileRepository.findUploadForDiscard/findUploadBindingForDiscard` 是内部生命周期查询，允许已删除资产/已解绑历史引用供原 owner 清理重试；普通 findAssetByCode、File read/preview 查询继续隐藏逻辑删除资产。cleanup 本身拒绝活跃事务；IM 草稿的成员、owner 和未发送状态检查继续执行。

## IM-HTTP/1 协议与网络边界

公开入口 `POST /api/v1/im/webhooks/{channelKey}` 为 `@PublicApi`；opaque key 仅定位服务器配置。请求唯一 `X-Im-Timestamp`/`X-Im-Signature` header，原始字节先限长、验签再严格 JSON 解码。Body：`Webhook(externalMessageKey,externalConversationKey,externalSubject,content)`，未知字段拒绝。

签名为小写 hex HMAC-SHA256，key 来自服务器授权 reference（Base64，32–64 bytes）：

```text
UTF8("IM-HTTP/1\n" + purpose + "\n" + method + "\n" + channelKey + "\n" + timestamp + "\n") || rawBodyBytes
```

`purpose` 分隔 message / binding / delivery / receipt（均与其他目的不互通），method=POST，时间为 epoch seconds，允许 ±300 秒，constant-time 比较。自绑定 proof 是 `timestamp:signature`；binding claim 字节为 `subject=<base64url UTF8 subject, no padding>\napp=<id>\ntenant=<id>\nprincipal=<id>`。目标主体替换或跨 App/tenant proof 无效，管理员 pending 激活不使用管理员 session 冒充目标。

出站携带 protocol、稳定 deliveryKey、冻结 external conversation/recipient、messageId、`visibility=RECIPIENT`、content，不暴露内部 principal/session/tenant/credential reference。Header 为 X-Im-Timestamp、X-Im-Signature、X-Im-Channel、Idempotency-Key。重新检查原始 ACTIVE binding 与冻结 recipient session，不把旧私密响应发给 subject 的新受让人。

只有有效签名且 deliveryKey 匹配的 receipt 可给接受事实：`Envelope(deliveryKey,outcome,receipt,recipientApplied)`。ACCEPTED 还要求 HTTP2xx、recipientApplied=true、合法有界 receipt；普通 HTTP2xx、伪造/缺失/错 key receipt 均 UNKNOWN。明确签名 RETRYABLE/REJECTED 表示权威未接受。可能发送的异常保留 UNKNOWN；仅 receiverDedupe=true 才可使用相同 key 自动重投递，否则留人工诊断/协调，不重提 Agent。

目的地必须属于服务器 approvedOrigins。渠道所属 App 和租户、完整目的地、公开渠道标识、绑定代次和实际投递领取共同约束凭据取用。DNS 分类复用提取的 `PublicNetworkAddress`（MCP 同步使用，MCP 回归保留）。IM transport 按批准地址 pin socket，使用原始 host TLS 校验；禁止 redirect/proxy/library retry/cookies，10 秒 deadline、64 KiB 请求、8 KiB receipt 响应限制、失败关闭响应。生产 transport 通过显式 ImHttpTransport 端口注入；默认实现随 IM 基础能力提供，未提供自定义端口时注册。最终本地恢复验收在定时器启动前核对真实 SignedImDeliveryAdapter 的端口身份，拒绝任何非预期路径，并仅映射到自有 loopback 接收器。

## 配置

IM 基础能力默认装配。登录入口使用 IAM 当前有效的 App、租户、会话及权限，渠道回调和后台工作从已持久化的 IM 记录恢复 App 和租户，并复核两者及其启用关系。消息和事件正文直接保存 JSON。`attachment-content-types` 可显式配置，空集合禁止附件。`approved-origins` 由服务端部署配置。签名渠道在新建或更换凭据时，从当前租户选择入站和出站两个原生 HMAC-SHA256 凭据。密钥解码后须为 32–64 字节。入站凭据验证消息和自助绑定，出站凭据用于请求签名和回执验签。两种用途分别建立绑定。原生渠道无需配置凭据。

渠道维护使用 `POST /api/v1/im/channels` 与 `POST /api/v1/im/channels/{id}/credentials`，提交字符串 `ingressCredentialId`、`outboundCredentialId`。换绑同时提交渠道 `version`。服务端在同一渠道事务中核对现有 IM 管理权限及凭据绑定和使用权限。渠道列表仅向有凭据读取数据范围的管理者返回凭据 ID。缺少读取授权时仍返回用途是否已配置。

入站的匿名身份先由公开渠道标识恢复注册 App 和租户，原始字节通过验签后才解析消息和恢复已绑定的真实平台会话。写入会话、消息或自助绑定前，在所属事务中复核渠道、绑定及材料版本。一次有效自助绑定证明使用后保留摘要，同一证明在撤销后依旧不能重用。出站领取固定渠道 CAS、绑定代次和材料版本，消费派发许可时复核实际领取、期限和接收人。同一领取尝试只取得一次派发许可。 同一绑定原地轮换时，仍有效且确认尚未派发的领取可按原退避策略重试，使用同一投递键重新领取当前材料。切换顺序见 [签名 IM HTTP 渠道](../../security/credential-upgrade.md#签名-im-http-渠道)。配置类型为 ImPlatformProperties，有默认装配与缺依赖的 ApplicationContextRunner 与真实应用装配测试。


## 已交付的补充读取与操作接口

- `GET /binding-channels`：binding manage + im ALL，最小 ACTIVE SIGNED_HTTP `id,name`，exact tenant/shared route 选择；不暴露地址、密钥、session，也不需要 channel manage。
- `GET /conversations/{id}/read-state`：`readSequence,unreadCount`，未读是当前可见消息行计数，不是全局 sequence 差；显式列表刷新重新查询稳定 ID 的该状态。
- `GET /conversations/{id}/history`：当前指定 HUMAN handler 的安全接管历史。成员列表含 nullable 当前 displayName，只对已授权返回的同 App/tenant 活跃成员补充。
- 事件和真实流见 [流式协议](./im-streaming.md)，反馈、逐消息诊断与选定会话概览见 [运维契约](./im-operations.md)。新读取都保留当前 session/IAM/data scope/成员复核、严格 Long 字符串与 no-store。

无创建幂等键的 channel/conversation 配置写入若丢失响应，UI 持久保留同会话中的未知请求；列表匹配不是原请求成功回执，不自动重发或伪造恢复成功。消息发送继续保留原 messageKey/body。外部知识、记忆与评测没有本地 HTTP 写入入口，见[外部服务契约](./external-services-contract.md)。
