# 内置解析 Flow 参考示例 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans inline; no implementer agents, one final fresh whole-branch review. Steps use checkbox syntax.

**Goal:** 将旧内置示例升级为真实内容、作者 Flow 与配套 Golden 参考。
**Architecture:** 现有 Demo Profile v4 + 注册 Tool/共享表达式；固定参考 ZIP 与人工期望；原创建/来源捕获流程不变，页面组合 feature 交互。
**Tech Stack:** Java21/SpringBoot4/Jackson3/PDF-independent ZIP，React18/TS strict/AntD5/Vitest。
**Spec:** docs/superpowers/specs/2026-11-03-file-parsing-demo-flow-upgrade-design.md

## Global Constraints
- 原 Profile code、历史发布快照、请求恢复和权限边界不变；新版本4，不原地修改3。
- 无新依赖/迁移，不伪造模型输出或固定质量，不绕过原生来源证明、App/租户、Actor和留存链。
- Native 行内实现；保留当前隔离工作区，分支 codex/file-parsing-demo-flow-upgrade 起点 master d4ce441e；不自动集成/推送/重启。

## Review Focus
- 单页与多页输出真实差异、原生内容为空、缺证据或 UNKNOWN，不得被短文本备用掩盖。
- v3/自定义高版本和同版本冲突、不同 App 发布，不得改写历史或无意回退当前配置。
- Golden 人工期望不能来自实际运行结果；正文/顺序/数量变化必须比较失败。
- 参考预览和下载不是创建/执行权限；失败/迟到结果不能覆盖已编辑或新 owner 的草稿。
- 成功初始化和下载、Case保存与评估是独立动作，不能自动制造业务采纳或供应商成功事实。

### Task 1: v4 Profile 与真实作者 Flow
**Files:** application/debug/FileParseDebugDemoProfileDefinitionFactory.java, new FileParseDebugDemoFlows.java, related service tests; flow/compiler/native integration tests; profile persistence smoke as required.
**Interfaces:** definition(appId) returns version4; flow() returns author-only schemaVersion/body JSON map; existing service View contract retained. Task2 reference contents must produce real2-page output matching v4 schema.
- [x] RED：v4/七阶段含flow.extract及AGGREGATE、无固定质量、真实注册Tool/AVIATOR编译与精确依赖；充分/短文本备用、空内容失败、原生结果只提取一次、确定页序/并行2；v3和双App幂等保护。
- [x] GREEN：构建专用作者Flow helper和v4定义，使用现有Tool、stage host、aggregation及发布机制，补必要版本保护，不改变全局执行语义。
- [x] 验证 Demo/Flow/发布相关测试与应用装配 smoke PASS，提交。

### Task 2: 固定参考文件、人工 Golden 契约与授权 API
**Files:** new application/debug/FileParseDebugDemoReference.java/View; FileParseDebugController or dedicated reference controller; web and reference/comparator tests; explicit auto-configuration + context tests when changed.
**Interfaces:** sampleBytes()/sampleFilename()/checksum; expected()/assertions() immutable DTO. GET sample attachment uses existing request:debug; GET Golden reference uses existing case write. Task3 consumes typed JSON and Blob via shared API.
- [x] RED：确定ZIP顺序/正文/摘要，无敏感信息；人工期望及2页1候选严格比较/变异失败；超权限及未认证拒绝、可信入口不接收App/actor、只读无隐式业务写入。
- [x] GREEN：集中定义参考内容及期望，真实提取集成核对预设；两个认证GET，不在模块里制造Golden来源/Run/Case。
- [x] 验证参考、比较、MVC、装配测试 PASS 并提交。

### Task 3: 示例引导、下载与 Golden 草稿显式应用
**Files:** shared/api/fileParsingApi.ts/types/tests; feature requests optional demo section; new golden reference preview feature + GoldenRevisionForm + tests.
**Interfaces:** typed getReference(signal), getSample(signal)->BlobResponse; preview apply callback receives fixed expected JSON source/assertions; no mutation API on preview/apply.
- [x] RED：下载与初始化独立、文案及权限；预览不写草稿/不提交，显式应用覆盖前可审阅、取消/失败保留草稿、真实来源仍必填、迟到/owner切换隔离；请求冻结期间禁止冲突动作。
- [x] GREEN：现有标准按钮/弹窗、API Client、query/epoch和下载工具复用；精确ID保持字符串。
- [x] 验证 feature/API/route与Golden相关测试、lint/typecheck PASS 并提交。

### Task 4: 文档、完整验证与独立审阅
**Files:** file-parsing contracts; docs/scope/file-parsing-demo-flow-upgrade-20261103-report.md, evidence JSON, verification-index.
**Interfaces:** 前三任务最后提交；固定参考与实际原生提取证据不能混作真实外部服务。
- [x] 同步用法、历史版本、真实业务边界及Golden闭环；后端clean test、前端全部门禁、零外键/链接/diff；桌面320px键盘及失败路径。
- [x] 一次 fresh 整分支审阅；Important/Critical 一次RED→GREEN修复并全量回归；最终源码与日志对应，文档提交，Native ledger完整归档清理。
