# 通知按持久化发送目标决定执行方式

版本：review-v1
日期：2026-11-08
范围：通知规则、正式手动发送、统一 MQ 默认目标、async-job 受理与恢复
状态：用户于 2026-11-08 确认按设计实施

## 目标与已确定方向

移除 `NOTIFICATION_DELIVERY_TRIGGER_MODE` / `saasforge.notification.delivery.trigger-mode` 对通知的控制。用户已选择：指定 MQ 目标或当前 App 已配置默认目标时走 MQ；两者都未配置时走 THREAD；目标失效报错，不降级。规则仍只保存 `mqBindingCode`，发布后影响新事件；已受理任务沿用原模式和精确目标。

不新增 App 级 THREAD/MQ 策略表、策略开关或设置页面。不改 Broker 适配器协议，不移除 messaging 节点发布/消费角色、凭据密钥或运行预算，不改已受理任务，不把配置异常当作没有配置。

## 方案比较与选择

1. **复用发送目标（用户选择）**：已有指定目标和 APP async-job 默认目标共同决定模式；少一层策略配置。成本是必须明确区分默认目标未配置和已配置但失效，并保留默认指向。
2. **独立 App 投递策略**：新增持久化 THREAD/MQ 设置，再选择目标。控制显式，但多一层配置和权限入口；本次不采用。

复用现有 `NotificationDeliveryTargetCatalog`、`MessageDeliveryDispatchPort`、统一 MQ 配置服务与锁、规则内容历史和 async-job 目标 pin。notification 只声明自身路由端口，不直接查询 MQ 表；跨能力实现继续由 app 装配。

## 路由规则

| 请求选择 | 当前 App 默认配置 | 新任务结果 |
| --- | --- | --- |
| 指定可用编码 | 任意 | MQ，固定指定目标 |
| 指定编码失效、越权、跨 App、非 async-job 或非可靠目标 | 任意 | 明确失败，不改用默认或 THREAD |
| 未指定 | 未配置默认 | THREAD |
| 未指定 | 默认可用 | MQ，固定受理时的默认目标修订 |
| 未指定 | 默认已配置但目标/连接停用、修订无效、不可用或配置读取异常 | 明确失败，不走 THREAD |

只查询可信来源 App 的 APP `async-job` 默认目标；GLOBAL 或其他 App 的默认不能补齐。多个可用目标但没有默认时，未指定仍为 THREAD。仅有停用的普通候选不代表配置过默认。Broker 网络故障发生在已受理 MQ 任务之后时，沿用 Outbox 重试，不重新选择模式。

页面预览与真正受理使用同一判定规则，受理以数据库当前事实为准。旧环境变量不再作为覆盖值或回退来源；保留 `NOTIFICATION_DELIVERY_EXECUTION_TIMEOUT`。

## 默认目标的身份与可用性

现状：`MessagingBindingService.disable` 会清除 `default_target`，领域和数据库也要求默认目标必须 ACTIVE；可用目录的查询只返回 ACTIVE 目标。不能直接以该目录返回空作为 THREAD 判据。

调整为：

- `default_target` 表示仍被明确选为默认；它允许属于 ACTIVE 或 DISABLED 目标，但必须已有有效的非空激活修订引用，不能属于 ARCHIVED 目标。
- 停用目标保留默认标记；停用连接同样不清除默认指向。页面显示“默认目标 · 已停用”，新自动路由请求明确失败。
- 查询分别返回 `UNCONFIGURED / AVAILABLE / UNAVAILABLE`，先读取配置指向，再判定可用性。数据库或装配故障不返回 UNCONFIGURED。
- 设置另一个默认时，清除旧指向，即使旧目标已停用。现有 APP/GLOBAL 每通道唯一默认索引保持有效。
- 增加显式“取消默认”动作，复用 `messaging:binding:default` 权限、CAS 与通道锁。重复取消不伪造更新；不是当前默认的对象不得清除别人的默认。
- 默认目标归档前必须先取消默认或改选其他默认。已发布通知规则的指定目标归档守卫继续保留。

取消默认会影响该通道的默认使用者，页面说明：未指定目标的新通知将使用 THREAD；显式指定的规则和已受理任务不变。普通 MQ 调用方仍遵守各自必须存在默认目标的契约，不因本次通知策略获得线程回退。

## 数据与审计

不新增表。`messaging_binding` 仍为可独立维护的配置主表，仅允许可信 SYS_USER 维护；沿用 `created_by/updated_by`、时间、CAS 和 APP/GLOBAL 归属。不新增 SYSTEM 写入或伪造主体。`messaging_configuration_action` 仍为不可变动作，取消默认使用既有 SET_DEFAULT：before 为原修订、after 为空，真实动作主体来自会话；已有默认切换中也采用此清除语义。

追加 Flyway migration，替换默认状态约束为“未设默认，或非归档且有非空激活修订”，保留 ACTIVE 约束和每 owner/channel 的唯一默认索引。所有已交付 SQL 原字节不变；不新增物理外键。不从旧环境变量、历史任务或动作日志重建默认选择；升级前已被旧代码清除的标记不猜补。部署时确认需要默认 MQ 的 App 已有明确默认；已受理 MQ 任务仍按原 pin 恢复。

在 AUDIT-ACTOR-001 记录现有配置约束调整及取消默认动作，证明没有新增主体缺口。完整迁移数量、版本清单及当前文档随新增 migration 更新，不改固定历史目标断言。

## 受理事务、并发与恢复

首次受理在所属应用事务内决定模式。未指定目标时，复用统一 MQ 的 owner/channel 默认锁，串行化“无默认/有默认”的判定与设置、取消、停用；同一通知的多条投递使用一致决策。MQ 创建任务时继续使用现有精确目标解析、引用锁、任务目标事实及同事务 Outbox。命名目标不因默认不可用而失败，也不需要为其额外持有默认通道锁。

读取预览只读且不持有写锁。实现阶段固定锁顺序，沿用既有通道→连接→目标协议，并与通知规则/请求锁复核，使用真实 PostgreSQL 并发测试证明不死锁、不混合受理。

幂等命中已受理请求时返回原事实，不按当前默认重新判定或新增任务。现有 `createRequest` 在幂等查询前调用 `validateSelection`，本次需限定调整该顺序：保持原权限和内容校验，命中后不因当前路由配置变化阻断重放。并发首发仍沿用唯一约束和事务。

MQ 能力未安装、当前节点关闭所需发布运行时或可靠持久化依赖缺失时，MQ 受理明确失败并回滚请求、投递和任务；不能改为 THREAD。移除按全局 notification trigger-mode 进行的启动断言，改为实际路由受理校验；THREAD App 可正常运行。明确支持持久化 Outbox、目标 pin 及对应触发器，不能只检查接口名存在。

已受理任务的模式、目标修订和来源继续由持久化任务恢复；默认切换、取消默认、规则新发布、节点重启均不重新分流。停用原目标仍阻止旧任务执行，恢复后继续原目标；消费关闭的节点不在扫描器本地执行 MQ 任务。规则 EVENT/ACTION 的配置授权、真实 SYSTEM 来源、目标使用权限和 App/租户隔离不放宽。

## API 与页面

`GET /api/v1/notifications/delivery-options` 保留最小投影、分页及 selectedCode 查询；mode 改为根据当前选择推导的结果，并增加默认配置状态。`canSelectTarget` 由使用权限和目录能力决定，不再因为当前推导为 THREAD 而禁用选择器。仍不要求 MQ 管理读取权限。

规则和手动发送共用选择器：默认选项改为“自动选择（应用默认 MQ / 后台线程）”；无默认显示将使用后台线程，有可用默认显示 Broker/目标，默认失效显示阻断原因。指定目标时显示该目标的 MQ 路径；加载失败保留原值并阻止提交，不显示为无配置。规则保存、校验、发布及正式手动受理均遵守同一语义。

发送目标详情增加“取消默认”，建议契约 `POST /api/v1/messaging/bindings/{id}/clear-default?scope=APP`，请求只含字符串 versionNo。该机制也支持既有 GLOBAL 管理契约，通知只使用 APP。复用默认管理权限与真实后端确认；pending 锁、失败保留、会话/owner 切换迟到响应和 dirty 保护沿用现有组件。

交互稿见[目标驱动通知原型](../prototypes/notification-target-driven-delivery.html)。原型只有本地示意状态，不证明 API、数据库、重启或 Broker 已验收。

独立 builder check 结论为 `nothing important left`；原型浏览器与现有代码基线范围见检查记录（历史资料已从开源副本移除）。

## 测试与验收

1. 路由矩阵覆盖命名目标、无默认、有默认、默认失效、查询失败、GLOBAL 不回退、两个 App 不同默认；冲突的旧环境变量不影响判定。
2. 默认目标停用保留指向、恢复、设新默认、显式取消、重复取消、CAS 冲突、归档守卫、APP/GLOBAL 唯一性；真实 PostgreSQL 与操作主体历史。
3. 首次受理与 setDefault/clearDefault/disable 并发；同一请求多投递保持一致。幂等重放遇默认切换或停用仍返回原受理事实。
4. ApplicationContextRunner 与应用 smoke：没有 notification mode 配置也可装配；THREAD 无 Broker 可用；按目标使用 MQ；能力缺失时 MQ 受理回滚且无线程降级。
5. EVENT/ACTION 发布版本授权、草稿不生效、手动指定目标、缺使用权限、跨 App；已有 THREAD/MQ 任务在配置切换、失败重试和新 JVM 下保持原模式/目标。
6. 前端选择器从 THREAD 预览仍可选 MQ，默认失效和网络失败阻断，取消默认确认、错误保留、CAS 与迟到响应；真实页面桌面/320px/键盘。
7. 真实 Kafka 与 RocketMQ：无需 notification mode 环境变量，分别覆盖命名目标和应用默认、重复消息、受控通道失败、发布/取消默认后的旧新任务及独立生产消费 JVM 重启；不向真实邮件/短信供应商发送。

实现阶段按 TDD 先运行有意义的失败回归，再完成模块/应用、前端全量及真实 Broker 验收。Maven 串行并冻结输入；保留自然退出、日志和 XML。遵守 Docker 紧凑测试预算，不停用其他工作区服务。完整 clean、定向组合、UI 原型和真实 Broker 证据分别记录。

## 工作区与实施决定

在现有隔离工作树分支 `codex/notification-delivery-routing-policy` 工作，基点 `0051e6cb`，主工作区保持独立。本次授权为实现优化；不自动合并或推送。

builder 可自行确定端口/值对象命名、错误码、最小 SQL 约束名定位方式和测试拆分；不得改变上述路由语义、权限、默认指向保留、明确取消、事务与恢复边界。设计确认后另写实施计划，再开始产品代码。
