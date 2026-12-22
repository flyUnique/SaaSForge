# 通知发送 THREAD / MQ 配置与可靠恢复

日期：2026-11-05。基线：`ec6fd855`。用户要求：通知发送可配置 THREAD/MQ，MQ 走统一 async-job 通道，并验证可靠投递、失败重试、去重和重启恢复。

## 实现选择

保留现有 NotificationApplicationService → MessageDeliveryDispatchPort → AsyncJobService → NotificationSendJobHandler 链路，在现有调度适配器中选择任务触发模式。默认 THREAD 是本次实现选择，用于保持已有部署的发送路径。MQ 不新建通知专用 Topic，不在通知模块直接调用 Broker，不另建发送任务表。

直接在通知服务调用 MessagePublisher 会绕开任务生命周期；新增独立通知 MQ Worker 会重复已有 async-job 桥接，两者均不采用。用户已明确实现范围，配置名称、默认值和测试组织按现有工程约束落实，不增加部署或合并授权。

## 配置

- `saasforge.notification.delivery.trigger-mode` / `NOTIFICATION_DELIVERY_TRIGGER_MODE`：THREAD（默认）或 MQ；其他 AsyncJobTriggerMode 不属于此配置契约。
- `saasforge.notification.delivery.execution-timeout` / `NOTIFICATION_DELIVERY_EXECUTION_TIMEOUT`：正 Duration，默认 5 分钟，保存到新任务的单次调度超时窗口，包含队列等待及实际发送；使用既有超时恢复机制和三次尝试预算。Broker 故障期间排队过期也消耗预算，部署应按容许的队列等待配置。历史任务保留各自已保存的契约。
- MQ 模式由 app 装配校验实际 MQ 触发能力、统一 messaging、Outbox 和 async-job 的 reliable-outbox 配置；拒绝缺失依赖及 DIRECT 降级。消费者可独立部署，不强制本进程启用消费。
- 模式只影响新任务；消费与重试使用任务持久化的 triggerMode、App/租户和任务引用，不重新解释当前通知配置。

## 事务与执行

通知请求、投递记录、任务及 MQ Outbox 在原通知创建事务中共同提交或回滚。MQ trigger 执行的是持久投递意图的受理，不能等到 afterCommit 才入 Outbox；Broker 发送仍由原 Outbox 的提交后唤醒和扫描负责。THREAD 仍提交后执行。

统一 async-job publisher 在实际事务及同步有效时使用 MessagePublisher.publish：RELIABLE_OUTBOX 加入当前事务，DIRECT 仍由统一 publisher 延迟到提交后；其他阶段继续使用 publishAfterCommit，保留通用 DIRECT 的 best-effort 契约。通知 MQ 由 app 的可靠配置约束排除 DIRECT。

到期扫描发现 MQ 任务时重新通过其 trigger 发布到 async-job，不直接执行 Handler。任务 claim、尝试预算、nextRunAt、超时恢复和结果 fencing 仍由 async-task 所有。扫描重发可产生重复触发，消息消费去重与任务原子 claim 共同保护；已成功投递的通知再执行不会再次调用渠道。

RocketMQ 默认 consumer factory 对没有持久位点的新消费组从最早消息读取，已有位点继续恢复；显式自定义 factory 的策略不被覆盖。真实验收还覆盖生产者已完成 Outbox 发送后才启动首个消费者，Broker 不重启，消息须由原 Broker 积压触发。

MQ 重发不会移除可运行任务，因此队首重查、回查和主游标前进分配重发机会；单任务预算时轮换。回查保留尚未受理的 MQ 位置，并覆盖队首内部，持续增长的队尾不能遮蔽新到期任务。

运行中断使用现有 timeout / retryOnTimeout 原子恢复。普通通知投递新增同 App/租户/投递及版本的 CAS 领取和完成，迟到旧发送结果不能覆盖新尝试状态；原 secret 专用 CAS 的加密/擦除保护保持独立。领取竞争后仍为 PENDING/SENDING 的结果按可重试失败返回，不能让任务假报成功。通知投递 SENT/DELIVERED/SUPPRESSED 的终态检查继续生效；外部渠道已接受但本地状态未保存的窗口属于至少一次语义，供应商是否去重取决于其幂等协议。本次不声称跨供应商 exactly-once，也不以伪造成功覆盖未知外部结果。

通知拥有任务终止后的投递协调。即时 Hook 和持久化扫描共用应用服务：从通知自有活动投递恢复可信 App/租户，通过端口按精确幂等键查找任务，在同一应用事务内锁定任务、重读终态并校验 payload，再按 App/租户锁定请求根，重新读取投递并以版本 CAS 收敛 FAILED。手动重试与此任务锁串行；已经成功、抑制或擦除的投递保持原状。最后一个活动 secret 投递终止时擦除可恢复内容。任务终态提交后进程中断的窗口由下次扫描修复，不只依赖 Hook。任务 → 请求根 → 投递的锁序与密钥清理协调。为活动投递的稳定 ID 扫描追加部分索引。

站内信是平台自有可验证效果：同一投递只允许生成一条 inbox。为既有 `inbox_message(tenant_id, delivery_id)` 追加唯一索引，创建使用幂等插入，冲突不重置已有已读/归档状态。插入校验来源 App、租户、父请求及投递 SENDING 版本；在同一 SQL 内对父请求取得 KEY SHARE，与留存删除的根锁协议一致。锁仅覆盖持久化受理，不跨渠道 I/O。历史重复行不自动删除或改写；若已有重复，迁移明确失败并保留数据。

审计分类：既有 inbox 和 message_delivery 为可变通知聚合，本次增加索引及应用状态保护，不增加或替换操作主体，不扩大 AUDIT-ACTOR-001 缺口；测试观察表是技术过程，不伪造用户身份。初始化基线不改，结构演进仅追加 migration。

## 验证

先写配置、触发事务和 MQ 扫描路由失败测试，再实现最小修复。补 ApplicationContextRunner 和应用级装配测试。真实链路使用 PostgreSQL、Kafka/RocketMQ、生产通知/任务/MQ 服务及独立 JVM；外部通知渠道使用受控测试接收端，不发送真实短信或邮件。

真实场景包括：创建事务回滚；Broker 暂停导致 Outbox RETRY 后恢复；渠道明确失败进入任务重试并再次经 MQ；原消息重复投递及同 App/租户的任务 claim；至少两个 App、两个租户的隔离；SENDING、任务 RUNNING 或业务已完成后强杀并以新 PID 恢复。不得用 SQL 改写任务/Outbox 状态或时间，不用假 Clock 推进真实验收。

测试专用技术观察表只记录 App/租户、投递/任务/消息引用、执行 PID、受控失败和结果，不伪造用户主体。生产表和迁移优先复用现有结构。全后端 clean test、零物理外键/基线检查、文档链接/空白与独立审阅分别记录原始结果，基础设施错误不改记为通过。
