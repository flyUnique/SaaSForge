# Notification HTTP Callback Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkboxes for tracking.

**Goal:** Add the approved HTTP_CALLBACK notification channel using shared HTTP/credentials and immediate unified AsyncJob execution.

**Architecture:** Notification owns durable acceptance, physical send facts and reconciliation. Shared HTTP exposes an explicit lifecycle and bounded deadline without knowing notification state. An app-owned policy authorizes persisted notification execution independently of the submitter's session.

**Tech Stack:** Java 21, Spring Boot 4, PostgreSQL/Flyway, MyBatis, React/TypeScript.

**Spec:** [Approved design](../specs/2026-11-07-notification-http-callback-design.md).

## Global Constraints

- New generic channel only; preserve existing INBOX/EMAIL/SMS/DINGTALK protocols and explicit MQ routing.
- One notification.send-delivery Job per generation; no nested HTTP Job or new scheduler. Unified scanner remains 30 seconds.
- HTTPS POST deterministic JSON v1, maximum 2 MiB, fixed target/body/key. Known non-2xx never automatically replay.
- DISPATCHED without known response means UNKNOWN; RETURNED only republishes locally. Secret UNKNOWN erases plaintext recovery immediately.
- Immutable generation deadline (default five minutes including queue); maxAttempts=3, retryOnTimeout=false.
- Trusted App/tenant and SYSTEM/null actor throughout. No physical foreign keys, no historical migration edits, no plaintext secrets in new records.
- Default proof provider cannot permit UNKNOWN replay. Local acceptance reconciliation requires separate permission and immutable action.

## Review Focus

- Observer persistence errors after a response must never masquerade as NOT_SENT (Task 1).
- Ordinary AsyncJob backoff must not extend the owner deadline (Tasks 2/3).
- Old attempt/cancel hooks cannot publish over a new generation (Tasks 2/3).
- Public dispatch, receipts and generic Job controls cannot bypass UNKNOWN (Task 4).
- Two Apps and two tenants cannot share target, credential authority or delivery state (Tasks 2/4/5).

### Task 1: Shared HTTP dispatch lifecycle

**Files:** http-client `port/HttpInvocationLifecycle.java`, `core/service/HttpInvocationService.java`, `core/service/HttpInvocationServiceTest.java`.
**Interfaces:** Produces `invoke(HttpCallContext,HttpCallRequest,Instant,HttpInvocationLifecycle)`; lifecycle `beforeDispatch()` and `responseReceived(int)`; old two-argument invoke remains unchanged.
- [x] Add failing tests for denied admission/no transport, durable dispatch before transport, response-status observation including RESPONSE_RECEIVED exceptions, post-dispatch observer failure UNKNOWN, and caller deadline capping authentication/transport.
- [x] Run `mvn -f backend/pom.xml -pl saasforge-modules/http-client -am -Dtest=HttpInvocationServiceTest -Dsurefire.failIfNoSpecifiedTests=false test`; observe RED.
- [x] Implement explicit lifecycle/default no-op and deadline minimum, preserving authentication cleanup.
- [x] Run the HTTP module test suite; commit `feat(http-client): expose bounded invocation lifecycle`.

### Task 2: Scoped HTTP notification facts and account contract

**Files:** notification domain/http, port/NotificationHttpRepository.java, adapter/persistence/jdbc/JdbcNotificationHttpRepository.java; account commands/entity/mapper/service; new Flyway migration and schema/audit/retention catalogs.
**Interfaces:** Produces immutable `NotificationHttpDelivery`, `NotificationHttpAttempt`, `NotificationHttpReconciliation`, phase enums; repository methods explicitly receive appId/tenantId and lock by Job -> parent request -> binding -> attempt.
- [x] Add RED tests for deterministic envelope, target validation, account secret rejection, immutable deadlines, UNKNOWN/RETURNED transitions, two-App/two-tenant reads and CAS fences.
- [x] Implement HTTP_CALLBACK / HTTP_CALLBACK_TARGET / UNKNOWN, typed account Profile/path and trusted maintenance authors. Preserve source-compatible constructors for existing channels only.
- [x] Append migration for channel CHECKs, account uniqueness and three technical/action tables; register tables and immutable audit categories with retention guards.
- [x] Run domain/repository/Postgres tests and zero-FK/baseline checks; commit `feat(notification): persist HTTP target and send facts`.

### Task 3: Immediate Job acceptance and bounded owner execution

**Files:** notification application/http, adapter/channel/http, adapter/messaging, port/SendMessageCommand.java, application/DispatchMessageDeliveryCommand.java, NotificationApplicationService.java; http-client dependency and notification auto configurations.
**Interfaces:** Produces `NotificationDeliveryExecution` (jobId, physical attempt, generation, delivery claim version, fixed deadline, executionReference); `NotificationHttpExecutionService` acceptance/authorization/lifecycle/recovery; `NotificationExecutionContextPort` restores trusted runtime scope.
- [x] Add RED tests for atomic submission, no dispatch before commit, same-generation dedupe, maxAttempts=3/retryOnTimeout=false, explicit MQ preservation, fixed deadline, replay denial, RETURNED local publication, secret UNKNOWN wipe and stale-generation hooks.
- [x] Schedule HTTP jobs with `notification:delivery:<id>:http:<generation>`, bind Job before after-commit trigger, payload only deliveryId; leave non-HTTP submission unchanged.
- [x] Carry execution explicitly to the HTTP channel; validate frozen account/Profile before credential preparation and again before transport; record DISPATCHED transaction before network and RETURNED before publication.
- [x] Reuse the existing recovery hook/contributor for PREPARED/NOT_SENT, DISPATCHED UNKNOWN and RETURNED publication; no new timer. Map known non-2xx to permanent FAILED and uncertain effects to owner UNKNOWN/Job permanent failure.
- [x] Run notification, HTTP, async-task and auto-configuration tests; commit `feat(notification): execute HTTP deliveries through immediate AsyncJob`.

### Task 4: App authorization and guarded management APIs

**Files:** app credential/http execution-owner registry, app notification config/web, AsyncJob API guards and notification controllers; reconcile permission migration.
**Interfaces:** App policy authorizes only the persisted current RUNNING notification Job/attempt/generation and bound Profile; default terminal-not-accepted proof port rejects replay. Reconcile command includes expectedVersion/actionKey/evidence.
- [x] Add RED WebMvc/security tests for forged job payload/control, manual/batch/test dispatch enqueue-only, receipt bypass, independent Bearer reconciliation permission and cross-scope denial; valid background delivery survives logout while revoked target/credentials deny.
- [x] Register strict notification execution policy, resolve real IAM App/tenant; retain current direct HTTP/scheduled/OAuth policies.
- [x] Implement read detail facts plus immutable idempotent local accept/continue/abandon reconciliation; safe resume is hidden without verified proof and cannot recover erased secrets.
- [x] Run app context smoke and focused authorization/controller tests; commit `feat(notification): guard HTTP job ownership and reconciliation`.

### Task 5: Console workflow, verification and delivery evidence

**Files:** platform-console notification API/types/models and messages account/template/test/detail components; notification and HTTP capability docs; acceptance report.
**Interfaces:** Typed HTTP Profile/path and target options; Job/fact/status display; distinct SENT/DELIVERED/UNKNOWN; unknown has owner reconciliation only, no normal retry.
- [x] Add RED component/parser tests for HTTP account/target setup, immediate accepted Job link, UNKNOWN details/reconciliation and old channel behavior.
- [x] Implement using existing components and APIs, without credential duplication or raw arbitrary URL input.
- [x] Run frontend lint/typecheck/test/build/design checks, backend reactor tests, zero-FK and diff checks. Record environment failures by name; existing MQ OOM is not a green full-suite claim.
- [x] Build isolated runtime and verify through real browser against controlled HTTPS endpoints: configured Profile/credential, immediate delivery, OAuth obtain/refresh/callback, known non-2xx, UNKNOWN no replay, logout/disable checks; scanner stays 30 seconds and no acceptance scheduled plans.
- [x] Request fresh-context whole-branch review; fix material findings with regression tests, record exact evidence and commit final docs. Do not push without a new explicit request.


## Independent implementation evidence (2026-11-07)

Implementation commits: `7dc9a650`, `f5f3fa67`, `c7dfbcb2`, `52ff84ae`, `a3aad384`.

The schema and execution work for Tasks 2/3 was committed together; retention, APIs and console followed in the third checkpoint. Review fixes include secret ciphertext commitments, expiry/late-response publication fences, absent-fact handling and owned Job controls. Browser acceptance additionally corrected queued test-send status/target labels. A bounded follow-up review found and then confirmed resolution of reversed owner/Profile locking; a real PostgreSQL deadlock RED/GREEN test and live shared-Profile fanout cover it.

See the acceptance report（历史资料已从开源副本移除） and safe evidence（历史资料已从开源副本移除）. Actual process kills cover PREPARED, DISPATCHED and RETURNED: 0 calls/NOT_SENT, 1 call/UNKNOWN and 1 call/local PUBLISHED respectively after original deadlines and the unchanged30s scanner. Temporary DB pause fixtures were removed, with no production hooks. The broad backend gate is recorded separately from the final affected-code tests and the previously accepted MQ environment boundary. Work stays on this feature branch; no main merge or push requested.

Final verification fixture checkpoint: `755673a0`. Frontend 3810 tests pass; final backend results combine 14880 passes and four explicit external-service skips across 2397 class summaries. Initial broad failures are retained, with 46 focused tests and 24 Docker-availability rechecks all passing; no single full-green reactor claim. The four-cluster MQ acceptance remains excluded. See the report for commands, counting method and exact boundaries.

## Master delivery (2026-11-08)

The user explicitly authorized merging this change and its acceptance documents into master and pushing. The first integration with `e92334bf` passed a complete clean reactor, including the four-cluster case. Final integration follows master `6a37fb0c` and its shared target-driven routing: explicit/default targets use MQ, absent targets use THREAD, unavailable configured defaults reject new admission, and replay retains its original Job. Only the unshipped HTTP migration is moved after the delivered master tail; the final chain has63SQL files. Latest-tree affected tests, focused fixture closure and native Broker checks are recorded separately from the earlier full snapshots in the master delivery report（历史资料已从开源副本移除）. The feature-only and MQ exclusion statements above describe the earlier independent implementation, not the current delivery boundary.
