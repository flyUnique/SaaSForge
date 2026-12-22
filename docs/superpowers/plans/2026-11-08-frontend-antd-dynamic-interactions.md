# 动态入口与复杂编辑交互 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** 覆盖上一批剩余16个动态入口及复杂编辑，在桌面、小屏和受限身份下验证，并修正实际发现的问题。

**Architecture:** 延续已批准的共享主题与业务feature，复用AntD、现有权限、dirty、请求owner、表格和专业库。受控API使用独立测试进程与固定样本，生产路由、权限、API传输和App/租户隔离不添加测试捷径。真实服务和受控状态的证据分别记录。

**Tech Stack:** 现有React18、TypeScript strict、Ant Design5.27.6、X6、Univer、ECharts；不升级依赖。

**Spec:** `../specs/2026-11-05-frontend-experience-optimization-design.md`、`../specs/2026-11-05-frontend-experience-page-matrix.md`，用户明确继续全部动态入口与复杂编辑验证。

## Global Constraints

- 基线为上一批`df6f8153`；沿用当前隔离工作树和分支。
- 不改服务端、权限目录、路由授权或可信App/租户传输。展示权限从现有usePermission读取。
- 保留全部字段、版本、预览/校验/发布、dirty/pending、文件/运行事实与UNKNOWN语义。
- 标准组件已有能力直接复用；专业二维内容只在所属区域滚动。
- 受控数据不写入真实后端，不将fixture身份冒充真实账号验收；真实受限身份配置缺失单独请求，不阻断独立实施。

## Review Focus

- 动态只读入口不得意外赋予写入/发布能力；会话撤权后旧内容和响应必须隔离。
- 小屏仍可到达全部编辑分区、动作、返回和错误；不能通过裁切隐藏问题。
- 草稿在分区、校验失败和关闭取消后保留，提交不重复，版本摘要不替换。
- 公开分享没有后台框架或后台特权动作，失败不泄漏受保护内容。
- 测试API严格拒绝未知请求，显式测试失败与权限，不能用空对象掩盖契约错误。

### Task 1: 修复动态/内嵌BI权限传递

**Files:** BI独立页、目录页、`features/bi/resource-editor/useBiLifecyclePermissions.ts`及权限回归。
**Interfaces:** 复用`usePermission`和`BiLifecyclePermissions`，资源类别dataset/semantic/chart/dashboard返回read/write/publish。

- [x] 先写只读、仅写入、发布权限与会话撤权测试，观察硬编码true导致失败。
- [x] 统一独立和内嵌编辑入口的真实权限传递；不改后端授权。
- [x] 运行相关页面/feature回归，期望全部通过。

### Task 2: 复杂编辑与响应式交互

**Files:** Profile分区导航、BI共享编辑外壳、专业工作台与实际发现问题的所属feature。
**Interfaces:** 复用Tabs/Collapse/Drawer/Form与原有编辑模型；布局变化不卸载或清空输入。

- [x] 针对发现的问题先补失败回归。
- [x] 统一分区、可达动作、失败保留、关闭返回和小屏局部滚动。
- [x] 跑原有复杂编辑/专业库回归；期望字段和动作契约不变。

### Task 3: 全部16动态入口的可复现受控验证环境

**Files:** `scripts/tests/fixtures/frontend-rollout/`、受控API服务及测试、`docs/scope/evidence/frontend-antd-dynamic-20261108/`。
**Interfaces:** 独立loopback进程提供真实API形状、正常登录和editor/readonly/denied及两个作用域的样本；未知请求拒绝并记录。

- [x] 为请求/身份边界和16入口完整性先写测试并观察失败。
- [x] 从现有回归样本复用数据，经过实际API解析器核对，生产代码不引入mock开关。
- [x] 通过CUA操作真实前端，在1366/390/320检查16入口、受限身份、编辑校验/失败/dirty/键盘与查看器。
- [x] 如有真实受限身份配置，另行通过正常登录验证；明确受控与真实证据边界。（未提供，真实验收另列；受控与现有管理员验证完成。）

### Task 4: 收口、审查和提交

**Files:** 当前库存、受审替换、逐入口交互台账、实现报告与原计划状态。
**Interfaces:** 使用上一批库存作差异基线，不放行未登记动作删除或受保护改动。

- [x] 运行lint/typecheck/完整test/build/check:design、脚本测试、无外键门禁和diff检查，记录实际结果。
- [x] 完成一次独立只读代码审查，修复重要问题并按需验证。
- [x] 本地分阶段提交，保留可交互预览和具体证据；不推送/部署。

真实外部模型、签署、消息和后台任务是否成功不是UI受控验证的替代结论；无法正常获得的真实身份或样本列出具体边界。

完成记录：实现与回归07364b47；最终463文件/3935测试、脚本16项及门禁通过。逐入口证据和真实身份边界见第二批报告；本地保留分支与工作树，不合并或推送。
