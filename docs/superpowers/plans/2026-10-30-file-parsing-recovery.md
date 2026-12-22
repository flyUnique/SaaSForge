# File Parsing Recovery Implementation Plan

> **For agentic workers:** Use test-driven-development for each change; independent cleanup/review/recovery domains use dispatching-parallel-agents; root integrates and runs full verification.

**Goal:** Fix four reproduced defects and both requested optimizations with regression coverage and complete validation.

**Architecture:** Reuse durable File deletion, persist OCR unknown outcomes independently of quota expiry, resolve current Job deadlines, and share scoped operation eligibility and candidate state counts.

**Tech Stack:** Java 21, Spring Boot 4, PostgreSQL/Flyway, MyBatis-Plus, JUnit; React/TypeScript verification.

**Spec:** [Design](../specs/2026-10-30-file-parsing-recovery-design.md)

## Global Constraints

Explicit trusted App/tenant; zero physical foreign keys; preserve baseline SQL checksums; SYSTEM actor ID stays null with actual execution reference. After verification, the user authorized committing this work and merging it into local master. Preserve the verified source snapshot during integration; no push or service restart.

## Review Focus

- Storage delete succeeds before a later failure: DB rollback must preserve bytes.
- Unknown provider result outlives quota expiry or worker restart: no automatic redispatch.
- Manual retry after original deadline: new Job deadline governs execution, old UNKNOWN still blocks.
- Last pending candidate deleted after partial adoption: terminal state and cleanup become eligible atomically.
- Missing/cross-App source or unknown call: query eligibility and action endpoint agree and fail closed.

## Tasks

### Task 1: Durable exclusive artifact deletion

- [x] Add PostgreSQL rollback, shared-binding and recoverable object-deletion tests; observe RED.
- [x] Replace direct deletion with existing scoped deletion intent and preserve all guards.
- [x] Run focused cleanup tests; record GREEN.

### Task 2: Candidate status aggregation

- [x] Add deletion-finalization, all-deleted and historical-terminal tests; observe RED.
- [x] Add scoped SQL status counts and use them for accept/reject/delete aggregation.
- [x] Test two Apps, no payload reads, CAS and repeated/concurrent transitions.

### Task 3: Unknown OCR outcome protection

- [x] Add timeout/expiry/redispatch, restart, known completion and scope regressions; observe RED.
- [x] Append lease outcome migration, persist before dispatch, preserve unknown across expiry and deny redispatch.
- [x] Expose scoped unknown-call readiness and test registration/context integration.

### Task 4: Deadline and operation policy

- [x] Add manual-retry deadline and query/action parity tests; observe RED.
- [x] Resolve deadlines from actual scoped Job; share retry/cancel/stage policy and source/UNKNOWN readiness.
- [x] Integrate resource/orchestrator execution and verify config/context assembly.

### Task 5: Integration and final review

- [x] Update current contracts, migration count and AUDIT-ACTOR-001 classification.
- [x] Review integrated changes independently; resolve actionable findings with regression coverage.

### Task 6: Complete verification

- [x] Java 21 `mvn -f backend/pom.xml clean test` and inspect native Surefire XML.
- [x] `corepack pnpm lint`, `typecheck`, `test`, `build` under admin-web.
- [x] Zero physical foreign key checker, document links and `git diff --check`.
- [x] Write exact verification results and remaining limits; deliver worktree/files without pushing.
