# Frontend Default Concurrency Repair Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task.

**Goal:** 修复默认并发下 GoldenWorkbench、FileParseProfileDefinitionEditor、MetadataReleasesFocus 的三个前端测试失败，并以原默认全量命令验收、合并及推送 master。

**Architecture:** 先用原命令复现并保留失败日志；分别追踪异步状态推进、组件生命周期和测试等待边界。仅在根因得到证据支持后修改测试或产品实现，保留业务行为与授权边界。

**Tech Stack:** React、TypeScript、Ant Design、Testing Library、Vitest 0.34.6、pnpm。

**Spec:** 本轮用户要求及 `docs/scope/quality-gates-scope.md`。前次失败证据见 `docs/scope/file-parsing-formal-native-20261107-report.md`。

## Global Constraints

- 保留现有 30 秒测试超时、默认线程与测试集合；不跳过、重试掩盖或降低断言。
- 不改正常业务流程、OCR/AI 配置、本地服务或历史业务记录。
- 三项根因独立取证；共享问题统一修复，不重复实现工具方法。
- 使用现有隔离工作树；只提交本轮修复、回归与验证文档。

## Review Focus

- Promise 未完成时仍保持禁止重复提交和 dirty 退出保护。
- 完成、拒绝与导航后的迟到响应隔离均保留。
- 跨阶段目录并发读取去重和失败后重试语义不变。
- 测试等待实际可观察状态，不依赖固定睡眠或旧 DOM 引用。
- 默认并发全套通过才登记正常并发验证成功；历史失败与限并发记录保留。

### Task 1: Reproduce and isolate the three failures

**Files:** Read the three failing `.test.tsx` files and their production components/hooks; preserve logs under ignored `output/frontend-default-concurrency-20261107/`.

- [x] Run unchanged `corepack pnpm --dir admin-web test` with no worker environment overrides.
- [x] Trace each failure to its producer/consumer or event/wait boundary; compare working tests.
- [x] Record one evidence-backed hypothesis per failure and the minimal deterministic RED reproduction.

### Task 2: Repair the demonstrated causes

**Files:** The failing test files, plus only the production/helper files shown necessary by Task 1.

- [x] For a product defect, first add and run a regression that fails at the demonstrated boundary.
- [x] Apply the smallest fix; for a test defect, keep its business assertions and replace only incorrect waits or costly redundant interaction setup.
- [x] Run targeted regressions including pending, failure, recovery and stale-response cases.
- [x] Review the combined diff for business behavior, test weakening and shared-state leakage.

### Task 3: Default validation and delivery

**Files:** Add a scoped verification report and update the docs index; preserve prior report as historical evidence.

- [x] Run lint, typecheck, default full test, build, check:design and design guard tests.
- [x] Confirm default test command exits 0 with the entire collected test set and unchanged timeout/worker configuration.
- [x] Run diff, secrets, links and no-physical-FK gates; document actual outcomes and limitations.
- [x] Commit on `codex/frontend-default-concurrency`, merge master without replacing unrelated changes, push, and verify the remote ref.
