# Notification MQ delivery implementation plan

**Goal:** Configurable THREAD/MQ notification sending through the existing async-job channel, with durable admission, retries, scoped deduplication and restart recovery.

**Spec:** [Design](../specs/2026-11-05-notification-mq-delivery-design.md).

**Execution:** Inline implementation in the existing isolated worktree, branch `codex/notification-mq-delivery`. Preserve the main workspace and previous acceptance artifacts. This request authorizes implementation and controlled tests; it does not add a service deployment or a new push request.

## Task 1 — configuration and notification job contract

- [x] RED: adapter and ApplicationContextRunner tests for default THREAD, MQ, invalid modes, positive execution timeout, persisted source App/tenant and missing MQ capability.
- [x] GREEN: add NotificationDeliveryProperties, wire the existing dispatch port, preserve job type/payload/idempotency, enable persisted timeout recovery for new jobs.
- [x] Add app assembly validation for reliable MQ prerequisites and application-level smoke coverage.

## Task 2 — transactional MQ admission

- [x] RED: transactional tests prove MQ Outbox is admitted before commit and rolled back together with the task; THREAD execution remains after commit.
- [x] GREEN: adjust transaction-aware trigger and unified async-job publisher without business-specific code in messaging or async-task.
- [x] Preserve generic DIRECT post-commit behavior and existing App/tenant contracts.

## Task 3 — retry and recovery routing

- [x] RED: MQ runnable jobs must be published through their trigger; no local Handler invocation by the due scanner.
- [x] GREEN: wire the trigger into the production scheduler while preserving paging, fairness and non-MQ behavior.
- [x] Verify failed publication does not execute the job locally or erase its durable runnable state.
- [x] Add scoped version-CAS for ordinary notification claim/completion and prove a stale provider result cannot overwrite a newer attempt; retain secret-specific guards.
- [x] Add one-inbox-per-delivery uniqueness and idempotent admission, preserving read/archive state; verify scope, claim version and concurrent root deletion on real PostgreSQL.

## Task 4 — real notification acceptance

- [x] Extend/reuse the test-owned Broker fixture and child-JVM mechanism; use real notification, async-task and messaging production components.
- [x] Kafka and RocketMQ: transactional rollback, real outage/retry, actual channel failure/retry, duplicate messages and scoped task effects.
- [x] Verify producer-only backlog reaches the first consumer without a Broker restart; use a default RocketMQ initial-offset policy that preserves this delivery, existing offsets and custom factories.
- [x] SIGKILL and new-JVM recovery at producer and consumer/job boundaries, including completed delivery deduplication.
- [x] Keep original RED and GREEN reports, process/Broker logs and scoped database snapshots; acceptance cases must not skip.

## Task 5 — full verification and delivery evidence

- [x] Run relevant notification/async-task/messaging tests and application contexts, then Java 21 full backend clean test.
- [x] Run zero-FK/baseline, whitespace and relative-link checks; review and repair material findings.
- [x] Document configuration, exact commands, raw/effective outcomes and material protocol limits. Preserve unrelated workspace changes.

**Evidence:** Acceptance report（历史资料已从开源副本移除）, structured outcomes（历史资料已从开源副本移除）. Original full clean test exit1 is retained; the affected post-fix and strict backlog reruns passed, with exact source exceptions and combined coverage recorded.
