# 通用文件解析 Implementation Plan

> **For agentic workers:** Use superpowers:subagent-driven-development or superpowers:executing-plans to implement task-by-task. Keep progress in the plan workspace and do not restart completed tasks.

**Goal:** 实现内容驱动、按页/文档组路由、可清洗映射聚合并可靠交付的通用文件解析完整流程。

**Architecture:** 复用 File、AsyncTask、OCR、AI、制品、候选和审核基础设施；配置阶段按依赖校验，文档组绑定精确业务 Profile。计划和独立单元持久化，业务结果通过审核采纳及事务外交付形成闭环。

**Tech Stack:** Java 21、Spring Boot 4、Maven、PostgreSQL、MyBatis-Plus、Jackson 3、React/TypeScript。

**Spec:** docs/superpowers/specs/2026-10-23-general-file-parsing-design.md

## Global Constraints

- 不考虑历史兼容性；不回改已交付 Flyway 基线，不重建运行库，不推送。
- App/租户、当前业务权限、文件授权、真实主体和来源贯穿全部路径；无默认 App、无物理外键。
- 新增核心行为先写失败测试再实现；新增自动配置补 ApplicationContextRunner 和应用 smoke。
- 行业字段与业务写入留在独立业务模块；外部 I/O 不进入候选审核锁事务。
- 新表声明审计类型并登记 AUDIT-ACTOR-001；Long 对外为字符串，金额 BigDecimal，时间使用 Clock。

## Review Focus

- 取消或旧 generation 返回的成功结果不得写入新执行。
- 相同页在不同厂家/Schema/规则版本下不能错误复用。
- 目标 Profile 的业务权限不能被入口 Profile 的授权替代。
- 多页字段冲突、部分失败和未知类型不能伪装为成功。
- 回调超时或重复不能造成重复采纳或丢失完成事实。

### Task 1: 可组合阶段与文档解析计划

**Files:** file-parsing/core/stage、core/flow、application/flow、adapter/persistence、autoconfigure；app 新 migration；对应测试。
**Interfaces:** 产生文档计划、路由绑定和独立执行单元 Repository；消费现有 Workspace、Profile、ProcessorRegistry 和 FileParseAiExecutionContextResolver。

- [x] 写阶段依赖、按组路由、未知/低置信度、双 App、单元成功复用和失败重试测试并观察失败。
- [x] 实现阶段依赖校验、初始化/预解析/路由处理器、精确 Profile 绑定及单元持久化与调度。
- [x] 验证路由、重试、取消 fence 和装配；记录命令及结果。

### Task 2: 清洗、映射、语义聚合与变换来源

**Files:** file-parsing/core/transform、adapter/capability 通用清洗/映射/聚合处理器；对应测试。
**Interfaces:** 消费 JsonNode 和版本化显式规则；输出候选 JsonNode、变换记录及结构化问题，业务身份不存入候选 JSON。

- [x] 先测试日期/金额/枚举/默认值、非法输入、数组去重、跨页表格和冲突及变换来源，观察失败。
- [x] 实现纯规则引擎与阶段适配器，复用现有枚举归一能力。
- [x] 验证精度、顺序、幂等、来源和业务无关性。

### Task 3: 组级业务 Profile 与完整候选审核

**Files:** BusinessHandlerProcessorSupport、Match/Validate/BuildCandidate、Review/Query 服务和对应测试。
**Interfaces:** 消费 Task 1 的可信组路由及 Task 2 的加工结果；候选绑定组 Profile，读取与采纳重新授权。

- [x] 写同请求不同 Schema/Handler、越权目标、审核编辑和重复采纳测试，观察失败。
- [x] 按可信目标版本生成候选、校验 Schema/质量、构造身份及调用业务端口。
- [x] 跑审核、查询、持久化和装配回归。

### Task 4: 可靠完成事件与业务投递

**Files:** file-parsing/application/delivery、port、adapter 与 app 跨模块装配；新 migration；对应测试。
**Interfaces:** 解析/采纳完成事务记录事件及投递意图；AsyncTask 在事务外通过 MQ、通知或 HTTP 适配器投递。

- [x] 写提交后投递、失败恢复、重复、超时、作用域和凭据不泄露测试，观察失败。
- [x] 实现独立投递状态、幂等和安全结果引用；接通解析与审核完成路径。
- [x] 验证现有远程阶段回调与业务投递语义独立。

### Task 5: 来源、格式与质量处理

**Files:** 来源受理/下载端口与适配器、原生格式处理器、图片质量工具、API/控制台契约及对应测试。
**Interfaces:** URL/文件来源统一进入可信制品；原生文本/JSON/CSV 与 PDF/图片适配器输出统一文档结构供 Task 1 路由。

- [x] 写签名 URL、地址/重定向/大小边界、原生格式、质量与派生来源测试，观察失败。
- [x] 实现受控来源与格式适配，更新阶段目录和控制台契约。
- [x] 跑来源与前端回归；不把 URL 凭据写进任务结果或日志。

### Task 6: 全链路验收与现行文档

**Files:** 应用级完整流程集成测试、implementation-contract、文档索引、AUDIT-ACTOR-001 和验证报告。
**Interfaces:** 覆盖 Tasks 1–5 的真实装配、迁移、调度、候选审核及投递恢复。

- [x] 完整流程测试覆盖混合文档、页级厂家选择、映射聚合、失败续跑、审核采纳、双 App/租户和业务交付。
- [x] 运行模块/应用测试、必要的全仓测试、无物理外键检查、文档链接与 git diff --check。
- [x] 独立审查完整变更并修复问题；记录实际通过、跳过和外部服务限制，清理失效过程描述。
