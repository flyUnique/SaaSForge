# 工程范围与规范索引

范围覆盖 Java/Spring Boot、React/TypeScript、能力模块、应用装配、配置和交付。

| 文档 | 内容 |
| --- | --- |
| [工程范围](./engineering-scope.md) | 当前工程、依赖、业务接入准入与事实源 |
| [后端范围](./backend-coding-scope.md) | Java、装配、HTTP、事件、任务、工作流与智能运行 |
| [前端范围](./frontend-coding-scope.md) | 宿主/平台包、认证、API、交互和测试 |
| [前端设计与交互](./frontend-design-standards.md) | 主题、布局、状态反馈、表单、键盘与可访问性 |
| [编码规范](./coding-standards.md) | Java、SQL/Flyway、App/Tenant、审计、React、配置与文档 |
| [质量门禁](./quality-gates-scope.md) | 验证层级、PostgreSQL 测试隔离、审计主体基线和交付检查 |
| [环境变量](./environment-variables.md) | 环境配置、启动方式与有效配置来源 |
| [工程命名](./namespace-standardization.md) | 包、模块、配置和运行标识 |
| [数据库初始化](./database-initialization.md) | 完整零外键迁移、平台目录、审计与旧库校验值边界 |
| [数据表用途目录](./database-table-inventory.md) | 全表用途、模块分组、作用域、关键关联与源码依据 |
| [枚举字典](./enum-dictionary.md) | 通用核心契约与责任 code |

当前后端 reactor 包含 common/modules/app，使用 Java 21、Spring Boot 4.1.1、Spring Framework 7。前端为 `admin-web` 和 `packages/platform-console`。新业务使用独立模块，业务策略不进入基础能力文档。
