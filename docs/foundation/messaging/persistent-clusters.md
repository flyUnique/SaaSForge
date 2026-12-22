# 统一 MQ 多集群持久化配置

连接、发送目标和消费订阅均以数据库为权威。一个 App 可以同时使用多套 Kafka、RocketMQ、RabbitMQ；节点按精确连接修订创建独立客户端。部署配置决定执行角色、workerGroup、节点标识和扫描预算。Broker 认证由相应连接修订上的通用凭据绑定提供。

在平台配置的「运行与集成 → 消息队列」中，通过页签维护消息集群、发送目标和消费订阅。三个页签沿用各自的读取权限和原有直达链接。

## 配置对象和生效过程

| 对象 | 内容 | 生效方式 |
| --- | --- | --- |
| 连接 | Broker 类型、地址、认证、TLS、超时 | 创建/编辑生成不可变修订，显式激活 |
| 发送目标 | Java 注册的 channel、精确连接修订、Topic/Tag 或 Exchange/RoutingKey、投递模式 | 激活后可命名选择；每个 owner/channel 最多一个默认目标 |
| 消费订阅 | Java 注册的 consumer、精确目标修订、稳定 Group/Queue、workerGroup、首次位点和并发 | 激活是 desired；节点实际连接、分区分配和心跳形成 observed |

管理入口为 `/api/v1/messaging/{connections,bindings,subscriptions}`，使用 SYS_USER Bearer；操作主体、App 和租户来自登录上下文。不能传 `appId`、`tenantId`、`actorId` 或 `createdBy` 覆盖它们。`scope=APP` 只访问当前 App；显式 `scope=GLOBAL` 还要求超级管理员和实际 ADMIN 管理租户。ADMIN 是 IAM 租户类型，PLATFORM 是独立的执行作用域。

所有 ID、修订引用和 CAS `versionNo` 均按字符串传递；分页大小最多 100。修订列表、动作历史、引用摘要和节点观察分别使用 `/{id}/revisions`、`/{id}/actions`、`/{id}/references`、订阅的 `/{id}/observations`。通道、消费者和原生认证/TLS 能力在 `/bindings/catalog` 查询。未知字段、数字 ID、越权 owner 和不支持的配置明确拒绝。

## Kafka 示例

先准备 Kafka Topic。创建连接：

```http
POST /api/v1/messaging/connections?scope=APP
Authorization: Bearer <access-token>
Content-Type: application/json
```

```json
{
  "code": "notice-kafka-a",
  "name": "Kafka 集群 A",
  "settings": {
    "brokerType": "KAFKA",
    "endpoints": ["kafka-a-1:9092", "kafka-a-2:9092"],
    "securityProtocol": "SASL_SSL",
    "authentication": "SCRAM-SHA-256",
    "timeoutSeconds": 3
  },
  "credentials": {
    "change": "BIND",
    "credentialId": "<Kafka 用户名密码凭据 ID>"
  }
}
```

同一连接的 endpoints 属于同一逻辑集群。另一套 Kafka 应新建 `notice-kafka-b` 连接身份。没有认证的隔离开发集群可用 `PLAINTEXT` + `NONE` + `{"change":"CLEAR"}`；Kafka 支持 NONE、PLAIN、SCRAM-SHA-256、SCRAM-SHA-512，SASL 与协议必须一致。TLS 使用系统默认信任库并校验主机名，不接受任意 JAAS 代码或本地文件路径。

从连接修订列表取得 `connectionRevisionId`，用根记录的当前 `versionNo` 激活：

```http
POST /api/v1/messaging/connections/<connectionId>/activate?scope=APP
```

```json
{"versionNo":"0","revisionId":"<connectionRevisionId>"}
```

为通知和 MQ 任务创建目标：

```http
POST /api/v1/messaging/bindings?scope=APP
```

```json
{
  "code": "notice-kafka-a-jobs",
  "name": "Kafka A 通知任务",
  "channelCode": "async-job",
  "connectionScope": "APP",
  "connectionRevisionId": "<connectionRevisionId>",
  "destination": {"topic":"saasforge-async-job"},
  "publishMode": "RELIABLE_OUTBOX"
}
```

从目标修订列表取 `bindingRevisionId`，调用目标 `/{id}/activate`。需要成为默认目标时，再以最新 CAS 调用 `/{id}/default`。这只影响此后新受理任务；新修订和激活不会改写已有任务或 Outbox 的目标。

消费订阅：

```http
POST /api/v1/messaging/subscriptions?scope=APP
```

```json
{
  "code": "notice-kafka-a-worker",
  "name": "Kafka A 通知消费",
  "bindingScope": "APP",
  "bindingRevisionId": "<bindingRevisionId>",
  "settings": {
    "consumerCode":"async-job",
    "groupName":"notification-jobs",
    "initialPosition":"EARLIEST",
    "concurrency":2
  }
}
```

保存后读取订阅修订，检查服务端返回的最终 `physicalGroup`，再激活订阅。APP Group 带 App/订阅身份限定；相同订阅的凭据修订、刷新和重启保留稳定 Group。不要用 Pod 名生成消费组。已有位点优先，不自动重置。

## RocketMQ 示例

同样先准备 Topic，创建独立连接：

```json
{
  "code":"notice-rocket-a",
  "name":"RocketMQ 集群 A",
  "settings":{
    "brokerType":"ROCKETMQ",
    "endpoints":["nameserver-a-1:9876","nameserver-a-2:9876"],
    "producerGroup":"notification-producer",
    "tls":false,
    "credentialKind":"ACCESS_KEY",
    "timeoutSeconds":3
  },
  "credentials":{
    "change":"BIND",
    "credentialId":"<RocketMQ ACL 凭据 ID>"
  }
}
```

开发集群无 ACL 时，使用 `credentialKind: NONE` 和 `credentials: {"change":"CLEAR"}`。RocketMQ SDK 的 TLS 信任配置属于进程，因此保存和激活会拒绝 `tls:true`。连接探测读取 NameServer 集群元数据，Broker 侧 ACL 的实际效果由已授权 Topic 的发送或消费验证。

其 async-job 目标与 Kafka 相同，但 destination 为：

```json
{"topic":"saasforge-async-job","tag":"async-job","delayLevel":0}
```

订阅的 settings 使用 `consumerCode: async-job`、明确的 `groupName`、`initialPosition: EARLIEST` 和并发数。RocketMQ Group 不能含点号；新组从 FIRST 开始，已有位点继续沿用。另一套集群使用另一连接/目标/订阅，不覆盖原连接来表示另一物理集群。

## RabbitMQ 示例

先准备 vhost、Exchange、Queue 和 Binding。AMQP 凭据用于该 vhost 的连接、发布与消费。若配置管理 API，则为同一 vhost 提供另一条独立的只读拓扑用途绑定。

```json
{
  "code": "notice-rabbit-a",
  "name": "RabbitMQ 集群 A",
  "settings": {
    "brokerType": "RABBITMQ",
    "endpoints": ["rabbit-a:5671"],
    "virtualHost": "/notification",
    "tls": true,
    "managementEndpoint": "https://rabbit-management-a:15671",
    "timeoutSeconds": 5
  },
  "credentials": {
    "change": "BIND",
    "credentialId": "<AMQP 凭据 ID>",
    "managementCredentialId": "<管理 API 只读凭据 ID>"
  }
}
```

不启用消费订阅时可省略管理端点和对应凭据。消费前执行 HTTP Binding 查询和 AMQP passive Exchange/Queue 校验。发布使用相关确认与不可路由返回。

## 通知和任务选择目标

通知由持久化 async-job 执行，发送目标决定执行方式，无需通知模式环境变量。MQ 发布节点的执行角色：

```dotenv
MESSAGING_ENABLED=true
MESSAGING_OUTBOX_ENABLED=true
```

`POST /api/v1/notifications/requests/manual` 的既有业务请求可增加 `mqBindingCode: "notice-kafka-a-jobs"`；创建异步任务的既有请求可增加 `triggerReference: "notice-rocket-a-jobs"`，并选择 MQ 触发。明确选择要求当前 App 对目标有 `messaging:binding:use` 权限。未选择时读取来源 App 的 APP async-job 默认：未配置则走 THREAD；已配置且可用则走 MQ；已配置但失效则报错。GLOBAL 或其他 App 的默认不能补齐。显式命名目标独立校验，不受默认失效影响。

首次受理在同一事务保存任务、精确目标事实和 Outbox。定时/手工重试、租约回收和进程重启复用原连接及目标修订；不会按当前默认重新分流。停用原配置会阻止其继续执行，保留原失败/重试事实，不自动改投。

未指定目标且未配置 APP 默认时，新通知走 THREAD，不依赖 Broker。指定有效目标始终走 MQ。通知和 async-job 目标必须可靠 Outbox，不能选择 DIRECT。普通 Java 注册通道可按其能力允许 DIRECT。

## 通知规则与正式手动发送页面

在“通知与合同 → 通知管理 → 事件规则”创建或编辑规则，在基础配置中选择“MQ 发送目标”。候选来自当前 App 的 ACTIVE `async-job` / `RELIABLE_OUTBOX` 目标，连接也必须可用；支持服务端分页搜索，不要求 MQ 配置管理读取权限。明确选择仍要求 `messaging:binding:use`；无此权限可继续使用应用默认目标。保存为草稿后，在“版本与发布”发布精确版本才影响新事件。

例如，默认目标为 `notice-kafka-a-jobs` 时，将规则的 `mqBindingCode` 设为 `notice-rocket-a-jobs` 并发布，真实 EVENT/ACTION 按该规则进入 RocketMQ。反向选择 Kafka 使用相同字段。清除规则选择时显式提交 `null`，并发布后恢复自动选择：有 APP 默认走 MQ，无默认走 THREAD。默认失效时自动选择报错，不降级。未配置默认时，页面仍允许选择 Kafka 或 RocketMQ 命名目标。

规则创建、编辑与校验请求沿用原业务字段，并增加：

```json
{"mqBindingCode":"notice-rocket-a-jobs"}
```

以上是增量字段示例，不是完整规则请求。规则响应、可编辑草稿、v2 内容历史和安装内容均保留该值。历史 v1 内容字节及摘要不变，按未指定目标解释。跨环境安装把目标编码作为 `notification.rule.mq-target` 的 TEXT 引用重新映射，目标环境必须有合法且获授权的目标，不复制源集群连接或凭据。

事件和动作使用已发布规则的配置授权，保持真实 `SYSTEM` 与空主体 ID、事件/动作执行引用；不冒充维护人，payload 中的目标或 App 字段不能覆盖可信上下文。首次受理保存规则修订、逻辑目标、任务精确目标及 Outbox；后续草稿、发布或默认切换不会改变既有任务。已启用发布规则仍引用的目标不能归档。

在“发送消息记录”点击“手动发送”，复用模板绑定和收件人编排，选择 MQ 目标后调用正式 `/notifications/requests/manual`。需要 `notification:message:manage`；显式目标另需使用权限。收到“已受理，后台发送中”后查看投递记录，不能据此认定送达。HTTP 200 仍须核对请求状态：受众为空或必需策略失败时可能已经是 FAILED；页面显示状态及请求 ID，保留冻结内容并阻止再次发送。首次发送后重试沿用冻结内容和同一幂等键；网络结果不确定时先保留草稿并核对记录，不能换新键盲目重发。

选择目录为 `GET /api/v1/notifications/delivery-options?keyword=&pageNo=1&pageSize=20&selectedCode=`，返回推导的执行方式、是否可选择、`defaultState`（UNCONFIGURED / AVAILABLE / UNAVAILABLE）、默认可用性、分页候选及当前选择的最小投影。`destinationLabel` 展示 Kafka/RocketMQ Topic 或 RabbitMQ Exchange/RoutingKey。`selectedCode` 用于核对不在当前搜索页的原选择；停用、缺权限或加载失败不会清除原值，提交前须解决不可用状态。

默认指向与可用性分开保存。停用默认目标或连接保留指向并阻止新的自动通知。发送目标详情的“取消默认”会让没有显式目标的新通知走 THREAD；也可设置另一默认目标。API 为 `POST /api/v1/messaging/bindings/{id}/clear-default?scope=APP`，请求 `{"versionNo":"当前版本"}`，复用 `messaging:binding:default` 权限和 CAS。归档默认目标前必须先取消或替换。已有任务的模式和精确目标、已发布规则的显式选择均不受取消默认影响。

## 生产者与消费者分开部署

两端共享数据库和通用凭据密钥。连接、目标和订阅由平台控制台管理。

| 部署变量 | 生产者 | 消费者 |
| --- | --- | --- |
| `MESSAGING_ENABLED` | `true` | `true` |
| `MESSAGING_OUTBOX_ENABLED` | `true` | `true`，保留任务重试发布能力 |
| `MESSAGING_CONSUMER_ENABLED` | `false` | `true` |
| `MESSAGING_CONSUMER_WORKER_GROUP` | 可省略 | 默认 `default`。分组部署时填对应订阅的 `workerGroup` |

统一定时任务模块在启用 Outbox 的节点注册固定延迟补捞，周期和批量沿用 `MESSAGING_OUTBOX_SCAN_INTERVAL` 与 `MESSAGING_OUTBOX_BATCH_SIZE`。节点内补捞支持亚秒周期，统一调度控制台继续管理持久化计划。事务提交后仍会按 Outbox ID 立即尝试投递。至少一个发布节点需开启 Outbox；关闭本节点扫描仍会可靠保存发布意图，全部关闭时将等待。实际 MQ 受理缺少发布/目标持久化能力时失败并回滚。

消费角色关闭时不会创建订阅句柄或在扫描器里本地执行 MQ 任务。消费节点只接管分配给自己 workerGroup 的激活订阅，可同时运行多套同类型或混合 Broker。节点使用已注册且处于 ACTIVE 状态的 ADMIN 管理租户。实例标识由主机名和进程 ID 生成，无法取得主机名时使用进程 ID，每次启动另生成 boot UUID。

新建订阅省略执行节点组时使用 `default`。已有订阅继续使用当前分组，新增修订省略该字段时沿用最新修订的分组。部署旧分组的消费节点时，保留对应的 `MESSAGING_CONSUMER_WORKER_GROUP`。

认证连接在 APP 或平台归属内选择通用凭据。Kafka SASL 和 RabbitMQ AMQP 使用用户名密码，RocketMQ ACL 使用 `ROCKETMQ_ACL`。保存提交 `BIND` 和字符串 `credentialId`，服务端固定当前材料版本及新连接修订。RabbitMQ 配置管理 API 时还要提交独立的 `managementCredentialId`，供固定 scheme、host、port 与 vhost 的只读 Binding 查询。管理 API 使用 GET、禁重定向并限制响应大小。AMQP 探测只握手选中的 vhost。

仅当原用途目标一致且材料仍可用时可用 `KEEP`。NONE 使用 `CLEAR`。两端使用同一数据库及通用凭据密钥。轮换通过新材料和连接修订发布，旧在途消息保持原固定目标。管理视图展示安全的配置状态。历史信封的阶段导入见[凭据采用工具](../../security/credential-upgrade.md#rocketmq-与-rabbitmq-持久连接)。

## 停用、排空和观察

切换集群时先准备新连接、目标和订阅，确认新节点实际 RUNNING，再切默认。旧订阅可通过 `/{id}/drain` 记录显式 DRAIN，保持原 Group 和轮询；通过 `/{id}/draining` 查询 desired 标记。它不会阻止仍指定旧目标的生产者，也不表示积压已清零。管理员确认旧积压后，使用最新 CAS 明确停用。

DRAIN 保持到后续真实激活、停用或归档；对相同当前修订的重复激活保持原有幂等 no-op。保存草稿不取消排空。节点真正就绪才报告 RUNNING/DRAINING，心跳超过 60 秒显示 STALE。没有观察记录时显示尚无节点，而不是把 ACTIVE 当成 RUNNING。

引用摘要区分待发送 Outbox、保留的任务目标事实和活动订阅；Broker 积压明确为 UNKNOWN。Outbox SENT 和终态任务不证明 Broker 已排空。来源未知的旧终态记录不自动补连接或重放。

## RabbitMQ 和连接测试

RabbitMQ 连接必须明确用户名/密码和 vhost，不回退 guest。目标配置 Exchange/RoutingKey，订阅配置 Queue/BindingKey；保存草稿后读取最终 `physicalQueue`，在对应 Broker/vhost 预备资源，再启用。订阅要求明确 `managementEndpoint`，通过有界只读查询核对 Binding 并执行 passive Exchange/Queue 检查；不自动建拓扑。

连接 `/{id}/test` 接受字符串 `revisionId`。Kafka 读取 cluster metadata，RocketMQ 查询 NameServer cluster metadata，RabbitMQ 执行指定 vhost 的认证握手；没有业务消息发布或 Topic/Queue 创建。测试成功不代替端到端投递、消费或生产容量验收。

## 显式登记本地配置

[`local-test-service.sh`](../../../scripts/local-test-service.sh) 的 `MQ_BROKER` 只决定启动哪个本地 Docker 组件。通过控制台、API 或只访问 loopback 的 [`local-mq-configure.py`](../../../scripts/local-mq-configure.py) 登记路由。脚本从 `MQ_CONFIGURE_PASSWORD` 读取登录密码。对认证连接，先在通用凭据中登记材料，再用 `--credential-id` 选择与 `--scope` 同作用域的凭据。RabbitMQ 配置 `--management-endpoint` 时还要用 `--management-credential-id` 指定管理接口凭据。Broker 地址使用 `host:port`。工具完成后撤销本次 refresh session，不自动重试写操作。

已在私密环境注入本地登录密码后：

```bash
python3 scripts/local-mq-configure.py \
  --url http://127.0.0.1:19080 --account admin \
  --broker KAFKA --authentication NONE --endpoints localhost:29092 \
  --connection-code local-kafka --binding-code local-kafka-jobs \
  --channel async-job --topic saasforge-async-job \
  --subscription-code local-kafka-worker --consumer-code async-job \
  --group-name notification-jobs \
  --activate --set-default --activate-subscription
```

不带激活和默认参数时只创建草稿，不隐式切换既有目标。输出仅包含服务端字符串 ID、修订和 desired 状态。订阅 ACTIVE 之后仍须查询节点 observed。重复编码或中途失败时查看已保留记录，不自动删除、改写或重放。

## 升级与证据边界

迁移前先停止旧发布、排空旧 Broker 和活跃 MQ 任务、Outbox、PROCESSING 消费。协议升级在旧活跃记录存在时拒绝；旧终态未知来源保留原事实，不从旧环境变量猜补。只有新增迁移，不修改历史基线。

可靠投递为至少一次，依靠 Outbox、消费 claim、任务 claim 和业务唯一约束去重；不承诺外部邮件/短信 exactly-once。真实多集群、独立进程和崩溃恢复以最终对应验证报告为准，连接握手和单元测试不代替这些证据。

### 消费回执的发布身份

新回执的 `frame_digest` 绑定规范化的 v2 发布者信封：Broker 类型、解析后的原始 ID/作用域/目标和 `Instant`、实际 payload 字符串，以及按名称排序的发布者 Header。等价的数字 ID 或 ISO 时间写法不构成另一次发布；正文、实际时间或自定义 Header 值变化仍被拒绝。摘要不承诺原始网络字节或 Header 文本拼写相同，也不包含实际接收槽的身份。`subscriptionId` / `subscriptionRevisionId` 由注册的 SDK 接收槽独立提供，v2 发布帧携带这两个字段会被拒绝。

Rabbit 接收适配器保留处理器原本可见的 Header（包括发布者已经合法提供的同名字段和 Broker 后加的投递元数据）。共享发布者身份投影只在计算摘要和比较历史 Outbox/Job 来源时排除 `x-delivery-count`、`x-acquired-count`、`x-death`、`x-first-death-queue/reason/exchange` 和 `x-last-death-queue/reason/exchange` 这 9 个 Broker 协议字段。原 Outbox 与收到的信封使用同一名单归一化，持久比较将该名单作为参数传入 JSONB 删除表达式；不回写历史 Header，也不以可变字段证明发布来源。依据分别为 [quorum 重投递计数](https://www.rabbitmq.com/docs/quorum-queues#poison-message-handling) 和 [死信历史](https://www.rabbitmq.com/docs/dlx#dead-lettered-effects)。其他自定义 Header（包括类似 `x-death-custom` 的名称）保留并参与比较；物理 Exchange/RoutingKey/Queue、原目标和 App/租户校验保持独立。Kafka 原样保留记录 Header；RocketMQ 沿用 SDK `MessageConst.STRING_HASH_SET` 定义的原生属性过滤。

旧回执缺少摘要时，继续校验已有精确身份和数据库精度的原始时间；原 Outbox 存在时还比对原正文、自定义 Header 和目标。原 Outbox 已合法删除时，只能依据已保留的身份和时间执行无业务效果的成功去重，无法重建历史缺失正文或 Header，也不会用重放内容补造摘要。

本次 Rabbit 规范化修正以尚未发布的凭据统一分支 `f605bc5d` 为前序候选；此前候选在包含 Broker 元数据的 Rabbit 帧上生成的摘要不属于已发布兼容契约。没有重写历史回执、增加双摘要接受或修改迁移；已有 86 份 SQL 保持原字节，Kafka/RocketMQ 摘要算法不变。

## 任务销毁和节点协调

任务目标绑定随任务生命周期保存。手动删除与留存删除均沿用任务行锁和同一事务；终态任务仍有未完成发布或尚无成功消费回执时，删除被拒绝或留存扫描跳过。Outbox 与消费事实保留到任务绑定释放，防止先清除证明材料再误删任务。没有触发消息的已取消等待输入任务可正常删除；配置内容始终不可改写，连接/目标归档仍核对实际引用。

订阅扫描使用共享调度器，SDK 初始化、停止和关闭在节点共享的基础设施执行器上异步进行。Java21 虚拟线程的在途数量由消费者容量约束，关闭中的句柄仍占容量；同一连接同时只初始化一个订阅。慢连接不占有全局协调锁，过期修订和已停用句柄的回调继续被拒绝。节点退出最多等待配置的停止预算，未完成退出不会伪报已经停止。

连接表单的 Broker 能力目录为 `GET /api/v1/messaging/connections/catalog`，只要求当前范围的连接读取权限；发送目标目录继续要求目标读取权限。配置编码使用2–128位小写字母、数字、点、下划线或连字符，第一位为小写字母或数字。
