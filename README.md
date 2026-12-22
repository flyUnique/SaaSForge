# SaaSForge

SaaSForge 是业务中立的 SaaS 能力平台脚手架。新增业务使用独立模块接入，能力模块只提供机制和扩展端口。

## 当前内容

- 后端：common 公共契约、modules 可复用能力、app 启动与 API 装配。
- 管理后台：admin-web 的登录、IAM、权限和平台控制台宿主。
- 共享控制台：packages/platform-console 的平台页面、菜单、路由权限、API 与组件。
- 本地依赖：PostgreSQL、Redis、MinIO；MQ、模型、沙箱和外部服务按配置启用。

当前仓库不包含行业业务聚合或独立客户前端。数据库使用结构与最小目录两份新库初始化脚本，直接创建 395 张平台表和 1 个视图；已有数据库的校验值边界见[数据库初始化](./docs/scope/database-initialization.md)。验证结果以当前版本的实际执行记录为准。

## 接入业务

1. 在 backend 下新增与 common/modules/app 并列的独立业务模块，内部按 domain/application/adapter/config 组织。
2. 使用能力公开端口，自己拥有领域模型、规则、权限、业务表和迁移；common/modules 不反向依赖业务。
3. app 装配所选模块和 Web API，前端接入注册 clientCode 和可信会话；不通过客户端覆盖 App/Tenant。
4. 追加 Flyway migration，补充双 App/租户、审计主体和关键行为测试。

## 本地运行与验证

```bash
scripts/local-test-service.sh start
scripts/start-admin-web.sh
```

前后端共同读取 `config/env/.env.local`（可用 `APP_ENV_FILE` 显式选择），命令前环境变量优先。默认后端为 `http://127.0.0.1:19080`，前端为 `http://127.0.0.1:15173/`。启动参数与环境来源见 [环境配置](./docs/scope/environment-variables.md)，验证要求见 [质量门禁](./docs/scope/quality-gates-scope.md)。上述地址和命令是启动约定，实际运行结果以本次日志和健康检查为准。

[许可证](LICENSE) · [第三方声明](THIRD_PARTY_NOTICES.md) · [贡献指南](CONTRIBUTING.md) · [安全报告](SECURITY.md)

后端 Java 和 Maven 命名空间为 `io.saasforge`，共享控制台包为 `@saasforge/platform-console`，Python 函数包使用 `saasforge_*`。模块目录和 Spring 配置前缀仍保留 `saasforge`，以兼容现有构建与部署配置。

先阅读 [文档索引](./docs/README.md)、[系统架构](./docs/architecture/system-architecture.md) 和 [AGENTS 指南](./AGENTS.md)。
