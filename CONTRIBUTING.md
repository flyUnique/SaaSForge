# Contributing to SaaSForge

感谢你为 SaaSForge 提交改进。项目提供业务中立的 SaaS 能力模块，业务模块应保持独立，基础模块只提供机制、契约和扩展端口。

## 开始之前

请先阅读 [项目指南](AGENTS.md)、[文档索引](docs/README.md) 和 [系统架构](docs/architecture/system-architecture.md)。提交前确认没有包含真实凭据、生产配置、个人信息、内部地址或本机验收资料。

主要命名空间如下

- Java 和 Maven groupId 使用 `io.saasforge`。
- 前端共享包使用 `@saasforge/platform-console`。
- Python 模块使用 `saasforge_external_automation` 和 `saasforge_sandbox_runtime`。
- `saasforge-*` 模块目录、artifactId 和 `saasforge` Spring 配置前缀保留，用于兼容现有构建与运行配置。

## 开发环境

- Java 21
- Maven 3.9 或更新版本
- Node.js 22 和 Corepack
- Python 3.12 或更新版本
- PostgreSQL、Redis、MinIO，按需启用的外部服务由环境变量配置

依赖安装和本地启动命令见 [README](README.md) 与 [环境配置](docs/scope/environment-variables.md)。

## 验证变更

后端完整编译

```bash
mvn -f backend/pom.xml -DskipTests compile
```

后端模块测试示例

```bash
mvn -f backend/pom.xml -pl saasforge-app -am test
```

前端检查

```bash
corepack pnpm --dir admin-web typecheck
corepack pnpm --dir admin-web lint
```

Python 包可使用各目录中的项目配置运行测试和构建。涉及 Sandbox 辅助脚本时，需要同步更新 SHA256 清单并运行对应的 E2B 完整性测试。

## 提交规范

- 变更范围保持聚焦，业务规则放在独立业务模块。
- 新增行为补充自动化测试，配置和文档变更同步更新说明。
- 不提交密钥、Token、真实用户数据、内部域名、个人路径、生产日志或本机验收资料。
- 提交信息清楚说明目的和验证命令。
- Pull Request 描述包含变更摘要、风险、测试结果和未覆盖项。

## 许可证

提交代码表示你同意按 [Apache License 2.0](LICENSE) 授权你的贡献。
