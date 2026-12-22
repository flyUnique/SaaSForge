# SaaSForge 文档索引

文档描述当前业务中立 SaaS 能力平台，能力契约以源码和配置接口为准。

## 进入仓库先读

1. [系统架构](./architecture/system-architecture.md)
2. [App 与租户数据作用域](./architecture/app-tenant-data-scope.md)
3. [编码规范](./scope/coding-standards.md)
4. [工程范围](./scope/engineering-scope.md)、[后端范围](./scope/backend-coding-scope.md)、[前端范围](./scope/frontend-coding-scope.md)
5. [质量门禁](./scope/quality-gates-scope.md)

## 按任务阅读

| 主题 | 现行入口 |
| --- | --- |
| 能力设计与运维 | [基础能力目录](./foundation/README.md) |
| 工程规范与配置 | [范围目录](./scope/README.md)、[环境变量](./scope/environment-variables.md)、[工程命名](./scope/namespace-standardization.md) |
| 依赖与许可证 | [依赖许可证与再分发风险](./scope/dependency-license-risk.md) |
| HTTP、认证与授权 | [统一 API](./architecture/unified-api-v1-design.md)、[权限](./security/permission-design.md)、[API Key](./security/api-key-access-design.md)、[认证查询设计](./security/http-authentication-query-design.md)、[凭据密文生命周期](./security/credential-material-lifecycle.md)、[OAuth 部署](./security/credential-oauth-deployment.md)、[凭据离线采用](./security/credential-upgrade.md)、[凭据控制台](./security/credential-console.md) |
| 外部目录与 SSO | [环境变量与接入约束](./scope/environment-variables.md) |
| 数据库初始化 | [数据库初始化](./scope/database-initialization.md)、[数据表用途目录](./scope/database-table-inventory.md) |
| 前端设计与交互 | [前端设计规范](./scope/frontend-design-standards.md) |
| 中央审计 | [审计接入设计](./foundation/audit/integration-design.md) |
| 数据留存与清理 | [资源留存](./foundation/retention/resource-retention.md) |
| OCR | [输入契约](./foundation/ocr/source-input.md)、[运行时路由](./foundation/ocr/runtime-routing.md)、[版面契约](./foundation/ocr/layout-contract.md) |
| 文件解析 | [实现契约](./foundation/file-parsing/implementation-contract.md)、[高级抽取](./foundation/file-parsing/advanced-extraction.md)、[区域检测](./foundation/file-parsing/region-detection.md)、[质量修复](./foundation/file-parsing/post-quality-repair.md) |
| AI 模型选择 | [模型目录与调用契约](./foundation/ai/model-selection.md) |
| Exchange 外部数据库 | [实现契约](./foundation/data-exchange/implementation-contract.md)、[连接配置](./scope/environment-variables.md) |
| Agent 与外部服务 | [运行集成](./foundation/agent/runtime-integration.md)、[外部服务契约](./foundation/agent/external-services-contract.md) |
| Sandbox 与云函数 | [沙箱集成](./foundation/sandbox/integration-and-operations.md)、[异步函数和回写](./foundation/cloud-function/async-api-callback-design.md) |
| 元数据发布与恢复 | [原生发布接入](./foundation/metadata-release/publication.md)、[运行时选版](./foundation/metadata-release/generic-routing.md) |

设计草稿和实施计划保留在 `superpowers` 目录，当前行为以能力契约和源码为准。历史本机验收记录、截图、执行日志和结构化证据已从开源副本移除，避免把特定机器或内部环境带入发布物。
