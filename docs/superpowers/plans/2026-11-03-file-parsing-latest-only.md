# 文件解析当前契约清理 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans inline; one final fresh review, no implementer agents.

**Goal:** 删除旧示例及旧格式接受路径，只支持当前完整契约。
**Architecture:** 普通发布器、发布时冻结、严格DTO读取和精确发布摘要；保留正常运行版本与恢复边界。
**Tech Stack:** Java21/Jackson3/SpringBoot4/Maven/PostgreSQL。
**Spec:** docs/superpowers/specs/2026-11-03-file-parsing-latest-only-design.md

## Global Constraints
- 基于master2ea5ac23复用既有隔离worktree，新分支codex/file-parsing-latest-only；主目录与服务不变。
- 不删除数据、不修改既有migration、不推送；保留正常版本/CAS/App租户/Actor/UNKNOWN边界。
- 最新作者输入仍允许不带冻结值，由发布器生成；已发布执行不补绑。

### Task 1: 当前发布和转换依赖
**Files:** FileParseProfilePublisher, FileParseDebugDemoProfileService, FileParseProjectionTransformRegistry, corresponding tests, persistence smoke and v3 fixtures.
**Interfaces:** publish(definition,publication) remains only initialization path; author freeze produces mandatory execution binding.
- [x] RED：未冻结builtin执行拒绝、未冻结旧发布不能按作者摘要复用。
- [x] GREEN：删除专用publishWithoutDowngrade与historicalBuiltin分支；执行必须冻结；删除v3 fixtures/升级策略测试，保留当前v4幂等双App验证。
- [x] 相关测试通过并提交。

### Task 2: 严格快照与留存契约
**Files:** FileParseProfileSnapshots, FileParsingEntityConverter, DebugTarget/Installation/MetadataContributor, associated converter/cache/metadata tests.
**Interfaces:** strict published-content matching without effectiveSnapshot rewriting; strict current RetentionPolicy reader.
- [x] RED：旧留存字段拒绝、旧摘要与去字段后的内容不能相等。
- [x] GREEN：删除字段剥离及旧摘要回退，更新所有调用；测试数据按当前契约构造。
- [x] 当前发布/导出安装/双App与持久化回归通过并提交。

### Task 3: 文档、完整验证与审阅
**Files:** current file-parsing contracts, scope report/evidence, verification-index.
**Interfaces:** upstream latest producers to strict runtime/readers; retain immutable factual history without compatibility adapters.
- [x] 同步现行文档与边界，运行完整后端clean test及零外键/链接/diff检查；如触及前端则完整前端门禁。
- [x] 一次独立整分支审阅；Important/Critical一次RED→GREEN修复及最终回归；完成Native归档清理。
