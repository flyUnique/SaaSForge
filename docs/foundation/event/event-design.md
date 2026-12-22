# 事件驱动设计

版本：v0.2
日期：2026-07-15
代码位置：`backend/saasforge-common/src/main/java/io/saasforge/event`

## 目标

事件驱动层让业务模块只发布“已经发生的事实”，由独立 Listener 处理通知、异步任务创建、后续联动等后置逻辑。发布方不直接调用具体业务实现。

总体架构与模式图见 [系统架构 · 异步执行与恢复](../../architecture/system-architecture.md#异步执行与恢复) 与 [事件处理模式图](./event-processing-modes.svg)。

消息模块如何消费领域事件并投递通知，见 [当前契约参考](../../../backend/saasforge-modules/notification)。
待办模块如何消费领域事件并创建/关闭工作项，见 [当前契约参考](../../../backend/saasforge-modules/todo)。

## 核心抽象

| 类型 | 职责 |
|---|---|
| `DomainEvent` | 事件事实接口：`eventType`、`aggregateType`、`aggregateId`、`payload` |
| `EventEnvelope` | 统一信封：`eventId`、事件类型、聚合、发生时间、payload、context |
| `EventContext` | 发布时上下文（租户、操作者、trace 等），写入信封 `context` |
| `EventPublisher` | 应用内发布入口；默认实现按 Listener 声明的模式分发 |
| `DomainEventListener` | Listener 契约：订阅事件类型、声明 `EventDispatchMode`、幂等处理 `onEvent` |
| `EventCatalog` | 按 `eventType + schemaVersion` 查询代码注册的事件定义，并提供可用于通知的只读目录 |
| `EventDefinitionProvider` | 由事件所属业务模块注册事件定义、字段 schema 和通知可用性；`payment.succeeded` 由 `payment` 模块拥有 |
| `ActionCatalog` | 按 `actionCode + outcome + schemaVersion` 查询代码注册的动作定义 |
| `ActionDefinitionProvider` | 由采用动作发布器的业务模块注册确定性成功动作；后台和数据库不能创建动作定义 |
| `ActionTriggerPublisher` | 业务应用服务成功返回前显式发布已注册的 `SUCCEEDED` 动作，并在提交后派发 |

相关端口（接口预留，适配器按阶段落地）：

- `AsyncEventDispatcher`：将 `ASYNC_JOB` 模式派发到异步任务侧
- `OutboxEventPublisher`：将 `MQ_ASYNC` 写入统一 `messaging` 模块
- `EventDispatchFailureHandler`：记录非事务内派发失败

## 四种派发模式

| 模式 | 触发时机 | 事务语义 | 典型用途 |
|---|---|---|---|
| `SYNC_IN_TX` | 发布方事务内立即执行 | Listener 失败回滚发布方事务 | 强一致本地派生数据 |
| `SYNC_AFTER_COMMIT` | 事务提交后立即执行 | 失败不回滚发布方，进入失败处理 | 轻量后置动作 |
| `ASYNC_JOB` | 经 `AsyncEventDispatcher` 提交异步任务 | 发布方只保证任务创建路径；任务失败不回滚发布方 | RPA、OCR、PDF、批量消息等 |
| `MQ_ASYNC` | 统一 `messaging` 按配置直接投递 MQ 或经 Outbox 投递后由消费者执行 | `DIRECT` 为不入表的尽力投递，`RELIABLE_OUTBOX` 为跨进程可靠投递 | 拆服务或削峰 |

使用 `RELIABLE_OUTBOX` 的 MQ channel 必须开启 `saasforge.messaging.outbox.enabled=true` 并配置对应 broker sender；否则启动期失败，避免消息只入表不投递。RabbitMQ 生产适配器通过 publisher confirm / mandatory return 判断 broker 接收结果，连接工厂必须使用 correlated confirms 并开启 returns。

需要业务状态与消息同事务提交时使用 `publishRequired`：必须已有真实事务且通道为 `RELIABLE_OUTBOX`，不允许退化为直投。普通提交后发布不自动获得该原子性。Outbox 的发送重试、消费者的处理重试与业务幂等是三个独立边界；Broker 确认不表示业务处理已经完成。

Kafka 统一 MQ 端点在容器创建后安装专属错误处理策略：所有处理异常按 1 秒间隔持续重试，失败记录保持未确认，不使用默认的耗尽后仅记录日志并跳过策略。该策略不修改其他 Kafka Listener 使用的共享工厂；持续失败会阻塞所属分区的后续处理，需要修复失败原因后恢复。消费日志的成功去重和租约恢复仍按 App/租户/消费者/消息 ID 生效，业务侧仍须处理效果已提交但消费成功回执未保存的重复调用。

Listener 注册时必须显式声明模式，不允许隐式异步。

## 代码目录与契约所有权

`EventCatalog` 与 `ActionCatalog` 是运行时契约目录，事实源是各业务模块提供的
`EventDefinitionProvider` / `ActionDefinitionProvider` Java 代码，不是数据库“事件模板表”。后台只读展示
`notificationTriggerable=true` 的目录项，不能创建任意事件或动作，也不能自由输入未注册 code。

事件定义包含 `eventType`、`sourceModule`、`aggregateType`、`schemaVersion` 和字段 schema；动作定义包含
`actionCode`、`ActionOutcome`、`sourceModule`、`schemaVersion` 和字段 schema。目录以 code、outcome 和
`schemaVersion` 精确查找，重复注册或 Provider 所属模块与定义不一致时启动失败。契约不兼容变更必须提升
`schemaVersion`，`DomainEvent` 默认版本为 `1`，`EventEnvelope` 保留发布时的准确版本。

字段 schema 使用 `EventFieldType` 描述类型，并分别声明是否必填、是否允许作为通知条件、是否允许进入模板、
是否敏感。敏感字段不得开放给条件或模板；动作发布器还会拒绝未知字段、缺失必填字段、类型不匹配和敏感字段。
内部 `Long` ID 的 Java/数据库边界保持不变；对外 JSON 和 OpenAPI 仍以字符串表达内部 ID。

当前生产代码仅注册 `payment.succeeded` 事件定义，没有任何生产 `ActionDefinitionProvider`。动作能力只有在真实
业务用例采用 `ActionTriggerPublisher` 后才能注册：应用服务完成核心行为、确认成功路径后显式调用
`publishSucceeded`；不得由 Controller、AOP、数据库 Trigger 或按方法名猜测动作。存在事务同步时动作只在
`afterCommit` 派发，回滚不派发；无事务同步时立即派发。

## 静态 Listener 索引

`DefaultEventPublisher` 和 `DefaultActionTriggerPublisher` 在构造时分别建立精确 code 索引与 wildcard Listener
列表。每次派发只读取当前 code 的精确 Listener，再追加 wildcard Listener，不对全部 Listener 做动态扫描。
这套索引是进程启动时的静态注册结果，不提供后台动态 Hook。

## MVP 实现上限

当前实现范围：

- 同进程 `EventPublisher`（`DefaultEventPublisher`）按模式分发。
- `ASYNC_JOB` 通过 `AsyncEventDispatcher` 端口桥接到 `AsyncJobService` / 异步任务模块。
- `SYNC_IN_TX`、`SYNC_AFTER_COMMIT` 在同进程内可用。
- `MQ_ASYNC` 现在通过统一 `messaging` 模块接入，支持 `DIRECT` 和 `RELIABLE_OUTBOX` 两种投递模式。
- 业务 Listener 仍只声明 `EventDispatchMode.MQ_ASYNC`，具体 broker、topic、exchange、routing key 和消费开关由
  `saasforge.messaging` 配置决定。
- 业务代码 Provider 驱动的 `EventCatalog` / `ActionCatalog` 与精确 + wildcard 静态派发索引。
- 仅支持显式应用服务成功路径发布的 `SUCCEEDED` 动作；当前没有生产动作注册。

不在当前实现范围：

- 基于 AOP、方法扫描、数据库 Trigger 或后台自由配置的动态事件/动作 Hook
- 多实例目录变更、Listener 变更或不可变内容缓存失效广播。通知规则选版每次读取数据库，不通过广播缓存启用规则列表

消息适配器默认关闭，按 `saasforge.messaging` 配置启用。与 [后端编码范围 · 事件通知框架](../../scope/backend-coding-scope.md#事件通知框架范围) 一致。

## 约束

- 事件是契约，不是实现；事件名与语义应稳定。
- 事件只表达事实与上下文，不包含“下一步调用谁”的硬编码。
- Listener 必须幂等；Listener 之间不依赖执行顺序。
- 同进程 Listener 用于模块化单体内解耦；MQ 用于跨进程投递、削峰与未来跨服务拆分，可靠场景通过 Outbox 重试。

## 相关文档

- [事件处理模式图](./event-processing-modes.svg)
- [系统架构设计](../../architecture/system-architecture.md)
- [异步任务持久化方案](../async-task/persistence-design.md)
- [当前契约参考](../../../backend/saasforge-modules/notification)
- [枚举字典 · EventDispatchMode](../../scope/enum-dictionary.md#eventdispatchmode)
