# Golden Read Performance Implementation Plan

> **For agentic workers:** Use superpowers:subagent-driven-development for independent frontend work and superpowers:executing-plans for backend implementation. Follow TDD and scoped review before integration.

**Goal:** Make Golden metadata browsing and polling fast without weakening authorization or changing execution, recovery, content proof or durable facts.

**Architecture:** Add an explicit metadata read authorization path. One HTTP operation owns its parsed revisions, validated native files and source/target Profile authorization memo; no cross-request, identity or tenant authorization cache. Keep the existing complete query/content/admission/cancel/resume paths. Add a Run snapshot HTTP read returning the existing Run view plus RunCase views in one operation; frontend polls only that snapshot with its existing abort, visibility, epoch, cancellation and backoff rules.

**Tech Stack:** Existing Java 21/Spring Boot/MyBatis/PostgreSQL and React/TypeScript/Vitest, no new dependency, schema or provider configuration.

**Spec:** User request in this chat; baseline evidence: primary repo logs/golden-latency-20261105/diagnosis.md and browser-timings.json (cases 6.453s, runs 35.403s, revisions 0.582/0.886s warm; historical 46-57s are not a repeatable baseline).

## Global Constraints

- Current trusted App/tenant/Bearer session, source and all producer/target business READ_SENSITIVE, active historical Profile identity and draft author stay enforced.
- Metadata reads still validate native File state, expected source bindings and immutable frozen identity. Content reads and commands retain complete closure/bytes/proof verification; UNKNOWN is never replayed.
- A memo is local to one operation and bound to one SecurityContext; no static or ThreadLocal authorization cache.
- Preserve filtered database-offset pagination, no inaccessible IDs or totals, string bigint transport, no App/tenant input overrides.
- Preserve unrelated primary editor and concurrent docs edits; only stage task-owned paths. No remote push.

## Review Focus

- Revoked source or distinct producer/target Handler authority must deny metadata even if another item was checked first.
- Same numeric identity in another App/tenant must not reuse authorizations.
- Unbound/deleted native Files must still deny metadata; content tampering must still fail actual body reads.
- Snapshot stale responses, 403, hidden/closed views and terminal cancellation must retain existing fences.
- Failed or UNKNOWN historical Runs are read only during performance acceptance.

### Task 1: Backend metadata reads

Files: application/debug/FileParseDebugMetadataRead.java, FileParseDebugSourceService.java, FileParseDebugCaseService.java, FileParseDebugRunService.java, core/debug/FileParseDebugPlan.java, and application/Postgres/native-plan regression tests under saasforge-file-parsing.

- [x] Write failing regression tests for bounded metadata calls/no body reads, shared-revision reuse, full source/producer/target authorization, native File binding, two Apps/tenants and unchanged full content/command validation.
- [x] Observe RED, implement operation-local metadata authorization and single-pass revision conversion; keep full execution query distinct.
- [x] Run focused tests, including real PostgreSQL authorization/native binding scenarios, and inspect query counts/IO behavior.

### Task 2: One Run snapshot and frontend polling

Files: FileParseDebugRunController.java and MVC tests, fileParsingDebugApi/Contract exports as appropriate, golden/useGoldenRun.ts and associated tests/fixtures.

Interface: GET /api/v1/file-parsing/debug/runs/{runId}/snapshot, current READ permission and Bearer only, no-store, response data {run: existing RunView, cases: existing RunCaseView[]}.

- [x] Add failing endpoint/transport/hook tests for exact string IDs, same authorization and one request per polling cycle.
- [x] Implement snapshot using one metadata authorization operation, without fallback requests; preserve old endpoints for their independent callers.
- [x] Preserve cancellation, permission loss, session/run changes, hidden views, close/reopen, no overlapping requests, bounded backoff and terminal stop.

### Task 3: Gates, live performance and local delivery

- [x] Run relevant backend suite and app HTTP/context checks, required frontend lint/typecheck/full test/build/design gates, zero-FK and whitespace/link checks.
- [x] Build frozen-source JAR; verify menu/resources and deploy to an owned preview backend with the same protected main data only for read-only browser measurements, or safely use the owned main service after pre-integration checks. No source replay or new Runs.
- [x] Compare the same Case/Revision/Run pages and polling request count in Chrome; record repeated timings, not a single historical cold peak. Independent security/code review; fix issues before integration.
- [x] Commit only task paths, fast-forward local master preserving unrelated edits. Restart owned front/backend with pinned existing dependencies; compare parsing facts/dependency identity and browser behavior. Record final commit/tests/timings; no remote push.

## Delivery evidence

- Golden baseline: 14201 backend items (14197 pass, four declared external live skips), 3613 frontend tests. Fixture-only scope repair and two transient Docker skips are preserved with successful recovery evidence.
- Latest master integration: 737 backend tests plus 66 tests after the later preview/snapshot fix, no failures or skips. Frontend consolidated coverage: 430 files / 3629 tests; the bounded initial-row wait repair passed the affected request/Golden/API 97-test group.
- Main code e630bd54, owned frontend/backend restarted, 38 parsing tables / 2182 rows unchanged, existing dependencies preserved, zero physical foreign keys. Main Chrome: Run list 1.875/1.377s versus 27.994/27.506s; one snapshot 0.597s versus two ~4s requests.
- Detailed record: Golden read performance（历史资料已从开源副本移除）.
