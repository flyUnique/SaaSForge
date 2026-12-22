# 通用文件解析六项优化 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 实现 G1–G6 全部通用能力及回归和验证文档，银行规则留给独立业务模块。

**Architecture:** 复用现有 Profile、AsyncJob、制品、提取单元和证明。通过纯转换注册、持久预处理、受控变体、资源等待、独立评测运行与证据 DTO 衔接；正式候选/审核/采纳和通知保持唯一事实源。

**Tech Stack:** Java 21 / Spring Boot 4 / Jackson 3 / MyBatis-Plus / PostgreSQL / Flyway / React / TypeScript strict / Ant Design。

**Spec:** [已批准设计](../specs/2026-10-27-file-parsing-extensibility-recovery-debug-design.md)。用户在当前会话明确批准“按设计全部实现”。

## Global Constraints

- ROOT 保留原始来源及计划摘要；子尝试实际 artifactIds 指向预处理成功的衍生制品。
- 金额保持 BigDecimal。保留现行 20 MiB、深度/节点、轨迹及问题数预算。
- 配方最多 4 个变体、每个 4 步；不支持递归、任意命令行或动态服务地址。
- 请求正文不能指定 actor、App、租户或服务器执行配置。
- 取消 run 保持 CANCELLED 终态，不重新打开；复用链禁止环并最多 8 层。
- 一次运行最多 100 个 case；每个输出/差异文件最大 20 MiB，总运行输出最大 200 MiB。
- 所有表零物理外键；内部 Long/bigint/ASSIGN_ID，对外字符串；仅追加 Flyway migration。
- 诊断单规则最多 100 条、全次最多 1000 条并标记截断。
- 本次只在当前隔离工作树实施，不推送、不合并、不自动提交；不改动上一轮四个未提交文件，必要索引更新保留其原有行并核对。

## Review Focus

- G1 插件试图删除原阻断或伪造根/来源：测试私有键和未知 sourcePointer 拒绝，不以算法自报证明。
- G2/G3 提交文件成功而数据库完成事务失败：测试不发布半成功页、同输入幂等恢复以及取消后的清理。
- G4 真失败与配额等待交替：测试真实失败预算不归零，已成功子调用不因父暂停而重放。
- G5 原请求已过保留期但 Golden 仍引用：测试技术记录和派生制品都不擦除，撤权仍拒绝读取。
- G6 切换源/会话后的旧 overlay 响应：测试只显示当前运行和真实当前来源证据。

---

### Task 1: G1 统一纯转换与可验证业务扩展

**Files:** Create `backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/port/FileParseProjectionTransform.java`、`core/transform/FileParseProjectionTransformRegistry.java` 及聚合内单一职责 DTO/实现；modify `core/quality/PostQualityProjection.java`、`PostQualityConfiguration.java`、`adapter/capability/Builtin*Transform*Processor.java`（以实际文件名为准）、相关 publish/proof/application 与 auto-configuration；test `core/transform/FileParseProjectionTransformRegistryTest.java`、`core/quality/PostQualityProjectionTest.java`、真实装配测试。

**Interfaces:** Consumes 已保存 unit/Profile/transform rules。Produces `FileParseProjectionTransform` 的精确描述符和 immutable Input/Result，`FileParseProjectionTransformRegistry.require(code, version)` 与 `execute(...)`；后续 debug 通过同一纯执行器使用独立评测信封，生产 trust wrapper 不放宽。

- [x] 写测试 `customMapExecutesAndReplaysIdentically`，候选 `{"raw":"12.50"}` 经注册 map 得到字面期望 `{"amount":12.50}`，trace 指向真实输入；builtin 结果维持原值。
- [x] 运行新测试看到未注册自定义转换或现有 builtin 限制的预期失败；保存 RED 命令/输出。
- [x] 实现精确 code/version/implementationDigest 注册、参数 Schema、纯输入/输出与限额，builtin 普通执行和投影共用；冻结身份贯穿生成、重算及最终证明；启动冲突、发布未知版本、运行漂移拒绝。
- [x] 补非法来源/保留键/阻断丢失、非确定性、聚合顺序、延期发现、双 App 和人工审核不受损的行为回归；声明插件是可信 Java 契约。
- [x] 运行 `JAVA_HOME=$(/usr/libexec/java_home -v 21) mvn -o -f backend/pom.xml -pl saasforge-modules/file-parsing -am -Dsurefire.failIfNoSpecifiedTests=false test`，记录 GREEN、文件清单和接口供后续任务使用；不提交。

### Task 2: G2/G3 持久预处理、局部恢复与本地适配

**Files:** Create `core/preprocess/*`、`port/FileParsePreprocessUnitRepository.java`、`port/FileParsePreprocessOperation.java`、`application/preprocess/*`、`adapter/preprocess/*`、`adapter/persistence/mybatis/preprocess/*`；modify `adapter/capability/BuiltinDocumentPreprocessProcessor.java`、`FileParseImageNormalizer.java`、`core/workspace/FileParseArtifactRelationType.java`、`FileParsingNativeAutoConfiguration.java`；append migration 与 `db/platform-owned-tables.txt`；test 同包单测/真实 PostgreSQL/auto-config。

**Interfaces:** Produces typed immutable recipe/plan/result/geometry，`FileParsePreprocessService.prepare(context, frozenPlan)` 返回已验证产物；`FileParsePreprocessUnitRepository.freezeBatch/claim/complete/fail/defer/findByRequest` 使用完整可信 scope、实际 receipt 和 lease。Task 3 读取精确变体结果，不直接向 workspace 注入任意来源。

- [x] 写页 0 成功、页 1 暂时失败的恢复测试，重试后页 0 渲染次数仍为 1；写 HSV 去色/缩放前后原字节不变及已知矩阵点映射断言；运行 RED。
- [x] 实现独立预处理表/输出关联、计划整批冻结、请求/receipt/generation/attempt 围栏、成功复用与最终顺序；不使用人工 checkpoint 表，不伪造 groupId。
- [x] 实现 PDFBox 正规化/渲染、图像变体、可注册 Poppler 固定参数适配（真实执行与缺工具拒绝）；解析失败与硬错误分类；本地严格进程/临时文件/预算控制。
- [x] 将现有 PDF/图片/ZIP 的预处理接入新服务，文件存储与正式 workspace 发布隔离，裁切/缩放/旋转矩阵完整；取消、旧 lease、事务失败、丢文件/摘要错均不能成功。
- [x] 运行模块全测及真实 migration/持久化/租户删除/装配测试，提供 GREEN 与精确公开接口；更新相关源码契约，不提交。

### Task 3: G2 识别变体与策略/修复来源证明

**Files:** Modify `core/flow/FileParseUnitPlan.java`、`core/quality/ExtractionStrategyConfiguration.java`、`PostQualityConfiguration.java`、`adapter/capability/DocumentStrategyExtractProcessor.java`、`FileParsePostQualityService.java`、`application/quality/FileParseStrategyProofVerifier.java`、`FileParseQualityProofVerifier.java`；create derived-input planner/binding DTO；tests 同包。

**Interfaces:** Consumes Task 2 service 和冻结 recipe；produces `FileParseDerivedInputBinding` 与共用 expected-child-plan 构造器，供执行/恢复/内容失败/采纳 proof 使用。

- [x] 写第一项类型化 FIELD_MISSING 后第二项选择压缩变体的测试；断言真实识别输入为新 artifact、ROOT 原输入不变、恢复不多调供应商；运行 RED。
- [x] 实现 inputRecipe 配置/发布/冻结及成功预处理绑定；新 inputDigest 同时绑定原始与衍生制品、几何、配方，绝不沿用旧图摘要。
- [x] 将 STRATEGY/REPAIR 的执行和证明接入同一构造器；覆盖伪造新图、错父尝试、错配方/版本、非法矩阵、失败保存中断，以及 401/403/预算/来源硬阻断。
- [x] 将 G2 受控备用补到首次 PREPROCESS 渲染入口：显式 Profile 配置、精确服务器依赖与有界冻结尝试，只有类型化可恢复渲染失败能进入后项；保留真实失败事实与成功页，恢复不重放失败前缀/已成功页。未声明策略保留原处理/调用次数；缺工具配置、权限、作用域、预算、来源和几何硬错误不切换，临时错误重试原项。补真实默认 PDFBox 失败后 Poppler 成功、单页失败只切该页、取消/保存失败不切换、恢复调用次数与最终真实来源回归；不能用“已注册 Poppler”代替真实入口接通。
- [x] 跑策略、内容失败、quality、构建、review 全套及模块回归，记录 RED/GREEN；不提交。

### Task 4: G4 工作量派发、跨实例准入与非失败等待

**Files:** Create `application/scheduling/*`、`adapter/concurrency/*Resource*`、`port/*Resource*`、`adapter/persistence/mybatis/resource/*` 及 auto-config；modify `FileParsingProperties.java`、`FileParseAsyncJobHandler.java`、`FileParseUnitExecutionService.java`、`FileParsePipelineOrchestrator.java`、stage receipt 状态及 Repository、OCR/AI 最终派发桥接；append资源表/暂停状态 migration；async-task 中 RESCHEDULE 最小扩展及测试。

**Interfaces:** `FileParseResourceAdmission.tryAcquire(trustedContext, resolvedResource, callIdentity, deadline)` 返回 permit 或类型化 nextRunAt；`FileParseResourceWait` 不继承内容失败。`AsyncJobResult.rescheduleAtPreservingRetryBudget(...)` 保留真实失败预算，原 RESCHEDULE 调用默认语义不变。两条 FileParse 专用 AsyncJobExecutionLane 只处理模块 jobType。

- [x] 写 HEAVY 满载时 LIGHT 能运行、队满不 claim 的测试；写两实例并发和速率争抢、APP/GLOBAL 权限、租约迟到释放、等待间穿插真实失败预算不重置及成功子调用复用测试；运行 RED。
- [x] 实现可信工作量分类、两个有界池和配置校验；复用原任务派发，不加第二条业务队列。
- [x] 实现 PostgreSQL pool/lease 同事务准入、tenant 份额、速率/并发、强制截止与保守回收；最终实际路由后计量，密钥不入 key/日志。
- [x] 实现 unit WAITING_RESOURCE/receipt DEFERRED 及已持久暂停证明；通用 catch 前截获等待；并发批次先收敛，真错误优先；保持调用幂等事实，不让 job 重试清空预算或无限延长截止。
- [x] 跑 async-task、OCR/AI、file-parsing、真实 PostgreSQL、装配与任务取消/超时回归，记录精确状态与 GREEN；不提交。

### Task 5: G5 持久 Golden、回放/对比运行和完整依赖保留

执行拆分（范围不变、顺序实施）：5A 比较器/持久基础已形成 checkpoint；5B 来源闭包、文件/pin 生命周期、case 服务与 typed owner；5C 两模式执行、run/AsyncJob/API 与全部回归。5A/5B checkpoint 不代表 G5 完成，Task 5 全部实现后统一规格和质量审查。

**Files:** Create `core/debug/*`、`application/debug/*`、`port/*Debug*Repository.java`、`adapter/persistence/mybatis/debug/*`、`adapter/asynctask/*Debug*`、retention pin guard/contributor；modify `saasforge-app/.../fileparsing/web/FileParseDebugController.java` 或独立 sibling controller；append debug 表/权限 migration、平台表清单与装配；tests 领域/应用/MVC/PostgreSQL。

**Interfaces:** `FileParseDebugRunService.submit/query/cancel`，typed `mode=RULE_REPLAY|PARSE_COMPARE`、冻结 source/target definition、resumeFromRunId；case revision immutable；`FileParseDebugSourcePinService.bind/release/requireAvailable` 参与原请求清理与文件绑定守卫。复用 Task 1 pure engine、Task 2 来源、Task 4 配额。

- [x] 写固定 OCR 制品换规则后字面期望值改变且供应商调用数为 0 的测试；旧 request/candidate/review/通知次数保持；写真正 PARSE_COMPARE 仅显式模式调用供应商；运行 RED。
- [x] 实现 case/revision、run/case/source/pin、独立调试文件输出和 trusted SYS_USER API；保存精确草稿内容，不克隆原生产 unit/Profile 身份，不创建可采纳业务候选。
- [x] 实现显式 Golden 比较器、100 case/20 MiB 单输出/200 MiB 总预算、按唯一键数组匹配及重复拒绝、错误与差异分离。
- [x] 实现取消终态、new run 精确继承和 PASS/FAIL 复用、ERROR/取消/未开始重做、8层无环引用与完整 pin；清理/引用创建同锁协议，原请求清理不能擦除活跃闭包，撤权仍阻断。
- [x] 跑完整应用、MVC、真实 PostgreSQL/retention/权限撤销/双 App 与两租户、事务回滚和装配回归，记录 GREEN；不提交。

### Task 6: G6 诊断证据及六项能力的控制台交互

**Files:** Modify `core/layout/*` 实际引擎、诊断制品写入、`application/query/*` 与 app query Controller；create typed diagnostic DTO；modify `packages/platform-console/src/features/file-parsing/*`、`pages/file-parsing-debug/*`、`entities/file-parsing/*`、`shared/api/fileParsingApi.ts`（以现行文件名为准）、菜单权限；tests 引擎/MVC/前端。

**Interfaces:** 诊断查询读取真实 artifacts/units/evidence，提供 `value/anchor/title/scope/excluded` 图层与可验证来源/矩阵；debug API 类型来自 Task 5，不由编辑器字段生成可信坐标。

- [x] 安装锁定前端依赖；先写 title/rectangle/裁片缩放旋转 overlay、错误证据拒绝、源/会话切换迟到响应丢弃及 Golden 新 run 交互测试；运行 RED。
- [x] 实现引擎候选排除诊断及有界 evidence、受保护分页查询、单规则100/总1000截断、实际策略/修复/资源等待时间线。
- [x] 实现图层/图例/页裁片变体/来源链、case/revision 管理、页面/根选择、精确版本/草稿快照、规则回放与显式解析对比、差异和取消/续跑；页面只组合，features 编排，API 单一传输。
- [x] 跑后端对应测试、前端 lint/typecheck/test/build/design gate，真实浏览器验证桌面/小屏/键盘/错误/重复提交/迟到响应，记录 GREEN；不提交。

### Task 7: 整体回归、契约与验证交付

**Files:** New `saasforge-app/src/test/.../FileParseExtensibilityRecoveryDebug*Test.java`、`docs/scope/file-parsing-extensibility-recovery-debug-20261027-report.md`、`docs/scope/evidence/...summary.json`；update foundation 契约、环境变量、数据库/审计/retention 说明及独立索引行。

**Interfaces:** 消费前六任务的正式公开契约与当前已批准设计，交付最终证据与清晰限制，不创造新功能。

- [x] 增加真实数据库+受控 HTTP 的文件/签名 URL→路由→变体→清洗映射聚合→续跑→审核编辑/采纳→Outbox/回调闭环，断言普通成功调用数不增加。
- [x] 运行 Java21全量 `mvn -f backend/pom.xml clean test`、无外键扫描及自测、完整 migration/表清单、前端四项与设计门禁、文档链接和 `git diff --check`。
- [x] 核对最终 Surefire/Vitest 汇总与明确 opt-in 跳过；分别记录源码/自动回归、真实 PostgreSQL、本机 Poppler、受控 HTTP、浏览器和真实厂商准确率边界。
- [x] 核对原四文件散列/原有索引行，交付仅本轮文件清单与 review package；进行完整分支独立审查并修复实际问题；不合并、不提交、不推送，告知用户最终实现与验证结果。

## 最终闭合记录（2026-10-29，文档与证据限定）

Tasks5–7 的 13 个待选项在原实施与复审证据基础上闭合；原 RED/测试时间线、Tasks1–4 与批准 spec 不改写。Task5 fix2、Task6 fix1、Task7 原 gate 均通过，其中 Task7 的非阻断 M1 工具链警告维护项保留。随后 whole-branch 提出的 C1/I1/I2/I3 经修复与 scoped rereview；最终 Hold/归属 N1 由同一位 independent reviewer 判定 ADDRESSED/PASS，本次新增 Critical/Important/Minor 为0/0/0，阻断项闭合。

当前 N1 私有快照为 `d011b0df993e04a4b715c5b1ebd96e2bfce42438`，9060 executable/source 文件冻结。最终状态为 `REVIEW_COMPLETE_WITH_QUALIFIED_VERIFICATION`：当前3505 affected通过；应用49个未改动类方法与两个修正类完整7个方法分别成立；六次 nested smoke 各1/1。原应用尝试56/2 assertion failures及目录12/1 RED保留。不能将跨运行结果拼成一次全量GREEN。

PRE-N1 无筛选全量clean仍为exit1，12942records/12937pass/1基础设施setup error/4skip；该类两个实际方法在独立同代码复验中2/2通过。两者均不包含当前N1补丁，原错误未被覆写。本次文档闭合未重跑任何suite。当前32SQL、303表、313权限、334目录、零外键，完整应用22公开targets/36内部stages；File一公开target对应两个内部stages。前端383/3117结果按1101文件同字节复用，浏览器仍是prior-tree受控API边界。

详见最终验证报告（历史资料已从开源副本移除）、机器摘要（历史资料已从开源副本移除）与范围清单（历史资料已从开源副本移除），其中记录各独立评审报告SHA、历史与当前运行分层、原生identity及剩余代价。勾选不代表已执行生产发布、Git集成、主服务重启或真实后端浏览器验收。
