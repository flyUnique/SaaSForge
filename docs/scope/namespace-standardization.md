# 工程命名统一

日期：2026-12-21

项目对外身份为 SaaSForge。Java 根包和 Maven groupId 统一使用 `io.saasforge`，启动类为 `io.saasforge.app.SaaSForgeApplication`。模块目录和 artifactId 继续使用 `saasforge-*`，用于保持 Maven reactor、部署脚本和已有构建缓存的兼容性。

Spring 配置根仍为 `saasforge`，日志配置包使用 `io.saasforge`。日志级别变量统一为 `LOG_LEVEL_SAASFORGE`，其余环境变量继续按能力命名。配置类、条件装配、Mapper/XML、Spring factories/自动配置导入、日志和启动脚本使用新的 Java 包名，同时保留运行时配置键的现行命名。

平台共享前端包为 `@saasforge/platform-console`，宿主的 TypeScript/Vite alias、import、会话和草稿存储命名同步更新。会话命名空间为 `saasforge.admin`，浏览器需要使用当前入口重新登录；不迁移原工程存储键。

Python 工程分别为 `saasforge-external-automation` / `saasforge_external_automation`、`saasforge-file-parse-tool` 和 `saasforge-sandbox-runtime` / `saasforge_sandbox_runtime`。File Parse SDK 的正式 import 为 `saasforge_file_parse_tool`。云函数入口、Docker 命令、调用 Header、内部 Schema 扩展和 Sandbox 辅助脚本统一使用 SaaSForge 包名和协议字段。辅助脚本 SHA256 清单按实际文件重新生成并保留完整性校验。

外部自动化镜像的本地构建方式：

```bash
docker build -t saasforge/external-automation-base:local -f functions/external-automation/Dockerfile.base functions/external-automation
docker build -t saasforge/external-automation:local -f functions/external-automation/Dockerfile functions/external-automation
```

发布镜像时必须显式设置 `REGISTRY` 为实际授权的仓库和命名空间，推送脚本不提供组织仓库默认地址。包名修改不代表已重建或部署外部镜像。

OpenSandbox 会话镜像必须按当前源码重建，并从实际构建结果获取本地镜像 ID。第三方服务镜像仍使用已审核的固定摘要。具体操作见 [OpenSandbox 部署说明](../../deploy/opensandbox/README.md)。

本次只调整工程身份、公开包名和源码命名空间，不修改表结构、作用域、权限和审计模型。任何依赖旧 Java 包名或旧前端 scope 的外部调用方都需要按本文件迁移。
