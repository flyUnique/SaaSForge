# File parsing P1 refinement implementation plan

> Agent workers execute bounded independent tasks using dispatching-parallel-agents and test-driven-development; the coordinator owns shared integration and final review. Checkpoints replace automatic commits: this turn does not authorize commit, merge, push, or deployment.

**Goal:** Implement the three approved generic P1 capabilities using only current contracts.
**Architecture:** Local/HTTP detector adapters reuse canonical cropping; layout extraction accepts only v2; current business matching performs typed post-transform quality assessment and bounded durable repair before final validation/adoption.
**Tech stack:** Java 21, current Spring Boot/Jackson/MyBatis/PostgreSQL; ZXing core 3.5.3 only new runtime dependency.
**Spec:** [Current design](../specs/2026-10-26-file-parsing-p1-refinement-design.md).

## Global constraints

- User instruction: do not retain old execution flows; update all current callers and reject unsupported contracts explicitly. Historical bytes and delivered migration checksums remain immutable.
- App/Tenant/request/group/Handler/Profile bindings and parent attempt/current request generation/lease fences remain authoritative.
- No bank-specific constants or rule tables; quality decisions come from the business port or explicit generic conversion policy.
- No real detector/model credentials, no runtime Python, no main-worktree edits, no automatic commit/merge/push.
- Maven invocations serialize through `/tmp/saasforge-fileparse-p1-refinement-20261026/maven.py`; full logs and exact exit codes are retained.

## Review focus

1. False selection: a QR symbol's bounds must not be mistaken for document bounds; proposals derive from explicit band/offset policy and true original coordinates.
2. False repair success: clearing pending findings or changing a candidate cannot substitute for verified persisted child/mapping/assessment results.
3. Old execution authority: a successful root from a prior generation may be reused as immutable source, while stale current-generation/parent-attempt/child-lease writes remain rejected.
4. Cross-domain evidence: source images, native paths, service registrations, effective unit results and group profiles must not cross App/Tenant/request/group.
5. Partial-result loss: a failed repair preserves original and completed repair results and must never repeat a successful provider call or publish an invalid candidate.

## Task 1 — Automatic region detectors (independent adapter domain)

**Files:** adapter/region detector classes and tests; new region configuration/autoconfiguration; ZXing property/dependency in root/module POM. BuiltinDocumentPreprocessProcessor only for default detector registration/cropping integration. Coordinator owns shared autoconfiguration imports and app smoke.

**Interfaces:** consume FileParseRegionDetectionCommand; expose FileParseRegionDetector codes and List<FileParseRegion>; preserve existing canonical region geometry. Service registrations are App-scoped and selected by code/version, never request endpoints/credentials.

- [x] RED: empty and separated-content images, two actual QR fixtures, no false page success, bounded detector-chain quality fallback, safe HTTP protocol, wrong App/coordinate space/dimensions, oversize/invalid/network/auth errors, raw evidence and actual crop pixels.
- [x] Implement bounded whitespace segmentation, QR-anchor region policies and explicit detector-chain selection. Add the standard HTTP adapter with bounded bodies/timeouts, no redirects, strict coordinate validation and scoped evidence.
- [x] GREEN: run all detector/cropper and autoconfiguration tests; preserve existing rectangle/grid/layout-group behavior under the current contract. Confirm no credential/body leakage.
- [x] Return exact source paths, public codes/config schema, test commands/counts, evidence paths, and required integration imports.

## Task 2 — Layout v2 (independent extraction domain)

**Files:** core/layout classes, DocumentLayoutExtractProcessor, layout engine/processor tests. Coordinator owns app fixtures and current docs outside this domain.

**Interfaces:** LayoutFieldExtractionEngine.extract(OcrLayout, JsonNode) produces immutable structured fields, per-output-pointer evidence and typed issues; document.layout-extract@2 consumes only version v2.

- [x] RED: basic literal rules using v2, explicit v1 rejection, same-block multiple KV, ordered multi-block anchors, row/column boundaries, repeated table rows, ambiguous/missing headers, page isolation, target conflicts, missing source coordinates/native pointer and resource limits.
- [x] Implement a single v2 rule parser/engine with literal slicing, compositional anchors and structured repeated rows. Preserve actual provider blocks in evidence; never fabricate their coordinates/confidence.
- [x] Update DocumentLayoutExtractProcessor version/schema and structured output, validate every native source pointer, update existing basic regression fixtures to v2; remove v1 parsing and overload facades.
- [x] GREEN: complete layout engine/processor suite including ordinary field-source regressions; report exact tests and any app caller updates needed.

## Task 3 — Typed post-quality repair (coordinator domain)

**Files:** core/business assessment types/handler port; core/quality repair plan/decision/proof types; FileParseUnitPlan/Snapshot, execution repository/entity/mapper/lease verification; transformation/mapping engine; BusinessHandlerMatchProcessor@2; candidate build/review guards; one additive migration and focused PostgreSQL fixtures.

**Interfaces:** ROOT/STRATEGY/REPAIR are explicit plan types. REPAIR binds immutable parent generation/attempt/resultDigest separately from current request generation. assessQuality consumes trusted candidate/root-source index and returns ACCEPT, REPAIR_REQUIRED or REJECT plus bounded same-group root codes; no runtime processor/endpoint choice comes from that result.

- [x] RED: ordinary BLOCKING errors remain blocked; explicit scalar repairOnInvalid retains raw typed pending findings; accepted findings cannot be forged by clearing payload; old execution contracts reject without altering stored facts.
- [x] RED: repair of one failed page leaves other provider calls untouched; pure clean/map/aggregate recomputes selected effective roots consistently; completed attempts survive transport failure and stage retries.
- [x] Implement explicit plan types and additive persistence/fencing. Update every constructor/fixture; no null/default legacy plan adapter. Require a valid succeeded root as REPAIR source and a valid active parent lease for STRATEGY.
- [x] Implement pending-quality metadata and immutable repair proof tied to actual unit/mapping/evaluation digests. Main match@2 performs assessment, bounded selected repairs, pure reprocessing and final match. Native/current unitless inputs may pass assessment but cannot invent repair sources.
- [x] Candidate construction/adoption independently verify no unresolved pending findings and valid effective result/proof bindings. Current authorization, Schema, final business validation and review remain mandatory.
- [x] GREEN: new core/service tests, real PostgreSQL isolation/concurrency/lease and current transform/match/review suites; preserve exact identity and immutable source facts.

## Task 4 — Integrate current contracts and verify

**Files:** saasforge-app current Profile/test fixtures, file-parsing autoconfiguration imports/context tests, current API/console callers only if impacted, existing permanent contracts/verification index and new validation report; migration count assertions/audit type registry.

- [x] Update current callers/examples to match@2, layout-extract@2 and layoutRules v2. Validate eligible pure transform combinations and declared repair strategy delegates at publication/runtime; reject legacy versions explicitly.
- [x] ContextRunner plus app smoke demonstrate normal assembly and no duplicate/conditional-registration hole.
- [x] Isolated app FILE/URL flow demonstrates detection → bad mapping/assessment → selected repair → clean/map/aggregate → final validation → review/adopt → reliable completion/callback using provider fixtures. Current app layout workflow and engine/processor tests validate v2 extraction; protocol/real-PostgreSQL/app ownership gates separately validate two-App isolation.
- [x] Run prescribed backend clean test, no-FK scanner/self-tests, changed-document link/whitespace checks. If frontend changed, run lint/typecheck/full test/build/design checks with execution concurrency recorded.
- [x] Fresh final source review; TDD-fix material findings, then appropriate final regressions. Save exact counts/failures/skips/evidence boundaries and verify main worktree unchanged. Do not commit or push automatically.

## Final evidence

All four tasks completed. Full Java 21 backend clean test passed 12365 cases (12361 executed, 4 explicit external skips), zero failures/errors, 1927 suites. Backend source manifest remained unchanged during the run. See validation report（历史资料已从开源副本移除） and its permanent summary. No commit, merge, push, main service restart or primary database migration.
