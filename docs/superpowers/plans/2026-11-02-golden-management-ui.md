# Golden Management UI Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** 将 Golden 样本库和运行记录统一为平台标准表格、按钮与弹窗交互。
**Architecture:** 复用 DataTableShell / DetailDrawer / Modal；原协议与安全围栏不变，管理详情与文件工作区明确衔接。
**Tech Stack:** React 18 / TypeScript strict / Ant Design 5 / Vitest。
**Spec:** docs/superpowers/specs/2026-11-02-golden-management-ui-design.md

## Global Constraints
- Native 执行，现有隔离工作区新分支；不自动合并/推送/重启。
- 不引入依赖、后端接口、表或迁移；可信会话、ID 字符串、精确 JSON source 和共享认证传输保持。
- offset/limit 无总数，不推算末页或伪造总条数；分页大小不超过 100。
- 编辑/追加版本仅成功后关闭，冲突/失败保留草稿，提交不能重复；原不可变版本、权限及 UNKNOWN 规则保持。

## Review Focus
- 只可管理者允许新建但不能触发私有读取；只可读者不能写入或执行。
- 未完成 JSON/断言或 metadata 草稿在 409、关闭确认、会话切换时行为正确。
- 详情关闭后停止轮询和旧请求，但相同运行的续跑重试键不能丢失。
- 管理详情跳转工作区/运行设置时关闭覆盖层，且能从工作区重新打开正确运行。
- 空授权过滤页可继续翻页，小屏操作和键盘焦点可达。

### Task 1: 样本库与版本管理
**Files:** GoldenCases.tsx/.test.tsx; new GoldenCaseFormModal.tsx, GoldenCaseDetailDrawer.tsx, GoldenRevisionModal.tsx, GoldenManagementPresentation.tsx; GoldenRevisionForm.tsx/.test.tsx.
**Interfaces:** GoldenCases preserves selection callbacks; adds optional canExecute/onFormStateChange. Shared pagination consumes offset/limit/count/loading; forms emit dirty/pending state.
- [x] 写样本表、创建/编辑弹窗、版本表/详情、409 草稿、关闭确认、真实分页和权限回归；先 RED。
- [x] 实现表格、分层操作、样本详情抽屉与创建/编辑/追加/版本弹窗；复用原 API、JSON 与 mutation。
- [x] 运行样本/版本相关测试 PASS 并提交。

### Task 2: 运行表与详情
**Files:** GoldenRuns.tsx/.test.tsx; new GoldenRunDetailDrawer.tsx, GoldenRunCaseResult.tsx; useGoldenRun.ts/.test.tsx.
**Interfaces:** onSelectRun accepts undefined to close; useGoldenRun adds optional enabled (default true); detail remains keyed by last selected run while closed.
- [x] 写运行表、执行项表、详情开关停止读取、续跑同键、取消、结果侧切换与迟到响应测试；先 RED。
- [x] 实现统一表格/状态/详情、结果弹窗和控制关闭，冻结事实仍可查看。
- [x] 运行运行/结果/hooks 测试 PASS 并提交。

### Task 3: 工作区衔接与保护
**Files:** GoldenWorkbench.tsx/.test.tsx; workbench.css; GoldenToolFlowNavigation.test.tsx / GoldenRunWorkspace.test.tsx if needed.
**Interfaces:** Case form state joins existing route guard; history selection is separate from workspace result identity.
- [x] 写样本/版本加入评估、结果打开工作区、历史详情再次打开、草稿/权限会话切换测试；先 RED。
- [x] 接通状态和导航，说明 Golden 用途，统一响应式布局及按钮层级。
- [x] 跑完整 Golden 定向测试 PASS 并提交。

### Task 4: 验证、浏览器与审阅
**Files:** docs/foundation/file-parsing/golden-debug.md; docs/scope/golden-management-ui-20261102-report.md.
**Interfaces:** 验证最终集成代码。
- [x] 前端 lint/typecheck/test/build、设计门禁/自测、零外键、文档链接与 diff --check。
- [x] 桌面、小屏、键盘受控浏览器验证表格、弹窗、错误和工作区衔接。
- [x] 独立整分支审阅；Important/Critical 一次 TDD 修复并回归，写验证记录并提交交付。
