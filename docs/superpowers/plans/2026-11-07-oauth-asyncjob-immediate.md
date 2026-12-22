# OAuth AsyncJob Immediate Execution Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Execute every native OAuth operation through the existing after-commit THREAD AsyncJob path, separate queue/total and execution deadlines, restore the local 30-second scanner and verify the full OAuth browser flow.

**Architecture:** AsyncJob owns execution lifecycle; oauth_token_operation keeps protocol/secret/fence facts. A persisted execution snapshot binds the actual Job attempt and fixed execution deadline; only the native Handler dispatches. Existing AsyncJobExecutionLane provides bounded executor isolation; existing hooks and scanning coordinate durable recovery.

**Tech Stack:** Java 21, Spring Boot 4, MyBatis-Plus, PostgreSQL/Flyway, existing React console, Playwright CLI.

**Spec:** [Approved design](../specs/2026-11-07-oauth-operation-dispatch-design.md).

## Global Constraints

- No new scheduler, queue-timeout, queue_deadline, EXECUTING state or async-task dispatch API.
- Token execution timeout remains 1..30 seconds/default 10; operation total deadline equals AsyncJob.timeoutAt exactly.
- UNKNOWN never replays; RETURNED recovery only republishes; code/Refresh Token family fencing is unchanged.
- Preserve trusted App/tenant, actual requester and separate SYSTEM Job/attempt execution source; no physical foreign keys.
- Append migration; never edit delivered SQL or baseline (54 at approval; 59 after preserving concurrent main MQ changes). Historical terminal facts retain missing execution fields rather than fabricated facts.
- Existing isolated worktree, inline implementation, one whole-branch fresh review. User explicitly approved implementation and local service/browser verification; do not pause for implementation-method approval.

## Review Focus

- Worker cancellation/attempt rollover while request preparation is blocked must prevent dispatch by the old physical attempt.
- Shared refresh family across different audiences must not consume the same Refresh Token concurrently.
- Job FAILED/TIMEOUT must not overwrite a durable RETURNED response or release an unknown refresh family.
- Full default executor starvation must not prevent native Token jobs from making progress.
- Microsecond database timestamp precision and historical terminal null execution snapshots must not widen a deadline or grant executable authority.

---

### Task 1: Persist actual native execution timing and ownership

**Files:** credential/core/oauth/model/OAuthTokenOperation.java; new OAuthOperationExecution.java; OAuthRefreshGrant.java; adapter/persistence/mybatis/oauth/{OAuthEntities,OAuthTokenOperationEntity,MybatisOAuthRepository,MybatisOAuthPlatformRecoveryScan}.java; adapter/maintenance/JdbcCredentialRetentionScan.java; new Flyway migration in saasforge-app.

**Interfaces:** Operation exposes timeout snapshot and optional execution (jobId, attempt, startedAt, deadline). `startExecution(jobId, attempt, now)` writes once with `min(now+snapshot,totalDeadline)`. Effective protocol deadline is execution deadline after start, total deadline before start. Refresh Grant can bind execution deadline under its existing operation/generation fence.

- [x] Write model tests: 20-second queue/60-second total/10-second execution, final 3-second cap, repeat/expired/foreign attempt rejection, historical terminal no execution authority.
- [x] Run model tests RED; add execution model and strict invariants, entities and mapping; append guarded migration that rejects active old operations/grants. Historical terminal fields remain null.
- [x] Run model/persistence tests GREEN, including dual App and snapshot roundtrip/CAS and baseline SQL validation. Commit.

### Task 2: Worker-only native dispatch and state recovery

**Files:** credential/core/service/{OAuthTokenService,OAuthAuthorizationService,OAuthTlsSupport}.java; port/oauth/OAuthExecutionContextPort.java; adapter/oauth/BoundedOAuthTokenEndpoint.java; testsupport OAuth fixtures; core/oauth tests.

**Interfaces:** `dispatchAndRecord(scope,operationId,jobId,attempt)` is the sole provider dispatch entry; execution port `requireRunningJob(scope,operationId,jobId,attempt)` fails closed and is checked before ownership capture and dispatch. `jobTerminated(scope,operationId,jobId,attempt)` coordinates facts without replaying. acquire only schedules/waits.

- [x] Add failing tests for queued operation retaining execution budget, acquire making no direct provider call, stale owner during preparation, queue/prepare NOT_SENT and grant release, UNKNOWN preservation, RETURNED recovery after deadlines.
- [x] Observe RED; wire creation total deadlines/timeout snapshots and single execution capture under existing lock order; all material/TLS/JWT/transport use actual execution deadline; remove caller dispatch.
- [x] Adapt test-only fixture demand execution to simulate the worker explicitly, not add production fallback paths. Update existing protocol fixtures and real PostgreSQL concurrency tests.
- [x] Run credential module tests GREEN. Commit.

### Task 3: Existing AsyncJob immediate execution and isolation

**Files:** app/credential/oauth/{OAuthNativeJobScheduler,OAuthNativeJobHandler,ManagedOAuthExecution,ManagedOAuthConfiguration}.java; new OAuthNativeJobHook.java and OAuthNativeExecutionLane.java; corresponding app tests.

**Interfaces:** Scheduler uses `submitOrGetWithDeadline(THREAD, maxAttempts=1, retryOnTimeout=false)`. ManagedOAuthExecution validates persisted actual RUNNING job, business/idempotency association and attempt. Handler passes jobId/attempt to core. Hook observes terminal jobs and invokes protocol reconciliation. Lane only routes the existing job type to a bounded executor.

- [x] Add failing real AsyncJob tests for afterCommit immediate execution, rollback, exact timeoutAt, duplicate wake, isolation/saturation, queue natural advance/rejection, stale Job attempt and terminal hooks.
- [x] Observe RED; implement adapters without changing async-task APIs/state machine. Add ApplicationContextRunner and application smoke coverage.
- [x] Run app OAuth/HTTP integration tests GREEN; real HTTPS test must use real THREAD triggers instead of manual worker.runById. Commit.

### Task 4: Full regression and whole-branch review

**Files:** current migration-count/schema documents and affected exact-count assertions; OAuth deployment docs; scope validation report.

- [x] Update migration counts/inventory and audit note for one additive technical-process migration; OAuth adds no table/permission; after preserving concurrent main MQ changes the current chain is 60 SQL/339 tables/346 permissions/367 directory rows.
- [x] Run Java 21 full `mvn -f backend/pom.xml clean test`; inspect every failure/skip. Run zero-FK/baseline, applicable script checks and git diff --check.
- [x] Record the user-approved scope closure: 14,830 tests finished with three stale assertions (fixed; 12 focused tests pass) and one MQ four-cluster failure caused by Docker Broker OOM. The user chose to close the OAuth delivery and retain this environment blocker. Experimental MQ changes were reverted; full regression is not declared green, and Docker capacity changes are outside this delivery.
- [x] Fresh whole-branch code review against approved design and this Review Focus; fix Important/Critical issues RED→GREEN with the relevant suite. Commit results and validation report.

### Task 5: Local runtime and browser acceptance at 30-second scanning

**Files:** local ignored runtime configuration/helper material, output/playwright/oauth-asyncjob-immediate-20261107, validation report.

- [x] Verify primary checkout/service ownership, preserve other workspaces/ports and keyring. Integrate verified code for the authorized local primary service, append migration after confirming no active old OAuth operation/IN_FLIGHT grant; rebuild/restart using normal local script.
- [x] Restore scanner schedule to 30 seconds through the owned application API/UI before the acceptance run. Token timeout stays 10 seconds.
- [x] Browser: new synthetic Basic/POST/public/private-key clients; query/form_post consent and callback; automatic client credentials/code exchange; real 30-second Token expiry, refresh rotation; remote revoke; UNKNOWN fault/no replay/re-authorize; confirm actual resource calls and DB protocol facts.
- [x] Revoke synthetic credentials/connections and disable test profiles/plans. Confirm scanner remains 30, strict Flyway, primary health UP, no pending native operations; save only sanitized evidence/screenshots and report actual scope. Commit safe delivery report; no unsolicited remote push.
