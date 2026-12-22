# 统一 MQ 多集群持久化配置设计

日期：2026-11-06

状态：2026-11-06用户已确认，按[实施计划](../plans/2026-11-06-messaging-persistent-clusters.md)执行。源码基线：`6280a3d3`，完整迁移为49份；设计分支：`codex/messaging-persistent-clusters`。

## 1. 需求与范围

用户明确需要：同一个应用发送消息时使用不同消息集群，并选择“发送与消费一起持久化”。消息集群包括同类型的多个 Kafka / RocketMQ 集群，不是数据库数据源或邮件、短信账号。

目标是让统一 messaging 能力管理多连接、发送目标和消费订阅。通知继续通过既有 async-job 通道执行；事件、其他异步任务和业务模块也复用同一能力。保持可靠 Outbox、消费 claim、任务幂等、失败重试和重启恢复。

以下为本设计的工程选择，供用户一并审阅：

- 复用现有模块、Java21、Boot4、PostgreSQL、React/Ant Design；不新增独立配置服务。
- 现有 Kafka、RocketMQ、RabbitMQ 三种适配器一起适配持久化连接；真实多集群验收重点覆盖 Kafka、RocketMQ，RabbitMQ也验证持久化接入及既有可靠链路。
- 配置归属首期支持 APP 和显式 GLOBAL，不增加租户覆盖。APP 是同 App 共享配置；运行消息、任务和日志继续按租户及来源 App 隔离。
- 提供管理 API 与平台控制台入口。交互先做可运行原型，再实现真实页面。
- 配置变更通过新修订和显式激活动作生效；已受理消息、任务不重新选择目标。
- 首次升级采用维护窗口与显式预检，不在旧环境变量、数据库两套运行时来源之间自动回退。

不在本次范围：跨集群自动故障转移、广播双写、Broker集群和Kafka/RocketMQ Topic自动创建、任意SDK插件、消费位点重置或跨集群搬运、外部渠道 exactly-once、Broker HA/容量及生产部署。RabbitMQ保持既有“资源预先准备、Adapter订阅既有Queue”的边界。

## 2. 现状与差距

- `MessagingProperties` 从部署配置读取 channel、Topic/Tag/Group；Kafka共享一个 `KafkaTemplate`，RocketMQ共享一个 `DefaultMQProducer`。
- `DefaultMessagePublisher`、`MessageOutboxDispatcher` 按 `MessageBrokerType` 注册发送器，同一类型重复注册会拒绝。
- `SpringMessageConsumerRegistrar` 只在启动时注册，每个 handler/channel只对应一份静态目标。
- `MessageOutboxMessage` 已固定 Broker 类型和 destination，但没有连接身份、连接修订。
- MQ任务的重试会重新调用 `MessagingAsyncJobMessagePublisher`；仅修改 Outbox 不能保证任务再次触发仍用原目标。
- 消费唯一键包含执行作用域、租户、来源App、consumerCode、messageId，没有消息集群维度。

依据：[MQ配置](../../../backend/saasforge-modules/messaging/core/src/main/java/io/saasforge/messaging/autoconfigure/MessagingProperties.java)、[Outbox](../../../backend/saasforge-modules/messaging/core/src/main/java/io/saasforge/messaging/core/MessageOutboxMessage.java)、[任务桥接](../../../backend/saasforge-modules/messaging/async-task/src/main/java/io/saasforge/messaging/asynctask/MessagingAsyncJobMessagePublisher.java)。

## 3. 已讨论的方案

| 方案 | 能力及代价 | 结论 |
| --- | --- | --- |
| 先持久化发送端连接与目标 | 满足多集群发送；消费端新增连接仍需人工修改部署配置 | 未选 |
| 连接、发送目标、消费订阅一起持久化 | 两端使用同一权威配置；需要客户端生命周期、订阅收敛及在途版本保护 | 用户已选 |

本设计覆盖第二种方案。把原配置原样放进数据库、仍按Broker类型保持单个客户端，不能满足同类型多集群需求。

## 4. 模块边界

```mermaid
flowchart LR
    U[平台管理 API / 控制台] --> C[Messaging 配置应用服务]
    C --> DB[(连接 / 修订 / 目标 / 订阅)]
    B[通知 / 事件 / 业务模块] --> P[MessagePublisher]
    P --> R[授权与目标解析]
    R --> DB
    R --> O[(同事务 Outbox / 任务目标绑定)]
    O --> X[按精确连接修订取得 Producer]
    X --> K[Kafka / RocketMQ / RabbitMQ 集群]
    DB --> S[本节点订阅协调器]
    S --> K
    K --> H[来源校验 / 消费去重 / 注册 Handler]
```

- `messaging/core`：连接、修订、目标、订阅、授权解析、Outbox、消费去重、配置持久化与节点协调端口，按 core/port/adapter 组织。
- 各 Broker 子模块：类型化配置校验、SDK客户端工厂、发送与订阅句柄；SDK对象、线程、关闭逻辑不进入核心模型。
- `messaging/async-task`：MQ任务目标绑定与精确重投；依赖 async-task 公开契约，async-task不依赖具体Broker或 messaging实体。
- `saasforge-app`：Controller、跨模块目录/权限装配、Flyway；不承载配置业务状态机。
- `notification`：继续创建通知与任务、发送渠道、同步投递状态；不直接创建Broker客户端。

复用 common 的 `AesGcmCredentialCipher`、ID、错误和作用域契约；不依赖通知模块私有加密器。内容历史遵循[唯一历史来源规则](../../foundation/metadata-change/contract.md)，原生不可变修订是唯一配置正文来源，统一元数据通过所属端口提供脱敏投影，不再双写完整历史。精确非秘密正文缓存复用 `NativeMetadataContentCache`；SDK客户端池属于本地资源生命周期，不能代替授权或当前状态查询。

## 5. 配置模型与归属

### 5.1 连接 Connection

稳定身份：owner + connectionCode + connectionId，Broker类型创建后不可改变；同一逻辑集群可追加地址、认证、超时修订。改为另一套物理集群应新建连接身份，不能把旧身份重新解释为另一集群。

根保存名称、状态、当前激活修订及乐观锁；不可变修订保存规范化地址、协议、超时、类型化Broker配置及加密认证材料。普通编辑生成新修订，激活是独立动作；新修订不改写已发布目标引用。

支持字段由适配器的类型化能力目录声明：Kafka的bootstrap endpoints和安全协议、RocketMQ的NameServer/producer参数、RabbitMQ的地址/vhost及协议参数。秘密字段只写入加密边界，不进入普通配置Map、日志或公开修订正文。只接受白名单协议参数，不允许任意类名、回调实现、JNDI/JAAS代码或客户端文件路径。

初始认证交付必须明确验证矩阵：Kafka/RocketMQ保留NONE；Kafka覆盖PLAIN/SCRAM用户名密码、RocketMQ覆盖AccessKey/SecretKey、RabbitMQ明确使用用户名密码，不以空字段套用guest/saasforge账号。SDK实际支持的TLS开关与信任配置由适配器能力目录精确声明；不支持的认证/TLS组合在保存和激活时拒绝，不能降为明文或忽略配置。不同连接不能通过修改JVM全局属性彼此覆盖认证/TLS状态。实现者可选择SDK原生工厂封装细节，不能降低这里的隔离与拒绝契约。

### 5.2 发送目标 Binding

一个逻辑channel可有多个命名目标，例如 `async-job-primary`、`async-job-secondary`；每个目标修订精确引用一个连接修订，并保存Topic/Tag或Exchange/RoutingKey、投递模式、协议及发送限制。

每个owner/channel最多一个默认目标。调用方可显式选择已授权目标编码；未指定时仅使用该owner/channel显式配置的默认目标。未知编码、缺默认目标、停用、scope不符均拒绝，不改投其他连接。

默认owner由真实执行范围决定：APP任务/事件/通知只解析来源App的APP默认目标；PLATFORM任务只解析显式GLOBAL默认目标。即使GLOBAL存在同名默认，APP默认缺失或停用仍拒绝。未指定目标的通知也执行这一规则，没有另一套系统默认优先级。

平台内置跨App基础设施可以通过app装配的系统目标目录产生明确的GLOBAL选择器，属于独立系统调用契约，不能被普通APP默认查询或客户端目标参数触发。APP绑定允许引用同App连接；复用GLOBAL连接时，必须保存显式GLOBAL连接引用并经系统目录的跨App使用授权，配置引用的owner和消息的来源App分别校验。这个共享连接不改变APP默认目标的归属。绑定是否可用于注册channel由服务端目录校验，不能通过数据库字符串注册业务Handler或Java类。

`async-job`和要求可靠性的事件目标必须为 RELIABLE_OUTBOX。已有通用DIRECT语义可以保留在明确允许的其他目标；通知不可选DIRECT。

### 5.3 消费订阅 Subscription

保存独立subscriptionCode、注册consumerCode、精确目标修订、消费组、首次位点策略、并发/批量预算和workerGroup。handler必须已由Java代码注册，且匹配该channel。

RabbitMQ没有Kafka式Group：目标保存Exchange和RoutingKey，订阅显式保存Queue及预期BindingKey，连接修订保存vhost；Queue是其稳定竞争消费身份。同一Queue的worker副本共同消费，广播需独立Queue和明确订阅。Queue/Exchange/Binding须在对应连接与vhost预先准备，测试/启动核对实际资源；只读测试与普通消费者不自动创建或改写拓扑。AMQP 无只读 Binding 枚举接口，Rabbit 连接可保存明确的 managementEndpoint；生产者单独使用时允许为空，用于订阅时必须配置。启动以有界 GET 核对预期 Binding，再执行 Exchange/Queue 被动声明检查，禁止自动创建拓扑。

一份订阅可由同一workerGroup内多个实例承接，物理消费组在重启、配置刷新和扩容时保持稳定。不同APP的物理Group必须带owner隔离身份；GLOBAL内部订阅可以使用显式运维Group。界面展示最终物理Group，不隐藏自动限定后的名称；不按Pod生成Group。

生产节点只发送。消费节点按自身受信部署workerGroup查询所分配订阅，可同时连接多套相同或不同Broker。订阅启停是配置事实，节点实际状态另行记录，不能把“已启用”直接展示为“运行中”。

### 5.4 状态与更改语义

- 根资源为 ACTIVE / DISABLED / ARCHIVED；只有ACTIVE资源允许新受理。禁用同时阻止其新网络执行，已受理记录保留并返回明确配置不可用错误，沿原重试/超时预算处理，不自动更换目标。
- 已发布修订不原位修改；回到旧内容也以明确的激活动作选择原修订，保留动作历史。
- 改Topic、连接或消费组应准备新目标/订阅，先允许新订阅建立，再切换默认发送目标。旧目标和旧订阅继续存在，供原受理消息完成。
- 旧订阅是否结束由明确的排空与停用动作决定；DB里Outbox已SENT不等于Broker已消费。Broker积压未知时不能自动认定排空。
- 有在途Outbox、MQ任务绑定、活动订阅或保留事实引用的修订禁止物理删除。首期控制台以归档为主，历史与引用按所属留存协议解除。

## 6. 表、审计与约束

下表为设计名称，实施可在同等契约下按既有包/命名规范调整，不改变聚合或审计边界。

| 表 | 类型与最小事实 |
| --- | --- |
| messaging_connection | 可独立维护配置：owner、code、Broker类型、状态、current_revision_id、version_no、可信SYS_USER创建/修改主体与时间 |
| messaging_connection_revision | 不可变配置动作：parent/owner、递增revision、规范化非秘密配置、密文/nonce/key_version、真实动作人与时间；禁止UPDATE/DELETE改写正文 |
| messaging_binding | 可独立维护配置：owner、code、channel、default标记、状态、current_revision_id及行级主体/CAS |
| messaging_binding_revision | 不可变配置动作：精确connection_revision_id、Broker目标、publishMode、协议、动作主体与时间 |
| messaging_subscription | 可独立维护配置：owner、code、workerGroup、状态、current_revision_id及行级主体/CAS |
| messaging_subscription_revision | 不可变配置动作：consumerCode、binding_revision_id、稳定物理Group、消费策略和动作主体 |
| messaging_configuration_action | 不可变配置动作：资源owner/种类/id、ACTIVATE/DISABLE/ARCHIVE/SET_DEFAULT、前后修订引用、真实SYS_USER、发生时间及可信操作App/租户；不重复存完整正文 |
| messaging_async_job_target | 不可变技术受理绑定：真实jobId、executionScope/tenant/sourceApp、binding_revision_id、connection_revision_id、trace和受理时间；每job唯一 |
| messaging_subscription_observation | 技术观察：订阅/修订、真实节点执行引用、所见状态/错误、最后心跳；不是新的配置作者或认证主体 |

配置根只允许可信SYS_USER维护，GLOBAL另要求平台管理权限和明确GLOBAL作用域；不接收createdBy等客户端字段。正常管理API不构造SYSTEM用户。新库技术初始化如有必要，另用SYSTEM/NULL及真实初始化执行引用，不自动创建示例连接、凭据或App绑定。

元数据使用 `MetadataOwner(APP/GLOBAL)`：APP有非空app_id且tenant_id为空，GLOBAL两个ID均为空，独立Repository方法/唯一索引。任务绑定按原执行作用域保存非空tenant_id及要求的source_app_id。

激活、停用、归档、切默认在更新根及CAS的同一事务追加configuration_action，不能仅覆盖updated_by，也不以创建新内容修订伪装一次激活。该动作历史属于配置owner；操作租户及入口App是独立的可信动作坐标，不冒充资源归属或消息来源。

订阅节点观察属于显式PLATFORM基础设施执行，以已注册且ACTIVE的ADMIN管理租户标识（基础设施执行scope仍为PLATFORM）、空source_app_id及真实node/boot执行引用记录；配置owner通过订阅引用独立保存和授权，不用它伪造消息来源或操作人。缺少真实平台执行上下文时拒绝写观察，不用0。API按订阅配置owner授权读取观察。

扩展现有Outbox：新增精确connection/binding修订引用及连接身份，保留原messageId、执行范围、payload、目标快照与重试事实。扩展消费日志：记录实际接收连接身份、订阅及所见修订；去重键增加稳定connectionId，不增加可变修订号。原任务与Outbox事务、CAS、租约和留存不削弱。

所有内部主键Long/bigint/ASSIGN_ID，对外字符串；无物理外键。CHECK校验owner、状态、主体组合，唯一索引覆盖owner/code、parent/revision、owner/channel默认目标及jobId。运行候选查询覆盖状态/nextRunAt、workerGroup/订阅状态等索引，分页不使用CTE。

## 7. 发布、任务与Outbox

1. 应用服务从可信上下文形成目标选择器：默认channel、明确绑定编码，或仅供内部恢复使用的已受理引用。对外命令不能直接塞入任意连接地址、修订ID来绕过授权。
2. 在创建事务内校验owner、当前状态、精确目标及连接修订，固定选择；受理与业务状态、任务、Outbox共同提交。配置并发切换只能使新受理选择旧版或新版中的完整一份。
3. Outbox按记录中的精确引用取得客户端。重试、租约回收及重启恢复不读取当前默认目标重新分流。
4. SDK I/O在事务外执行；失败保留原messageId/目标及实际错误，不因另一集群可用而改投。

MQ任务需要两层绑定：

- async-task增加通用触发引用 `triggerReference`，只表达逻辑触发目标，不包含Broker类型、地址或 messaging实体。MQ任务可保存请求者选择的绑定编码；其他模式按明确契约校验空引用。
- messaging任务桥在首次受理时创建 `messaging_async_job_target`，与job/Outbox同事务。该绑定为已接受的权威目标；后续调度、手工重试和重启均复用，不再次按逻辑编码选版。
- 并发首次发布用job唯一键及所属锁保护，重复调用只能读出相同绑定；相同job不能换目标。无绑定的旧MQ任务不猜当前配置恢复。
- 通知创建入口可以选择其App内允许的MQ绑定；未选择时只使用其来源App的APP async-job默认目标，缺失或停用直接拒绝。PLATFORM任务独立使用GLOBAL入口；已存在的GLOBAL默认不会覆盖或补齐APP选择。THREAD模式不接受无效的MQ目标参数。通知正文、收件人和渠道逻辑不改。

锁序：配置引用变更统一按连接根→目标根→订阅根，批量同类ID排序；受理先识别候选再按该顺序加共享锁并重读，候选已变化则有界重试/冲突。配置删除在同一根锁下核对引用；不反向锁任务或通知行。MQ任务自身claim沿原锁序，配置锁不跨网络。须用真实PostgreSQL验证默认切换/受理/删除及任务重投并发，不以文字代替测试。

## 8. 多客户端和动态消费

发送器注册表按Broker类型保留“适配器工厂”，客户端按 `(connectionId, connectionRevisionId, role)` 管理，消除同类型单个SDK对象限制。连接校验、凭据解析、SDK创建、健康错误与关闭均绑定精确身份，某集群不可用不能让其他配置或管理API启动失败。

客户端按需创建，有界保留与引用计数，关闭只在没有当前I/O后进行。空闲旧客户端可关闭，恢复时仍能按旧修订重建；关闭SDK对象不代表删除修订。正文缓存与SDK缓存分离；实时状态/授权不由缓存推断。

消费协调按节点工作组读取“应运行订阅”，比较已应用修订，建立或停止订阅句柄并保存观察。复用现有messaging扫描/共享调度设施，不新增业务模块专用任务池；这属于只能在所属进程操作SDK对象的本地基础设施协调，不把客户端对象塞入可跨节点抢占的AsyncJob。每次协调有批量和时间预算，单连接失败独立记录并下轮再收敛。

保存配置只表示 desired，节点实际启动才记 observed RUNNING。旧修订并发失效时，新建句柄不得被发布为当前，需关闭并重新读取；心跳过期展示STALE/未知。停用先停止新poll，再有界等待正在处理的消息和ack；超时后依靠Broker重投及原消费租约恢复，不伪造成功。

连接/Topic变化时建立新订阅身份，旧订阅以DRAINING观察状态继续存在，需明确停止。消费组不按内容修订变化，普通凭据更新保留逻辑集群身份与Group；若SDK/认证不允许同组两版本并存，先暂停旧句柄、完成在途后启动新句柄，Broker保存积压。

## 9. 消费来源、去重与恢复

真实来源由Broker适配器的已注册连接/订阅句柄传入，不能相信payload/header声称的连接ID。校验消息协议、channel、目标修订与实际集群/Topic匹配，继续验证执行范围、tenantId/sourceAppId。

消费去重使用 `(execution_scope, tenant_id, source_app_id, connection_id, consumer_code, message_id)`；连接修订、订阅修订、Pod不进入去重身份。同源重启/凭据更新继续去重，不同集群的同名Topic/同messageId各自处理。独立业务订阅的多次处理应使用不同已注册consumerCode。

新协议携带受理目标引用供校验和追踪，Adapter观测身份才是实际来源。消费端可以接受同一逻辑连接与目标的旧合法修订，不把当前修订号不相等直接当作消息伪造。MQ任务还要核对任务的权威目标绑定，避免从另一集群的错误消息触发任务。

新Kafka组默认earliest，RocketMQ保持FIRST，已有位点优先；不自动重置位点。RabbitMQ继续保留确认/退回/重投。消费成功仍必须先持久化claim结果，再ack。Broker或进程中断保持既有至少一次语义；站内信唯一效果、任务claim和投递版本保护继续存在。

## 10. 凭据、授权与API

凭据使用 common AES-GCM，AAD绑定完整owner、connectionId、revisionId及Broker类型；保存ciphertext/nonce/keyVersion，部署只保存主密钥与解密旧密钥。历史在途引用结束前不能移除所需解密密钥。配置正文、历史、比较、日志和错误只返回非秘密字段及“已配置”标识，不返回密文或可还原材料。

每次使用仍校验当前连接状态和允许用途，固定修订不是绕过撤销的授权。密文跨owner/连接/修订拷贝必须解密失败。连接测试限有界只读握手/元数据查询，不发布业务消息、不创建Topic。主机/端口、认证与TLS参数类型化且有上限，网络准入由可信运维策略约束。

API统一在 `/api/v1/messaging`，至少包含connections、bindings、subscriptions三类分页管理、修订/激活/停用/归档、连接测试、授权目标选择目录及节点观察。列表pageSize最大100；内部ID与修订引用字符串。业务发送继续经所属服务与Java `MessagePublisher`，本次不新增任意消息公网发送接口。

管理为SYS_USER Bearer，RBAC和对象scope均校验；GLOBAL入口单独授权平台管理范围，不通过空appId猜全局。新增权限使用 `messaging:connection:*`、`messaging:binding:*`、`messaging:subscription:*` 对应三段资源体系；实际动作逐项注册API权限，通配只用于MENU聚合，不自动授予角色。绑定、激活等动作记录可信主体和不可变修订/动作事实。

## 11. 控制台与操作闭环

平台控制台提供连接、发送目标、消费订阅三个入口，复用现有API层、布局、主题、权限及表单反馈，不把SDK参数大JSON作为默认操作界面。

- 连接：类型化地址/认证表单，秘密只写不回显，测试结果单独显示；创建/保存草稿、激活、停用、归档各有真实状态。
- 发送目标：从授权连接修订目录选择，配置Topic/Tag等，查看channel默认目标及引用，切默认前显示新受理影响和旧在途仍使用原引用。
- 消费订阅：选择已注册handler及目标、稳定Group和workerGroup；分别展示期望状态、各节点所见状态、最后心跳、错误与旧订阅排空情况。
- 从Outbox/消费记录可定位实际集群与修订，权限不足显示不可访问；配置变更后重新读取服务端事实，错误保留输入，离开未保存编辑遵循现有确认协议。
- 前端原型先验证“建连接→测试→激活→建目标→建订阅→指定workerGroup→启用→发送/消费记录追踪”的任务路径；随后接真实API并做桌面/320px/键盘验收。

## 12. 部署、空配置与升级

运行时连接、目标、订阅以数据库为唯一权威来源。环境只保留DB、凭据主密钥、节点workerGroup、生产/消费执行角色及Outbox/扫描资源预算。旧单套Broker地址/Topic/Group环境变量不再作为正常运行时回退；相关文档和启动工具同步改为登记/引用数据库配置。

生产者与消费者使用相同数据库和解密密钥集合，可为不同workerGroup分开部署。生产者关闭消费角色也会正常写和发送Outbox；消费者可为重试发布消息，因此仍具备受授权发送与Outbox能力。关闭消费角色不会在扫描器里本地执行MQ任务。现有 `NOTIFICATION_DELIVERY_TRIGGER_MODE` 保留部署级THREAD/MQ选择，连接和路由选择迁入DB；历史任务模式仍不改。

管理能力默认装配。空配置时管理端可用，尚未配置的外部Broker不创建SDK连接、不伪造目标或成功；需要MQ的实际受理返回明确“目标未配置”，不回退THREAD/DIRECT。必要基础端口缺失仍由装配校验拒绝。通知MQ的准入校验由“启动时必须已有部署地址”调整为“基础可靠机制已装配，具体目标在受理时严格验证”，避免无法启动管理端来完成首次登记。

升级选择维护窗口：先停止旧发布入口，等待旧Broker积压、活跃MQ任务、PENDING/RETRY/SENDING Outbox和PROCESSING消费处理完毕，再检查迁移。不能从Broker类型/Topic推断历史集群；预检有未结束旧记录时拒绝切换，要求旧版本先收尾，不自动改写/重放。

迁移保留已终态历史记录的原字段，新增来源字段可明确保留未知，历史查询显示“未记录集群”，不填某个新连接ID。新受理记录必须具备完整引用并由约束保护；旧无引用记录不允许重新作为运行输入。旧消息需要重新处理时使用明确新受理，保留原历史，不提供未知外部效果的自动重放。

维护期间由有权限的管理入口登记真实连接/目标/订阅，预检验证准备情况，再开放新发布与消费。无自动导入生产环境变量、示例凭据或默认App；生产数据/集群的实际切换另需运维授权，不在开发验收中执行。

仅新增晚于已交付最新版本的Flyway迁移，当前49份和两份基线不改；完整升级、当前schema清单、审计登记、权限/菜单与所有迁移计数一起更新。上述旧记录维护窗口和历史未知显示是本设计的交付边界，不宣称无停机升级。

## 13. 验收要求

| 层级 | 必须证明 |
| --- | --- |
| 领域/应用 | 同类型多连接、owner隔离、授权、白名单字段、修订/激活/CAS/不可变动作；APP/GLOBAL同名默认并存时按明确owner解析、APP缺默认时即使GLOBAL存在也拒绝；引用与删除并发；AAD/脱敏/密钥版本 |
| PostgreSQL/Flyway | 至少两个App和两个租户，同code不串读写；同事务任务绑定/Outbox回滚、消费来源唯一键、真实锁序、重复/并发、未知旧来源保持与有旧在途拒绝升级、完整零外键 |
| Spring | 各适配器工厂和多客户端装配、管理空配置可用、缺核心端口拒绝、生产者无消费、workerGroup只注册所分配订阅、坏集群不拖垮其他连接 |
| 真实Broker | 两套Kafka、两套RocketMQ，使用相同Topic及受控相同messageId，证明实际集群隔离；混合类型并发；连接与订阅从DB恢复 |
| 可靠链路 | 事务回滚、Broker中断重试、Outbox发送中强杀、消费处理/成功未ack强杀、新PID恢复、默认目标切换后旧Outbox和任务重试仍到旧集群、新任务到新集群、旧订阅继续接收原消息 |
| 配置生命周期 | 增加/启停/新修订/切默认无需重启完成可观察收敛；凭据轮换、当前状态撤销、并发协调关闭句柄、单集群故障隔离；Broker位点不被修订/扩容重置 |
| 通知与任务 | THREAD既有行为、MQ通知完整链路、失败预算、claim竞争、站内信去重、终态恢复及旧结果围栏保持；共享async-job Handler不丢失 |
| API/前端 | 字符串ID、分页、RBAC/APP/GLOBAL/双租户、秘密不回显；原型、真实API桌面/小屏/键盘及反馈闭环 |

真实Broker测试沿用现有独立JVM/PostgreSQL/技术故障夹具；记录连接/目标修订、进程PID、DB状态、Broker效果与消息身份，不能只凭mock调用或Outbox SENT认定完成。认证/TLS、故障与纯配置测试的证据分别标注，未实际执行的供应商/集群能力不得记为通过。

开发交付运行适当定向测试、完整后端clean test、前端lint/typecheck/test/build及设计门禁、零外键/基线/链接/空白检查，保留原始失败及补跑来源，不把组合覆盖写成原命令exit0。不自动推送、合主干或部署本轮新功能；按用户届时授权交付。

## 14. 留给实现者的选择与设计确认

实现者可决定内部类名、包内子目录、DTO拆分、SDK句柄封装、索引命名及既有测试夹具复用方式；使用已有工具与公共端口，不改变上述owner、固定目标、唯一历史、消费身份、事务和升级契约。

设计确认同时确认：APP/GLOBAL首期范围、三种现有适配器保留、管理API/控制台、连接修订与任务固定绑定、旧订阅显式排空、维护窗口及旧未知来源不猜补。用户已确认本设计文档，按实施计划推进，未据此授权生产环境切换。
