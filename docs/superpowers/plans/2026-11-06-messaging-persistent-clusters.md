# 统一 MQ 多集群持久化 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在一个应用内管理多套消息集群，持久化连接、发送目标、消费订阅，使任务与Outbox固定目标且可在独立生产/消费部署中可靠恢复。

**Architecture:** 复用 messaging/core 的 core/port/adapter，连接、目标、订阅各有配置根和不可变修订，统一保存配置动作。Broker按类型提供工厂，客户端按连接修订管理；任务桥保存首次受理目标，消费按真实连接扩展去重身份。APP/GLOBAL配置与APP/PLATFORM执行分别授权。

**Tech Stack:** Java21、Spring Boot4、MyBatis-Plus、PostgreSQL/Flyway、Jackson3、React/TypeScript/Ant Design、Kafka/RocketMQ/RabbitMQ。

**Spec:** [已确认设计](../specs/2026-11-06-messaging-persistent-clusters-design.md)。2026-11-06用户确认按完整设计实施；当前会话连续原生执行，最后统一独立审阅。

## Global Constraints

- APP默认只解析来源App；缺失/停用不回退GLOBAL；PLATFORM显式GLOBAL。
- 连接/目标/订阅修订不可变，普通CAS不是历史；激活/停用/切默认追加不可变动作。
- 运行连接配置仅DB权威；环境保留DB、主密钥、workerGroup、执行角色和资源预算。
- 同类型多集群独立客户端，失败隔离；APP/租户/真实主体完整传递，无默认App、无SYSTEM假ID。
- 任务与Outbox同事务固定目标，后续重试不重新分流；消费身份含稳定connectionId，不含可变修订/Pod。
- 不自动重置位点、改投、搬运或重放未知效果；切换前旧在途须排空；旧终态来源未知保持事实。
- 不新增物理外键，不改49份已交付迁移或两份基线；新迁移必须晚于当前最新版本。
- 管理能力空配置可用，缺目标的MQ受理明确失败；通知THREAD及既有任务/投递保护保留。
- 各任务RED→GREEN、窄范围提交；过程保存在本计划ledger；日志和公开摘要不包含凭据。

执行里程碑调整：Task2 的严格接收上下文需要 Task3 的 SDK 句柄提供。两项共享适配器切换里程碑和实现提交，在核心与三个适配器一起装配验证后再记录完成；不增加从消息头推导实际来源的兼容路径。各项验收契约保留。

## Review Focus

- 默认切换与任务重试并发：新任务用新目标，已受理任务和Outbox始终使用原精确目标（Task3/4/8）。
- 相同Broker/Topic/messageId但不同连接与App：不串配置、不串消费去重；同连接凭据修订不重复产生效果（Task1/2/4/8）。
- 订阅协调与停用/凭据修订竞争：废弃句柄不发布为当前，不错误ack，在途重投仍受claim保护（Task2/3/8）。
- 秘密“未修改”与清空、新key版本及跨owner密文拷贝：命令明确，保持/拒绝行为可靠，历史与错误不泄密（Task1/3/5/7）。
- 旧终态记录无集群身份、旧活跃记录仍存在：历史未知不猜补，升级拒绝未排空记录；新入库不能漏引用（Task1/8）。

---

## File Structure / Shared Interfaces

- `messaging/core/.../core/config/`：`MessagingConnection`、`MessagingConnectionRevision`、`MessagingBinding`、`MessagingBindingRevision`、`MessagingSubscription`、`MessagingSubscriptionRevision`、`MessagingConfigurationAction`；owner复用common `MetadataOwner`，Broker类型复用 `MessageBrokerType`。
- `core/config/` 的类型化配置：`BrokerConnectionSettings`（Kafka/Rocket/Rabbit变体）、`BrokerCredentials`、`BrokerDestinationSettings`、`SubscriptionSettings`，序列化仅在协议/持久化边界。
- `core/config/service/`：`MessagingConnectionService`、`MessagingBindingService`、`MessagingSubscriptionService`、`MessagingConfigurationAccess`；读写必须显式接收 `SecurityContext` 和精确owner。
- `port/config/`：各聚合Repository、`MessagingCredentialCipher`、`MessagingConnectionProbe`、`SystemMessageTargetCatalog`。生产Repository全部MyBatis-Plus，测试可有memory实现。
- `core/`：`MessageTargetSelector`、`ResolvedMessageTarget`；`MessagingTargetResolver.resolve(MessagePublishCommand command, MessageTargetSelector selector): ResolvedMessageTarget`，`restore(ExecutionScope,Long tenantId,Long sourceAppId,MessageTargetReference): ResolvedMessageTarget`。
- `ResolvedMessageTarget`：稳定connectionId、connectionRevisionId、bindingRevisionId、owner、MessageChannel及类型化连接正文；秘密通过独立cipher/credential port按需获取，不放envelope或日志。
- `port/`：`BrokerClientFactory.brokerType()`、`openProducer(ConnectionAccess): BrokerProducerHandle`、`openConsumer(ConnectionAccess,ResolvedSubscription,MessageReceiver): BrokerConsumerHandle`；`BrokerProducerHandle.send(MessageEnvelope,MessageChannel)`，句柄都可关闭。
- `adapter/runtime/`：`MessagingClientRegistry`（连接/修订/role键）、`MessagingSubscriptionCoordinator`（工作组、desired/observed、句柄收敛），接共享scheduler。
- `messaging/async-task/...`：`AsyncJobTargetRepository`、`AsyncJobTargetBindingService`；按jobId保存/恢复真实目标，async-task只增加可空 `triggerReference` 字符串及公开访问，不依赖messaging实体。
- `saasforge-app/.../messaging/web/`：Connections/Bindings/Subscriptions Controller及窄DTO；`.../metadatachange/adapter/messaging/`：唯一修订来源的脱敏MetadataVersionProvider。
- `packages/platform-console/src/entities/messaging/`、`features/messaging/`、`pages/messaging/`、`shared/api/messagingApi.ts`：类型、交互、页面组合及传输；宿主只挂路由/菜单。

所有下游使用此处名字和字段；如现有契约需要最小调整，先在ledger记Ruling并同步引用，不另起平行协议。

### Task 1: 配置模型与事务持久化

**Files:** 新建上述core/config、port/config、adapter/persistence/mybatis/config子包；修改 `MessagingPersistenceAutoConfiguration.java`；app新增一份 `V<实际上海时间>__persistent_messaging_clusters.sql`，包括设计九张表、Outbox/消费可空引用、索引及不可变保护；严格协议与升级前置检查在Task2同步切换运行写入；同步schema清单/计数；单测及 `PersistentMessagingConfigurationPostgresTest`。

**Interfaces:** 提供APP/GLOBAL精确CRUD/锁定/分页/修订/动作Repository和三个配置Service；返回明确配置根/修订，不返回秘密正文。动作都接受可信SecurityContext，创建命令不接createdBy。

- [x] Step1：先写 `MessagingConfigurationServiceTest`：两个App相同code独立；GLOBAL独立查询；保存新修订不改已激活；停用/CAS失败不产生伪动作；凭据跨owner/revision不能解密；未提供秘密保留与显式清空分别验证。先运行观察缺功能失败，再实现模型/服务。
- [x] Step2：先写PostgreSQL测试：同事务根+修订+动作；实际唯一/CHECK/immutable约束；并发创建引用与归档；两个App/租户与GLOBAL的实际持久化隔离。先运行失败，追加迁移和MyBatis适配器，使用common AES-GCM和ID工具。
- [x] Step3：装配 `ApplicationContextRunner` 验证默认管理能力及自定义端口替换，缺核心依赖明确失败；更新基础schema计数和平台拥有表清单，不改变基线。
- [x] Step4：运行Java21 Maven：`-pl saasforge-modules/messaging/core -am -Dtest=MessagingConfigurationServiceTest,MessagingBindingServiceTest,MessagingSubscriptionServiceTest,PersistentMessagingConfigurationPostgresTest,MessagingConfigurationContextTest -Dsurefire.failIfNoSpecifiedTests=false test`；Expected：指定测试真实执行、零失败/错误；再运行零FK门禁和diff检查。
- [x] Step5：窄范围提交 `feat(messaging): persist cluster configuration and immutable revisions`。

### Task 2: 精确目标解析、Outbox、消费身份与协议升级

**Files:** 新增target/resolver/client port；修改 `MessagePublishCommand`、`MessageEnvelope`、`MessageOutboxMessage`、`DefaultMessagePublisher`、`MessageOutboxDispatcher`、`MessageConsumerDispatcher`及其MyBatis实体/Mapper/Repository；修改runtime装配与保留适配器；新建 `PersistentMessagingTargetTest`、`MessagingConnectionConsumeIdentityPostgresTest`。

**Interfaces:** 消费Task1服务/Repository，提供上述Resolver、`MessageTargetReference`与真实接收上下文 `MessageReceiveContext(connectionId,subscriptionId,...)`；工厂仍按Broker类型选择，实例不按Broker单例。

- [x] Step1：先写失败测试：APP和GLOBAL同名默认同时存在只选真实owner；APP缺失/停用仍拒绝；显式binding需授权；并发切默认只能接受完整旧/新目标；publishRequired缺目标不留Outbox。
- [x] Step2：实现resolver与publisher的事务受理；Outbox新记录保存connection/binding引用，重试只restore精确目标；禁止SDK I/O跨数据库锁；未知旧终态只供历史读。与新写入同步追加严格协议迁移：旧活跃Outbox、MQjob或PROCESSING消费使升级拒绝；旧终态来源保持为空；新活跃记录必有完整目标。新增 PersistentMessagingProtocolMigrationPostgresTest。
- [x] Step3：先写消费唯一性失败测试：两连接同messageId各处理一次，同连接不同修订仍只一次，App/tenant隔离；实现真实接收上下文、协议目标校验和新唯一键，broker实际来源不由header覆盖。
- [x] Step4：运行 `PersistentMessagingTargetTest,MessagingConnectionConsumeIdentityPostgresTest,DefaultMessagePublisherTest,MessageOutboxDispatcherTest,MessageConsumerDispatcherTest`，覆盖DIRECT既有语义、可靠受理回滚、CAS/租约；Expected：全部通过且旧无来源不能进入活跃分发。
- [x] Step5：提交 `feat(messaging): bind publications and consumption to cluster identities`。

### Task 3: 多Broker客户端、凭据与动态订阅

**Files:** 各Broker子模块新增typed工厂/producer/consumer句柄，重构现有Sender/Registrar；core新增client registry、subscription coordinator/observation Repository，修改runtime scheduler；新建factory/context/lifecycle测试。

**Interfaces:** 实现Task2的BrokerClientFactory句柄；消费Task1的订阅与连接修订；观察记录用真实PLATFORM上下文、workerGroup及节点执行引用。

- [x] Step1：先写 `MessagingClientRegistryTest` / `MessagingSubscriptionCoordinatorTest`：同类型两连接独立、精确修订、空闲关闭重建、单连接失败隔离、停用先停止poll、废弃desired修订不能成为当前、真实心跳STALE、在途ack失败要重投。
- [x] Step2：实现有界客户端注册/关闭及按工作组的本地协调，复用已有messaging扫描/共享scheduler；数据库中的启用与节点观察分开，不新增业务任务池。
- [x] Step3：三个Adapter逐个RED→GREEN：Kafka NONE/PLAIN/SCRAM、RocketMQ NONE/ACL、Rabbit用户名密码；密码只在SDK边界解密，TLS配置按工厂能力明确支持或拒绝，不能修改JVM全局参数影响其他连接；RabbitQueue/vhost预先存在，Kafka earliest/Rocket FIRST及已存位点保留。
- [x] Step4：运行三个模块的factory/registrar/sender/context测试及上述两个生命周期测试；Expected：无一套Broker故障使其他连接和管理端失效；关闭消费角色没有订阅句柄。
- [x] Step5：提交 `feat(messaging): manage isolated clients and persistent subscriptions`。

### Task 4: 通知、事件与MQ任务固定目标

**Files:** 修改async-task的AsyncJob/提交命令/Entity/Mapper与触发引用校验；messaging/async-task增加目标绑定服务与Repository，修改publisher/handler；通知创建/dispatch命令允许授权绑定选择；事件桥使用明确默认selector；更新 `NotificationDeliveryMessagingConfiguration` 与运行装配。

**Interfaces:** async-task持久化 `triggerReference`，初次MQ发布在同一事务调用 `AsyncJobTargetBindingService.accept(AsyncJobAdmission)` 与 `restore(AsyncJob): ResolvedMessageTarget`；consumer核对任务权威绑定。新绑定读写都带job真实执行scope。

- [x] Step1：先写 `AsyncJobPinnedMessagingTargetTest`：初次job+绑定+Outbox一起回滚；切默认后同job定时/手工重试仍原目标、新job新目标；同job并发不能换目标；从错误连接收到触发不执行；缺旧绑定不能猜补。
- [x] Step2：实现触发引用及bridge绑定/恢复，保持任务核心不依赖Broker；保留现有MQ扫描公平性、事务受理和消费Handler已完成才成功的契约。
- [x] Step3：先写通知回归：APP默认严格、明确目标授权、MQ缺目标受理失败、THREAD不受MQ连接缺失影响、管理空配置能启动、MQ实际缺可靠核心依赖仍拒绝；实现入口及新的运行时准入。
- [x] Step4：运行async-task/messaging桥/notification定向测试和应用MQ context smoke；Expected：既有投递CAS、站内信唯一效果、终态恢复、secret清理锁序全部保持。
- [x] Step5：提交 `feat(notification): pin MQ task routes across retries and restarts`。

### Task 5: 管理API、历史/缓存与部署契约

**Files:** app新增三个Controller、DTO及metadata桥；新增对应Java21窄MVC测试、真实HTTP/Postgres配置测试；按当前时间追加权限/菜单迁移（不改Task1已交付SQL）；修改application.yml、环境变量/启动脚本及运行契约。

**Interfaces:** `/api/v1/messaging/{connections,bindings,subscriptions}`；分页、详情、修订、激活、停用、归档、连接测试/默认/节点观察；ID为字符串，owner从SecurityContext或明确GLOBAL选择解析，内部Service也校验权限/主体。

- [x] Step1：先写三种资源的窄MVC失败测试：RBAC、APP/GLOBAL、拒绝客户端App/tenant/actor覆盖、数字ID与未知字段、pageSize上限、密钥不回显；实现Controller薄包装和配置动作权限。
- [x] Step2：先写版本/缓存测试：原生修订唯一正文来源、脱敏历史、精确owner/版本缓存，启停与授权实时；实现MetadataVersionProvider与NativeMetadataContentCache适配，不缓存秘密/当前授权。
- [x] Step3：先写空配置/部署角色与配置优先级回归；移除旧单套Broker参数作为运行权威，保留受信workerGroup/消费角色/Outbox预算及主密钥；更新本地工具为显式登记测试配置，不创建示例生产路由。
- [x] Step4：运行新MVC/HTTP/metadata/context/脚本测试，Expected：错误返回统一契约、API长期保留完整scope/主体/动作事实且没有全局放宽。
- [x] Step5：提交 `feat(messaging): expose scoped cluster and subscription management`。

### Task 6: 可运行交互原型

**Files:** 新建 `docs/superpowers/prototypes/messaging-persistent-clusters.html`；记录浏览器验证与范围，原型只用明确样例数据，不调用生产服务。

**Interfaces:** 展示Task5最终资源/动作/错误状态；不另造应用API或声明真实Broker连接成功。

- [x] Step1：实现连接→修订/测试→目标/默认→订阅/workerGroup→节点观察/在途引用的可操作原型；表单、失败保留、关闭与返回、权限/空态明确。
- [x] Step2：真实浏览器检查桌面、320px、键盘，Expected：入口闭环可操作，样例结果有明确标识，无整个页面横向溢出；记录截图/发现并修复。
- [x] Step3：提交 `docs(messaging): prototype persistent cluster management flows`；继续真实页面实现，不为原型额外等待确认。

### Task 7: 真实控制台管理

**Files:** 新建entities/messaging/types、shared/api/messagingApi、features/messaging各聚合Manager/表单及测试、pages/messaging页面；修改routes、routePermissions、console-menus及宿主相关菜单/路由测试。

**Interfaces:** 只消费Task5 API；配置实体/ID为字符串，owner选择不发送appId/tenantId，秘密编辑区分“保持”和“替换/清空”。

- [x] Step1：先写API解析与关键组件交互失败测试（真实类型、数字ID拒绝、授权/错误/未保存/重复提交/迟到响应），再实现API/表单；不在页面硬写URL。
- [x] Step2：实现连接/目标/订阅三个入口，复用共享主题/结构化字段/分页/权限；默认目标和真实observed分别展示，旧在途/未知历史不显示假成功。
- [x] Step3：运行admin-web lint/typecheck/test/build和design gate；Expected：全通过，平台包与宿主同时覆盖。
- [x] Step4：用隔离后端、真实登录/DB/API做浏览器桌面/小屏/键盘链路，记录来源和截图；fixture与真实Broker证据分开。
- [x] Step5：提交 `feat(console): manage persistent messaging clusters and subscriptions`。

### Task 8: 真实多集群、完整回归和交付审阅

**Files:** app messaging acceptance夹具扩展，复用AcceptanceJvm/故障控制；新建 `PersistentMessagingMultiClusterAcceptanceTest`、升级/源码装配回归；完善环境、数据库清单、AUDIT-ACTOR-001、验证报告及结构化证据。

**Interfaces:** 只调用最终配置服务/API及正常发布/订阅端口，固定目标ID/修订，独立JVM/PG/真实Broker；不SQL重写任务/Outbox状态或用假Clock冒充进程恢复。

- [x] Step1：先执行真实多集群RED断言，再补齐被暴露问题：2Kafka+2RocketMQ，相同Topic/受控messageId跨源隔离；同源重投去重；混合连接；生产者与消费者分开；单Broker不可用不影响另一套。
- [x] Step2：执行故障/配置生命周期矩阵：Outbox SENDING、job RUNNING、成功未ack强杀；切默认后旧job/Outbox仍旧集群、新任务新集群；旧订阅排空、运行中新增/停用、新PID从DB恢复；认证/TLS证据与纯配置测试分别记录。
- [x] Step3：运行现有Kafka/Rocket通知各10项、旧Broker及Rabbit可靠链路，修复真实回归；再冻结源码运行Java21完整 `mvn -f backend/pom.xml clean test`，读取最终全部报告，失败分类和必要补跑如实保留。
- [x] Step4：完成前端四项/设计/浏览器、完整schema/零FK/两基线hash、文档链接/空白与敏感信息检查；编写真实报告/结构化SHA与每场景PID证据。
- [x] Step5：按executing-plans生成全分支review package，调用requesting-code-review做一次独立全分支审阅；Critical/Important逐条RED→GREEN修复并核对需求覆盖。
- [x] Step6：提交 `test(messaging): verify persistent multi-cluster delivery and recovery`，所有任务完成后报告实际结果和边界；保留主工作区，未经本轮新授权不合主干/推送/部署。

## Plan Self-review

覆盖设计1—14节：模型/审计/升级Task1，目标/去重Task2，客户端/订阅Task3，任务/通知Task4，API/历史/部署Task5，原型Task6，真实UI Task7，全矩阵Task8。上述五条Review Focus已分别落到各Task测试。所有共享接口按File Structure定义，产品名/作用域/物理消费Group与修订分开。接口兼容调整、测试依赖及实际SDK限制在ledger留Ruling，保持设计的拒绝与隔离边界。
