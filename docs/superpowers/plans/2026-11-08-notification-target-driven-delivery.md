# Notification Target-Driven Delivery Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** Remove the notification mode environment switch and derive THREAD/MQ from persisted named or APP-default MQ targets without fallback on invalid configuration.

**Architecture:** Retain default-target identity independently of availability and expose a generic three-state lookup through messaging's existing use catalog. A notification-owned routing port resolves new admissions inside their transaction; async-job retains mode and exact target for retries. Existing UI selectors and binding details expose automatic routing and explicit default cancellation.

**Tech Stack:** Java 21, Spring Boot 4, MyBatis-Plus, PostgreSQL/Flyway, React/TypeScript strict, Ant Design.

**Spec:** [Approved design](../specs/2026-11-08-notification-target-driven-delivery-design.md). User approved implementation on 2026-11-08; execute natively in this session, with independent whole-branch review at the end.

## Global Constraints

- 指定 MQ 目标或当前 App 已配置默认目标时走 MQ；两者都未配置时走 THREAD；目标失效报错，不降级。
- 不新增 App 级 THREAD/MQ 策略表、策略开关或设置页面。
- 不从旧环境变量、历史任务或动作日志重建默认选择；已受理任务沿用原模式和精确目标。
- notification 只声明自身路由端口，不直接查询 MQ 表；跨能力实现由 app 装配。
- 所有已交付 SQL 原字节不变；不新增物理外键。
- Maven 串行并冻结输入；保留自然退出、日志和 XML；不停止其他工作区服务。
- Current branch `codex/notification-delivery-routing-policy`, base `0051e6cb`; preserve main workspace; no merge/push authorization for this new implementation.

## Review Focus

- Default exists but its connection or precise revision is unavailable: admission must fail, including users without named-target permission (Tasks 1–2).
- Preview races with clear/set/disable: database admission locks, not a browser result, select the final mode for every delivery (Task 3).
- An idempotent replay after target revocation: return the original admitted request without new routing (Task 3).
- A THREAD preview with usable named targets: selector remains usable, and failed/stale requests do not clear selected values (Task 4).
- Worker restart with an old accepted mode: current default, legacy environment properties and disabled local consumption cannot reroute execution (Task 5).

---

### Task 1: Preserve and explicitly clear default-target identity

**Files:**
- Modify messaging/core `MessagingBinding`, `MessagingBindingService`, `MybatisPlusMessagingBindingRepository`.
- Modify app `messaging/web/MessagingBindingController`.
- Add one timestamped Flyway migration after the existing 61 migrations, changing only the default-state CHECK.
- Test messaging/core `MessagingBindingServiceTest`, `PersistentMessagingTargetTest`; add app `messaging/TargetDrivenDefaultPostgresTest`.

**Interfaces:**
- `MessagingBindingRepository.findDefault(MetadataOwner, String)` returns configured default including DISABLED, not just available default.
- `MessagingBindingService.clearDefault(SecurityContext, MetadataOwner, Long id, long expectedVersion)` returns `MessagingBinding` and uses existing `messaging:binding:default` authorization.
- `POST /api/v1/messaging/bindings/{id}/clear-default?scope=APP` consumes existing string `VersionRequest`.

- [x] Write regressions: disabling default preserves `defaultTarget`; archive is rejected until explicitly cleared; clear is CAS-protected/idempotent and preserves creator; setting a replacement clears an unavailable old default and writes correct SET_DEFAULT action facts.
- [x] Run the core tests RED with the standard evidence runner; verify failures are the new assertions.
- [x] Implement: allow default only when non-ARCHIVED with non-null active revision; disable retains marker; clear uses owner/channel then target lock; archive rejects default. Preserve unique default indexes. Append migration and genuine SYS_USER audit tests for two Apps and GLOBAL.
- [x] Run core and real PostgreSQL tests GREEN, including wrong owner, stale version, duplicate default and schema checks. Update migration manifests/current-count assertions while preserving pinned historical targets.
- [x] Commit the tested mechanism and API.

### Task 2: Expose configured-default state and notification routing

**Files:**
- Modify messaging/core `port/config/MessagingBindingUseCatalog`, `MybatisPlusMessagingBindingUseCatalog`, persistence auto-configuration.
- Create notification `port/NotificationDeliveryRouting.java`.
- Create app `notification/messaging/MessagingNotificationDeliveryRouting.java`.
- Modify app `MessagingNotificationDeliveryTargetCatalog`, `NotificationMqRoutingConfiguration`, notification `NotificationDeliveryTargetCatalog` and metadata binding provider.
- Test core catalog/context and app `NotificationMqRoutingConfigurationTest`, `MessagingNotificationDeliveryRoutingTest`, `MqRuleReferenceBindingProviderTest`.

**Interfaces:**
- Catalog: `DefaultState { UNCONFIGURED, AVAILABLE, UNAVAILABLE }`; `DefaultSelection(DefaultState state, String code, Target target)` with state/value validation.
- `defaultSelection(Long appId, String channel)` is read-only; `lockDefaultSelection(Long appId, String channel)` requires the owning write transaction and acquires existing default-channel lock.
- `NotificationDeliveryRouting.resolve(SecurityContext, String mqBindingCode): AsyncJobTriggerMode` resolves new admissions; the standalone notification module retains a declared thread-only implementation. App always wires the database-backed implementation, so missing app dependencies fail assembly.
- `Options.defaultState` adds the three-state string; `mode` is derived from selected code and current default; `canSelectTarget` is independent of mode.

- [x] Add RED tests for all route matrix rows, two Apps, GLOBAL exclusion, catalog read failure, invalid default, named target with invalid default, and preview without write locks.
- [x] Implement catalog lookup: configured default identity first, then existing usable-target checks; absence alone produces UNCONFIGURED. Acquire channel lock only for actual default-route admission. Named route is MQ and retains existing use/configured-rule authorization at target admission.
- [x] Remove environment-mode checks from selection and portable-reference validation. Keep actual metadata, capability and authorization checks; default selection remains available without named-target permission.
- [x] Run affected core, MVC/context, configuration/reference tests GREEN; mandatory app wiring must be covered with actual auto-configurations.
- [x] Commit.

### Task 3: Make admission transactional and remove the mode property

**Files:**
- Modify notification `AsyncJobMessageDeliveryDispatchPort`, `NotificationDeliveryProperties`, `NotificationRuntimeAutoConfiguration`, `NotificationApplicationService`.
- Remove obsolete app `config/NotificationDeliveryMessagingConfiguration` and replace its tests with actual admission/assembly coverage.
- Remove current property from `application.yml` and current environment/configuration documents.
- Test notification dispatch/service tests; app `NotificationManualTransactionIntegrationTest`, `NotificationAfterCommitIntegrationTest`, new `TargetDrivenNotificationAdmissionPostgresTest` and assembly smoke.

**Interfaces:**
- Dispatch constructor consumes `AsyncJobService`, execution-timeout properties, `NotificationDeliveryRouting`, and the actual qualified `AsyncJobTrigger`.
- `validateSelection` resolves mode and checks actual trigger support for a fresh request; `schedule` submits the resolved mode and original logical `mqBindingCode`, retaining exact async-job target binding.

- [x] Add RED tests: no mode property and no default => THREAD; named/default => MQ; unsupported MQ rolls back; no local fallback; stale legacy property cannot override database selection.
- [x] Move fresh-route validation after the existing idempotent-request lookup, retaining authorization/content checks. Verify replay returns original request after default clear/switch/revocation and creates no jobs.
- [x] Replace global mode with routing port calls; preserve execution timeout. Keep default-channel lock across whole request so multiple deliveries cannot mix modes. Remove obsolete startup validator and property/setter/getter, not task `trigger_mode` persistence.
- [x] Add real PostgreSQL latch tests for set/clear/disable racing admission; verify serialization and complete rollback. Cover old THREAD/MQ jobs after default change and actual execution/source App.
- [x] Run affected module and app scopes GREEN, commit.

### Task 4: Wire automatic selection and explicit cancellation into existing UI

**Files:**
- Modify `packages/platform-console/src/features/messages/NotificationMqTargetSelect.tsx` and its tests.
- Modify `shared/api/notificationApi.ts`, `shared/api/messagingApi.ts` and tests.
- Modify messaging `MessagingDetails`, `MessagingManager` and tests for clear-default action.

**Interfaces:**
- Notification delivery-options parser strictly accepts three default states and derived THREAD/MQ.
- Messaging action client supports `clear-default` with current string version and existing permission.

- [x] Add RED interaction tests for choosing named MQ from THREAD preview; default unavailable blocks automatic but valid explicit target works; read errors retain choices; mode changes do not regenerate manual idempotency keys.
- [x] Implement exact automatic option copy from design and state-specific descriptions. Keep request epoch, session/owner isolation, pagination, dirty and pending behavior.
- [x] Add real clear-default confirmation through existing Ant Design modal context, explicit effect text, cancel path, duplicate-submit lock, backend failure retention and CAS refresh. Default-disabled targets remain labelled default.
- [x] Run focused UI/API tests GREEN; then full lint, typecheck, test, build and `check:design`, commit.

### Task 5: Native acceptance, documentation and independent review

**Files:**
- Modify app native `NotificationBrokerAcceptanceSupport`, `NotificationBrokerAcceptanceProcess`, fixture setup to configure routing only through persisted targets; no notification mode property.
- Extend native Kafka/RocketMQ tests with target-driven cases and retain existing rule/retry/dedupe/new-PID assertions.
- Update current notification/messaging docs, env reference, schema counts/AUDIT-ACTOR-001 and README; write scoped verification report with raw evidence manifest.

- [x] Native tests: no default => THREAD; specified/default Kafka and RocketMQ => MQ; disabled default fails; clear default only affects new automatic requests; replay and retries preserve pins; separate producer/consumer restart and duplicate wire message produce one INBOX effect.
- [x] Run standard backend clean test after all code/review fixes are ready. Run complete affected broker classes (not skipped) with existing compact resource fixtures; preserve failures and source hashes, never overlap Maven or edit tracked inputs during it.
- [x] Verify full migration chain, original SQL bytes, no physical foreign keys, dual-App isolation and trusted actor facts. Verify real page at desktop/320px and keyboard; distinguish prototype/UI/API/Broker evidence.
- [x] Request fresh whole-branch review per executing-plans; fix substantive findings using RED/GREEN, then rerun affected scopes. Review Focus and all spec requirements must have test evidence.
- [x] Record actual scope/counts/skips and limits, validate docs/whitespace, commit. Report branch/commit and main-workspace preservation without merging or pushing.

## Actual verification record

The original clean and remaining-module runs exited1 and are preserved. Fixture corrections and complete-class reruns close their failures; final combined coverage is14919records/0failures/0errors/4external skips, not a second successful clean command. Full notification Kafka/RocketMQ classes13each and frontend3840 passed. Scope, exact receipts and rulings are recorded in the verification report（历史资料已从开源副本移除）. Keep this branch/worktree; do not merge or push.

## Subsequent authorized delivery

The user subsequently explicitly authorized merging into master and pushing while preserving the main workspace. The original implementation-only boundary above remains historical; see the master integration verification（历史资料已从开源副本移除） for the fresh merged-tree clean run and delivery process.
