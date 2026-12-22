# File Parsing Flow UI Alignment Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** 完整补齐三处前端与后端架构差距。
**Architecture:** 运行界面读取真实执行事实；Schema 编辑复用精度安全 JSON source 模型，引用选择遵循词法可见性。后端仅暴露已注册 Stage Schema 的只读目录。
**Tech Stack:** React 18 / TypeScript strict / Ant Design 5 / Vitest / Spring MVC。
**Spec:** docs/superpowers/specs/2026-11-02-file-parsing-flow-ui-alignment-design.md

## Global Constraints
- Native 执行；现有隔离工作区；不自动合并、推送、重启。
- 复用共享 HTTP、可信会话与权限；内部 ID 为字符串；不引入依赖、迁移或新权限。
- 数字使用 JSON source token；未完成草稿不能被选择节点或版本变化静默丢弃。
- 后端编译、原生来源授权和发布冻结仍是最终权威。

## Review Focus
- 普通路由 EXTRACT 和 BUSINESS_MATCH 也可能有 UNIT Flow，纯投影不能伪装 Flow。
- 相同 ROOT 的不同修复轮次和 Golden side 必须可区分。
- 嵌套对象、混合数组、nullable、oneOf、未知字段与精确数字不得被截断或重置。
- 引用不能跨并行/备用分支、引用自身/后续节点，循环输入只能来自祖先。
- 目录分页、会话或节点切换、未完成草稿与旧异步响应不能污染新对象。

### Task 1: 生产入口与执行身份
**Files:** FileParseStageTimeline.tsx/.test.tsx; FileParseFlowRuntime.tsx/.test.tsx; new FileParseFlowOwnerSummary.tsx under existing feature.
**Interfaces:** 消费 FileParseFlowReadTarget / FileParseFlowSummary，提供统一 owner 展示。
- [x] 补路由 EXTRACT、BUSINESS_MATCH 和任意普通 Processor 的展开查询测试，修复列表/详情身份测试；先运行确认 RED。
- [x] 去除 Processor 推断，展开时挂载真实 receipt Runtime；补全用途、轮次及 ROOT/UNIT/side。
- [x] 运行三个目标测试文件，确认 PASS；提交。

### Task 2: Schema 参数表单
**Files:** shared/ui/JsonEditor/JsonSchemaValueEditor.tsx; jsonSchemaEditorModel.ts; tests; FileParseToolFlowEditor.tsx.
**Interfaces:** 消费 schema: Record<string,unknown> / JSON source / JsonEntry 草稿；输出精确 JSON source 与有效性。
- [x] 补嵌套对象/数组、枚举、nullable/oneOf、未知字段、精确数字和无效草稿测试；运行确认 RED。
- [x] 递归 Schema 控件和基础校验；开放对象复用 JsonValueEditor；参数接入现有草稿与 validation。
- [x] 运行 Schema 与 Flow 编辑器测试确认 PASS；提交。

### Task 3: Schema 输入和引用引导
**Files:** FileParseCatalogController + MVC test; fileParsingToolFlowApi + test; FileParseStageFlowAuthoring; FileParseFlowBindingEditor; new schema/scope model and tests; Flow editor integration tests.
**Interfaces:** GET /file-parsing/catalog/flow-stage-schemas; frontend listFileParseFlowStageSchemas; scope context for visible nodes/loops/stage schema; input schema to named bindings.
- [x] 补 Stage Schema 授权/类型契约、固定输入字段、词法可见性、Pointer/循环/条件/验收 EVAL、版本与草稿保留测试；先 RED。
- [x] 暴露服务器原有 Stage schema；按当前 Stage 接入输入 schema；声明输入和可见来源选择、Pointer 选择/数组位置与可选默认值。
- [x] 运行目标前端测试与后端 MVC 测试确认 PASS；提交。

### Task 4: 验证与审阅
**Files:** docs/foundation/file-parsing/stage-tool-flow.md; docs/scope/file-parsing-flow-ui-alignment-20261102-report.md.
**Interfaces:** 验证前三任务最终集成代码。
- [x] 前端 lint/typecheck/test/build、设计检查及其自测、git diff --check 和零外键检查，记录最终结果。
- [x] 独立整分支代码审阅，Critical/Important 通过 RED→GREEN 修复并完成必要回归。
- [x] 更新现行契约与验证记录，记录限制与审阅结论；提交并交付。
