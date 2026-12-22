# File Parsing Read Performance Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans for the backend and verification; scoped frontend implementation uses superpowers:subagent-driven-development. Steps use checkbox syntax for tracking.

**Goal:** Reduce redundant reads and preview grants in non-Golden File Parsing pages without changing permission, response or execution contracts.

**Architecture:** Retain source and every frozen target authorization on each request. Load only request/group/candidate facts needed for read authorization, then reuse those checked facts in the same service operation. Acquire artifact preview grants only when a user selects that artifact; request-scoped reuse never crosses identity/session/security boundaries. Capability catalog is loaded when the configuration editor needs it, rather than on list entry.

**Tech Stack:** Java 21, Spring, Mockito/JUnit, React/TypeScript, Vitest, real Chrome.

**Spec:** User request in this chat; existing [data scope](../../architecture/app-tenant-data-scope.md), [quality gates](../../scope/quality-gates-scope.md).

## Global Constraints

- Preserve trusted App/tenant/Bearer context and current source/target READ and READ_SENSITIVE decisions.
- Keep candidate/group/profile publication/identity checks, frozen binding validation, retry/cancel eligibility, File binding/expiry and all mutation/execution semantics.
- No cross-request authorization cache, no migrations, no historical Run replay, no remote push.
- Preserve unrelated work and owned main services/dependencies/data; integrate local master only after tests/browser acceptance.

## Review Focus

- Foreign App/tenant/group/candidate rows must still fail closed before producing a view.
- Revocation between calls must be observed; request-local reuse must not cache failure.
- Preview request double clicks, changed artifact identity, session change/unmount and expired URLs must be safe.
- Optional repository/loader constructor configurations must retain their existing behavior.
- Existing input/group/review/proof tabs, configuration edit and tool catalog flows remain usable.

### Task 1: Slim and reuse query authorization facts

**Files:** StageWorkspaceLoader; QueryApplicationService; RoutedReviewAndQueryTest; focused query/loader tests as needed.
- [x] Write regression tests for candidates read once, no unused input/artifact/issue/checkpoint/group-item loads during list/status/candidate auth, same-operation detail group reuse, target revocation and foreign scope.
- [x] Observe failure on existing implementation.
- [x] Add a dedicated authorization workspace read and reuse checked group/candidate facts only within the operation. Keep execution workspace load intact.
- [x] Run query, routed review, loader/security, recovery, context and HTTP integration tests.

### Task 2: Preview and configuration demand reads

**Files:** FileParseArtifactGraphPanel.tsx and tests; FileParsingProfilesPage.tsx and tests.
- [x] Add tests showing zero eager preview grants, one selected grant, no double-click fan-out, next/previous/field navigation working, aborted/stale/expired/error grant handling.
- [x] Defer catalog read to create/detail editor demand if source audit proves it unnecessary on list entry; preserve retry and scope fences.
- [x] Eliminate candidate post-action list fan-out with authoritative parent refresh and fallback; stabilize diagnostic target/body value identity without changing shared query hooks.
- [x] Scope identical stage schemas/expression resources to the mounted editor owner, with lazy loads, in-flight sharing, independent retry and session invalidation; leave tools stage/page-specific.
- [x] Observe RED then GREEN; run focused frontend suite, lint and typecheck.

### Task 3: Acceptance and local delivery

- [x] Record browser before/after request timings/counts for task list/detail/proof and configuration/tool catalog; audit all non-Golden page APIs and polling.
- [x] Independent diff review; resolve blocking findings; run frontend lint/typecheck/test/build, design and no-FK gates plus relevant backend regression.
- [x] Merge latest local main without losing concurrent work, package with required resources, preserve data/dependency fingerprints, commit local master and restart owned backend/frontend.
- [x] Recheck main browser, health, artifact/source identity and data fingerprints; document results and precise evidence boundaries.

**Acceptance:** Cross-page read optimization report（历史资料已从开源副本移除）.
