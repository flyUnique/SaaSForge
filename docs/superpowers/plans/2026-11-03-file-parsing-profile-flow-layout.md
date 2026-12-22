# File Parsing Profile Flow Layout Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 将文件解析配置改为四步分页、阶段侧栏和独立 Flow 弹框，整理操作区。

**Architecture:** 共享 DefinitionEditor 管理分步与完整校验，阶段卡和 Flow 弹框分离。主页面控制分步页码和固定底部操作，新建基本信息通过输入步骤插槽组合；Golden 使用共享编辑器默认导航。

**Tech Stack:** React 18、TypeScript strict、Ant Design 5、既有 Tool Flow / JsonObjectEditor；无新依赖。

**Spec:** [用户已确认设计](../specs/2026-11-03-file-parsing-profile-flow-layout-design.md)。当前会话执行，保留已有工具目录等未提交变更，不自动提交/合入/推送。

## Global Constraints

- 页面/步骤与弹框切换保留有效配置和未完成草稿；保存检查全部页面。
- 四个必选阶段、可选阶段省略及权重规则保持原契约。
- 原权限、CAS、会话围栏和 dirty/pending 保护保持；不改后端或数据库。
- 只读配置可翻页并查看 Flow；320px 内可操作，图区域局部滚动。

## Review Focus

- 未打开的 Flow 也要校验持久图；已关闭的 Flow 未完成字段必须阻止保存并重新定位。
- 隐藏页面/未选中阶段中的 JSON 和表单错误要返回正确页面及阶段。
- 新建操作仅最后一步展示，基本信息失败回输入页；嵌套组合不能生成嵌套 HTML form。
- 切换版本/App/租户/会话不能带入旧图或旧预览；保存 pending 时不能重复提交。
- 同一编辑器复用于 Golden 与只读配置，导航与只读查看入口保持可用。

### Task 1: 分步编辑器与 Flow 弹框

**Files:** 修改 `features/file-parsing/profile-editor/FileParseProfileDefinitionEditor.tsx`；新增分步导航/布局样式、独立阶段卡、`FileParseStageFlowModal.tsx`；修改编辑器测试。

**Interfaces:** 编辑器增加可选受控 `page/onPageChange`、`showNavigation` 和 `inputHeader`；默认自行导航。Flow 弹框提供同步 `validate()`，委托真实编辑器或 `validateFlowModel`，失败打开弹框并回调阶段定位。

- [x] 先补跨页保留/错误定位、单阶段显示、未打开和关闭后 Flow 草稿校验、只读导航测试，观察失败。
- [x] 实现四步及阶段导航，保留已初始化字段/编辑器，JSON 与 Flow 校验失败定位正确步骤；Flow 入口只显示摘要，编辑器置于保留状态的弹框。
- [x] 更新原测试通过用户可见步骤/阶段导航操作，验证原省略、权重、参数、精度契约仍通过。

### Task 2: 页面按钮与新建组合

**Files:** 修改 `pages/file-parsing-profiles/FileParsingProfilesPage.tsx`；新增配置操作 feature 及页面样式；修改交互测试，必要时复用现有元数据历史抽屉。

**Interfaces:** 页面控制 detail/create 页码；共享步骤导航接受操作槽。新建基本信息使用自身 Form 的 `component={false}` 插槽，保留原创建/保存/校验/发布 API。

- [x] 先补新建末步创建、输入错误返回、固定操作区、更多菜单、跨页保存失败和会话隔离回归，观察失败。
- [x] 将保存/步骤导航移到底部，校验/发布置顶，版本技术信息收起，刷新/版本历史/启停进入更多；列表页工具栏和筛选重排。
- [x] 定向验证主编辑入口、Golden 完整编辑器、只读与既有 Golden 版本导航保护。

### Task 3: 交付验证与审阅

- [x] 运行前端 lint/typecheck/test/build、设计门禁及自测、零外键/基线/diff 检查。
- [x] 使用真实页面/编辑器与明确受控 HTTP 做桌面/320px/键盘/reduced-motion 验证，检查 Flow modal、草稿保留与保存定位，清理临时入口与服务。
- [x] 独立只读审阅当前任务代码，处理实际发现并按所需范围复验；更新契约/验证报告，交付本地改动。
