# Notification Rule MQ Targets Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** 规则与正式手动发送可选择当前 App 的 MQ 目标，事件从已发布规则获得配置授权并可靠受理。

**Architecture:** 规则保存逻辑 `mqBindingCode`；事件请求记录规则修订及选择，messaging 的通用配置来源授权端口由 app 接入通知事实。受理后的精确目标、Outbox、重试和恢复复用现有链路。正式手动发送复用通知编排表单与同一分页目标选择器。

**Tech Stack:** Java 21 / Spring Boot 4 / MyBatis-Plus / PostgreSQL 18 / Flyway；React 18 / TypeScript strict / Ant Design 5；Kafka / RocketMQ 原生容器。

**Spec:** [已确认设计](../specs/2026-11-07-notification-rule-mq-targets-design.md)，用户于本轮明确批准“按设计继续实现”。

## Global Constraints

- 保留 master 工作区，继续在现有隔离分支 `codex/notification-rule-mq-targets` 实施；原基点 `a0e3c826`。
- 不修改原 59 份 migration；追加一份，表数 339、权限 346、最小目录 367 不变；零物理外键。
- 规则保存 `mqBindingCode`，空值使用来源 App 的 APP `async-job` 默认目标，无 GLOBAL/THREAD 降级。
- 目标必须 ACTIVE、`async-job`、`RELIABLE_OUTBOX`；SYS_USER 显式选择要求 `messaging:binding:use`。
- SYSTEM 不冒充规则维护人，不构造假 SecurityPrincipal，不放宽普通命名目标权限；基础模块不引用 notification。
- 保存/发布、历史与安装、App/租户、审计、CAS、幂等和请求/任务事务保持完整。
- 正式代码修改期间每轮 Maven 串行执行并冻结源码，不并行复用 target；前端独立运行。

## Review Focus

1. 发布和事件同时发生时，本次规则内容、修订和目标来源必须一致，旧任务不能被新草稿或默认切换改投（Task 3）。
2. 客户端伪造通知 job payload、rule ID、绑定码或其他 App 同码，不能获得 SYSTEM 配置授权（Task 2）。
3. v1 历史不能被重写；跨环境缺失目标或缺权限不能静默携带源环境路由（Task 3）。
4. 无目标读取管理权限但有使用权限能选择；无显式使用权限仍可用既有默认；候选晚到不能清除新草稿（Tasks 2/4）。
5. 受理成功不是送达；重复点击、409、网络失败和取消不得生成新幂等键或重发（Task 4）。

## Task 1: 规则和请求来源持久化

**Files:** notification `domain/{MessageEventRule,MessageRequest}.java`，`application/{Create,Update}MessageEventRuleCommand.java`，`adapter/persistence/mybatis/{MessageEventRuleEntity,MessageRequestEntity,NotificationEntityConverter,NotificationRuntimeContents,MessageEventRuleMapper,MybatisPlusNotificationRepository}.java`；app 追加 `db/migration/V<当前上海时间>__notification_rule_mq_targets.sql`；`MessageEventRuleMetadataSchema.java`；规则/来源持久化测试。

**Interfaces:** `MessageEventRule.mqBindingCode(): String`；`MessageRequest.ruleRevisionId(): Long`、`mqBindingCode(): String`；规则内容快照 v2 含可空 `mqBindingCode`，v1 保持原字节/摘要并解释为默认。

- [x] 写失败测试：规则新建/编辑/停启保留或清除目标，双 App 同码；请求状态/留存变化保留不可变来源；旧 v1 历史读取/投影不变、新 v2 含目标。
- [x] 运行 notification 对应测试，记录缺字段或行为失败。
- [x] 实现领域、Command、Entity/Mapper/缓存正文与完整内容历史；SQL 追加三列、长度/格式/来源约束及来源不可修改保护。声明配置与技术过程审计类型，旧记录保留空来源。
- [x] PostgreSQL 验证旧完整链追加 1 份、新库 60 份、零外键、往返和状态更新；修正受影响迁移清单计数。
- [x] 定向测试通过后提交此数据契约。

## Task 2: 配置来源授权、目录与生命周期扩展

**Files:** messaging/core `MessageTargetSelector.java`、`MessagingTargetResolver.java`；新 `port/config/ConfiguredMessageTargetAuthority.java`、`MessagingBindingUseCatalog.java` 及持久化实现；messaging/async-task 新 `port/ConfiguredAsyncJobTargetProvider.java`、修改 `AsyncJobTargetBindingService` 与装配；notification 新 `application/NotificationConfiguredRouteQuery.java`、`port/NotificationDeliveryTargetCatalog.java`；app 新 `notification/messaging/` 适配器与配置、`notification/web/NotificationDeliveryOptionsController.java`；messaging 引用/归档扩展。

**Interfaces:**
- `ConfiguredMessageTargetAuthority.requireUse(MessagePublishCommand command, String code): void`；`MessageTargetSelector.ConfiguredTarget(code, authority)` 仅 Java 使用。
- `ConfiguredAsyncJobTargetProvider.supports(AsyncJob job): boolean`、`select(AsyncJobAdmission admission): MessageTargetSelector`；SYSTEM 非空引用且唯一 provider 才能进入，其他调用沿原命名/默认路径。
- `NotificationConfiguredRouteQuery.requireForJob(SecurityContext context, Long deliveryId, Long jobId, String bindingCode)` 返回核实的不可变通知来源，检查 request/delivery/job/ruleRevision、EVENT、App/租户、编码和首次受理。
- `GET /api/v1/notifications/delivery-options?keyword=&pageNo=1&pageSize=20` 返回运行模式、`canSelectTarget`、默认目标及候选 PageResult；候选为字符串 code/name/Broker/Topic，服务端过滤。
- 核心归档通过通用外部引用端口查询已发布规则，app 承担跨能力装配。

- [x] 写失败测试：普通 SYSTEM NamedTarget 仍拒绝、无 provider/多 provider/假来源/跨 App/手动请求伪装全部拒绝；正确持久来源可选且不需要冒充用户。
- [x] 写失败测试：使用权限但无管理 read 权限的分页候选；无使用权限仅默认；错误通道、DIRECT、停用连接/目标不进入候选；发布引用阻止归档。
- [x] 运行红灯，最小实现共享锁协议与查询端口；app 来源查询不依赖通知调度服务，消除装配环。
- [x] ApplicationContextRunner 与应用 smoke 验证扩展注入、空配置启动、THREAD、MQ 缺核心机制拒绝；定向测试通过提交。

## Task 3: 规则发布、事件受理与跨环境安装

**Files:** `NotificationApplicationService`、`MessageEventRulePublicationCoordinator`、`MessageRuleValidator`、`MessageRulePortableContent`、`MessageRuleCapabilityCatalog`、`MessageEventRuleInstallationService`；app `NotificationEventRuleController`、metadatarelease 的规则 Contributor/映射；通知来源查询及事务测试。

**Interfaces:** Create/Update/Validate/View 增加 `mqBindingCode`；试发送使用测试版本目标及调用用户；正式触发在同一事务锁定所选发布投影，保存请求来源，再调用现有通知 dispatch/async-job 首次绑定。

- [x] 写失败测试：默认 Kafka、规则 RocketMQ 的 EVENT/ACTION 选择；payload 中目标无效；草稿不影响正式；发布新目标只影响新请求；停用目标无半成品；现有默认与 THREAD 规则不回归。
- [x] 写失败测试：发布并发受理的一致来源；跨租户/App 拒绝；归档/解除引用；v1 内容保留；v2 导出为 TEXT 目标引用，目标环境缺失/错误通道/越权拒绝，正确映射成功。
- [x] 跑红灯后实现，复用既有发布头、内容历史、portable reference 与请求/任务锁；不把配置授权写入公开 payload 或 ThreadLocal。
- [x] 运行 notification、app 通知 MVC/metadatarelease/装配/PostgreSQL 相关定向测试，提交。

## Task 4: 规则与正式手动发送 UI

**Files:** `shared/api/notificationApi.{ts,test.ts}`；新 `features/messages/NotificationMqTargetSelect.{tsx,test.tsx}`、`ManualNotificationModal.{tsx,test.tsx}`；规则编排表单的共享部分移入 `features/messages/`，保留页面组合入口；`pages/messages/{MessageEventRuleModal,MessagesPage}` 与既有交互/权限测试；对应 hooks。

**Interfaces:** API 增加 `mqBindingCode` 的严格可空解析、`listNotificationDeliveryOptions(query)`、`sendManualNotification(payload)`；共享选择器接收字符串 code/value、onChange，管理 mode/权限/有界候选与请求 epoch。手动发送复用同一模板/收件人编排能力，正式 endpoint 和稳定草稿幂等键。

- [x] 写失败测试：规则创建编辑回显/清除/保存/发布；分页搜索、错误重试、无权限默认、停用保留、关闭或会话改变后的迟到响应；数值 ID 拒绝。
- [x] 写失败测试：记录页权限按钮、正式多渠道/模板与收件人请求、同步重复点击、409/网络失败保留草稿/key、受理提示及记录刷新、关闭/返回和 dirty 保护。
- [x] 跑前端聚焦红灯；按既有 Ant Design 和原型实现，不复制复杂表单逻辑，不让 feature import page。
- [x] 聚焦测试、lint/typecheck 与正式页面桌面/320px/键盘/错误和真实受理浏览器闭环通过后提交。

## Task 5: 原生 Broker 规则链路与全量交付

**Files:** 扩展 `NotificationBrokerAcceptanceSupport` / 原生独立进程 fixture，Kafka/RocketMQ 测试；新增本轮验证记录及 evidence；更新 messaging 指南、环境说明、数据初始化/清单、质量门禁、AGENTS 和验证索引。

- [x] 先加失败验收：两种 Broker 各有非默认规则目标，真实事件 → 已发布规则 → 请求来源 → job pin → Outbox → Broker → 消费 → 最终通知，保留实际 SYSTEM 来源。
- [x] 验证重复事件与 wire replay 只产生一次效果、失败重试、旧任务在规则/默认切换后不改投、生产/消费分离与新 PID 恢复；归档引用与角色权限不回归。
- [x] 冻结正式源码，顺序运行 Java 21 `mvn -f backend/pom.xml clean test`；同时可独立执行全前端 lint/typecheck/test/build、设计门禁与静态检查；记录自然退出、XML、源码/日志摘要和显式外部跳过，失败保留后仅补验受影响范围。
- [x] 执行 `python3 scripts/check_no_physical_foreign_keys.py`、文档链接与 `git diff --check`；检查主工作区前后状态。
- [x] 一次独立全分支代码审阅；只修正实际问题并补测。将实际范围、失败/闭合与未验证边界写入报告，提交实现和证据。

## Self-review / execution

上述任务覆盖设计所有章节：数据/历史 Task 1，最小权限与 SYSTEM/归档 Task 2，事件与安装 Task 3，页面 Task 4，真实链路和交付 Task 5。五条 Review Focus 分别落入指定任务的失败测试；通用机制由本模块端口拥有，通知策略只在通知与 app 装配。当前会话采用 Native 实施，最终独立审阅。
