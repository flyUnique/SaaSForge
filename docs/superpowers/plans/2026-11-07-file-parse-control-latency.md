# File Parse Control Latency Implementation Plan

> **For agentic workers:** Use superpowers:executing-plans for inline execution; use superpowers:requesting-code-review before integration. Track each step below.

**Goal:** Remove the scan-sized waits that amplify bounded Flow resumptions, while preserving OCR call identity, durable claims, scopes and control deadlines.

**Architecture:** Reuse AsyncJobHook and the transaction-aware trigger. A bounded, version-aware THREAD wakeup adapter uses a managed timer only to dispatch into the existing execution router. Flow child jobs use THREAD; durable scanning remains recovery fallback. The two-second shared Flow budget remains unchanged.

**Tech Stack:** Java 21, Spring Boot 4, PostgreSQL, existing AsyncJob and file-parsing modules.

**Spec:** User-authorized diagnosis/fix of the 448041ms / 13-resumption layout request, with same-file verification and master delivery; existing [Flow contract](../../foundation/file-parsing/stage-tool-flow.md) and [AsyncJob persistence contract](../../foundation/async-task/persistence-design.md).

## Global constraints

- Native UNKNOWN is never automatically redispatched; native origin remains the real persisted AsyncJob claim.
- Keep App/tenant scope, requester/executor semantics, claims, cancellation and deadlines intact.
- No migration, baseline rewrite, local environment change, timeout extension or business adoption.
- Timer callbacks do no business execution inline; use the existing router and worker's fresh durable claim.
- Timer registration is best effort; overflow/rejection leaves durable PENDING state recoverable by the scanner.

## Review focus

- Rollback registers no wakeup; child execution sees committed owner and current_job_id facts.
- Older notifications and callbacks cannot remove or replace newer registrations.
- Concurrent scanner/timer execution cannot claim the same job twice or replay OCR.
- Cancellation, terminal state and not-before time are rechecked by the real worker.
- Timer lifecycle, bounded capacity and executor rejection cannot change persisted success/pending into failure; existing scheduled-task scheduler wiring remains separate.

## Task 1: Restore due-time THREAD continuation

**Files:** AsyncJobHook, AsyncHookDispatcher, AsyncJobResultTransitionService; new DeferredThreadAsyncJobTrigger and AsyncJobThreadRescheduleHook under async-task/adapter/trigger; AsyncTaskRuntimeAutoConfiguration; corresponding adapter/core/context tests.

**Interfaces:** `onRescheduled(AsyncJob)` fires after persistence. The deferred trigger implements existing `AsyncJobTrigger`, wrapping the immediate THREAD trigger with `ScheduledExecutorService`, injected Clock and bounded capacity. The reschedule hook resolves the outer transaction-aware trigger lazily.

- [x] Establish existing coordination baseline: 81 tests passed. Preserve the original 448041ms evidence and temporary timing runs (132s/5 and 90s/4).
- [x] Measure and review the missing continuation path: child jobs are SCHEDULED; RESCHEDULE persists PENDING without wakeup; requested 2s continuations wait for 30s scans. Temporary trace observes CONTROL budget exhaustion. Remove trace code before repair.
- [x] RED: exercise a real worker rescheduling twice and then succeeding without invoking scanner; assert callbacks occur after persistence and no early claim occurs.
- [x] RED/GREEN: test duplicate/out-of-order registrations, stale callbacks, cancellation, capacity, rejection and close cleanup with controlled timer/Clock; add transaction rollback/commit tests.
- [x] Implement post-persistence hook, bounded adapter and managed private ScheduledExecutorService holder; preserve existing TaskScheduler bean selection and default execution lanes.
- [x] Run core/adapter/context tests and the file-parsing coordination baseline.

## Task 2: Dispatch Flow children after commit

**Files:** FileParseFlowNodeJobSubmission and adapter/PostgreSQL tests; FileParsingCapabilityContextSmokeTest.

**Interfaces:** Existing `ensureNodeJob(run,node)` and `submitOrGetWithDeadline` retain idempotency key, scope, requester and exact deadline; select THREAD execution.

- [x] RED: demonstrate a ready child remains unexecuted without a scan in the old SCHEDULED path.
- [x] Switch to THREAD and prove commit visibility, rollback safety, scanner/timer duplicate claims and one OCR provider invocation across continuation/recovery.
- [x] Run related native/Flow tests and application context smoke tests; independently review the final source diff. Correct SCHEDULED-only test fixtures, preserve controlled claims and prove real PostgreSQL post-commit dispatch (34 tests passed).

## Task 3: Same-file runtime acceptance and delivery

**Files:** New scope report and structured evidence; update relevant existing documentation links.

- [x] Run backend `clean test`, no-physical-FK and diff checks; report all failures. Full run: 14912 cases, 1 failure/3 errors/4 conditional skips, exit 1. Fix the private THREAD fixture; exact four-case rerun passes, production unchanged; latest per-case results: 14908 passed, 4 conditional skips. Preserve raw failures separately.
- [x] Build the repaired runtime from a frozen source snapshot; publish the technical verification configuration through normal API with current implementation fingerprints.
- [x] Run the same 1000x500 PNG (SHA-256 2d3ec2adee98bb313c2fea79288a1173ea82199ce60aaef2a1cd8fd7ba037b25) in cold and warm formal requests; record times, resumes, native identity/attempt/provider-call counts and released leases.
- [x] Verify READY candidate values and all three source coordinate highlights; retain historical requests/versions and failed diagnostic admission facts.
- [x] Commit only scoped source/tests/docs, merge into clean local master, rebuild/restart delivered master, confirm identical tested source and healthy services, push and verify remote SHA.

Delivery evidence: repair `7f534cff`, merge `0c3b1783`; all 9139 tested source hashes match. Delivered master formal request `2119139149549178882`: 11272ms, four parent executions, one OCR call, READY candidate and three verified coordinate highlights. Rebuilt service is healthy; first delivery checkpoint `4de50cdc7770691208060d881598dbc020a05b00` was pushed and independently matched `refs/heads/master`. This final checklist update changes documentation only.
