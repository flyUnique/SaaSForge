# HTTP Callback AsyncJob Implementation Plan

> **For agentic workers:** Use superpowers:executing-plans inline. Track completed steps and evidence in this plan's isolated ledger.

**Goal:** HTTP callbacks submit unified AsyncJobs immediately without requiring schedules; preserve 30-second recovery scan and verify OAuth2.

**Architecture:** http-client owns independent submission, payload validation, generic Handler and shared HTTP result execution. App supplies current-session/IAM authority and API. scheduled-task keeps only its trigger adapter and reuses the shared executor.

**Tech Stack:** Java 21, Spring Boot 4, AsyncJob/MyBatis/PostgreSQL, React/TypeScript/Ant Design.

**Spec:** ../specs/2026-11-07-http-callback-asyncjob-design.md

## Global Constraints

- THREAD dispatch after transaction commit; scanner ENABLED / 30 seconds; no independent scheduler.
- No new tables/migrations; AsyncJob technical audit retains real requester and separate SYSTEM execution.
- Explicit trusted App/tenant/session throughout; no client actor fields, secrets in payload or automatic UNKNOWN retry.
- Preserve existing scheduled callback semantics and original history; no push without a new request.

## Review Focus

- Generic job API must reject direct HTTP native type, manual replay and remote writeback.
- Job persisted scope/attempt/profile/request must match execution, current session and permissions must remain valid.
- Duplicate submission and uncertain browser response reuse one immutable request/key, mismatches fail.
- Scheduled callbacks keep their trigger record fence and use after-commit immediate dispatch.
- Cleanup preserves trigger/job/native UNKNOWN history and touches only this thread's fixtures.

### Task 1: independent HTTP asynchronous execution and optional scheduling adapter

Files: http-client core/service, adapter/asynctask, port and autoconfigure; app httpclient/config/web and credential/http; scheduled callback adapter/orchestrator; their focused and assembly tests.

- [x] Write failing tests for direct no-schedule invocation, THREAD, idempotency, cross-scope/stale-attempt rejection, UNKNOWN and protected API.
- [x] Run red tests; implement HttpCallbackExecutor, HttpCallbackService, HttpCallbackAsyncJobHandler and HttpCallbackExecutionContextResolver; port restores current trusted user/session in app.
- [x] Delegate scheduled HTTP transport/result handling, switch HTTP schedule jobs to THREAD; verify existing regression and assembly smoke.

### Task 2: browser submission entry and frontend regression

Files: HttpProfileManager, separate HttpCallbackDialog, httpProfileApi and their tests.

- [x] Write failing interaction/API tests; add bounded method/path/headers/body submission and immutable idempotency handling with existing editor/lock mechanisms.
- [x] Run frontend lint, typecheck, tests, build and design gates.

### Task 3: verification, local service and acceptance cleanup

- [x] Run Java 21 selected-module reactor clean test, no-FK gate, docs links and diff checks; record every environment failure with limits.
- [x] Review full diff; commit locally, integrate local master, build/restart primary service without touching secondary services.
- [x] Disable/archive owned old acceptance definitions/plans through service; preserve all job/trigger/native operation history.
- [x] Browser OAuth2 full flow using direct HTTP submissions only, scanner 30 seconds, no UNKNOWN replay; revoke/disable new fixtures.
- [x] Write scoped verification report, final review and evidence. No remote push requested.
