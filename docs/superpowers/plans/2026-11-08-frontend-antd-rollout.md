# 全站 Ant Design 前端改造 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 将用户确认的 Ant Design v3 浅色原型落实到全部生产入口，完整保留业务交互、权限和数据隔离。

**Architecture:** 复用共享 DesignProvider、NavigationSidebar、DataTableShell、DetailDrawer、ManagementWorkspace 及现有领域 feature。仅修改呈现与必要的 UI 交互；不替换 API、会话、权限、领域生命周期或业务状态。按全站库存逐项核对，不以九类代表屏替代所有入口。

**Tech Stack:** React 18.2、TypeScript strict、Ant Design 5.27.6、React Router 6.30.4、现有 X6/ECharts/Univer。

**Spec:** ../specs/2026-11-05-frontend-experience-optimization-design.md；../specs/2026-11-05-frontend-experience-page-matrix.md；用户本轮批准 v3 原型正式实施。

**2026-11-08 批次状态：** 本批完成 P1 共享基础以及 P2/P3/P4 的共性组件与表面适配，当前 71 个生产入口均已登记。下列已完成项指本批源码与所注明的验证范围；P3 独立编辑工作区、P4 动态对象及全部业务状态、P5 受限身份/外部验收继续按阶段推进，不以首批完成替代整项完成。详见实现报告（历史资料已从开源副本移除）。

## Global Constraints

- 原型参考 `saasforge-preview-antd`，不把模拟业务与示例数据复制到产品。
- 默认文字 14px、控件 32px；浅色侧栏 216px、顶栏 52px、页面/卡片 16px；小屏常用动作 44px。
- Ant Design 或包内组件满足时直接复用；专业画布、图表和工作簿保留现有库。
- 不修改服务端、业务 API、权限目录、路由授权、App/租户传输与会话隔离。
- 不删事件入口、字段、Tab、详情、状态推进、文件读写或专业编辑器能力。
- 只在所属布局中优化视觉，不用全局缩放、全量 compact 或 DOM 扫描补交互。
- 源码清单、受控 fixture、真实本地 API 与外部服务验收分别记录。

## Review Focus

- 筛选、分页、Tab 和返回保持状态，长名称/ID 不裁掉真实读取出口。
- 编辑失败保留输入；关闭/返回遵循既有 dirty 与 pending 规则。
- 菜单复用仍由授权目录生成，租户切换继续重建会话 owner。
- 弹层的标题、可见退出、焦点、Escape 和键盘操作可用。
- 窄容器不只依据窗口判断；二维内容只在局部滚动。

### Task 1: 全量库存和回归边界

**Files:** `scripts/frontend-experience-inventory.mjs`、`scripts/tests/frontend-experience-inventory.test.mjs`、`docs/scope/evidence/frontend-antd-rollout-20261108/*`。
**Interfaces:** consumes 当前 routes/pages/TSX；produces 带 SHA 的路由、生产源码、组件、事件入口与受保护契约基线。

- [x] 先为库存解析与缺失检测写测试并观察失败。
- [x] 生成全部当前路由和内部 JSX 交互清单；在后续差异中检测丢失项，允许的组件替换逐项说明，不把静态扫描当作完整业务状态验证。
- [x] 跑已有全量 Vitest 基线，452 文件、3856 项通过。

### Task 2: 主题、导航与共享组件

**Files:** `shared/design/{theme,DesignProvider,ConsoleNavigation,UserMenu,foundation}`、宿主与平台布局、`shared/ui/{DataTableShell,Toolbar}`。
**Interfaces:** 保持现有公开 API，Navigation 增加内建折叠状态；UserMenu 以 Ant Design Dropdown/Menu 提供相同菜单行为。

- [x] 回归锁定菜单授权、会话重建、键盘开闭、焦点恢复和表格分页/窄容器固定列。
- [x] 实施浅色导航、紧凑布局、标准表格、中文关闭和浮层命名；不向共享层注入业务策略。
- [x] 跑共享/布局/权限/认证针对性测试，最终随完整套件通过。

### Task 3: 普通页面、认证与详情

**Files:** 全量库存内普通列表/树关系/认证异常页面及共享业务展示组件。
**Interfaces:** 使用现有领域 hook 与查询契约，统一页头、筛选、表格、只读详情和弹层容器。

- [x] 生成每个入口、内部 JSX 组件与事件库存，复用现有 Tab、表单与详情 feature；未登记删除为零。
- [x] 修正共性重复标题/纵排工具栏/过宽筛选/小屏溢出，保持事件处理和 PermissionGate。
- [x] 对新增交互回归先观察失败再修改；原有功能测试保持通过。
- [ ] 使用真实允许租户与受限身份，继续验证全部角色/数据范围组合和内部业务状态。

### Task 4: 复杂编辑与版本治理

**Files:** 文件解析、BI、模板、消息、发布治理相关页面与样式。
**Interfaces:** 保留精确版本、原始摘要、dirty、校验、发布、UNKNOWN 和敏感读取契约。

- [x] 在既有 ManagementWorkspace/AnalyticsEditorShell 和编辑抽屉上实施共享主题与容器适配，保留专业 feature。
- [x] 按库存保留字段组件、分页/Tab/历史/发布/预览动作，不将不同领域动作合并；此项为源码保留检查。
- [x] 跑原有回归，包含失败保留、发布阻断、迟到响应、只读版本和关闭策略。
- [ ] 按已批准方案逐领域推进 Profile/数据接入独立编辑工作区与返回上下文，不以本批容器适配替代后续交互迁移。

### Task 5: 专业工作台与查看器

**Files:** Agent/IM、Workflow/Flow、Golden、BI 看板、报表、PDF 与运行诊断的既有组件/样式。
**Interfaces:** 不替换专业库、不改流式与任务事实；在所属容器统一表面和响应式布局。

- [x] 去除所属容器过重装饰/嵌套留白，保留画布工具、节点/属性、消息/队列、结果与面板出口。
- [x] 保留容器查询与 reduced-motion；已有专业工作台单测随完整套件通过。
- [ ] 使用有效对象/版本样本继续验证 16 个动态入口、专业二维交互及查看器状态，分别记录桌面与窄容器结果。

### Task 6: 全站收口与交付

**Files:** `docs/scope/frontend-antd-rollout-report.md`、全部库存/覆盖和浏览器证据。
**Interfaces:** 输出真实验收结果；静态/单测/浏览器/API/外部边界互不替代。

- [x] 对比库存并解释 8 个受审替换；受保护 API/权限/隔离无未登记修改，3 个 IAM 文件仅 Table size 差异精确核对。
- [x] 完成 lint、typecheck、完整 test、build、check:design、9 项脚本测试、git diff --check；最终 454 文件、3865 项测试通过。
- [x] 真实浏览器 55 个固定入口 × 1366/390/320，共 165 条观察；验证菜单、详情、校验、dirty、键盘与减少动画，单列动态对象/受限身份。
- [x] 独立差异审查并修复重要问题；保留最终三项补充复审记录。
- [x] 分阶段提交本批变更：库存 `7779a63d`、共享基础 `31c508e2`、页面适配 `da28ecbc`，报告与证据单列提交；不推送、不部署。
- [ ] U1–U12 与 S01–S34 按适用项完成领域真实状态及外部依赖验收后，才关闭整项 P5。
