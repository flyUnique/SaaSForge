# Management Interaction Unification Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** 完整修复六类内容堆叠和交互耦合，保持原业务行为、原API及权限。
**Architecture:** 页面内管理列表与单对象工作视图分离；独立表单弹窗；复杂表单保留状态分区；共享机制不拥有业务状态。
**Tech Stack:** React18 / Ant Design5 / TypeScript strict / Vitest / Playwright。
**Spec:** docs/superpowers/specs/2026-11-02-management-interaction-design.md

## Global Constraints
- Native逐项执行，现有隔离工作区新分支；不自动合并、推送、重启。
- 无新依赖、后端API/权限/数据库变更；ID、CAS、内容摘要与可信会话保持。
- 把正确业务行为的回归与结构改造一起验证；不自动保存/发布/初始化/重放未知提交。
- Form.List、未完成JSON和上传File在分区切换时保留；失败不清空草稿；pending阻止误关和冲突跳转。
- 历史列表只描述真实返回数据，不制造执行历史、分页或总数。

## Review Focus
- 子编辑器程序化setFieldValue与未完成JSON也必须触发离开保护，保存/校验失败不得错误markClean。
- 隐藏表单字段校验必须能切到正确分区，不因分区未挂载遗漏字段或丢ref。
- 父列表/对象/会话切换后，旧结果、错误、finally和成功导航不能影响新对象。
- 配置目标、执行目标和已提交执行事实独立；原当前App/租户禁止规则及权限不变。
- 可见按钮的保存/校验/发布/执行状态与原API契约一致；小屏和键盘都能返回正确来源。

### Task 1: 合同版本与单版本工作区
**Files:** shared/design/ManagementWorkspace.tsx/.css; features/contract/template/ContractTemplatePanel.tsx; template/pdf/ContractTemplatePdfWorkbench.tsx; new ContractTemplatePanel.interaction.test.tsx.
**Interfaces:** Produces ManagementWorkspace({title,description?,onBack,backLabel?,backDisabled?,actions?,children}); PDF adds optional showLifecycleActions(default true). Contract owns version-view and dirty/pending.
- [x] RED：管理表不内联编辑；进入版本；未保存返回/关闭确认并保留或明确放弃；保存失败保留CAS与输入；只读无写入口；单一生命周期动作区。
- [x] GREEN：复用现有业务方法，实现列表/单版本分离、配置分区与所有离开保护，统一动作。
- [x] 验证合同交互/编辑模型/PDF/ContractsPage/API相关测试PASS并提交。

### Task 2: 解析任务审核与诊断分区
**Files:** pages/file-parsing-requests/FileParsingRequestsPage.tsx/.test.tsx; optional new components/FileParseRequestDetail.tsx.
**Interfaces:** Existing request DTO and child callbacks unchanged; default result tab and retained checkpoint form.
- [x] RED：默认显示候选与Checkpoint；执行/证据分区按需打开；切换保留审核输入；权限、重试和关闭过期响应回归。
- [x] GREEN：精简概况与四个任务分区，保留原组件及正式流程。
- [x] 验证FileParsingRequestsPage、Checkpoint、Candidate、StageTimeline测试PASS并提交。

### Task 3: 初始化配置与执行目标隔离
**Files:** pages/tenant-app-initialization/TenantAppInitializationPage.tsx/.interaction.test.tsx; optional features/tenant-initialization/TenantInitializationExecutionPanel.tsx.
**Interfaces:** No backend history API; execution target state independent from selectedAppId; original submit/get execution API unchanged.
- [x] RED：两类入口，执行目标变更不切配置；原目标禁止规则；提交失败留稿、真实结果详情、ID查询与权限边界。
- [x] GREEN：配置/执行视图、独立执行弹窗和结果展示，明确已加载结果范围，保留发布配置和授权逻辑。
- [x] 验证TenantAppInitializationPage交互及IAM API测试PASS并提交。

### Task 4: Agent Studio版本表与计划表单
**Files:** pages/agent-studio/AgentStudioPage.tsx/.test.tsx; new features/agent-studio/AgentStudioManagement.tsx; optional .css.
**Interfaces:** Original restore/rollback/copy/createSchedule/toggle callbacks retained; management form state participates in page guard.
- [x] RED：版本/计划表；新建弹窗关闭确认、失败留稿、禁止重复与pending跳转；原真实预览、保存边界与权限回归。
- [x] GREEN：提取管理视图，表格/独立计划表单，保留业务执行函数。
- [x] 验证AgentStudioPage、AgentStudioSaveBoundary和AgentDraft测试PASS并提交。

### Task 5: 消息规则分区及错误定位
**Files:** pages/messages/MessageEventRuleModal.tsx/.test.tsx; optional new features/messages/messageRuleSections.ts.
**Interfaces:** Same Form and payload; all tab panes forceRender, JSON handles remain stable; errors map to their field section.
- [x] RED：基础/触发/模板/收件人分区；预设、Form.List、未完成JSON切换保留；保存错误切到对应区；原渠道/角色/作用域/触发校验回归。
- [x] GREEN：保留字段实现，重新组织表单与高级信息，联动定位错误。
- [x] 验证MessageEventRuleModal与messages feature/API测试PASS并提交。

### Task 6: 交换模板单版本视图
**Files:** features/bi/data-exchange/ExchangeTemplateDrawer.tsx; ExchangeTemplatesPanel.test.tsx; optional ExchangeTemplateDrawer.interaction.test.tsx.
**Interfaces:** Uses Task1 ManagementWorkspace; original editor.discard and version/payload/file state retained.
- [x] RED：版本列表与编辑分离；返回/关闭dirty；配置/工作簿/发布分区留稿；上传、contentDigest、审核状态和权限回归。
- [x] GREEN：管理入口/单版本视图，保留业务函数，统一返回与操作层次。
- [x] 验证ExchangeTemplatesPanel、ExchangeJobs、API相关测试PASS并提交。

### Task 7: 综合验证、浏览器与独立审阅
**Files:** docs/scope/management-interaction-20261102-report.md; touched implementation-contract docs as needed.
**Interfaces:** All six completed feature tasks; Native fresh whole-branch review only.
- [x] 前端lint/typecheck/test/build，设计门禁/自测、零外键、文档链接、diff --check。
- [x] 六类真实组件受控浏览器桌面/320px/键盘关键路径与失败/pending保护，记录证据边界。
- [x] 一次独立整分支审阅；Important/Critical一次RED→GREEN修复、全量回归；记录结果并提交。
