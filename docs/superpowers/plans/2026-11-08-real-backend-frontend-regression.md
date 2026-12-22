# Real Backend Frontend Regression Plan

> **For agentic workers:** Use executing-plans for root execution and dispatching-parallel-agents for independent readonly resource-contract audits. Existing approved design and explicit user instruction authorize implementation and defect repair without a new approval round.

**Goal:** Replace remaining fixture-only dynamic/complex-editor acceptance with native persisted backend resources and normal authenticated browser/API regression, including restricted identities and App/tenant isolation.

**Architecture:** Run the current worktree's actual SaaSForgeApplication against a separate migrated PostgreSQL database and isolated Redis database; use native controllers/services for all account, authorization and business operations. Only App/client reference registration may use test-environment catalog setup where no registration API exists, mirroring existing PostgreSQL integration-test setup. Browser AppA/AppB entrances have fixed registered clientCode values; ordinary business requests never override App/tenant. Keep existing19080 service and its data untouched, and separate real backend evidence from19086 mock fixtures and external supplier execution.

**Tech Stack:** Java21/SpringBoot4, Flyway/PostgreSQL, Redis, React/TypeScript/AntD, current normal API clients and CUA browser.

**Spec:** [approved experience plan](../specs/2026-11-05-frontend-experience-optimization-design.md), [page matrix](../specs/2026-11-05-frontend-experience-page-matrix.md), previous completion（历史资料已从开源副本移除）, [App/tenant contract](../../architecture/app-tenant-data-scope.md).

## Constraints and review focus

- No fake successful API responses, forged sessions/claims, unrestricted fallback, default App substitution or test endpoints added to production.
- Provision through actual controllers, preserve precise string IDs/CAS/digests/ownership. Authoring APP metadata may intentionally be shared within the same App; assert native resource semantics rather than expecting every same-App tenant read to fail.
- Restricted reader/writer/publisher separation, no SUPER_ADMIN on restricted accounts; explicit native ALL scopes only for test resources through normal initialization/role contracts.
- Two registered Apps under the real ADMIN tenant cover control-plane resources. Additional normal tenant covers TENANT resources and runtime; don't create a forbidden second ADMIN tenant.
- Use local current-database Exchange source with explicit policy and synthetic test rows. No real email/SMS/signing/model charge or remote sandbox execution merely to fill a coverage box; exercise actual internal resources and retain precise external capability failures.
- Audit each of21 dynamic entrances, every complex editor family and its original callback inventory; desktop1366/mobile390/320, loading/error/dirty/pending/back/source/version/history/readonly/denied/revocation and cross-owner stale results.
- Test credentials/tokens remain only in0600 local files, never logs/evidence/commits. Record safe resource IDs, actions/status and teardown. Preserve audit/history and revoke test access, use normal archive/disable/cancel rather than deletion bypass.

## Tasks

- [x] Baseline current98753847, clean isolated worktree, native runtime revision and existing service data; build actual worktree backend and launch isolated real DB/Redis plus two registered UI clients.
- [x] Provision App/client reference configuration, native tenant, restricted users/roles/scopes and ordinary sessions; verify auth/me coordinates and keep secrets private.
- [x] Create native Profile/Exchange→BI, report/workbook/execution/snapshot/share, workflow/template/run, Agent/Studio and metadata-installation resources from the audited exact contracts; record every real returned ID/version.
- [x] Verify API allowed/denied/read/write/publish, same-code App isolation, cross-tenant private/runtime isolation, guessed foreign IDs and client override rejection, permission revocation and fresh/native version behavior.
- [x] Exercise each dynamic entry and complex editor with real backend in browser at three sizes and applicable restricted identities; retain actual loading completion, usable controls, screenshots and source/query/version return facts.
- [x] Reproduce defects with native failing calls and meaningful regression tests, fix source causes using existing components/contracts, rerun focused native/browser checks. Don't relax security to hide a denial.
- [x] Fresh whole-change review; run appropriate frontend/backend/static/script gates, document a per-interaction real evidence matrix and exact unresolved external capability boundaries, archive/disable resources/revoke sessions, verify existing service preservation, commit locally and keep worktree. No push/deploy/merge.
