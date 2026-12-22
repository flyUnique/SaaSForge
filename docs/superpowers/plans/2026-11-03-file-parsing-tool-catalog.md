# File Parsing Tool Catalog Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** 提供独立可见的文件解析工具目录，支持筛选、分页、刷新和参数/依赖详情。

**Architecture:** 页面组合目录 feature、共享表格和详情抽屉。复用现有只读工具 API，以展示字典补充内置版本的中文用途，原始 Schema 使用既有无损 JSON source。

**Tech Stack:** React 18、TypeScript strict、Ant Design 5、Vitest；无新增依赖。

**Spec:** [已确认设计](../specs/2026-11-03-file-parsing-tool-catalog-design.md)。用户已要求继续实施，采用当前会话内执行，默认不提交/推送。

## Global Constraints

- 复用 `file-parsing:profile:read`，无新数据库/后端写接口/权限码。
- 服务端分页，不前端拉全量；未知扩展不猜用途，注册不表示运行就绪。
- 页面/feature/API 分层，路由延迟加载，Schema 数字精度不丢失。

## Review Focus

- 筛选后的分页请求必须携带实际阶段与依赖，pageSize≤100。
- 未知工具或已知工具新版本保留真实身份，不套用 v1 用途。
- Schema 的大整数/高精度边界与原始 JSON 展示保持 source token。
- 刷新/会话切换后的旧成功、失败和 finally 不能覆盖新目录。
- 403 不显示成空目录；目录刷新失效时不继续展示陈旧详情。

### Task 1: 目录查询与展示模型

**Files:** 修改 `shared/api/fileParsingToolFlowApi.ts` 及测试；新增 `features/file-parsing/tool-catalog/fileParseToolCatalogModel.ts` 及测试。

**Interfaces:** `listFileParseTools(stageCode?, pageNo?, signal?, capability?, pageSize?)` 保持现有调用参数；展示模型消费 `FileParseToolOption`，提供精确版本用途、阶段/依赖/执行目标标签及无损 Schema 字段行。

- [x] 先补 API 筛选分页传输、未知版本及参数精度测试，观察失败。
- [x] 实现最小 API 扩展与展示工具函数，定向测试通过。

### Task 2: 独立页面、详情与导航

**Files:** 新增 `features/file-parsing/tool-catalog/useFileParseToolCatalog.ts`、`FileParseToolCatalog.tsx`、`FileParseToolDetail.tsx` 与交互测试；新增 `pages/file-parsing-tools/FileParsingToolsPage.tsx`；修改 `pages.ts`、`routes.tsx`、`iam/console-menus.json`、配置页入口及对应宿主/平台契约测试。

**Interfaces:** Hook 拥有筛选、分页、刷新、会话和请求 epoch；页面只组合。详情消费所选 `FileParseToolOption` 与返回焦点目标。

- [x] 先补列表/筛选分页、空态/失败/403重试、详情精度、刷新/会话迟到响应与菜单权限测试，观察失败。
- [x] 实现共享组件组成的目录页及详情；加入独立菜单/懒加载路由与配置页入口。
- [x] 定向测试通过；复核没有新增写接口或运行可用性推断。

### Task 3: 完整验证与记录

- [x] 运行前端 lint/typecheck/test/build、check:design、设计脚本测试、零物理外键与 diff 检查。
- [x] 用真实组件和明确受控 API 检查桌面/320px、详情/筛选/分页、键盘和 reduced-motion；清理临时入口与服务。
- [x] 复核改动和文档链接，记录验证范围及结果，交付本地改动。
