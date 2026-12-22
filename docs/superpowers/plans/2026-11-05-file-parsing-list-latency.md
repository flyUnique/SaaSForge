# File Parsing List Latency Implementation Plan

> **For agentic workers:** Use superpowers:executing-plans for inline implementation and verification. Steps use checkbox syntax.

**Goal:** Reduce measured list-query round trips and repeated profile materialization while separating PostgreSQL execution, JDBC/authorization wall time and host pressure.

**Architecture:** Batch group/candidate and frozen profile-binding reads for the already scoped page. Reuse loaded profiles only inside one batch and validate each request/group/candidate/target separately. Keep single-request, mutation, execution and recovery eligibility paths unchanged.

**Tech Stack:** Java 21, Spring/MyBatis, PostgreSQL, JUnit/Mockito/Testcontainers, Chrome/CDP, temporary local JVM instrumentation.

**Spec:** User's direct implementation request; previous acceptance（历史资料已从开源副本移除） and [data scope](../../architecture/app-tenant-data-scope.md).

## Global Constraints

- Preserve source and every frozen target READ, current publication, exact binding and trusted App/tenant/session checks. No authorization cache across calls.
- Preserve all response fields, count/order/filter/pagination, retry/cancel decisions, unknown-call facts and formal execution semantics.
- No schema change, new permission or host-service tuning. No other task's process or dependency container may be stopped.
- Local master integration and owned application restart only after tests/browser comparison. No remote push.

## Review Focus

- Empty or out-of-range pages must not issue unbounded IN queries; invalid/mixed/foreign scopes must fail closed.
- Batched results belonging to another request, App or tenant must never be silently assigned to a visible row.
- A shared profile must still match each frozen handler; null root and conflicts retain their existing meaning.
- Retiring a profile or revoking any target between calls must be observed on the next request.
- Query-count improvements are deterministic; timing samples under different host loads must not be called a capacity/P95 guarantee.

### Task 1: Diagnose and batch page authorization facts

**Files:** FileParseQueryApplicationService; FileParseStageWorkspaceLoader; Group/Candidate repository ports and MyBatis adapters; FileParseRoutedReviewAndQueryTest; batch repository PostgreSQL tests.

- [x] Record same-data browser baseline, per-request wall/CPU/JDBC and authorization timings, actual query counts, PostgreSQL EXPLAIN ANALYZE and host/JFR facts without logging arguments or SQL values.
- [x] Add a failing list regression proving singular group/candidate reads no longer scale with page rows; add denied/foreign/empty-page cases.
- [x] Add scoped batch repository contracts and implementations, retain complete domain decoding, validate all returned owners before use, and use them only for list access.
- [x] Run focused query/security and real PostgreSQL batch tests; preserve existing single-request paths.

### Task 2: Share frozen profile reads within the list operation

**Files:** FileParseDocumentProfilePort; DelegatingFileParseDocumentProfiles; FileParseGroupProfileService; FileParseExecutionUnitRepository/MyBatis adapter; GroupProfileServiceTest and PostgreSQL binding tests.

- [x] Add RED tests for multiple requests sharing one current profile load, a single binding batch, null roots, independent frozen handlers, foreign scopes and next-call retirement.
- [x] Implement per-operation profile reuse and exact scoped batch binding query, leaving mutation/execution behavior unchanged.
- [x] Run the profile/query/security/recovery suites and application HTTP/context checks against packaged final source.

### Task 3: Verify and deliver

- [x] Repeat browser/network/probe measurements on final code with identical data and request parameters, separate instrumented/uninstrumented and cold/warm observations.
- [x] Review the diff independently, run no-FK/diff checks, verify artifact/IAM resources and unchanged data/dependencies.
- [x] Commit and integrate local master; restart owned backend/frontend, recheck browser/health/artifact and data fingerprints; remove temporary probe and isolated resources.
- [x] Record results and limitations in a scoped acceptance report; leave both worktrees clean.

**Acceptance:** List latency report（历史资料已从开源副本移除）.
