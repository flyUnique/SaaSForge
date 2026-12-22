# File Parsing Workbench A Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** 落地用户确认的 A 工作区：样本、原文、字段、规则和来源联动，完整迁移现有 Golden 能力。

**Architecture:** 保留可信 owner、安全查询、精确命令与后端 API；由工作区容器维护查看选择，运行配置保持独立且持续挂载。结果和诊断拆出可组合展示，配置编辑器迁至 feature 复用。

**Tech Stack:** React 18 / TypeScript strict / Ant Design 5 / Vitest / 现有 Vite 宿主。

**Spec:** [已确认设计](../specs/2026-10-29-file-parsing-workbench-a-design.md)。用户于 2026-10-29 明确批准完整实现。

## Global Constraints

- 后端协议、权限码、数据库、处理器、OCR 厂家路由、文件/URL 提交、审核采纳和业务回调均不改变。
- 私有状态仅驻留当前可信 owner；403 清空，迟到响应不得跨对象/会话覆盖。
- 历史运行和待运行草稿分离；字段/证据按完整身份匹配，不猜测来源或配置位置。
- JsonSourceNode 原数值文本、几何/摘要/PDF 校验与冻结命令的同键精确重试保持完整。
- 当前工作树四项已有修改不动。实现阶段不自动提交；2026-10-30 用户另行明确要求提交到主干并推送，按该最新授权交付。

## Review Focus

- 查看历史草稿配置已变化：规则面板不把当前规则作为历史冻结事实（Task 3）。
- 同名字段跨 root、数组、结果侧和运行：完整 pointer 与诊断身份不串选（Task 2）。
- 运行设置抽屉关闭/导航后响应不确定：冻结命令不能丢失，入口不能绕过锁（Task 1、4）。
- 已授权列表中的空页/短页：保留下一页，不能视为数据耗尽（Task 1、4）。
- 会话变化时编辑器与 PDF 正在加载：立即清空并拒绝旧成功/错误/finally（Task 2、3、4）。

## Task 1: 工作区容器与独立导航

**Files:**
- Modify: `packages/platform-console/src/features/file-parsing/golden/GoldenWorkbench.tsx`
- Modify: `packages/platform-console/src/features/file-parsing/golden/GoldenCases.tsx`
- Modify: `packages/platform-console/src/features/file-parsing/golden/GoldenRuns.tsx`
- Create: `packages/platform-console/src/features/file-parsing/golden/workbench.css`
- Test: `packages/platform-console/src/features/file-parsing/golden/GoldenWorkbench.test.tsx`

**Interfaces:**
- Consumes: 当前 GoldenWorkbenchProps、FileParseDebugRevision 和 GoldenDiagnosticSelection。
- Produces: 独立工作区/样本库/运行记录，`onOpenRevision(revision)`、`onOpenResult(selection)` 只读选中回调；持续挂载的运行设置 Drawer，保留原 Composer。

- [x] 新增行为测试：首屏不堆叠样本管理/历史详情；选择区域可返回；纯管理权限无私有读取；抽屉关闭不丢冻结命令。调整旧集成测试为实际导航路径，保持原安全断言。
- [x] 运行 `corepack pnpm --dir admin-web test packages/platform-console/src/features/file-parsing/golden/GoldenWorkbench.test.tsx`，确认新布局断言 RED。
- [x] 实现容器、导航、运行配置入口、独立生产诊断入口；样本和历史原功能迁入各自区域。保留完整 owner 包装及 onForbidden。
- [x] 运行 Golden 全部测试确认 GREEN，记录任务结果与变更范围，不提交。

## Task 2: 无损结果、原文及来源联动

**Files:**
- Create: `packages/platform-console/src/features/file-parsing/golden/GoldenResultWorkspace.tsx`
- Create: `packages/platform-console/src/features/file-parsing/golden/goldenResultModel.ts`
- Modify: `packages/platform-console/src/features/file-parsing/diagnostics/FileParseDiagnostics.tsx`
- Modify: `packages/platform-console/src/features/file-parsing/diagnostics/DiagnosticBody.tsx`
- Test: 相同目录的 `goldenResultModel.test.ts`、`GoldenResultWorkspace.test.tsx`、原诊断测试。

**Interfaces:**
- Consumes: `{runId,runCaseId,side}`、现有 output/diff/diagnostics API、JsonSourceNode 与 DiagnosticView。
- Produces: `GoldenResultWorkspace`，按候选/root/完整 pointer 展示字段与三种比较；诊断提供可嵌入正文/来源与选中条目交互，默认消费者保持原行为。

- [x] 写失败测试：嵌套/数组/标量/转义 pointer/大整数与金额保留；两 root 相同 target 不串联；多个/缺失证据明确呈现；失败值不显示为接受。
- [x] 写诊断交互测试：字段/图层选择、原页/派生视图、重叠候选、键盘替代及拒绝非法几何；跑新测试确认 RED。
- [x] 实现纯结果投影和有界字段树；基于已验证诊断复用原预览，支持完整身份下的显式条目选择和各区域状态。不得猜测转换来源。
- [x] 跑结果模型、工作区和诊断全部测试确认 GREEN，记录结果。

## Task 3: 规则事实与 Profile 草稿编辑

**Files:**
- Move: `pages/file-parsing-profiles/FileParseProfileDefinitionEditor.tsx` 及必要定义 helper 到 `features/file-parsing/profile-editor/`，统一调整引用。
- Create: `packages/platform-console/src/features/file-parsing/golden/GoldenRulePanel.tsx`
- Create: `packages/platform-console/src/features/file-parsing/golden/goldenRuleModel.ts`
- Test: 相邻规则模型/面板测试、原配置编辑器及页面测试。

**Interfaces:**
- Consumes: 当前冻结目标、已授权的 Profile 目录/版本、当前选中诊断；现有 draft 创建/保存/校验 API。
- Produces: 规则面板，历史事实只读；显式候选草稿编辑；唯一匹配的 v2 规则简明编辑，其他类型完整编辑器出口；保存后回调新精确目标并标记未运行。

- [x] 新增 RED：已变更历史草稿不可冒充原规则；多处同 target 不自动写入；简明编辑保留未知属性；复杂规则完整编辑；缺权限无请求；CAS/迟到响应/dirty/pending 不丢输入。
- [x] 将现有编辑器移动至 feature，不改变其保存/校验语义；实现规则事实检查、草稿编辑与明确保存/校验动作。复用 dirty guard、同步提交锁和现有 API，运行不隐式保存或发布。
- [x] 运行规则、原配置页/编辑器及结果工作区测试，确认 GREEN。

## Task 4: 全链路组合与权限回归

**Files:**
- Modify: 工作台、结果工作区、Composer/TargetPicker 的最少必要组合接口、`FileParsingGoldenPage.tsx`。
- Test: `GoldenWorkbench.test.tsx`、`GoldenRunComposer.test.tsx` 及新组合回归。

**Interfaces:**
- Consumes: Task 1 的查看选择、Task 2 的结果视图、Task 3 的草稿保存结果。
- Produces: 单样本和批量运行入口；独立历史与生产诊断；完整 A 交互与旧功能覆盖。

- [x] RED：单样本提交恰好 1 个 revision；批量逐版本 targets；导航后精确重试；明确新评估；侧/运行切换丢弃迟到结果；草稿保存后刷新目标摘要；生产读取不因调试权限扩权。
- [x] 完成组合。单样本和批量共用持久命令 owner；查看上下文不改变冻结命令；新运行结果显式替换并保留历史入口。
- [x] 执行 file-parsing feature 与配置/请求页面全部测试，确认 GREEN。

## Task 5: 全量验证、浏览器与交付文档

**Files:**
- Create: `docs/scope/file-parsing-workbench-a-20261029-report.md`
- Create: 本次专用 evidence 目录；不直接编辑已有脏的 verification-index。

**Interfaces:**
- Consumes: 完整实现、各任务 RED/GREEN 证据、受控 fixture 和真实本地服务。
- Produces: 实际测试统计、桌面/320px/键盘/reduced-motion 浏览器证据及安全边界说明。

- [x] 执行 `corepack pnpm --dir admin-web lint`、`typecheck`、`test`、`build`，涵盖宿主与平台源码；运行 `check:design` 和 `node --test scripts/tests/check-frontend-design.test.mjs`。
- [x] 对本工作树启动独立 Vite 端口，使用现有本地后端检查真实入口与空态；受控 fixture 验证有数据、差异、字段联动、失败和权限竞态，分别标注范围。
- [x] 用浏览器检查桌面、320px、键盘、模态焦点与 reduced-motion，保存截图。检查保护的四项文件 SHA256、链接、差异、敏感内容及未完成标记。
- [x] 按 executing-plans 要求做一次独立整体验证审查，重要问题以 RED→GREEN 修复，重新运行受影响检查；写报告并保持修改待审阅，不提交或推送。

## 自检

全部设计章节对应上述五个任务。接口共享只沿 Task 1→2→3→4 组合，Task 5 只验证已实现能力。复杂规则使用同一 Profile 草稿与完整编辑器，字段简明编辑不得改变原配置契约。

## 验证交付

实施与验收跨 2026-10-29/30 完成，详见验证报告（历史资料已从开源副本移除）。实现验收时修改未提交；2026-10-30 按用户后续要求提交、合入 master 并推送，交付结果以 Git 记录为准。原四项修改按 SHA256 保护。
