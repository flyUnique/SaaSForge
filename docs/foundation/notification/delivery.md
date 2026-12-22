# 通知发送与统一 MQ

通知发送通过持久化 async-job 执行，执行方式由持久化发送目标决定：显式指定 `mqBindingCode` 或来源 App 已配置 `async-job` 默认目标时走 MQ；两者均未配置时走 THREAD。指定目标失效、默认目标已配置但不可用、配置读取失败都会明确报错，不降级。只读取来源 App 的 APP 目标，不回退 GLOBAL 或其他 App。

不再提供 `NOTIFICATION_DELIVERY_TRIGGER_MODE` / `saasforge.notification.delivery.trigger-mode`；遗留值不影响路由。MQ 使用统一 `async-job` 通道，Kafka、RocketMQ 或 RabbitMQ 由持久化连接和目标修订决定。规则的命名目标发布后影响新事件，手动发送的选择在本次受理时生效。候选列表与当前默认状态只是预览，服务端在受理事务中重新校验。

```mermaid
flowchart LR
    N[通知请求与投递] --> J[持久化 async-job]
    J --> T{任务保存的触发模式}
    T -->|THREAD| P[提交后线程执行]
    T -->|MQ| O[同事务 Outbox]
    O --> B[统一 async-job Broker]
    B --> C[消费去重与任务 claim]
    P --> H[NotificationSendJobHandler]
    C --> H
    H --> D[通知应用服务与渠道]
```

MQ 模式下，通知请求、投递、任务和 Outbox 在同一创建事务中提交或回滚。Outbox 在提交后发送；Broker 故障由 Outbox 重试和租约恢复处理。MQ 首次受理要求实际 messaging 发布适配器、持久化精确目标与 Outbox、MQ 触发能力及 `RELIABLE_OUTBOX`；依赖缺失时回滚，不允许 DIRECT 或线程降级。生产者和消费者可分开部署；消费端必须启用统一消费、选定 Broker 适配器和 async-job 消费。

停用默认目标或其连接会保留默认指向并阻止新的自动通知；要让未指定目标的新通知使用 THREAD，应在发送目标详情明确“取消默认”。恢复原默认目标，或设置另一个可用目标为默认，都会继续使用 MQ。默认目标归档前也必须先取消或替换。取消默认不改投显式规则和在途任务。新请求受理与默认设置、取消和停用共用通道事务锁，同一请求的多条投递保持一致。幂等重放返回原受理记录，不按当前配置重新路由或新增任务。

生产者和消费者分开部署时，两端共享数据库与必要的解密密钥。生产者 `MESSAGING_ENABLED=true`、关闭本地消费；消费者打开消费并匹配订阅的 workerGroup/nodeRef。`MESSAGING_OUTBOX_ENABLED` 控制节点扫描角色；至少有一个发布节点开启扫描。关闭单个节点扫描仍可持久化 Outbox，若全部关闭则消息等待发布。详细 Kafka/RocketMQ 示例见[多集群配置指南](../messaging/persistent-clusters.md)。

默认 RocketMQ consumer factory 对没有消费位点的新组从最早消息读取，避免消费者首次分配队列前已入队的消息被跳过；已有位点继续使用已保存的位置。显式提供自定义 factory 时，其初始位点策略由调用方负责。

渠道明确失败由通知应用服务保存结果，再由任务进入重试。到期扫描重新经 MQ 触发 MQ 任务；即使本进程关闭消费，也不会在扫描器中直接调用发送 Handler。任务引用、App、租户、模式与超时从持久化记录恢复；修改通知配置只影响新任务。

`saasforge.notification.delivery.execution-timeout`（`NOTIFICATION_DELIVERY_EXECUTION_TIMEOUT`）默认 `5m`，必须为正值。INBOX、EMAIL、SMS、DINGTALK 的每次窗口包括队列等待和渠道执行，允许超时重试，最多三次尝试；应按可容忍的排队时间配置。长时间 Broker 故障导致排队超时也会消耗任务尝试预算，不能把这个窗口理解为仅渠道 HTTP 超时。

INBOX、EMAIL、SMS、DINGTALK 任务预算耗尽或取消后，通知通过终态 Hook 及持久化协调扫描将仍活动的投递收敛为 FAILED；已有托管发包准入且结果未知的投递收敛为 UNKNOWN。协调在应用事务内锁定并重读精确任务，避免使用手动重试前的旧终态，再按 App/租户锁定请求根后重新读取、以版本 CAS 更新投递。任务 → 请求根 → 投递的锁序与密钥清理一致。任务终态已提交而通知尚未更新时重启，后续扫描仍可补齐。最后一个活动 secret 投递终止时擦除可恢复内容。

消息消费记录、任务原子 claim 和通知终态检查分层阻止重复执行。普通投递的领取和完成使用来源 App、租户及版本 CAS，旧尝试的迟到结果不能覆盖新状态；secret 通知继续使用其专用密钥/擦除保护。站内信按 `(tenant_id, delivery_id)` 唯一，幂等插入不重置已有已读/归档状态，并校验投递领取版本与父请求作用域；父请求锁与留存删除协调。

托管 SMTP、包装短信和钉钉机器人在持久化发包准入后失去远端回执时记录 UNKNOWN，原投递不自动重发。其余外部发送的幂等边界由供应商协议决定。站内信唯一效果是平台自身数据库内的约束。追加唯一索引的迁移若遇到历史重复站内信会明确失败并保留数据，不自动删除历史内容。

配置总表见[环境变量](../../scope/environment-variables.md#统一-mq)。本机 Kafka/RocketMQ 验证范围和结果按验证记录索引（历史资料已从开源副本移除）单独记录，不代表生产 HA 或供应商投递验收。


## 投递回执

`POST /api/v1/notifications/receipts` 会修改投递状态。调用者须通过 SYS_USER Bearer 认证，具备 `notification:message:manage` 权限和 `notification:message` 的 ALL 数据范围。服务使用可信 App、租户和供应商消息引用核对原请求。HTTP_CALLBACK 仍由所属能力核对结果，拒绝通用回执。

成功响应的 `data` 只包含字符串型的投递 `id`、请求 `requestId`、投递状态 `status` 和字符串型版本号 `versionNo`。回执不返回投递正文、收件人信息或渠道载荷快照。读取投递明细须另行通过相应读取权限校验。

## 钉钉机器人通知

通道账号按当前 App 和租户登记，群选择继续使用原有账号。账号配置保存公开 HTTPS 目标、API Key 访问令牌和可选原生 HMAC-SHA256 签名凭据的引用。账号保存以 `expectedVersion` 防止并发覆盖。只改显示名称时复用原有绑定和群发布引用。修改 @所有人 会生成新的通知策略修订，停用此前的群引用版本。已有凭据关联仍可沿用。换绑或改目标需要通知维护权限及租户凭据的读取、绑定和使用权限。查看双向引用需要通知账号读取和同域凭据读取权限。

Worker 从已持久化的投递、来源 App、租户、群账号、Job 和物理尝试恢复执行。模板和规则真发先提交并领取真实投递，再用当前授权会话发送。发包前一次性复核令牌、签名材料和报文中的 @所有人 策略，并在同一准入事务写入投递的发包事实。适配器在事务外把 `access_token` 与可选的 `timestamp`、`sign` 追加到原获准地址，使用固定的 DNS 解析结果、TLS 主机名验证及 POST JSON。签名继续使用毫秒时间戳和原 UTF-8 密钥字节。

只有成功 HTTP 响应内的有效供应商结果可确认为接受或拒绝。明确拒绝或已知未发送时，由所属投递 CAS 同时更新结果和解除发包记录，既有预算内可重试。成功回执保留发包事实。非成功 HTTP 状态、无效响应和连接中断均保留发包事实并记录 UNKNOWN。既有终态 Hook 和统一恢复扫描依据持久化发包事实完成本地收敛。可查看[迁移和切换](../../security/credential-upgrade.md#钉钉通知机器人)。

## HTTP_CALLBACK 通知渠道

模板与规则的真实试发在成功绑定通知 Job 后返回 `success=true,status=ACCEPTED`，目标展示为 HTTP 回调；这表示任务已受理，实际结果从投递与发送事实中查询，不能把 PENDING 误报为失败或远端已接受。

新增通用 HTTPS POST/JSON v1 通知渠道。接收目标 `HTTP_CALLBACK_TARGET` 是当前 App/租户登记的账号 ID；账号保存明确的 HTTP Profile ID 和固定路径，不接受每次消息传任意 URL，不保存另一份认证秘密。Profile 拥有 HTTPS origin、路径/方法/Header 白名单、私网许可、超时、通用认证和独立 mTLS。

后台新增账号需要通知维护、HTTP Profile 维护和 credential:material:use；只允许 SYS_USER Bearer。HTTP Profile 必须允许 POST 及 Content-Type、Idempotency-Key、X-Request-Id。账号页可查看认证摘要；完整凭据、OAuth 授权与撤销继续在通用能力页面维护。

受理事务冻结账号/Profile 版本、目标及内容身份、原请求发生时间和稳定键 `notification:<deliveryId>`。envelope v1 只有 schemaVersion（字符串 `1`）、字符串 deliveryId、templateCode、occurredAt、message（可空 title、content、format），确定 UTF-8 编码并限制 2 MiB。Job 只携带 deliveryId；secret 内容沿用原加密快照和固定擦除期限。普通内容保存确定字节的 SHA-256；secret 保存由已认证密文/nonce/keyVersion/期限与非秘密 envelope 身份组成的承诺，绝不留下可枚举验证码的公开明文散列。实际秘密请求仅从受保护快照重构。

一个 generation 只绑定一个 `notification.send-delivery` Job，身份为 `notification:delivery:<deliveryId>:http:<generation>`。受理时使用与其他通知渠道相同的目标路由：显式目标或来源 App 的默认目标走 MQ，两者均未配置时走 THREAD；已配置目标不可用则拒绝新受理。提交后立即触发，MQ 保留可靠 Outbox 与固定目标，幂等重放保留原 Job。无额外 HTTP 子任务、通知扫描器或验收定时计划；统一 `async-job-due-job-scanner` 保持 30 秒，处理漏触发、重启、延迟重试与本地协调。

HTTP Job 最多三次物理尝试，retryOnTimeout=false。HTTP 绑定持久保存 generation_accepted_at/generation_deadline（默认 5m，包括排队）；普通 AsyncJob 退避不能延长这一期限。实际发送还受当前 Job、Profile 和 secret 原始期限约束。普通派发、批量派发和测试发送都只受理/返回已有 Job，终态不会自动重开一代或换账号/Profile。

实际执行是 SYSTEM/空主体 ID，真实来源为 async-job:<jobId>。发送前、打开凭据和真正发包前验证实际 RUNNING Job/attempt/generation、App/租户当前 IAM 授权、Delivery 领取版本和冻结配置。原用户退出登录不撤销已受理通知；账号/Profile/凭据停用或撤销仍立即阻止新派发。OAuth 获取/刷新继续使用原生 Job 与独立执行 lane，等待不占数据库事务；OAuth 结果未知且资源未发送时，资源投递不会误记为已派发 UNKNOWN。

物理阶段为 PREPARED → DISPATCHED → RETURNED → PUBLISHED，另有 NOT_SENT 和 UNKNOWN。Job → 请求根 → HTTP 绑定 → attempt 为锁序，网络在事务外。DISPATCHED 后断连或崩溃且无已知返回，通知为 UNKNOWN，Job 永久失败并停止重试；RETURNED 后中断只补本地发表，不再请求远端。迟到结果只追加原 token 的事实，不覆盖已取消、已核对或新代状态。停用 App/租户仍可按持久 Job scope 做本地恢复，不伪造运行身份。Job 已终止后的晚返回保留状态码并收敛为 UNKNOWN，不遗留活动 SENDING；判断还使用观察时的持久 Job 状态，不依赖亚微秒时间先后。

2xx（包括 202）为 SENT，只表示接收端接受；已知非 2xx 永久失败。明确暂时 NOT_SENT 才可在原预算内退避；普通失败耗尽、配置变化需要新的逻辑通知。通用 Job API 禁止伪造通知 Job，HTTP 所属 Job 的人工 retry/progress/result/steps/writeback 均被保护，读取仍可用；原 receipts 不能改写 HTTP 结果。

UNKNOWN 核对使用 `/api/v1/notifications/deliveries/{id}/http/reconcile`，需独立 notification:message:reconcile、SYS_USER Bearer、expectedVersion 和幂等 actionKey。确认接受仅改本地 SENT；继续未知/放弃保留原未知事实。恢复发送需要已装配的证明端口核实接收方终态未受理、原幂等键/调用 token 和原物理执行已结束；首版默认端口不具备该能力，因此界面不显示恢复发送。获准的新代有独立新窗口，旧代 Hook 无权终止它。

到期清理立即擦除 HTTP secret，但保留发送效果的待协调状态；只允许精确的当前 Job/generation/attempt/token 与唯一擦除版本过渡补齐已知结果或 UNKNOWN，不恢复明文。secret UNKNOWN 立即擦除可恢复正文和父请求变量；不能在原投递恢复秘密发送，只能做不依赖正文的本地核对。新秘密必须由所属业务创建新的合法通知。

三张技术/动作表按 App/租户隔离，无物理外键，不保存认证 Header 或响应正文。活跃 Job、UNKNOWN、未发表返回阻止清理；相关 Job 由统一删除监听器保护。明确已发表/未发送且 Job 终态的事实随所属通知保留策略按 Job → 请求 → 绑定/attempt 的顺序清理，不延长 secret 固定销毁期限。迁移、主体分类与具体验证结果分别见实施计划和验收记录。

凭据准入先校验并锁定持久执行所有者，再锁定 Profile；与最终发送前的 Job → 请求根 → binding/account → Profile 顺序一致，避免同一请求的多个投递共用认证 Profile 时反向等待。
