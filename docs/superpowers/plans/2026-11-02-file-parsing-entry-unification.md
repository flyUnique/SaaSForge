# File Parsing Entry Unification Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** 移除配置调试 Tab，正式解析使用任务页弹窗，配置版本精确进入 Golden。
**Architecture:** 上传/提交放 features，页面组合；Golden 使用经服务器重读核验的导航目标作为默认候选，沿用原运行编排。
**Tech Stack:** React18 / Ant Design5 / TypeScript strict / Vitest / Playwright。
**Spec:** docs/superpowers/specs/2026-11-02-file-parsing-entry-unification-design.md

## Global Constraints
- Native 行内逐项执行；保留现有隔离工作区；不自动合并、推送、重启。
- 原后端 API、权限码、数据库、File purpose/绑定与正式/Golden 业务边界不变，无新依赖。
- ID/CAS 使用字符串；导航摘要仅供核验，不信任 URL 的 App/租户/主体或可执行内容。
- 失败留稿、pending 锁定、同一命令幂等重试、旧会话/目标响应隔离必须验证。

## Review Focus
- 上传完成但受理响应不明或成功后读取失败，不应重复上传、换键重提或误报业务未受理。
- 无 request:read 的原创建角色迁移后仍可创建，但不能偷偷读取列表/详情或获得额外动作。
- 导航版本被另一个窗口修改/退役、链接参数损坏或来自另一 App 时，明确失败且不回退 latest。
- 单/批样本、评估模式改变、手动候选覆盖与冻结重试，不应被入口默认值重新覆盖。
- 未保存配置/JSON、上传 File、App/租户/权限切换及关闭后的晚返回，不应丢草稿或污染新上下文。

### Task 1: 正式解析创建弹窗与任务入口
**Files:** new features/file-parsing/requests/FileParseRequestCreateModal.tsx, useFileParseRequestSubmission.ts, corresponding tests; pages/file-parsing-requests/FileParsingRequestsPage.tsx/.test.tsx; iam/console-menus.json; router permission tests.
**Interfaces:** Modal({open,initialProfileCode?,onClose,onSubmitted({requestId,profileCode,...originalResult})}); original upload/submit DTOs unchanged. Scoped modal owns draft/pending guard; parent owns list/details and read permissions.
- [x] RED：多文件真实 payload、部分上传/受理失败复用、精确幂等重试、dirty/pending/迟到与双 App 隔离、权限和真实成功定位。
- [x] GREEN：提取原提交机制，独立表单和状态锁；菜单/路由迁移动作权限，读取明确 gate；可选示例辅助区。
- [x] 验证新增 feature、RequestsPage、routePermissions 相关测试 PASS 并提交。

### Task 2: Golden 精确目标导航与候选预选
**Files:** new features/file-parsing/golden/goldenProfileEntry.ts, useGoldenProfileEntry.ts, tests; GoldenWorkbench.tsx; GoldenRunComposer.tsx/.test.tsx; pages/file-parsing-debug/FileParsingGoldenPage.tsx, new navigation tests.
**Interfaces:** build/parse profile entry link with profileCode/versionId/rowVersion/contentHash; Workbench optional profileEntry and clear callback; Composer optional defaultCandidate (per-revision overrides take precedence, frozen command immutable).
- [x] RED：参数完整性/字符串 ID；精确已发布/草稿重读，变化/退役/跨 App/403/迟到；无自动提交；单/批默认目标、显式替换、模式切换、冻结重试。
- [x] GREEN：复用 useGoldenQuery，显式目标摘要/错误/清除；不匹配不可执行；接入既有 Composer 与样本选择。
- [x] 验证 navigation、Golden composer/Workbench/target 相关测试 PASS 并提交。

### Task 3: 配置页移除旧 Tab 并携带持久版本进入 Golden
**Files:** pages/file-parsing-profiles/FileParsingProfilesPage.tsx and tests; remove pages/file-parsing-debug/FileParsingDebugPage.tsx/.test.tsx after test migration; source/menu references as necessary.
**Interfaces:** Consumes Task2 link helper; current saved draft or published version, explicit dirty/pending/permission disabled reason. Task1 owns migrated original upload tests.
- [x] RED：无旧调试 Tab，旧 query 不恢复；详情版本准确，dirty/未完成 JSON/失败保存/pending/只读不越权跳转；成功保存携带新 CAS/hash。
- [x] GREEN：移除 Tabs/旧查询与旧页，保留配置创建/保存/发布；新增当前版本摘要和 Golden 入口。
- [x] 验证 ProfilesPage/editor、旧上传能力迁移回归、route tests PASS 并提交。

### Task 4: 文档、综合验收与一次独立审阅
**Files:** docs/foundation/file-parsing/golden-debug.md, implementation-contract.md as needed; docs/scope/file-parsing-entry-unification-20261102-report.md, verification-index.md, evidence json.
**Interfaces:** 三个实现任务最终提交；所有运行契约保持。
- [x] 同步正式提交/Golden 边界、入口、版本身份及权限说明，核对引用和旧页面消费者为零。
- [x] lint/typecheck/全量 test/build、设计门禁/自测、零外键、docs links、diff；真实组件桌面/320px/键盘与失败留稿路径。
- [x] fresh 整分支审阅；Important/Critical 一次 RED→GREEN 修复及全量回归；记录全部结果并提交。
