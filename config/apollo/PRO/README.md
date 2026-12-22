# SaaSForge Apollo 上线配置包（PRO）

同步日期：2026-09-29

权威来源（按优先级）：

1. [`backend/saasforge-app/src/main/resources/application.yml`](../../../backend/saasforge-app/src/main/resources/application.yml)
2. 各模块 `@ConfigurationProperties` 默认值
3. [`config/im-agent-platform.example.yml`](../../im-agent-platform.example.yml)（IM / Agent）

仓库目前只有 `PRO` 包。生产开关沿用本目录既有口径（消息、微信、支付、邮件、短信、e签、外部自动化默认打开）。AI / Agent / IM / OCR / Sandbox / 腾讯云 SMS 继续关闭。BI、Reporting、文件解析和数据交换随基础能力装配，本包维护相应的容量和连接配置。

## 文件

| 文件 | 用途 |
|------|------|
| [00-bootstrap.env](./00-bootstrap.env) | **不要进 Apollo**；进程/容器环境变量，用于连上 Apollo |
| [application.properties](./application.properties) | 复制到 Apollo namespace `application`（properties 文本） |

## 步骤

1. 容器/VM 注入 `00-bootstrap.env`（至少 `APOLLO_*` + `SPRING_CONFIG_IMPORT`）。
2. Apollo 创建 AppId=`saasforge`，Env=`PRO`，Cluster=`default`。
3. 打开 namespace `application` → 文本模式 → 粘贴 `application.properties` 全文。
4. 全局替换所有 `CHANGE_ME*`。
5. 发布配置后启动应用。

## 注意

- Apollo 里用 **Spring 属性名**（`saasforge.xxx`），不要用 `XXX`。
- `messaging.enabled=false` 时 Rabbit/Kafka/RocketMQ 自动配置不会加载。
- Apollo 引导文件只放连上 Apollo 所需的变量。应用运行密钥通过受控属性、部署 Secret 或通用凭据库提供。模板中的属性占位符可从环境注入，例如 `AUTH_TOKEN_SECRET`、`SECURITY_API_KEY_PEPPER` 或 `ESIGN_ESIGNBAO_APP_SECRET`（e签宝旧部署模式）。详见[环境配置](../../../docs/scope/environment-variables.md)。
- managed-function 路由以 **DB** 为准，不要在 Apollo 堆 `logical-functions`。
- Broker 连接、目标与订阅在管理端登记。Apollo 定义当前进程的 MQ 执行角色。
- 签名 IM 渠道在控制台分别绑定入站和出站凭据。消息正文直接保存 JSON。
- Agent 草稿、消息和运行载荷保存 canonical JSON 与 SHA-256 摘要，不配置载荷加密密钥。
- 元数据发布目标使用当前 App 的通用凭据。配置通用凭据 keyring 后，在控制台选择专用 API Key。生产 `allow-loopback-http` 保持 `false`。
- 腾讯云 SMS 的 `recipient-phone-numbers` 含明文手机号，不得写入本仓库；通过具备访问控制的外部配置管理收件人信息。

## 支持的模块

表达式、认证客户端/会话、文件解析、BI/报表、沙箱、Agent/IM、数据保留、async-job scanner、PDF、腾讯云 SMS、AI governed-response 留存、动态分级缓存、元数据发布、文件解析执行并发与 INLINE 图片传输、Agent Studio。

知识库、长期记忆和评测由外部服务提供；本包不再配置内置服务或 embedding。通用接入约束见[Agent 外部服务契约](../../../docs/foundation/agent/external-services-contract.md)。
