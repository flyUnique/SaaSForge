# 依赖许可证与再分发风险清单

复核时间为 2026-12-22。本文按当前仓库的 Maven POM、前端 package.json 与 pnpm lockfile、Python pyproject.toml、Compose 配置以及随附 LICENSE/NOTICE 文件整理。本文列出直接依赖和关键传递依赖类别，没有替代干净安装后的完整 SBOM 或法律意见。

## 结论摘要

- 平台主体使用 Apache-2.0，仓库根目录的 `LICENSE`、Coze 静态资源的 `LICENSE-APACHE` 和 `NOTICE` 已存在。
- XXL-JOB 3.4.2 是当前声明的可选调度集成，官方项目标注 GPL-3.0。它进入后端编译依赖，保留它会带来组合、链接和分发义务，需要在公开发布前完成法律确认或移除该集成。
- `admin-web/pnpm-lock.yaml` 解析出 `@univerjs-pro/license@0.25.1`。该包属于 Univer Pro，当前 npm 页面没有声明许可证。它是前端再分发的高风险项，需要确认商业授权、替换为开源包或从构建中移除。
- Aviator 5.4.4 的 Maven 元数据标注 LGPL。它属于表达式能力，需保留许可证文本并确认链接、修改和再分发方式。
- 其余主要依赖集中在 Apache-2.0、MIT、BSD 类许可证。当前仓库没有统一的 `THIRD_PARTY_NOTICES`，也没有对 Maven、npm、Python 和容器镜像生成统一许可证报告。

## 运行依赖分类

### 平台启动基线

这些依赖用于启动和运行基础平台，实际启用范围仍受配置控制。

| 依赖 | 用途 | 版本来源 | 许可证状态 | 再分发风险 |
| --- | --- | --- | --- | --- |
| Java、Spring Boot、Spring Framework | 应用启动、Web、事务、校验、Actuator | `backend/pom.xml` | Apache-2.0 | 低，保留许可证与 NOTICE |
| Jackson 3、OpenAPI nullable | JSON 和 API 契约 | `backend/pom.xml` | Apache-2.0 或需以最终包元数据复核 | 低至中 |
| MyBatis-Plus、JSqlParser | ORM、SQL 解析和分页 | `backend/pom.xml` | Apache-2.0，JSqlParser 需随包复核 | 低至中 |
| PostgreSQL JDBC、HikariCP、Flyway | 数据库连接、连接池和迁移 | `backend/pom.xml` | BSD/Apache 类许可证，需记录具体版本 | 低 |
| Redis、Redisson、Caffeine | 缓存和分布式协调 | `backend/pom.xml` | Apache-2.0 或 BSD 类许可证 | 低 |
| Micrometer、Prometheus registry、OpenTelemetry | 指标和链路观测 | `backend/pom.xml` | Apache-2.0 | 低 |
| Springdoc OpenAPI | API 文档 | `backend/pom.xml` | Apache-2.0 | 低 |

### 按能力启用的运行依赖

这些依赖在源码中被装配，但对应服务或能力可以通过配置关闭。关闭配置不会自动消除发布包中的库，因此仍需做许可证审查。

| 能力 | 依赖或服务 | 许可证或条款状态 | 风险 |
| --- | --- | --- | --- |
| 消息 | Spring AMQP、Spring Kafka、RocketMQ Client | Apache-2.0 类许可证 | 低，需保留各组件 NOTICE |
| 调度 | XXL-JOB 3.4.2 | GPL-3.0，见[官方仓库](https://github.com/xuxueli/xxl-job) | **高**，需要法律确认、隔离分发或移除 |
| 配置中心 | Apollo Client | Apache-2.0 | 低 |
| 对象存储 | MinIO、AWS SigV4、腾讯云 COS | Apache-2.0 或厂商 SDK 条款 | 中，需保留 SDK 许可证并检查商标、服务条款 |
| AI 与 Agent | AgentScope、OpenAI 扩展、MCP Java SDK、Protobuf | 主要为 Apache-2.0 类许可证，MCP 版本需复核 | 低至中 |
| 文件和文档 | PDFBox、POI、Fesod、TwelveMonkeys、ZXing、CommonMark、OWASP Sanitizer、pinyin4j | Apache-2.0、BSD 或厂商声明，需按最终版本归档 | 低至中 |
| 表达式 | Aviator 5.4.4 | LGPL | **中**，需要 LGPL 文本、修改记录和链接方式审查 |
| 数据库 | MySQL Connector/J、ClickHouse JDBC | 厂商或 Apache/BSD 类许可证，需按最终包版本复核 | 中 |
| OCR 与云函数 | 阿里云 OCR/FC、腾讯云 OCR/SMS/SCF、华为 FunctionGraph | 厂商 SDK 许可证与云服务条款 | 中，代码许可证与服务使用条款分开审查 |
| 支付 | 微信支付 Java SDK | Apache-2.0，支付服务另有平台条款 | 中 |
| 沙箱 | Alibaba OpenSandbox、E2B 适配 | SDK 许可证、服务条款和运行时镜像分别确认 | 中至高 |
| 邮件与外部自动化 | Jakarta Mail、Playwright、Python `httpx`、`cryptography`、Pillow、Pydantic、Redis 客户端 | Apache/BSD/MIT/HPND 类许可证混合 | 中，需生成 Python 依赖清单 |
| 受控 Coze 静态资源 | 固定 Coze Studio bundle | 已附 Apache-2.0 和 NOTICE，包含来源修订 | 中，需核对压缩包内全部第三方资源和再分发范围 |

## 前端依赖分类

### 管理后台运行依赖

`admin-web/package.json` 和 `@saasforge/platform-console` 的 peer dependencies 共同构成前端运行和构建基线。

- React 18、React DOM、React Router、TypeScript、Vite
- Ant Design、Ant Design Icons、Ant Design CSS-in-JS
- AntV X6 及 clipboard、history、keyboard、minimap、selection、snapline 插件
- ECharts、Day.js、RxJS、Zod
- React Markdown、Remark GFM、DOMPurify、React Quill
- PDF.js、React Grid Layout
- Univer `@univerjs/presets` 与 `@univerjs/preset-sheets-core`
- Assistant UI 和 AG-UI

Univer 开源包页面标注 Apache-2.0，见[`@univerjs/presets`](https://www.npmjs.com/package/%40univerjs/presets)。当前锁文件同时包含 `@univerjs-pro/license@0.25.1`。npm 页面将其描述为 Univer Pro 的许可证管理插件且许可证字段为 `none`，见[`@univerjs-pro/license`](https://www.npmjs.com/package/%40univerjs-pro/license)。在该项完成授权确认前，不应把生产前端 bundle 视为许可证闭合。

### 前端测试和构建依赖

- Playwright
- Vitest
- Testing Library
- jsdom
- ESLint、Prettier、TypeScript ESLint
- Vite React 插件和 Node 类型包

这些依赖通常只进入开发和测试环境。若发布源码仓库和 lockfile，仍应在第三方声明中记录其许可证。若发布预构建前端产物，需要从实际 bundle 生成许可证清单。

## Python 依赖分类

### 运行依赖

`functions/external-automation` 使用 cryptography、httpx、OpenTelemetry API、Pillow、Playwright、Pydantic 和 Redis。`functions/sandbox-runtime` 使用 aiohttp、inotify-simple 和 jsonschema。`functions/file-parse-tool-sdk` 当前没有运行时第三方依赖。

这些项目的许可证字段只声明继承仓库 Apache-2.0。第三方包许可证没有写入 pyproject.toml，且仓库没有 Python lockfile，因此需要在 Python 3.12 的干净环境安装后生成依赖和许可证报告。

### Python 测试依赖

- pytest
- pytest-asyncio
- pytest-playwright

测试依赖不进入生产函数镜像时风险较低。若把测试环境或开发镜像公开分发，仍需保留其许可证信息。

## Compose 和镜像依赖

`docker-compose.local.yml` 声明以下服务镜像：

- PostgreSQL
- Redis
- MinIO
- RabbitMQ
- Kafka
- RocketMQ NameServer 和 Broker
- XXL-JOB MySQL
- XXL-JOB Admin

当前镜像名使用 `saasforge-local/*:container-storage`，仓库没有在本报告中展开其基础镜像、系统包和镜像内二进制的许可证。镜像 SBOM 和基础镜像来源必须单独生成。XXL-JOB Admin 镜像还继承 XXL-JOB GPL-3.0 风险。

## 许可证义务和风险分级

### 低风险

- Apache-2.0、MIT、BSD、ISC 等宽松许可证
- 保留许可证文本、版权声明和 NOTICE
- 记录修改内容和第三方来源

### 中风险

- LGPL 组件，例如 Aviator
- 厂商 SDK、支付 SDK、云函数 SDK和服务绑定
- 包含字体、图片、压缩静态资源或预构建 bundle
- Maven、npm、Python 传递依赖没有逐项确认

### 高风险

- GPL-3.0 的 XXL-JOB 与当前 Apache-2.0 项目组合分发
- `@univerjs-pro/license` 的许可证字段为空且属于 Univer Pro
- 未确认基础镜像、商业 SDK 或第三方服务条款就发布可运行镜像

## 发布前必须完成

1. 决定 XXL-JOB 的处理方式。可移除该模块，或由法律审查确认 GPL-3.0 组合、源代码提供和下游义务，并在仓库中保留完整许可证和 NOTICE。
2. 确认 `@univerjs-pro/license` 的授权与版本条款。优先使用已确认 Apache-2.0 的开源 Univer 包，避免将未声明许可证的 Pro 包带入发布 bundle。
3. 使用 Maven、pnpm 和 Python 干净环境生成 SBOM 与完整许可证清单，覆盖传递依赖和实际打包内容。
4. 新增 `THIRD_PARTY_NOTICES.md` 或等价目录，收录运行依赖、前端 bundle、Python 包、字体、图片、Coze 资源和镜像内第三方组件的许可证文本。
5. 对所有 Docker 镜像生成 SBOM，记录基础镜像 digest、来源和许可证。
6. 复核云厂商、支付、电子签、短信、邮件、OAuth、模型和沙箱服务条款。软件许可证不能替代服务授权。
7. 在发布前保存一份机器生成的报告和人工复核结论，避免仅依赖本文件中的许可证类别推断。

## 审查边界

本清单没有执行全量构建、依赖下载或商业服务验收。当前仓库未安装 `syft`、`trivy`、`pip-licenses` 或 `licensee`，因此未生成完整传递依赖 SBOM。Apache、MIT、BSD 类别中的个别版本仍应以最终下载包附带的 LICENSE/NOTICE 为准。
