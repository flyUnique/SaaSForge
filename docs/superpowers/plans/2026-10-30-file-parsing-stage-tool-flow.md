# File Parsing Stage Tool Flow Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. Native execution selected by user on 2026-10-30; this plan does not authorize deployment, pushing, or real external calls.

**Goal:** 在文件解析 Stage 内交付可配置的条件、并行、逐页遍历和失败备用，并复用类型化 EVAL、原生来源证明及持久恢复。

**Architecture:** 保留现有 Pipeline/Stage/ROOT 边界，以结构化六节点编译计划和六张技术表管理 Tool Flow。执行通过现有 AsyncJob、File、OCR/AI 与资源准入端口；表达式复用 expression-core，生产、修复和 Golden 各自保留真实 owner。只有恢复、证明和最终验收完整的 Flow Host 才能发布。

**Tech Stack:** Java 21、Spring Boot 4、Jackson 3、MyBatis-Plus、PostgreSQL/Flyway、JUnit Jupiter、React 18、TypeScript strict、Ant Design 5、现有 X6 和表达式模块。

**Spec:** [已批准的 proposal-v2](../specs/2026-10-30-file-parsing-stage-tool-flow-design.md)

## Global Constraints

- 结构化无环图；六种节点为 TOOL、SEQUENCE、SWITCH、PARALLEL、FOREACH、FALLBACK。SWITCH 多命中报错；PARALLEL 只支持 ALL。
- 值绑定显式使用 REFERENCE / CONSTANT / EVAL；条件结果必须 BOOLEAN；NUMBER 使用 BigDecimal，不做隐式真值/字符串强转。
- 当前 AVIATOR/1/SAFE_V1 仅 BOOLEAN。本次登记真实结果/函数能力并接入 EVAL，不扩大现有 SAFE_V1 语义；NUMBER/STRING 用测试 Provider 证明扩展端口，不宣称生产 Provider 已支持。
- 单 Stage canonical JSON 256 KiB、静态节点 256 个；结构深度 8，FOREACH 最多嵌套 2 层，单集合 10000 项，单 owner 动态节点 50000 个。
- FALLBACK 每块最多 4 项、每个实际识别输入路径最多 4 次策略候选；Tool 技术尝试最多 3 次，包含首次。资源等待/纯重调度不计真实失败。
- 请求内并发 1–32、默认 4，根/页/Tool 共用预算；节点 JSON 输出 256 KiB，图持久正文累计 64 MiB，更小原生预算优先。
- EVAL 沿现有 ExpressionHardLimits；request/Debug Run 累计最多 100000 次求值，包括失败、技术重试和质量重放；成功复用不重复计次。
- 自动恢复沿当前原生 Job 固定截止；人工 retry 的新窗口必须显式 WINDOW_ADOPT，不修改旧调用期限、request.createdAt 或 UNKNOWN。
- UNKNOWN 不重发、不备用，不因取消、配额过期或新 generation 消失；原生效果账本为唯一效果事实源。
- Profile 为唯一配置版本历史；已有发布版本和迁移不改写。新平台表零物理外键，维护平台表清单、删除守卫及 AUDIT-ACTOR-001。
- 来源 App/租户和实际操作者从可信入口/持久 owner 恢复，SYSTEM 无注册身份时 ID 为空且执行来源真实；外部 ID 使用规范 bigint 字符串。
- 不新增专用扫描器、调度线程池、唤醒表、通用图 Maven 模块或 file-parsing 总开关；不依赖 Agent、Workflow 或业务模块。
- 普通 Processor 保持原契约；新 Flow 的必需 Stage 动作不可删除，最终审核采纳只走原业务应用服务。
- 本计划所有任务完成前，不把不完整 Host 放入可发布目录。计划内测试默认使用 fake/fixture，不自动连接真实供应商。

## Review Focus

1. 父协调 Job 多次 RESCHEDULE/claim 后，在途子节点仍能合法完成；旧执行权又必须失效。由任务 8、9、15 的父 tick/监督回归证明。
2. 同一个 Golden Case 的两侧、多根、修复轮次和草稿定义不能撞键或错误复用。由任务 6、15 的身份隔离回归证明。
3. 同页不同 Tool、不同尝试遇到“远端已返回但本地接受失败”不能重发，也不能误复用其他调用。由任务 10、12 的崩溃/调用身份测试证明。
4. 完整证明加替换机器候选、修复后纯图重算、NORMALIZE 中间边界必须被正确验证。由任务 14 的独立构建/审核回归证明。
5. 大集合、稀疏/可空输入、EVAL 类型不匹配和会话切换后的迟到响应不能丢页、默认 false 或覆盖新草稿。由任务 3、7、18、19 的失败测试证明。

---

## 0. 执行准备与文件职责

执行时先使用 using-git-worktrees 检查当前环境并建立或确认隔离工作区；本轮只有计划文档，不提前创建产品实现工作树。开始执行时重新读取 AGENTS.md 和设计，检查是否有其他并行变更；不得 reset、覆盖或混入已有改动。

下列路径别名仅用于缩短本计划，均相对仓库根，不是运行时环境变量。每个文件路径由别名和后缀精确拼接：

| 别名 | 精确根路径 |
| --- | --- |
| FP | backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing |
| FT | backend/saasforge-modules/file-parsing/src/test/java/io/saasforge/fileparsing |
| EC | backend/saasforge-modules/expression/core/src/main/java/io/saasforge/expression |
| ET | backend/saasforge-modules/expression/core/src/test/java/io/saasforge/expression |
| EA | backend/saasforge-modules/expression/aviator/src/main/java/io/saasforge/expression/aviator |
| EAT | backend/saasforge-modules/expression/aviator/src/test/java/io/saasforge/expression/aviator |
| APP | backend/saasforge-app/src/main/java/io/saasforge/app |
| AT | backend/saasforge-app/src/test/java/io/saasforge/app |
| PC | packages/platform-console/src |

文件按以下职责划分，不建立单个万能 FlowService 或万能 Tool 工具类：

- core/toolflow：定义、绑定、工具描述符、编译计划、owner、状态、证明和值对象；不依赖 Spring/Mapper。
- port/toolflow：工具、owner、原生执行和六类运行事实仓储。
- application/toolflow：编译、表达式适配、控制归约、执行/接受/恢复、查询、证明。
- adapter/toolflow：按 preprocess/extract/transform/expression/remote/owner/retention 划分的现有能力适配。
- adapter/persistence/mybatis/toolflow：每张表一个 Entity/Mapper/Repository 实现，公共 SQL/helper 只抽确有复用的部分。
- features/file-parsing/tool-flow：编辑、绑定/表达式表单、运行视图与查询状态；API 在 shared/api。

### 共用验证命令

以下命令从仓库根执行。每个任务指明具体测试类，替换唯一的 TEST_NAMES 参数；参数是英文逗号分隔的测试类名，不是省略测试范围：

~~~bash
JAVA_HOME=$(/usr/libexec/java_home -v 21) mvn -f backend/pom.xml -pl :saasforge-file-parsing -am -Dtest=TEST_NAMES -Dsurefire.failIfNoSpecifiedTests=false test
~~~

表达式任务把 -pl 替换为 :saasforge-expression-aviator；应用任务替换为 :saasforge-app。GREEN 必须是所列测试实际执行且失败/错误为 0；上游因无同名测试不失败，不能把本模块测试跳过当通过。

前端定向命令：

~~~bash
corepack pnpm --dir admin-web exec vitest run ../packages/platform-console/src/features/file-parsing/tool-flow/TEST_FILE
~~~

每任务提交只 stage 本任务实际文件。任务测试的构建失败应明确来自缺失的新类型/行为；若环境或既有测试先失败，先记录并排除环境阻塞，不能冒充有效 RED。

## Task 1: 定义、值绑定与原子 Tool 协议

**Files**

- Create FP/core/toolflow/definition/FileParseFlowDefinition.java、FileParseFlowNodeDefinition.java、FileParseValueBinding.java、FileParseEvalDefinition.java、FileParseFlowLimits.java。
- Create FP/core/toolflow/tool/FileParseToolDescriptor.java、FileParseToolResult.java；FP/port/toolflow/FileParseTool.java、FileParseToolExecutionContext.java；FP/core/toolflow/tool/FileParseToolRegistry.java。
- Create FP/core/toolflow/tool/FileParseToolInput.java；FP/core/toolflow/proof/FileParseFlowProof.java、ProjectionFlowProof.java（先定义证据数据契约，验真逻辑在任务 14）。
- Create FP/core/toolflow/runtime/FileParseFlowOwner.java、FileParseFlowScope.java，作为纯 owner 值对象供证明引用；数据库构造约束在任务 5 加强。
- Create FT/core/toolflow/FileParseFlowDefinitionTest.java、FileParseToolRegistryTest.java；FT/support/FileParseToolFlowFixtures.java。

**Interfaces**

- Produces：FileParseFlowDefinition(String schemaVersion, FileParseFlowNodeDefinition body)；sealed node 的六个 record 与设计字段一一对应，binding 的三个 record 为 Reference、Constant、Eval。
- Produces：FileParseTool.descriptor(): FileParseToolDescriptor；execute(FileParseToolInput input, FileParseToolExecutionContext execution): FileParseToolResult；Input 包含不可变具名输入、参数和经核验来源，不含身份覆盖。
- Produces：FileParseToolRegistry.require(String code, String version): FileParseTool；FileParseFlowLimits.defaults(): FileParseFlowLimits。
- Context 分为 Pure 和 Native 两个受控实现；Pure 无 Clock/网络/Repository/writer，Native 只提供描述符声明的端口。
- 测试 fixture 提供 appScope(long appId,long tenantId)、definition(String json)、tool(String code,String version)；scope 为真实测试值对象，不构造假生产记录。

- [x] **Step 1: 新增失败测试**：拒绝缺失 type、重复 ID、unknown type、可变输入泄漏和重复工具版本；锁定限额。

~~~java
@Test void limitsMatchApprovedContract() {
    var limits = FileParseFlowLimits.defaults();
    assertEquals(256, limits.maximumStaticNodes());
    assertEquals(50000, limits.maximumDynamicNodes());
    assertEquals(100000, limits.maximumExpressionEvaluations());
}
~~~

- [x] **Step 2: RED**：运行 FileParseFlowDefinitionTest,FileParseToolRegistryTest，确认缺少新契约失败。
- [x] **Step 3: 实现**上述定义、严格 Jackson 3 编解码和描述符校验；不增加“缺类型默认 REFERENCE”。
- [x] **Step 4: GREEN**：同测试通过，并证明防御性复制后外部 Map 修改不改变定义摘要。
- [x] **Step 5: Commit**：feat(file-parsing): define typed stage tool flow contracts。

## Task 2: 共享表达式能力声明与准确的类型扩展边界

**Files**

- Create EC/model/ExpressionCapabilities.java、ExpressionFunctionSignature.java、ExpressionImplementationManifest.java。
- Modify EC/model/ExpressionProviderDescriptor.java；EA/provider/AviatorSafeV1Provider.java、AviatorSafeV1FunctionRegistry.java。
- Test ET/model/ExpressionCapabilitiesTest.java；修改 EAT/provider/AviatorSafeV1ProviderTest.java、EAT/autoconfigure/ExpressionAutoConfigurationTest.java。
- 同一提交更新实际 descriptor 构造方和测试 fixture，不给旧调用方保留隐式能力默认值。

**Interfaces**

- Produces：ExpressionCapabilities(Set<ExpectedResultType> supportedResultTypes, boolean deterministic, Set<ExpressionFunctionSignature> functions, ExpressionImplementationManifest implementation)。
- Signature 明确函数名称、参数/返回类型、纯净性；Manifest 含完整代码/传递算法依赖/配置清单摘要，不以一个类文件或函数名字清单冒充完整实现。
- descriptor.capabilities(): ExpressionCapabilities；仍复用原 ExpressionCompiler/Evaluator/PublishedExpressionPlan。

- [x] **Step 1: 新增失败测试**：当前 Provider 仅登记 BOOLEAN；include/contains/exists 签名真实；NUMBER/STRING 请求继续明确拒绝。

~~~java
@Test void safeV1DoesNotAdvertiseUnimplementedScalarResults() {
    assertEquals(Set.of(ExpectedResultType.BOOLEAN),
            provider.descriptor().capabilities().supportedResultTypes());
    assertThrows(ExpressionException.class, () -> provider.compile(numberRequest));
}
~~~

- [x] **Step 2: RED**：运行 ExpressionCapabilitiesTest,AviatorSafeV1ProviderTest。
- [x] **Step 3: 实现**统一能力声明及真实实现清单；不修改 SAFE_V1 parser/typechecker 的原语义。测试用 Provider 可实现 NUMBER/STRING，证明可扩展契约。
- [x] **Step 4: GREEN**：上述测试及 ExpressionAutoConfigurationTest；验证函数签名/实现清单漂移可被识别。
- [x] **Step 5: Commit**：feat(expression): expose typed provider execution capabilities。

## Task 3: Flow 编译、输入绑定和类型化 EVAL

**Files**

- Create FP/application/toolflow/compile/FileParseFlowCompiler.java、FileParseFlowBindingCompiler.java、FileParseFlowCostAnalyzer.java、FileParseFlowExpressionAdapter.java。
- Create FP/core/toolflow/plan/FileParseFlowCompileRequest.java、FileParseFlowPlan.java、FileParseFlowDiagnostic.java、FileParseFlowExpressionPlan.java。
- Create FP/core/toolflow/plan/FileParseFlowExpressionResult.java。
- Modify backend/saasforge-modules/file-parsing/pom.xml，增加 saasforge-expression-core；Aviator 仅作所需 test 依赖，不加入主代码 SDK。
- Test FT/application/toolflow/FileParseFlowCompilerTest.java、FileParseFlowExpressionAdapterTest.java。

**Interfaces**

- Consumes：任务 1 定义/注册表、任务 2 descriptor 能力、既有 ExpressionCompiler/Evaluator。
- Produces：compile(FileParseFlowCompileRequest request): FileParseFlowPlan；请求含 definition、stageCode、输入 Schema、真实 ExpressionScopeKey/resourceId/resourceVersion、limits 和 VALIDATE/PUBLISH 模式。此处用输入 Schema 值对象，不提前依赖任务 13 的 StageContract 或任务 5 的运行 owner。
- Produces：evaluate(FileParseFlowExpressionPlan plan, Map<String,Object> boundInputs): FileParseFlowExpressionResult；Result 独立 record，含类型化值、原生 receipt、binding/input/result digest。
- Plan 包含节点/端口类型、精确工具和表达式依赖、成本上界、canonical digest；不存在时不创建 request/Job。

- [x] **Step 1: 新增失败测试**：前向/跨项引用拒绝；EVAL BOOLEAN 类型、NUMERIC 端口、nullable/MISSING、非法函数、真实 App 身份和纯校验无持久写入。

~~~java
@Test void invalidExpressionDoesNotBecomeFalse() {
    assertThrows(ExpressionException.class,
            () -> expressions.evaluate(booleanPlan, Map.of("nativeTextLength", "eighty")));
    assertEquals(0, providerCalls.get());
}
~~~

- [x] **Step 2: RED**：运行 FileParseFlowCompilerTest,FileParseFlowExpressionAdapterTest。
- [x] **Step 3: 实现**闭合类型/词法引用、ITEM.loop、容器输出和最坏展开估算；源端口到 ExpressionContextSchema 由服务器推导，拒绝 EVAL 嵌套及身份/ArtifactRef 强转。
- [x] **Step 4: GREEN**：补断言静态节点 257、深度 9、嵌套遍历 3 层、集合 10001 和展开 50001 分别拒绝；测试 NUMBER/STRING Provider 返回实际 BigDecimal/String，SAFE_V1 仍拒绝。
- [x] **Step 5: Commit**：feat(file-parsing): compile typed tool flows with shared expressions。

## Task 4: Profile 草稿、冻结、发布与跨环境内容

**Files**

- Modify FP/core/profile/FileParseProfileDefinition.java、FileParseProfileSnapshots.java、FileParseProfileVersion.java。
- Modify FP/application/profile/FileParseProfileDefinitionValidator.java、FileParseProfilePublisher.java、FileParseProfileInstallationService.java。
- Create FP/core/toolflow/plan/FileParseFrozenFlowBinding.java；FP/application/toolflow/compile/FileParseFlowPublicationAdmission.java。
- Create FP/port/toolflow/FileParseFlowHostAdmission.java；正式运行的 readiness 实现在任务 21。
- Test FT/application/profile/FileParseToolFlowPublicationTest.java、FileParseProfilePublisherTest.java；AT/metadatarelease/TwoEnvironmentFileParseNativeAcceptanceTest.java。

**Interfaces**

- Consumes：compile(request)；Produces：freeze(FileParseFlowCompileRequest request): FileParseFrozenFlowBinding。
- Produces：FileParseFlowHostAdmission.requireReady(FileParseStageCode stage, FileParseExecutionTarget target, FileParseFlowPlan plan): void；默认缺真实装配时拒绝，任务 4 测试显式注入合格 fixture，不预先开放生产 Host。
- frozenFlow 保存完整精确计划引用、表达式计划、StageContract/工具/实现闭包；普通 Processor 的该字段为空，Flow Host 发布时非空且服务端重算一致。
- 移植正文只保留逻辑材料，目标环境重新生成绑定，不携带源 ID/凭据/执行回执。

- [x] **Step 1: 新增失败测试**：备用分支缺依赖即不能发布；篡改 frozenFlow 拒绝；普通 Profile 正文/摘要不自动重写；两 App 同 code 不串读。

~~~java
@Test void unusedFallbackStillRequiresExactDependencyAtPublish() {
    assertThrows(IllegalArgumentException.class, () -> admission.freeze(missingBackup));
    assertEquals(0, externalCalls.get());
}
~~~

- [x] **Step 2: RED**：运行 FileParseToolFlowPublicationTest,FileParseProfilePublisherTest。
- [x] **Step 3: 实现**草稿/正式发布两入口的相同纯校验，安装/恢复与精确缓存正文白名单接入。Host 必须通过完整 readiness，测试使用显式合格 fixture。
- [x] **Step 4: GREEN**：上述测试及 TwoEnvironmentFileParseNativeAcceptanceTest；源环境可用但目标缺 Provider/Tool 时稳定拒绝。
- [x] **Step 5: Commit**：feat(file-parsing): freeze tool flows in native profile versions。

## Task 5: 六表结构、owner 值对象与追加迁移

**Files**

- Modify 任务 1 的 FileParseFlowOwner.java、FileParseFlowScope.java；Create FP/core/toolflow/runtime/FileParseFlowRuntimeRecords.java、FileParseFlowState.java、FileParseFlowNodeState.java。
- Create 六张设计表对应的 Entity，路径 FP/adapter/persistence/mybatis/toolflow/，命名 FileParseFlowRunEntity、NodeEntity、AttemptEntity、DecisionEntity、ItemEntity、DependencyEntity。
- Create 一份新迁移到 backend/saasforge-app/src/main/resources/db/migration/；执行时取 Asia/Shanghai 当前秒，且严格大于现有最大迁移版本，首次创建后固定文件名，不在本计划预占未来时间。
- Modify backend/saasforge-app/src/main/resources/db/platform-owned-tables.txt；docs/scope/quality-gates-scope.md 的审计登记及数据库现行数量说明。
- Test AT/db/FileParseToolFlowSchemaPostgresTest.java、AT/db/NoPhysicalForeignKeysSchemaPostgresTest.java、AT/iam/IamTenantDeletionPostgresTest.java。

**Interfaces**

- Owner 为 sealed StageOwner、UnitOwner、DebugOwner，分别携带真实 request、ROOT/REPAIR、RunCase/side/root/round；共用真实 scope 和 owning/tool stage。
- RuntimeRecords 只承载数据库技术快照/变更命令，分 record 表达 run/node/attempt/decision/manifest/dependency，超过 300 行按表拆文件。
- 唯一键、列、NULL 组合和审计严格采用设计第 15–16 节；旧基线不改。

- [x] **Step 1: 新增失败测试**：六表、所有 owner CHECK、唯一索引、不可变技术事实、SYSTEM 组合、无外键、租户删除清单。

~~~java
@Test void debugOwnerCannotPretendToOwnProductionReceipt() {
    assertThrows(DataAccessException.class, () -> insertDebugRunWithProductionReceipt());
    assertEquals(0, countPhysicalForeignKeys());
}
~~~

- [x] **Step 2: RED**：应用模块运行 FileParseToolFlowSchemaPostgresTest，确认新结构不存在时失败。
- [x] **Step 3: 实现**新增迁移、Entity/ASSIGN_ID、owner/状态构造器、WAITING_NODES 和既有 Debug/ROOT 监督字段的结构；同步所有受影响状态 CHECK。
- [x] **Step 4: GREEN**：上述三类 PostgreSQL 测试及 python3 scripts/check_no_physical_foreign_keys.py；核对实际执行而非容器跳过。
- [x] **Step 5: Commit**：feat(file-parsing): persist scoped tool flow execution facts。

## Task 6: 仓储、claim/accept 围栏与累计预算

**Files**

- Create FP/port/toolflow/FileParseFlowRunRepository.java、FileParseFlowNodeRepository.java、FileParseFlowAttemptRepository.java、FileParseFlowDecisionRepository.java、FileParseFlowItemRepository.java、FileParseFlowDependencyRepository.java。
- Create 对应六个 Mapper 和 MybatisRepository，置于任务 5 的 toolflow 持久化目录。
- Create FP/core/toolflow/runtime/FileParseFlowNodeLease.java、FileParseFlowRunRef.java、FileParseFlowInputSnapshot.java、FileParseFlowExecutionWindow.java、FlowNodeRef.java、FlowExecutionAuthority.java、AcceptedNodeResult.java、FlowDecision.java。
- Create FP/application/toolflow/runtime/FileParseFlowBudgetService.java；FP/autoconfigure/FileParsingToolFlowPersistenceAutoConfiguration.java。
- Test FT/adapter/persistence/mybatis/toolflow/FileParseFlowRepositoryPostgresTest.java、FileParseFlowFencingPostgresTest.java、FileParseFlowBudgetPostgresTest.java。

**Interfaces**

- RunRepository.freeze(FileParseFlowOwner owner,FileParseFlowPlan plan,FileParseFlowInputSnapshot inputSnapshot,FileParseFlowExecutionWindow executionWindow): FileParseFlowRuntimeRecords.FlowRunSnapshot；锁定真实 owner 后返回唯一运行。
- NodeRepository.claim(FlowNodeRef node, FlowExecutionAuthority authority, Clock time): Optional<FileParseFlowNodeLease>；该处类型定义在 FP/core/toolflow/runtime/ 的独立 record。
- AttemptRepository.accept(lease, FileParseToolResult result): AcceptedNodeResult；NodeLease 包含 scope/run/node/flow generation、实际 child Job/attempt/token、监督身份、input/tool digest/deadline。
- DecisionRepository.append(FlowDecision decision) 幂等核对内容；BudgetService.reserve(owner, delta) 原子预占节点、正文与求值计数。

- [x] **Step 1: 新增失败测试**：双 Worker 仅一人 claim；旧 token/gen 不得接受；同 Case 两侧/多根/两修复轮次分别唯一。

~~~java
@Test void evalRetryHasDistinctDecisionIdentityWithoutOverwritingPriorReceipt() {
    appendEval(attempt1, expressionPath, inputDigest);
    appendEval(attempt2, expressionPath, inputDigest);
    assertEquals(2, countEvalDecisions());
    assertThrows(IllegalStateException.class, () -> overwriteFirstDecision());
}
~~~

- [x] **Step 2: RED**：运行三个 Repository 测试。
- [x] **Step 3: 实现**明确 SQL 字段、受作用域约束的短事务、manifest 完整冻结、关联插入和预算；分页不使用 WITH。
- [x] **Step 4: GREEN**：并发上限/第 100001 次 EVAL 拒绝；跨 App/租户的读写/删除均失败；崩溃预占不重置，成功复用不二次计次。
- [x] **Step 5: Commit**：feat(file-parsing): fence flow claims decisions and budgets。

## Task 7: 持久控制归约与六节点语义

**Files**

- Create FP/application/toolflow/runtime/FileParseFlowReducer.java、FileParseFlowExecutionService.java、FileParseFlowAdvanceResult.java。
- Create FP/core/toolflow/runtime/FileParseFlowAdmission.java、FlowDelta.java；任务 5 的 RuntimeRecords 增加 FlowRuntimeSnapshot。
- Create FP/application/toolflow/runtime/control/ 下 SequenceControl、SwitchControl、ParallelControl、ForeachControl、FallbackControl。
- Test FT/application/toolflow/FileParseFlowControlTest.java、FileParseFlowManifestTest.java、FileParseFlowFallbackTest.java。

**Interfaces**

- Reducer.advance(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowPlan plan,FileParseFlowRuntimeRecords.FlowRuntimeSnapshot facts): FlowDelta；Delta 为显式激活/决策/等待/终态变更，无外部 IO。
- ExecutionService.advance(FileParseFlowRunRef run, FlowExecutionAuthority authority): FileParseFlowAdvanceResult，结果为 Complete / Pending(nextRunAt,reason) / BlockedUnknown / Failed。
- ExecutionService.open(FileParseFlowAdmission admission): FileParseFlowRunRef；Admission 含真实 owner、已冻结 plan/input 和当前执行窗口。

- [x] **Step 1: 新增失败测试**：互斥/默认/多命中、ALL 收敛、未选路径零调用、FALLBACK 最早合格项和完整失败前缀。

~~~java
@Test void foreachNeverUsesCompletionOrderOrDropsFailedPages() {
    completePage("file-b:1", second);
    completePage("file-a:1", first);
    assertEquals(List.of(first, second), reduceSuccessfulManifest());
    assertThrows(IncompleteGroupException.class, () -> dropNecessaryPageAndCollect());
}
~~~

- [x] **Step 2: RED**：运行三个控制测试。
- [x] **Step 3: 实现**控制状态机，表达式只经任务 3 适配；决策/激活原子提交。未选后代可由决策虚拟呈现 NOT_SELECTED，不制造 10000 倍无用行。
- [x] **Step 4: GREEN**：空集合需明确 Stage 输出语义；全/部分失败、硬错误和 UNKNOWN 不被 COLLECT 或备用吞掉。
- [x] **Step 5: Commit**：feat(file-parsing): execute durable structured flow controls。

## Task 8: 子 AsyncJob 与 Pipeline 开放 receipt 恢复

**Files**

- Create FP/adapter/asynctask/FileParseFlowNodeAsyncJobHandler.java；FP/application/toolflow/runtime/FileParseFlowNodeExecutionService.java、FileParseFlowPending.java。
- Modify FP/application/pipeline/FileParsePipelineOrchestrator.java；FP/adapter/asynctask/FileParseAsyncJobHandler.java；FP/core/stage/FileParseStageReceiptStatus.java。
- Modify FP/port/FileParseStageReceiptRepository.java 及对应 MyBatis Entity/Mapper/Repository，加入开放图查询/状态推进。
- Test FT/application/toolflow/FileParseFlowSchedulingTest.java；FT/application/pipeline/FileParsePipelineOrchestratorTest.java；AT/db/FileParseFlowWakeupPostgresTest.java。

**Interfaces**

- NodeExecutionService.execute(Long tenantId,Long sourceAppId,Long nodeId,AsyncJob actualJob): AsyncJobResult。
- Pending 为明确的图等待结果，Orchestrator 将原 receipt 转 WAITING_NODES，父 Job RESCHEDULE preserving retry budget。
- 长期 authority 使用 owner/flow generation、parent Job identity/window、ROOT supervision；parent tick attempt 仅作审计，child 自己的 attempt/token 必须当前有效。

- [x] **Step 1: 新增失败测试**：父 Job 连续三次重调度、子结果仍合法；提交状态和子 Job 同事务，Hook/即时 trigger 丢失也会推进。

~~~java
@Test void parentTickDoesNotInvalidateRunningChild() {
    var child = startChild();
    rescheduleParentThreeTimes();
    assertTrue(acceptChild(child));
    cancelOwner();
    assertFalse(acceptLateDuplicate(child));
}
~~~

- [x] **Step 2: RED**：运行上述三个测试类。
- [x] **Step 3: 实现**2 秒有界协调 tick、原 receipt 复用、已有 Scheduler 恢复与实际 child Job 入库；不持 Worker 槽同步等待。
- [x] **Step 4: GREEN**：验证父等待不提升 request generation、不耗失败预算；deadline 边界、重复入队、父终态后子接受失败。
- [x] **Step 5: Commit**：feat(file-parsing): resume stage flows through native async jobs。

## Task 9: ROOT/REPAIR 监督与类型化 Pending

**Files**

- Modify FP/application/flow/FileParseUnitExecutionService.java、RegisteredFileParseUnitExecutor.java；FP/port/FileParseExecutionUnitRepository.java、FileParseUnitExecutor.java。
- Create FP/core/flow/FileParseUnitExecutionResult.java、FileParseUnitBatchResult.java；Modify FP/adapter/capability/DocumentStrategyExtractProcessor.java、DocumentExtractionAttemptProcessor.java 的真实调用与返回。
- Modify FP/core/flow/FileParseUnitSnapshot.java、FileParseUnitPlan.java；其 MyBatis Repository/Mapper 的实际对应类。
- Modify FP/adapter/capability/DocumentRoutedExtractProcessor.java、FileParsePostQualityService.java；FP/application/preprocess/FileParseExpectedChildPlanner.java。
- Test FT/application/toolflow/FileParseFlowUnitSupervisionTest.java；FT/application/flow/FileParseUnitExecutionServiceTest.java；FT/adapter/capability/FileParsePostQualityServiceTest.java。

**Interfaces**

- FileParseUnitExecutor.execute(FileParseUnitPlan plan,FileParseProcessorContext context): FileParseUnitExecutionResult，显式区分 Complete/Pending/Failure；FileParseUnitExecutionService.execute(context,plans): FileParseUnitBatchResult，表达完整结果或待完成单元集合。更新 routed/strategy/repair 真实调用方，不用普通异常冒充永久失败。
- Repository.suspendForFlow(FileParseUnitSnapshot unitLease,FileParseFlowRunRef flowRef): FileParseExecutionUnitRepository.UnitSupervision；resumeFlow(UnitSupervision supervision,FlowExecutionAuthority authority): FileParseUnitSnapshot。UnitSupervision 是该 Repository 新增的明确嵌套 record，记录实际 unit/generation/attempt/Flow/window。
- ROOT purpose=INITIAL_EXTRACT；REPAIR owner 为实际 repair unit，独立 round，tool stage=EXTRACT、owning stage=BUSINESS_MATCH。

- [x] **Step 1: 新增失败测试**：等待不消耗 ROOT attempt，真正重试才换监督；两轮修复不共享 key；成功原 ROOT 不需重新持租约。

~~~java
@Test void repairFlowPreservesActualUnitAndOwningReceipt() {
    var repair = suspendRepairRound("round-2");
    assertEquals(FileParseStageCode.BUSINESS_MATCH, repair.owningStage());
    assertEquals(FileParseStageCode.EXTRACT, repair.toolStage());
    assertNotEquals(initialRootFlow(), repair.flowRunId());
}
~~~

- [x] **Step 2: RED**：运行三类测试。
- [x] **Step 3: 实现**专门监督、Pending 传播和冻结轮次恢复；旧同步 STRATEGY/REPAIR 校验保持严格，不全局忽略父租约。
- [x] **Step 4: GREEN**：旧代次/取消/超时不接受；恢复不重新决定另一组 repair；PAGE ROOT 只看到自身页。
- [x] **Step 5: Commit**：feat(file-parsing): supervise root and repair tool flows。

## Task 10: 统一并发、原生调用身份与 UNKNOWN

**Files**

- Create FP/application/toolflow/runtime/FileParseFlowNativeCallService.java、FileParseFlowCallIdentity.java。
- Create FP/core/toolflow/nativecall/NativeCallPlan.java、NativeCallOutcome.java；FP/port/toolflow/NativeCallOperation.java。包名使用 nativecall，避免 Java 保留字。
- Modify FP/application/scheduling/FileParseResourceCalls.java、FileParseResourceContext.java；FP/port/FileParseResourceAdmission.java。
- Modify FP/application/operation/FileParseRecoveryEligibility.java、FileParseRecoveryReadiness.java；接入原生 OCR/AI 执行引用的所属适配。
- Test FT/application/toolflow/FileParseFlowNativeOutcomeTest.java、FileParseFlowConcurrencyTest.java；FT/adapter/persistence/mybatis/resource/FileParseResourceAdmissionPostgresTest.java。

**Interfaces**

- NativeCallService.execute(FileParseFlowNodeLease lease,NativeCallPlan plan,NativeCallOperation operation): NativeCallOutcome。
- NativeCallPlan 独立 record，含冻结 target/input/purpose/ordinal；Outcome 为 KnownReturned/KnownFailure/Unknown，引用原生账本，不另建 tool_call 表。
- CallIdentity 绑定真实 owner/run/node/attempt/purpose/input/target，所有自动恢复查询原 UNKNOWN。

- [x] **Step 1: 新增失败测试**：配额过期、进程重启、父新窗口、同页不同 Tool 和已返回未接受。

~~~java
@Test void expiredQuotaDoesNotAuthorizeRedispatchOrFallback() {
    dispatchThenLoseResponse();
    expireResourceLease();
    assertEquals(1, providerCalls.get());
    assertTrue(flowIsBlockedUnknown());
    assertEquals(0, fallbackCalls.get());
}
~~~

- [x] **Step 2: RED**：运行三类测试。
- [x] **Step 3: 实现**派发前持久 UNKNOWN、原生确认与节点接受分离，根/页/Tool 共用准入；消除 Flow 路径中的嵌套固定线程池。
- [x] **Step 4: GREEN**：并发 4 从未出现第 5 个实际调用，RETRY 明确失败新增调用，UNKNOWN 永远不自动重发；人工新窗口不改旧期限。
- [x] **Step 5: Commit**：feat(file-parsing): preserve native outcomes across flow recovery。

## Task 11: 预处理原子 Tool 与真实制品发表

**Files**

- Create FP/adapter/toolflow/preprocess/PdfInspectTool.java、PdfNativeTextTool.java、PdfRenderTool.java、ImageNormalizeTool.java、RegionCropTool.java、ZipMemberTool.java。
- Modify FP/application/preprocess/FileParsePreprocessService.java、FP/adapter/capability/BuiltinDocumentPreprocessProcessor.java；预处理 Repository/receiptCurrent Mapper。
- Create FP/adapter/toolflow/owner/ProductionFlowArtifactAdapter.java。
- Create FP/core/toolflow/proof/PreparedNativeArtifact.java、AcceptedArtifactRef.java；两者含原生执行/制品身份、角色/来源/摘要和经校验的真实 File 引用。
- Test FT/adapter/toolflow/FileParsePreprocessToolTest.java；FT/adapter/persistence/mybatis/preprocess/FileParsePreprocessRepositoryPostgresTest.java。

**Interfaces**

- 上述 Tool 均实现任务 1 端口，复用现有操作注册表/prepare 服务、实际 InputItem/Artifact 与几何。
- ProductionFlowArtifactAdapter.publish(lease,PreparedNativeArtifact artifact): AcceptedArtifactRef；不直接 new 虚假 FileParseProcessorContext。
- WAITING_NODES 仅通过已核验 Flow-child 来源进入原发表，普通路径的 receipt/current generation 校验不放宽。

- [x] **Step 1: 新增失败测试**：逆序页完成、重启复用、非法裁片来源/几何、ZIP 部分失败、存储成功后发表事务失败。

~~~java
@Test void storedButUnacceptedImageIsNotAWorkspaceSource() {
    failPublicationAfterStorage();
    assertTrue(stagingObjectExists());
    assertEquals(0, acceptedArtifacts());
    assertEquals(0, readyDocumentGroups());
}
~~~

- [x] **Step 2: RED**：运行两类测试。
- [x] **Step 3: 实现**逐页/成员原子能力和合法制品来源；框架/Stage 最终组装仍负责完整性，不在每页提前创建候选组。
- [x] **Step 4: GREEN**：重复发表幂等，成功页不重渲染，备用不重置像素/字节/配方上限，保持 PDF/crop 当前拒绝边界。
- [x] **Step 5: Commit**：feat(file-parsing): expose durable preprocessing tools。

## Task 12: 抽取、表达式与收集 Tool

**Files**

- Create FP/adapter/toolflow/extract/NativeExtractTool.java、OcrExtractTool.java、LayoutExtractTool.java、MultimodalExtractTool.java、CollectPagesTool.java。
- Create FP/adapter/toolflow/expression/ExpressionEvalTool.java。
- Modify FP/adapter/capability/DocumentOcrExtractProcessor.java、DocumentLayoutExtractProcessor.java、DocumentMultimodalAiExtractProcessor.java，仅抽取真实共享能力，不包装隐藏策略循环。
- Test FT/adapter/toolflow/FileParseExtractionToolTest.java、FileParseFlowFallbackOutcomeTest.java。

**Interfaces**

- 每工具精确 descriptor、source/RAW/provenance 和 content failure 能力；提取输入只来自当前 ROOT/manifest。
- ExpressionEvalTool 使用任务 3 adapter；CollectPagesTool.requireCompleteManifest 只收集同组/同目标结果，输出原 Stage 类型。

- [x] **Step 1: 新增失败测试**：原生/ OCR/AI 选择；技术成功质量拒绝和终止内容失败保留不同事实；其他页硬错误不被第一个内容失败掩盖。

~~~java
@Test void returnedRawIsAcceptedAfterLocalCrashWithoutNewProviderCall() {
    persistNativeRawThenFailNodeAcceptance();
    recoverSameNode();
    assertEquals(1, providerCalls.get());
    assertTrue(selectedResultUsesOriginalRaw());
}
~~~

- [x] **Step 2: RED**：运行两类测试。
- [x] **Step 3: 实现**调用任务 10 的原生接受协议、类型化失败证据和标准输出；EVAL 错误不能默认 false 或切备用。
- [x] **Step 4: GREEN**：执行完整设计 YAML fixture，断言原生文本不足走 OCR、质量拒绝走 AI、UNKNOWN 停止、输出页序稳定。
- [x] **Step 5: Commit**：feat(file-parsing): compose extraction and expression tools。

## Task 13: 全部 Stage 的不可删除契约

**Files**

- Create FP/port/toolflow/FileParseStageContract.java；FP/application/toolflow/stage/FileParseStageContractRegistry.java、FileParseToolFlowHostProcessor.java。
- Create FP/adapter/toolflow/stage/ 下 InputStageContract、PreprocessStageContract、RoutingStageContract、ExtractionStageContract、TransformationStageContract、BusinessStageContract、CandidateStageContract。
- Modify FP/adapter/capability/ 下对应必需动作，按前置/可配置工作/最终验收拆出共享服务；不批量改名或保留两次业务动作。
- Test FT/application/toolflow/FileParseStageContractTest.java；AT/ocr/FileParseToolFlowStageIntegrationTest.java。

**Interfaces**

- StageContract.stageCode()；prepare(FileParseProcessorContext context): FileParseFlowAdmission；finish(context,FileParseFlowProof proof,FileParseToolResult output): FileParseProcessorResult。
- Host execute 保留既有 StageProcessor 端口，遇 Pending 交任务 8；注册项每 Stage 独立 code/version，固定 IN_PROCESS。
- 各 Contract 的 must-run 动作采用设计第 9 节表，辅助图不能调用 adopt 或替代权限/业务校验。

- [x] **Step 1: 新增失败测试**：删空输入图/路由图不能绕过 guard；业务 match/validate 各恰好执行一次；候选/Outbox 必须同事务。

~~~java
@Test void emptyConfiguredGraphCannotBypassBusinessValidation() {
    executeAuxiliaryGraphWithoutValidationTool();
    assertEquals(1, formalValidationCalls.get());
    assertEquals(0, adoptedBusinessRows());
}
~~~

- [x] **Step 2: RED**：运行两类测试。
- [x] **Step 3: 实现**所有 Stage 的共享入口/验收，保留原 Checkpoint、显式路由和冻结 Handler；新 Host 暂不开放发布 readiness。
- [x] **Step 4: GREEN**：两 App、非默认来源 App 和缺上下文拒绝；已发布普通 Profile 原流程回归不变。
- [x] **Step 5: Commit**：feat(file-parsing): enforce stage contracts around tool flows。

## Task 14: 纯图、质量重算和最终证明

**Files**

- Create FP/application/toolflow/proof/FileParseFlowProofVerifier.java、FileParseProjectionFlowReplayer.java。
- Modify 任务 1 的 FP/core/toolflow/proof/FileParseFlowProof.java、ProjectionFlowProof.java；Create 同目录 VerifiedFlowResult.java、VerifiedQualitySelection.java；FP/adapter/toolflow/transform/ProjectionTransformTool.java。
- Modify FP/application/quality/FileParseQualityProofVerifier.java、FileParseStrategyProofVerifier.java；FP/adapter/capability/FileParsePostQualityService.java；FP/core/quality/PostQualityProjection.java。
- Test FT/application/toolflow/FileParseFlowProofTest.java、FileParseProjectionFlowReplayTest.java；FT/application/quality/FileParseQualityBuildGuardTest.java、FileParseQualityReviewGuardTest.java、FileParseQualityProofReplayOrderTest.java。

**Interfaces**

- verify(FileParseFlowOwner owner,FileParseFlowProof proof): VerifiedFlowResult；禁止外部调用。
- replay(VerifiedQualitySelection selection,List<FileParseFlowPlan> effectivePureStages): ProjectionFlowProof；Selection 为已有质量事实的独立已核验 record。
- DURABLE_FLOW 需要真实 attempt/REUSE；QUALITY_PROJECTION/PURE_REPLAY 绑定真实 BUSINESS_MATCH/REPAIR 轮次而不伪造阶段 attempt。

- [x] **Step 1: 新增失败测试**：有效证明加替换候选拒绝；修复后候选可不同于原阶段；跨 NORMALIZE 的权威 receipt 链合法。

~~~java
@Test void qualityReplayDoesNotRewriteInitialStageInputOrInventAttempts() {
    var before = initialFlowSnapshot();
    replayAfterActualRepair();
    assertEquals(before, initialFlowSnapshot());
    assertEquals(0, inventedDurableAttempts());
    assertTrue(finalCandidateMatchesQualityProjection());
}
~~~

- [x] **Step 2: RED**：运行所列五类测试。
- [x] **Step 3: 实现**精确纯工具重放、EVAL 计划/回执核验、effectiveStage 整图覆盖、保留 blocking/延期映射，构建和采纳独立调用 verifier。
- [x] **Step 4: GREEN**：缺 RAW/错误几何/旧轮次/跳过备用前缀拒绝；纯重放供应商调用为 0；人工合法编辑仍走独立 Schema/业务验证。
- [x] **Step 5: Commit**：feat(file-parsing): verify flow provenance and quality projections。

## Task 15: Golden 两侧执行、稳定监督与续跑

**Files**

- Create FP/adapter/toolflow/owner/DebugFlowOwnerAdapter.java。
- Create FP/core/toolflow/runtime/VerifiedDebugFlowOwner.java；在 FileParseDebugRepository 定义 DebugFlowSupervision、CaseFinalizeLease 嵌套 record。
- Modify FP/application/debug/FileParseDebugExecutionOwner.java、FileParseDebugRunExecutor.java、FileParseDebugCompareService.java、FileParseDebugTechnicalPlanner.java、FileParseDebugReuseService.java、FileParseDebugOutputService.java。
- Modify FP/core/debug/FileParseDebugRecords.java、FileParseDebugTechnicalPlan.java；FP/port/FileParseDebugRepository.java；对应 debug Repository/Mapper/保留查询。
- Test FT/application/toolflow/FileParseDebugFlowTest.java、FileParseDebugFlowSupervisionTest.java；FT/adapter/persistence/mybatis/toolflow/FileParseDebugFlowReusePostgresTest.java。

**Interfaces**

- DebugFlowOwnerAdapter.requireFlowChild(FileParseFlowNodeLease lease): VerifiedDebugFlowOwner；旧 requireActive 保持同步严格约束。
- DebugRepository.suspendCaseForFlow(caseLease,flowRefs): DebugFlowSupervision；resumeCaseFlow(supervision,actualParentJob): CaseFinalizeLease。
- 真实 side/root/stage/purpose/round/draft snapshot 构成 slot；最终断言前取得当前真实 finalize lease。

- [x] **Step 1: 新增失败测试**：同 Case BASELINE/CANDIDATE、两 ROOT 和两修复轮次隔离；父 tick 不换监督，取消使旧 child 失效。

~~~java
@Test void ruleReplayCannotCallProviderOnNewlySelectedBranchWithoutSavedSource() {
    selectBranchWhoseRawWasNotPinned();
    assertThrows(UnsupportedReplayException.class, this::runRuleReplay);
    assertEquals(0, providerCalls.get());
}
~~~

- [x] **Step 2: RED**：运行三类测试。
- [x] **Step 3: 实现**独立 owner、staging/技术 File/资源/OCR/AI 上下文、模式约束、最终 OUTPUT/DIFF 和 pin；不创建生产 request/unit/receipt。
- [x] **Step 4: GREEN**：30 分钟截止、20 MiB 文件、200 MiB 产物预算及更小图预算；resume 另建 Run，复用链和 UNKNOWN 规则原样保留。
- [x] **Step 5: Commit**：feat(file-parsing): execute tool flows in isolated golden runs。

## Task 16: 远程 Tool 的受保护调用与结果接受

**Files**

- Create FP/core/toolflow/remote/FileParseToolInvocation.java、FileParseToolCompletion.java。
- Create 同目录 VerifiedRemoteExecution.java；该对象由已认证回写链解析，CompletionService 仍复核其真实持久执行身份，不能只信任 Java 类型。
- Create FP/adapter/toolflow/remote/FileParseToolEnvelopeCodec.java、ManagedFunctionToolExecutor.java。
- Create APP/sandbox/fileparsing/FileParsingSandboxToolExecutor.java、FileParsingSandboxToolConfiguration.java。
- Create FP/application/toolflow/runtime/FileParseRemoteToolCompletionService.java；APP/fileparsing/web/FileParseToolCompletionController.java。
- Test FT/adapter/toolflow/FileParseRemoteToolContractTest.java；AT/fileparsing/web/FileParseToolCompletionControllerWebMvcTest.java；AT/sandbox/fileparsing/FileParsingSandboxToolExecutorTest.java。

**Interfaces**

- Invocation 使用 file-parse-tool/v1，完整绑定 owner/flow/node/attempt/native ref、input digest、deadline 与预留输出槽。
- CompletionService.accept(VerifiedRemoteExecution execution,FileParseToolCompletion completion): NativeCallOutcome。
- 回写认证使用实际 Managed Function/Sandbox 的受保护结果链；前端或普通管理 Token 不能任意回写完成。

- [x] **Step 1: 新增失败测试**：错 token、owner、attempt、角色/fileCode、重复完成、取消晚回执、未知原生调用、无执行器目标。

~~~java
@Test void stageV3EnvelopeIsNotAcceptedAsToolV1() {
    assertThrows(IllegalArgumentException.class, () -> codec.readToolCompletion(stageV3Json));
    assertEquals(0, nodeSuccessWrites());
}
~~~

- [x] **Step 2: RED**：运行三类测试。
- [x] **Step 3: 实现**原生预留来源、短事务核验和所属能力回调；不改变旧 Stage v3。实际 owner 的锁外上传、File 完成/发布、Node 前置资源配额与 SDK 闭包随任务 21 的具体 InvocationFactory 完整接入，未完成前 Host 不可发布（见执行裁决）。
- [x] **Step 4: GREEN**：无真实 remote executor 的目标不进可用目录；fixture 覆盖完整异步往返与 UNKNOWN，真实供应商验收仍独立。
- [x] **Step 5: Commit**：feat(file-parsing): accept fenced remote tool completions。

## Task 17: 受作用域保护的目录、编译预览和运行 API

**Files**

- Create FP/application/toolflow/query/FileParseFlowQueryService.java、FileParseFlowViews.java。
- FlowOwnerQuery、FlowPageQuery、FlowPage<T>、FlowNodeView、AuthorizedFlowBody 定义为 FileParseFlowViews 的嵌套不可变 record。分页查询使用 pageNo/pageSize（1/20，最大 100）；模块返回 FlowPage<T>，Controller 映射到 app 既有 PageRequest/PageResult，不能让基础模块依赖 app 的分页类。
- Modify FP/application/catalog/FileParseCapabilityCatalogQueryService.java。
- Create APP/fileparsing/web/FileParseToolFlowController.java；Modify FileParseProfileController.java、FileParseCatalogController.java。
- Test AT/fileparsing/web/FileParseToolFlowControllerWebMvcTest.java；修改 FileParseProfileControllerWebMvcTest.java、FileParseCatalogControllerWebMvcTest.java。

**Interfaces**

- QueryService.pageNodes(SecurityContext context,FlowOwnerQuery owner,FlowPageQuery page): FlowPage<FlowNodeView>；按同样方式提供 attempts/decisions/items/dependencies，HTTP 统一为 WebResponse<PageResult<T>>。
- QueryService.readOutput(context,owner,nodeId): AuthorizedFlowBody；正文单独授权，不混入列表。
- 控制器路径、权限按设计第 19 节；compile preview 不执行 Tool，不接受 actor/App/tenant 覆盖。

- [x] **Step 1: 新增失败测试**：跨 owner 404、403、两 App 同 ID/code、pageSize>100、数字 ID、伪造冻结字段、敏感正文泄漏。

~~~java
@Test void nodeReadPermissionDoesNotGrantUnrelatedSourceBodyAccess() {
    assertEquals(200, listSafeNodes().getStatus());
    revokeBusinessSourceAccess();
    assertEquals(403, readNodeBody().getStatus());
}
~~~

- [x] **Step 2: RED**：应用模块运行上述三个 MVC 测试。
- [x] **Step 3: 实现**WebResponse、string ID、严格 DTO、白名单排序、已有权限和当前 Handler/File 授权；不新增自动角色授权。
- [x] **Step 4: GREEN**：真实 MVC mapper 与 OpenAPI smoke；safe summary 不包含原文、签名 URL、凭据和可覆盖身份。
- [x] **Step 5: Commit**：feat(file-parsing): expose scoped tool flow authoring and diagnostics。

## Task 18: 前端契约、值绑定/EVAL 与图编辑

**Files**

- Create PC/shared/api/fileParsingToolFlowContract.ts、fileParsingToolFlowApi.ts、fileParsingToolFlowApi.test.ts。
- Modify PC/shared/api/fileParsingApi.ts、fileParsingDebugContract.ts 及真实 Profile 类型源 PC/entities/file-parsing/types.ts。
- Create PC/features/file-parsing/tool-flow/FileParseToolFlowEditor.tsx、FileParseFlowBindingEditor.tsx、FileParseEvalEditor.tsx、useFileParseToolFlowAuthoring.ts、fileParseToolFlowModel.ts。
- Modify PC/features/file-parsing/profile-editor/FileParseProfileDefinitionEditor.tsx。
- Test 同目录 fileParseToolFlowContract.test.ts、FileParseToolFlowEditor.test.tsx、FileParseEvalEditor.test.tsx、useFileParseToolFlowAuthoring.test.tsx。

**Interfaces**

- API 严格解析 discriminated union，不接受未知 type/枚举/数字 ID；未完成表单状态与可提交 FlowDefinition 分开。
- Editor 使用 onChange/onValidate 的真实模型；authoring hook 拥有草稿、CAS、保存/预览/发布、dirty/pending 与请求 epoch。
- X6 与结构列表共同编辑同一语义模型；layout 不进入执行 digest。

- [x] **Step 1: 新增失败测试**：EVAL 明确类型、Provider 实际能力、表达式错误定位、失败留草稿、切版本/会话/关抽屉迟到响应。

~~~typescript
it('keeps the new draft when an old preview fails late', async () => {
  await switchToVersion('2');
  rejectOldPreview();
  expect(currentVersion()).toBe('2');
  expect(currentDraft()).toEqual(versionTwoDraft);
});
~~~

- [x] **Step 2: RED**：逐个运行上述四个 Vitest 文件和 API 解析测试。
- [x] **Step 3: 实现**六节点编辑、具名输入、REFERENCE/CONSTANT/EVAL、严格 output type、条件/并发/备用，复用 shared JsonEditor；保留普通 Processor 参数编辑。
- [x] **Step 4: GREEN**：重复点击只发一次请求，未知发布结果不自动重放；键盘能添加/删除/连接，小屏画布局部滚动，列表替代拖拽可完成相同操作。
- [x] **Step 5: Commit**：feat(console): author typed stage tool flows。

## Task 19: 生产和 Golden 运行图、页/字段联动

**Files**

- Create PC/features/file-parsing/tool-flow/FileParseFlowRuntime.tsx、FileParseFlowNodeDetails.tsx、useFileParseFlowRuntime.ts。
- Modify PC/features/file-parsing/diagnostics/FileParseDiagnostics.tsx；PC/pages/file-parsing-requests/components/FileParseStageTimeline.tsx；PC/pages/file-parsing-debug/FileParsingDebugPage.tsx。
- Test 同 feature 下 FileParseFlowRuntime.test.tsx、FileParseFlowNodeDetails.test.tsx；修改当前诊断/工作台交互测试。

**Interfaces**

- runtime hook 使用任务 17 owner 端点；生产 request/receipt 与 Debug run/case/side/root 类型互斥。
- 显示静态图、分页实例、原生调用/UNKNOWN、EVAL 依据、结果/来源、复用、等待原因；NOT_SELECTED 不计待办。

- [x] **Step 1: 新增失败测试**：10000 页仅取当前展开页；逆序完成仍正确关联文件/页；切 Case/side 不展示旧正文。

~~~typescript
it('does not fetch every expanded page to show the flow summary', async () => {
  await openFlow({itemCount: 10000});
  expect(itemRequests()).toHaveLength(1);
  expect(lastItemPageSize()).toBeLessThanOrEqual(100);
});
~~~

- [x] **Step 2: RED**：运行两个新增文件与受影响诊断/工作台测试。
- [x] **Step 3: 实现**现有工作台中的可切换视图、节点选择与原页/字段来源联动；无任意改成功或跳过节点操作。
- [x] **Step 4: GREEN**：加载/空态/403/404/真实错误/重试/取消/dirty 行为，以及键盘、状态文字和小屏验证。
- [x] **Step 5: Commit**：feat(console): inspect production and golden tool flow execution。

## Task 20: 引用保护、留存与删除竞争

**Files**

- Create FP/adapter/toolflow/retention/FileParseFlowRetentionContributor.java、FileParseFlowDependencyGuard.java。
- Modify FP/adapter/persistence/mybatis/FileParseRetentionSql.java；FP/adapter/retention/FileParseArtifactRetentionContributor.java、FileParseDebugJobRetentionGuard.java。
- Modify FP/application/debug/FileParseDebugRetentionService.java 与对应 PostgreSQL 保留 Repository。
- Test FT/adapter/persistence/mybatis/toolflow/FileParseFlowRetentionPostgresTest.java；FT/adapter/retention/FileParseRetentionContributorTest.java。

**Interfaces**

- Guard.requireUnreferenced(scope,nativeRef) 由实际原生所属删除守卫/端口调用；技术 dependency 不授予读取权限。
- Retention 按真实 owner/Flow 锁二次校验，再显式删除子事实；File 仅登记既有删除意图，不直接删对象。

- [x] **Step 1: 新增失败测试**：Hold、UNKNOWN、活跃图、未审核候选证明、Golden pin 和新引用/删除竞争。

~~~java
@Test void quotaExpiryAndCancellationDoNotMakeUnknownDependenciesDeletable() {
    cancelFlowAndExpireQuota();
    assertFalse(retentionEligible());
    assertEquals(0, physicalFileDeletes());
}
~~~

- [x] **Step 2: RED**：运行两类测试。
- [x] **Step 3: 实现**反向 dependency 保护、同锁引用建立/删除、owner 原保留期与有界清理；不删除业务采纳事实或 Review。
- [x] **Step 4: GREEN**：清理重试幂等，实际 File cleaner 仍遵循共享绑定/墓碑/Hold；新表租户删除检查完整。
- [x] **Step 5: Commit**：feat(file-parsing): retain flow provenance and unknown dependencies。

## Task 21: 完整装配、Host readiness 与真实本地闭环

**Files**

- Create FP/autoconfigure/FileParsingToolFlowRuntimeAutoConfiguration.java、FileParsingToolFlowToolsAutoConfiguration.java。
- Update backend/saasforge-modules/file-parsing/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports。
- Create FP/application/toolflow/stage/FileParseFlowHostReadiness.java。
- Test FT/autoconfigure/FileParsingToolFlowAutoConfigurationTest.java；AT/context/FileParsingToolFlowContextSmokeTest.java；AT/ocr/FileParseToolFlowHttpIntegrationTest.java。

**Interfaces**

- FileParseFlowHostReadiness 实现任务 4 的 FileParseFlowHostAdmission.requireReady(stage,target,plan)，核验实际 Tool/contract/owner/native executor/proof/retention 依赖；缺任一必需链路不报可发布。
- 基础 Bean 默认装配；本类 Bean 参数注入，不使用同类方法级 ConditionalOnBean；用户可替换实现。

- [x] **Step 1: 新增失败测试**：缺 proof verifier/owner/执行器不能发布；无模块开关仍装配；应用实际 MVC 暴露及未配置外部目标明确不可用。

~~~java
@Test void defaultAssemblyDoesNotPublishIncompleteFlowHost() {
    removeRequiredProofVerifier();
    assertTrue(coreMechanismExists());
    assertFalse(catalogOffersPublishableFlowHost());
}
~~~

- [x] **Step 2: RED**：运行三类测试。
- [x] **Step 3: 实现**真实自动配置顺序与完整 readiness；接入全部前序能力后才开放各合格 Host。必须包含任务 16 的实际 owner InvocationFactory、锁外上传、当前执行权下的 File 完成/发布、Node claim 前资源准入、原生配额确认及实际 Tool-v1 SDK 闭包；同时将任务 19 的 PURE_REPLAY 只读视图绑定到实际 Stage 回执/Golden Case 所属证明，提供受保护正文与冻结静态结构，不能伪造 FlowRun/Attempt；迟到所属结果回调只记录原始事实，不代替当前 Tool 接受。
- [x] **Step 4: GREEN**：双 App/租户实际 PostgreSQL+HTTP：发布/提交 → 条件/页并行 → 质量备用 → 重启恢复 → 候选 → 当前审核采纳 → Outbox；Golden 两侧独立运行/取消续跑；原普通 Profile 完整回归。
- [x] **Step 5: Commit**：feat(file-parsing): assemble verified stage tool flow runtime。

## Task 22: 现行文档、完整门禁与交付

**Files**

- Update docs/foundation/file-parsing/implementation-contract.md、preprocessing-recovery.md、advanced-extraction.md、post-quality-repair.md、golden-debug.md。
- Update docs/architecture/system-architecture.md、docs/scope/backend-coding-scope.md、quality-gates-scope.md、database-initialization.md 及实际受影响迁移/表统计；不重算历史报告为当前证据。
- Create docs/scope/file-parsing-stage-tool-flow-validation-<execution-date>-report.md；执行当天固定报告名，写真实源码、命令、失败/跳过/外部限制。
- Update docs/README.md 和本计划任务勾选。

**Interfaces**

- 全部设计第 1–24 节都有任务和验证对应；外部能力只在实际验收后登记支持，不以本地 fixture 代替。
- 交付记录区分本地提交、推送、部署及真实供应商；后面三项不在当前授权内自动执行。

- [x] **Step 1: 完成整分支独立代码审阅**：按所选执行方法做要求的 review，使用 requesting-code-review；发现必须修复的问题补对应失败回归再修复。
- [x] **Step 2: 后端完整验证**：Java 21 的 mvn -f backend/pom.xml clean test，读取所有最终 Surefire XML；实际跑齐 PostgreSQL/装配/应用测试。
- [x] **Step 3: 前端完整验证**：admin-web 的 corepack pnpm lint、typecheck、test、build；corepack pnpm --dir admin-web check:design；node --test scripts/tests/check-frontend-design.test.mjs。
- [x] **Step 4: 数据与文档门禁**：python3 scripts/check_no_physical_foreign_keys.py，完整 schema 零外键、两份基线 hash 不变、平台表清单一致；相对链接与 git diff --check。
- [x] **Step 5: 浏览器闭环**：真实本地后端的配置/运行/Golden、桌面/小屏/键盘与迟到响应场景。fixture-only 覆盖单列，真实 OCR/AI/远程服务未验收则明确记录。
- [x] **Step 6: 保存真实报告并提交**：docs(file-parsing): document tool flow contracts and validation；依 finishing-a-development-branch 交付隔离分支，不默认推送、重启或部署。

## 设计覆盖与实施顺序自查

| 设计章节 | 任务 |
| --- | --- |
| 1–5 目标/架构/原生版本 | 1、3、4、13、21 |
| 6 控制节点 | 7、8、9、10 |
| 7 类型化绑定与 EVAL | 1、2、3、6、18 |
| 8 Tool 注册 | 1、11、12、16、21 |
| 9 Stage/路由/修复 | 9、11、12、13、14 |
| 10 配置示例 | 3、7、12、18 的同一版本 fixture |
| 11 编译及限额 | 1、3、6、10、15 |
| 12–16 调度/状态/UNKNOWN/表/恢复 | 5、6、7、8、9、10、15 |
| 17 来源/候选证明 | 14、20、21 |
| 18 Golden | 15、19、20、21 |
| 19 API | 17 |
| 20 界面 | 18、19 |
| 21 留存 | 20 |
| 22–24 演进/验收/固定取舍 | 全部任务与 22 |

按编号顺序执行；任务 18 在 17 契约冻结后开始。原生 Tool、远程执行和 UI 可以分别 review，但不因为单项通过就宣称整个 Flow 可发布。所有框架约束由 Global Constraints 继承，实际实现不能静默删减能力。

任务 1–21 已按 Native 方式完成并验证；任务 22 正在完成独立整分支审阅、完整门禁和交付。最终结果以执行日期固定的验收报告为准。
