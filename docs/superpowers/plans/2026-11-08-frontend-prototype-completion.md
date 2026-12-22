# Remaining Prototype Fidelity Implementation Plan

> **For agentic workers:** Use superpowers:executing-plans for integration and superpowers:dispatching-parallel-agents for the three independent implementation areas. Track the checkboxes below; the approved design remains the authority.

**Goal:** Complete the remaining mobile header, complex detail and editing workspace differences against the approved AntD v3 prototype while preserving every existing business operation and security boundary.

**Architecture:** Extend existing AntD/package compositions, retaining feature-owned requests, permissions, versions, locks, dirty guards and session epochs. Route pages compose the same full features used by existing entrances; do not duplicate or simplify business fields. New frontend routes reuse native resource permission requirements and trusted backend context.

**Tech Stack:** React18.2, TypeScript strict, AntD5.27.6, React Router6.30.4, existing X6/Univer/ECharts.

**Spec:** [approved design](../specs/2026-11-05-frontend-experience-optimization-design.md), [interaction matrix S01–S34](../specs/2026-11-05-frontend-experience-page-matrix.md), demonstrated remaining differences（历史资料已从开源副本移除）. User explicitly authorized completing these differences on2026-11-08; no new visual direction or approval is required.

## Global Constraints

- Preserve all business APIs, fields, precision-safe string IDs, permissions, data scope, tenant/App/session clearing, file/UNKNOWN/lifecycle protections.
- Reuse AntD and existing DetailDrawer, ManagementWorkspace, ConsolePageHeader, useEditorInteraction, useSubmissionLock, useDraftNavigationGuard and request epochs.
- Desktop sidebar216/collapsed64, header52, title22/30, padding20×24; mobile title20/28, page padding12, primary actions44. Keep readable semantic text/menu colors.
- No backend changes, dependency upgrades, production account changes, real publishes/external executions, deployment, push or merge.
- All existing71 routes retained; proposed resource workspace routes are frontend-only, with precise read/edit/publish guards. No new menu-authority shortcut.

## Review Focus

- Long user/tenant names and hundreds of selectable tenants at320px: compact header remains operable with search, pending and focus return.
- Direct workspace URL, refresh, removed resource, read-only permission and concurrent owner change: load only authorized exact resource and discard stale responses.
- Dirty/pending close, browser Back, list/detail/workspace transitions: preserve drafts on cancel, avoid double prompts, restore the real source including filters.
- Full Profile/Flow/Exchange query/schema/template fields and precise revision checks: no reduced surrogate model or automatic draft creation on read.
- Nested overlays, keyboard Tabs/Menu/Escape and mobile scroll: actual controls remain reachable; no whole-page horizontal overflow or hidden actions.

## Task1 — Mobile header (independent)

**Files:** package `layout.tsx`, `shared/design/UserMenu*`, `ConsoleNavigation*`, `foundation.css`; host `layouts/AdminLayout/*`; relevant layout/navigation tests.

**Interface:** Existing auth callbacks and permission filters remain unchanged. Use AntD Dropdown/Menu and a normal AntD tenant selection overlay where needed; keep desktop actions and compact mobile presentation. No root route changes.

- [x] Add failing behavioral tests for compact user actions, tenant switching/lock, keyboard close/focus and permission-conditioned area entries.
- [x] Implement a52px mobile header with navigation/title/compact user trigger; every existing action remains reachable.
- [x] Run relevant layout/UserMenu/navigation tests. Report original→new handler ownership for inventory review.

## Task2 — Profile detail/editor (independent)

**Files:** `pages/file-parsing-profiles/*`, `features/file-parsing/profile-editor/*`, associated tests; add thin `FileParseProfileDetailPage` and `FileParseProfileEditorPage` exports in that directory. Root owns central route/registry integration.

**Interface:** `/platform/file-parsing/profiles/:profileId` and `/:profileId/editor`, exact string profile ID. Existing list creates/reads through the same feature. Read does not create drafts. Read/write/publish remain distinct. Root will register the returned page exports and route guards.

- [x] Pin direct read/readonly/editor transitions, complete fields, latest/historical version selection, dirty/pending navigation and source-return behavior with meaningful failing tests.
- [x] Reuse full definition editor/actions/navigation in prototype-style summary/detail and partitioned full workspace; move business orchestration into feature code where required.
- [x] Keep quick detail/create entrances usable, allow full workspace transition, preserve filters/source and explicit create/save/validate/publish/enable/disable/history/Golden actions.
- [x] Run Profile/definition-editor tests and report public exports and any required root integration.

## Task3 — Exchange workspaces (independent)

**Files:** `pages/bi-data-exchange/*`, `features/bi/data-exchange/*`, relevant tests. Root owns central routes/registry/permission map.

**Interface:** `/platform/bi/data-exchange/sources/:dataSourceId`, `/queries/:queryId`, `/templates/:templateId`; thin page exports `ExchangeDataSourceWorkspacePage`, `ExchangeQueryWorkspacePage`, `ExchangeTemplateWorkspacePage`. Normal resource read/manage permissions; preserve current APP/TENANT owner/version selection explicitly.

- [x] Pin authorized direct entry, denied/readonly paths, version loading, source return, dirty/pending and owner-switch stale results.
- [x] Reuse complete existing source/query/template editors in full workspaces with AntD section navigation and sticky action regions; no duplicate request/lifecycle implementation.
- [x] Preserve connection/config-ref distinctions, secret replacement boundaries, test/submit/approve/grant, SQL/params/schema/approval and all template/file/job actions.
- [x] Run targeted Exchange tests and report page exports and route requirements.

## Task4 — Shared details and remaining complex surfaces (root)

**Files:** existing `shared/design/DetailDrawer`, `ManagementWorkspace`, package feature/page compositions identified by inventory, central `pages.tsx`, `routes.tsx`, `routePermissions.ts`, route tests.

- [x] Inventory all existing detail and editor entrances by file and category, including agent/BI/report/workflow/notification/contracts/metadata/IAM; distinguish existing conforming surfaces from actual gaps.
- [x] Integrate new page exports and native permission requirements; test direct URLs, mode any/all, ID strings and unauthorized routes.
- [x] Align remaining summary/detail/partition/action surfaces using existing components; preserve full domain contents and all callbacks. Professional two-dimensional areas retain their native libraries and local scrolling.
- [x] Run feature-specific meaningful interaction regression. Record exact reviewed event moves and protected presentation-only changes; do not whitelist whole files broadly.

## Task5 — Page-by-page visual and interaction verification (root)

- [x] Re-capture every original fixed/dynamic route plus new workspace entrances at1366/390/320; use actual viewport dimensions and settled loading. Record per-page title/layout/controls, screenshots and approved prototype comparison for all nine classes.
- [x] Validate representative real-service read flows and controlled valid-resource editor/detail flows separately; preserve negative guard results as negative evidence.
- [x] Exercise menu/tenant/user keyboard actions, detail→edit→back, unsaved cancel/discard, pending closure, validation/error retry and readonly states on desktop/mobile.
- [x] Run lint/typecheck/full Vitest/build/design/script/no-FK/diff and document-link checks. Keep failed/interrupted/controlled/real evidence separate.
- [x] Obtain one fresh whole-change review, resolve substantive findings, finalize coverage/evidence, commit locally and leave clean working tree. No push/deploy/merge.

## Execution ledger

- Baseline305a7f20: clean isolated worktree `codex/frontend-antd-rollout`; prior final full463/3937 passed, current source is the accepted shared-visual baseline.
- Ruling: extend existing approved design rather than restart brainstorming — user explicitly asks to complete that exact prototype; no new design or business scope is introduced.
- Ruling: three implementation areas may proceed in parallel with disjoint file ownership; root alone edits central routes/exports and performs the combined browser/inventory checks.

- Final: Profile/Exchange原完整交互与5个新资源路由、BI五类工作区、报表子抽屉与普通详情收敛完成。完整469文件/4039测试、lint/typecheck/build/design/fixture/noFK通过；76入口×三尺寸228记录无根溢出；独立审查4项及2项跟进已关闭。正式交付记录见 完成报告（历史资料已从开源副本移除）。
