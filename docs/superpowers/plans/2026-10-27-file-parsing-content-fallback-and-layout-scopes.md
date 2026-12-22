# File Parsing Content Fallback and Layout Scopes Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox syntax for tracking.

**Goal:** 实现已批准的类型化内容失败备用解析和版面搜索范围，补齐来源证明、续跑、回归和验证记录。

**Architecture:** 扩展现有 ROOT/STRATEGY 单元及统一证明入口，保留真实 FAILED 事实；扩展版面 v2 的搜索范围，不另建工作流。采用当前会话原生执行，最后独立审查全部变更。

**Tech Stack:** Java 21、Spring Boot 4、Jackson 3、MyBatis-Plus、PostgreSQL/Flyway；无新依赖。

**Spec:** [已批准设计](../specs/2026-10-27-file-parsing-content-fallback-and-layout-scopes-design.md)

## Global Constraints

- 用户已批准设计及继续实现代码、回归和验证文档；本轮留在当前隔离工作区，不自动提交、合并、推送或重启主服务。
- 使用现行 strategy@1、attempt@1、layout@2 / v2、match@2 单一路径；未声明新政策/范围时不改变已有正常行为及冻结普通计划。
- onContentFailure 原因仅 FIELD_MISSING / AMBIGUOUS_LAYOUT，非空、不重复、最多两项；必须有下一策略，策略总数 1–4。
- 内容失败 64 KiB 上限；类型化事实只用于 STRATEGY 的终止 FAILED。原文、URL、凭据、任意异常消息不进入失败快照。
- scope 的 INPUT_IMAGE 几何、逐页标题、严格边界、当前规则/比较/输出预算均保持；银行规则不进基础框架。
- 可信 App/租户/主体与真实代次/父租约贯穿；无默认 App、假 SYSTEM、物理外键；数据库只追加迁移。

## Review Focus

1. 先出现内容缺失、后出现几何/证据/预算错误：完整问题集合必须阻断，不能由第一个错误触发备用。
2. 失败写入未成功或父租约已过期：不得调用下一厂家，也不得将旧失败伪装成本次新事实。
3. 没有后置 repair 配置：新策略证明依然在候选构建和采纳时校验，人工修改不能绕过。
4. 范围外的重复标签、跨边界的近值和不相关的跨界段落：前者排除，候选跨界阻断，不相关段落不造成错误取值。
5. JSONB 往返、跨 generation 及同租户双 App：精确计划与失败摘要稳定，失败/成功子单元均不重放。

## File Structure

源码根为 backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing；测试使用同模块 src/test/java 镜像目录。新增文件按 core/layout、core/quality、core/flow、application/quality 的职责拆分；持久化沿现有 adapter/persistence/mybatis，不扩展业务模块依赖。

### Task 1: 版面搜索范围

**Files:**
- Modify: core/layout/LayoutRules.java、LayoutFieldExtractionEngine.java、LayoutTableExtractor.java。
- Create: core/layout/LayoutScopeSelector.java。
- Create test: core/layout/LayoutScopeExtractionTest.java。
- Modify test: adapter/capability/DocumentLayoutExtractProcessorTest.java。

**Interfaces:**
- Consumes: 当前 LayoutRules.Anchor、LocatedBlock、AnchorMatch、OcrLayoutBounds、Budget。
- Produces: LayoutRules.Scope；LayoutScopeSelector.select(Scope, List<LocatedBlock>, Budget) 的 Selection，暴露相交块、页范围、范围标题来源、实际范围证据和候选完整包含校验。
- FieldEvidence 增加可省略的 scope 证据列表，未声明范围时不输出空字段。

- [x] Step 1: 写合法矩形和标题偏移范围测试；同页两组 Code 分别写入 /a/code 与 /b/code，值及实际来源正确。加入表格同名表头、复合标题、同块 KV、多页、空表和裁片证据测试。

    assertThat(result.fields()).containsEntry("a", Map.of("code", "A"));
    assertThat(result.issues()).isEmpty();
    assertThat(result.evidence().getFirst().sources()).hasSize(1);

- [x] Step 2: 运行 LayoutScopeExtractionTest，确认当前拒绝 scope 的 INVALID_RULES 导致上述断言失败。
- [x] Step 3: 扩展 v2 规则解析与范围选择，复用现有锚点、几何、预算和行列提取；加入范围证据，真实标题放入 anchors。
- [x] Step 4: 补并执行拒绝测试：非法形状/未知键/非有限数、标题缺失或歧义、未知几何、跨界标签或候选值、标题跨页、范围越界及预算。断言阻断且无该目标的半成品字段或证据。
- [x] Step 5: 运行全部现有 Layout 与 DocumentLayout 测试，记录 RED/GREEN 和未提交范围检查点。

### Task 2: 类型化内容失败与持久单元

**Files:**
- Create: core/quality/FileParseContentFailureReason.java、FileParseContentFailureException.java。
- Create: core/flow/FileParseUnitFailure.java、FileParseContentFailureEvidence.java。
- Modify: core/stage/FileParseProcessorDescriptor.java、core/flow/FileParseUnitSnapshot.java、port/FileParseExecutionUnitRepository.java。
- Modify: application/flow/FileParseUnitExecutionService.java、adapter/persistence/mybatis/FileParseExecutionUnitEntity.java、FileParseExecutionUnitMapper.java、MybatisFileParseExecutionUnitRepository.java。
- Create app migration: 实施时 Asia/Shanghai 时间戳命名的 file_parse_content_failure_facts.sql。
- Create/modify tests: core/quality/ContentFailureContractTest.java、application/flow/FileParseUnitExecutionServiceTest.java、现有 Repository/Flyway 测试。

**Interfaces:**
- Consumes: Task 1 的版面问题码；现有计划、单元、来源制品身份及请求锁围栏。
- Produces: 完整原因集合的类型化内容异常；FileParseUnitFailure（errorCode、retryable、可空内容事实）；统一 fail(lease, failure, now)。
- FileParseContentFailureEvidence 保存设计要求的真实身份/计划摘要/问题/原始证据引用；构造、编码和解码均严格限制。

- [x] Step 1: 写失败类型、不可变事实、64 KiB、普通失败不含内容证据，以及 FAILED 内容事实不可重试/伪装成功的测试。
- [x] Step 2: 运行新测试，确认因缺少契约失败。
- [x] Step 3: 实现类型、descriptor 能力声明、统一 fail 契约与快照，更新仓库/fixture 调用方，保留普通错误码与重试行为。
- [x] Step 4: 为真实 PostgreSQL 追加迁移写拒绝测试，再实现三列、CHECK、Mapper JSONB 往返与原子 fail。验证旧租约、父租约、取消、回滚、双 App/双租户及真实审计来源；基线不变。
- [x] Step 5: 执行新增契约、单元、Repository 与 migration 测试，记录 RED/GREEN 和未提交范围检查点。

### Task 3: 内容失败切换与来源证明

**Files:**
- Modify: core/quality/ExtractionStrategyConfiguration.java、adapter/capability/DocumentExtractionAttemptProcessor.java、DocumentStrategyExtractProcessor.java、DocumentLayoutExtractProcessor.java。
- Create: application/quality/FileParseStrategyProofVerifier.java；按职责抽取失败事实/前缀证明工具类。
- Modify: application/quality/FileParseQualityProofVerifier.java、application/profile/FileParseProfileDefinitionValidator.java、相关 autoconfigure 装配。
- Create/modify tests: DocumentStrategyExtractProcessorTest、DocumentLayoutExtractProcessorTest、ContentFailurePublicationTest、FileParseStrategyProofVerifierTest、装配测试。

**Interfaces:**
- Consumes: Task 2 的失败类型/持久事实；Task 1 的完整问题集合与实际来源。
- Produces: onContentFailure 的发布/运行校验和冻结；真实失败后的下一项策略执行；完整前缀私有证明。
- FileParseStrategyProofVerifier 在现有构建/采纳证明入口调用，并在无 repair 配置时校验新能力；不改变授权人工编辑字段的语义。

- [x] Step 1: 写“合法空结果/缺字段/歧义后备用成功、混合硬错误阻断、未声明政策仍阻断、临时失败重试原策略”的测试并确认 RED。
- [x] Step 2: 实现声明式政策、typed 异常包装、持久证据回读和严格切换；下一项只取冻结列表，不能从异常/候选指定。
- [x] Step 3: 写失败写入被拒不切换、中断恢复不重放、备用成功复用、跨 generation 事实不改写和 JSONB 往返测试；确认 RED 后实现。
- [x] Step 4: 写前缀缺失、跳过未执行策略、伪造原因/计划/摘要/原始来源、跨 App/组、无 repair 配置和人工编辑采纳测试；确认 RED 后实现共享证明校验与装配。
- [x] Step 5: 运行相关策略、发布、质量、候选、审核和 ApplicationContextRunner 测试；记录 RED/GREEN 和未提交范围检查点。

### Task 4: 应用链路、文档与最终验证

**Files:**
- Modify/create: saasforge-app/src/test 的文件解析持久化、装配及受控 HTTP 完整链路测试。
- Update: docs/foundation/file-parsing/advanced-extraction.md、implementation-contract.md、post-quality-repair.md。
- Update: docs/scope/database-initialization.md、quality-gates-scope.md 及受迁移计数影响的门禁。
- Create: docs/scope/file-parsing-content-fallback-layout-scopes-validation-20261027-report.md 及相应证据摘要；更新 verification-index.md 和必要索引。

**Interfaces:**
- Consumes: Tasks 1–3 的完整当前契约及已有 File/URL、审核、通知链路。
- Produces: 可复现的测试证据与现行文档，不把本地桩当真实厂家验收。

- [x] Step 1: 在真实 PostgreSQL/对象存储及受控 OCR/AI HTTP 中添加正常成功与内容失败切换用例，覆盖 FILE、签名 URL、失败续跑、范围来源、人工修改、采纳幂等及回调；先确认新断言 RED。
- [x] Step 2: 完成最小装配修正，验证正常成功仍只调用一次，已成功和终止内容失败均不重放，错误 App/租户不进入厂家调用。
- [x] Step 3: 执行 file-parsing/OCR 模块与相关 app 回归，并按最终范围运行 Java 21 全量 clean test；每次读取最终 Surefire 结果，记录跳过/失败。
- [x] Step 4: 运行无外键扫描及其自测、文档链接、空白和敏感信息检查，更新实际统计和证据边界。
- [x] Step 5: 按 executing-plans 派发一次完整变更独立审查；必要修复按 RED→GREEN 完成，再运行对应完整回归。审阅最终变更范围，保留未提交结果。

## Verification Commands

定向 TDD 使用 Java 21，Maven -o -f backend/pom.xml -pl saasforge-modules/file-parsing -am，-Dtest 指定当前测试类，-Dsurefire.failIfNoSpecifiedTests=false。

最终以 Java 21 执行 mvn -o -f backend/pom.xml clean test；无物理外键门禁使用 python3 scripts/check_no_physical_foreign_keys.py，空白检查使用 git diff --check。没有前端产品修改时不宣称前端回归通过；若实现确需改前端，则按 AGENTS.md 补 lint/typecheck/test/build。
