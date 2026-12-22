# File Parsing Flow Designer Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans task-by-task. Steps use checkbox (`- [ ]`) syntax.

**Goal:** 将 Stage Tool Flow 改成工作流式三栏编排，保留现有执行契约。
**Architecture:** 纯结构操作与稳定前端节点身份、X6 投影/适配器、库与属性组合分别归 feature；作者状态拥有完整撤销快照，Stage authoring 仍拥有目录与预览。
**Tech Stack:** React18/TypeScript/AntD5/X6，无新依赖。
**Spec:** [直接实施范围](../specs/2026-11-03-file-parsing-flow-designer-design.md)。在既有 codex 分支执行，保留未提交工作，不自动提交。

## Global Constraints

- 保留六种结构化 Flow、所有字段草稿与 JSON source 精度；wire 不含前端位置/身份。
- 不更改后端/API/权限/CAS/可信会话边界，Golden 继续使用共享编辑器。
- 320px、只读、键盘可完成关键导航与操作。

## Review Focus

- ID 为空/重复时必须继续选择与修正准确节点，不错误替换同名节点。
- 插入/排序不能丢分支条件、备用验收或替换循环原有正文。
- 撤销/重做不能丢未完成 JSON/输入名，输入框自身快捷键不被全局抢占。
- 属性编辑/选中不重建画布或重置用户视口；弹框首次打开/恢复必须正确测量。
- 弹框隐藏保存、只读与会话切换仍清理/阻止原有风险。

### Task 1: 结构操作与画布投影

**Files:** 修改 tool-flow/fileParseToolFlowModel.ts；新增 fileParseFlowCanvasModel.ts 与对应测试。
**Interfaces:** createFlowEditorKeys()/flowEditorRows(flow,keys) 产生稳定 key；replace/insert/move/removeEditorFlowNode 仅更新指定作者节点并保留元数据。projectFileParseFlow(flow,keys) 产生纯前端 nodes/edges/尺寸。
- [x] 先补重复 ID 定位、顺序插入、分支排序、循环正文保留、投影顺序/分支/汇合及无 UI wire 的测试，观察 RED。
- [x] 实现稳定身份、AST 操作与语义图形投影，定向通过。

### Task 2: 三栏作者交互

**Files:** 修改 FileParseToolFlowEditor.tsx；提取 FileParseFlowNodeInspector.tsx；新增 FileParseFlowCanvas.tsx、FileParseFlowNodeLibrary.tsx、fileParseFlowDesigner.css。
**Interfaces:** Canvas handle 提供 zoom/fit/layout/focus；库发出类型/精确工具添加或节点选择；主编辑器保留 validate() 与现有 props，并拥有完整 undo/redo 快照。
- [x] 先补三栏、插入/排序、undo/redo 未完成输入与问题定位、只读/重复 ID 交互测试，观察 RED。
- [x] 实现可折叠库、自适应增量画布、节点 +、右侧属性/问题、手机面板切换与工具栏；复用原参数控件。
- [x] 相关模型/编辑器/Stage authoring/Profile/Golden 测试通过，核验 wire 与精度。

### Task 3: 集成与交付

**Files:** FileParseStageFlowAuthoring.tsx、profile-editor/FileParseStageFlowModal.tsx，契约与验证报告。
- [x] 目录分页与编译预览融入工作台，保持接口与迟到响应保护；适配大弹框高度。
- [x] lint/typecheck/test/build、设计门禁与自测、零外键、链接和 diff 检查通过；全量测试独立执行。
- [x] 浏览器验证桌面/320px/键盘/reduced-motion 与隐藏错误保存；清理临时服务；一次独立只读审阅，按真实发现复验。
