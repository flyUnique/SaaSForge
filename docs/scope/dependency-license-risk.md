# 依赖许可证与再分发风险清单

复核时间为 2026-12-22。本文按当前仓库的 Maven POM、前端 package.json 与 pnpm lockfile、Python pyproject.toml、Compose 配置以及随附 LICENSE/NOTICE 文件整理。本文是人工复核摘要，不能替代干净环境生成的 SBOM 或法律意见。

## 本轮处理结果

- README 的空库平台表数量已从 288 修正为 395，与当前 Flyway 基线和 AGENTS.md 一致。
- XXL-JOB 3.4.2 及其 GPL-3.0 运行集成已移除。后端 Maven 依赖、自动配置、Compose 服务、本地镜像准备脚本、环境变量、初始化 SQL 和集成测试均已删除。调度器类型迁移会在当前基线之后拒绝 `XXL_JOB`，历史基线文件本身保持不可改写。
- 前端不再依赖聚合入口 `@univerjs/presets`。工作表画布改为直接使用 Apache-2.0 的 `@univerjs/core` 和 `@univerjs/preset-sheets-core`，pnpm lockfile 已清除 `@univerjs-pro/*`，包括 `@univerjs-pro/license`。
- Aviator 5.4.4 仍是表达式模块的运行依赖，Maven 元数据标注 LGPL。它没有在本轮替换，已在 [`THIRD_PARTY_NOTICES.md`](../../THIRD_PARTY_NOTICES.md) 记录许可证、来源、未修改状态和再分发义务。

## 运行必需依赖

| 依赖类别 | 代表组件 | 许可证状态 | 处理结果 |
| --- | --- | --- | --- |
| Java 与 Web | Java 21、Spring Boot、Spring Framework、Jackson | Apache-2.0 或组件自带宽松许可证 | 根目录 `LICENSE` 和第三方清单保留来源说明 |
| 数据访问 | MyBatis-Plus、JSqlParser、PostgreSQL JDBC、HikariCP、Flyway | Apache-2.0、BSD 或组件声明 | 以最终 Maven 包附带文件为准归档 |
| 缓存与观测 | Redis、Redisson、Caffeine、Micrometer、OpenTelemetry | Apache-2.0、BSD 类 | 以最终 Maven 包附带文件为准归档 |
| 表达式 | Aviator 5.4.4 | LGPL，见 [Maven POM](https://repo1.maven.org/maven2/com/googlecode/aviator/aviator/5.4.4/aviator-5.4.4.pom) | 保留 LGPL 说明、来源链接和可替换运行方式，详见 NOTICE |
| 文档与文件 | PDFBox、POI、Fesod、ZXing、CommonMark、OWASP Sanitizer | Apache-2.0、BSD 或组件声明 | 需要按发布包版本归档 LICENSE/NOTICE |

## 可选集成依赖

- 消息适配包含 Spring AMQP、Spring Kafka 和 RocketMQ Client。Broker 镜像和云服务条款不由软件许可证覆盖。
- 对象存储包含 MinIO、AWS SigV4、腾讯云 COS 等 SDK。实际发布仍需核对各厂商 SDK 版本和商标条款。
- AI、MCP、OCR、云函数、支付、沙箱、电子签和邮件适配器包含第三方 SDK。它们属于可选能力，发布镜像仍需按实际依赖图生成许可证清单。
- XXL-JOB 不再属于可选集成，仓库不再编译或分发其 GPL-3.0 代码和镜像。

## 前端与静态资源

- 运行和构建使用 React、Ant Design、AntV X6、ECharts、RxJS、PDF.js、React Markdown、DOMPurify、Univer 开源核心包和测试工具。主要许可证为 Apache-2.0、MIT、BSD 类，具体版本以 `admin-web/pnpm-lock.yaml` 为准。
- `@univerjs/presets` 已从直接依赖移除，避免其聚合入口带入 Univer Pro 包。当前锁文件不含 `@univerjs-pro/`。
- Noto Sans CJK TC 是随报表模块分发的字体，使用 SIL Open Font License 1.1，许可证全文位于 `backend/saasforge-modules/reporting/src/main/resources/reporting/fonts/OFL.txt`。
- `admin-web/coze-native/coze-workflow.tar.gz` 是受控静态资源包，随包保留 `LICENSE-APACHE` 和 `NOTICE`。压缩包内其他资源仍需在生成发布 bundle 时复核。

## Python 与容器

- Python 函数直接使用 `cryptography`、`httpx`、`Pillow`、`Playwright`、`Pydantic`、Redis 客户端、`aiohttp`、`jsonschema` 等。仓库没有 Python lockfile，本清单不能代替安装后的逐项许可证报告。
- 本地 Compose 只保留 PostgreSQL、Redis、MinIO、RabbitMQ、Kafka 和 RocketMQ 组件。镜像使用 `saasforge-local/*:container-storage`，发布镜像前必须记录基础镜像 digest、系统包和镜像 SBOM。

## 仍需完成的发布门禁

1. 在干净环境使用 Maven、pnpm 和 Python 生成 SBOM 与完整许可证清单，覆盖传递依赖和实际打包内容。
2. 对所有 Docker 镜像生成 SBOM，记录基础镜像来源、digest 和许可证。
3. 对 Aviator 的 LGPL 运行方式做最终法律复核，确认下游能够取得许可证和对应源代码，并保留可替换或重新链接所需的构建信息。
4. 复核云厂商、支付、电子签、短信、邮件、OAuth、模型和沙箱服务条款。软件许可证不能替代服务授权。

## 审查边界

本轮没有运行 Maven 全量测试、前端全量构建、镜像构建或商业服务验收。没有安装 `syft`、`trivy`、`pip-licenses` 或 `licensee`，因此上述剩余门禁仍需在发布流程中完成。
