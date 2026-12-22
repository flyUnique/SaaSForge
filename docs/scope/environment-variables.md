# SaaSForge 多环境变量配置

版本：scaffold-neutral-env
日期：2026-11-16
适用范围：本地开发、集成测试、生产部署和外部渠道联调

## 目标

仓库按 `local`、`test`、`prod` 区分环境变量。每个环境使用独立文件，修改后重启对应的前端、后端或函数进程即可生效，不需要改 `application.yml` 或把临时参数重复写在启动命令中。

平台运行环境变量使用能力名称，例如 `ESIGN_ESIGNBAO_APP_ID`。应用在 `application.yml` 显式映射到 `saasforge.esign.esignbao.app-id`。Apollo 对同一属性有部署覆盖时，示例中的占位符也读取对应短名。环境选择使用 `APP_ENV`，配置来源使用 `APP_ENV_FILE`。`ENV_FILE` 表示后端运行快照。

环境文件：

```text
config/env/.env.local
config/env/.env.test
config/env/.env.prod
```

这些实际环境文件已被 `.gitignore` 忽略。仓库只提交对应的 `.example` 模板，避免密码、Token 和生产地址进入版本库。

三个模板包含当前 `application.yml`、本地依赖脚本和网易邮箱适配器支持的主要参数，可直接按环境修改，不需要同时维护多份 Spring YAML。

## 快速使用

初始化本地环境文件：

```bash
scripts/local-test-service.sh --env local env-init
```

然后直接编辑：

```text
config/env/.env.local
```

启动或重启：

```bash
scripts/local-test-service.sh --env local start
scripts/local-test-service.sh --env local restart
```

后端启动脚本会将 `backend/` 源码复制到临时构建目录（排除 `target/`），在该目录用 Maven 打包，再原子替换本仓库的启动 JAR。这样 VS Code Java 语言服务写入本仓库 `target/classes` 的错误桩不会混入运行产物；需要本机安装 `rsync`。`SKIP_BUILD=1` 仅用于已确认 JAR 有效时跳过构建。

查看当前选择：

```bash
scripts/local-test-service.sh --env local env-path
scripts/local-test-service.sh --env local status
```

`local` 是默认环境，因此原有命令仍然有效：

```bash
scripts/local-test-service.sh start
```

环境变量属于进程启动配置，不支持运行中热更新。修改 `.env.local`、`.env.test` 或 `.env.prod` 后执行对应环境的 `restart` 即可生效。

## 本地进程与资源隔离

`scripts/start-admin-web.sh` 使用相同的 `APP_ENV` / `APP_ENV_FILE` 和覆盖优先级。直接在 `admin-web` 执行 `corepack pnpm start` 也读取同一文件；Vite 默认监听 `127.0.0.1:15173`，`strictPort=true`，代理 `/api/v1` 到 `http://127.0.0.1:19080`。浏览器 Cookie 继续从代理请求剥离，App/client 认证仍由后端验证。

本地默认 PostgreSQL `15432`、Redis `16379`、MinIO API/Console `19000/19001`，所有 Compose 发布端口绑定 `127.0.0.1`。项目名为 `saasforge-local`，主容器为 `saasforge-postgres` / `saasforge-redis` / `saasforge-minio`；MQ/XXL 容器采用 `saasforge-` 前缀，所有本地组件的数据写入各自容器可写层，不创建命名或匿名数据卷。可选 RabbitMQ `25672/25673`、Kafka `29092`、RocketMQ `29876/30911/30909`、XXL MySQL/Admin/Executor `23306/28080/29999`；Kafka advertised listener 和 XXL 执行器地址均随对应端口覆盖生成。`test` 模板使用后端/前端 `19081/15174`、PostgreSQL `25432`、Redis `26379`、MinIO `29000/29001` 和 `saasforge-test` 资源名；`prod` 模板保持明确部署配置。非 local 环境要求显式前后端及依赖端口，缺少配置不会套用本地端口。

启动前先校验端口与容器归属，再创建依赖；遇到已有外部进程、重复端口或其他项目容器会失败。已运行容器只有 Compose project/service 标签与精确发布端口都匹配才可复用。重复启动已管理的后端不重建依赖。停止只接受本仓库绝对 jar 路径与 `-Dsaasforge.runtime.owner=<repo>:<env>` 标记共同对应的 PID，stale/foreign PID 文件会清理，外部进程不发信号。

后端默认 launchctl 标签为 `com.saasforge.<env>-backend`，加载的同名服务必须包含本仓库启动脚本路径，否则拒绝启动或停止。runtime env、PID、日志默认在本仓库 `logs/`；显式覆盖路径会转换为绝对路径并随 launchctl 配置传递。前台和 nohup JVM 继承脚本导出的配置。脚本将同一组配置（包括 bootstrap 和新模块参数）保存为模式 `0600` 的 runtime 快照供 launchctl 恢复，配置值以安全 Shell 字面量编码，不在报告中输出。ready 同时要求本仓库 PID、`/actuator/health` 顶层 `status=UP` 和 `/api/v1/auth/me` 的 `2xx/401/403`；500 不代表 ready。

`REDIS_PORT` / `MINIO_API_PORT` 覆盖时，默认 Redis 地址与对象存储 endpoint 随之生成。显式设置 `REDIS_ADDRESS` 或 `FILE_STORAGE_ENDPOINT` 时，以该明确地址为准。

### 本地组件的容器内存储

`docker-compose.local.yml` 只用于可丢弃的本地/测试依赖。所有组件的数据写入各自的[容器可写层](https://docs.docker.com/engine/storage/)，不挂载数据卷或 tmpfs。停止、启动和普通重启同一容器保留数据；删除容器并重建后数据清空。单独重启后端也不会清空依赖。Redis 开启 AOF，键值可随同一容器重启恢复。

| 组件 | 容器内部数据目录 |
|---|---|
| PostgreSQL 18 | `/var/lib/postgresql` |
| Redis、MinIO | `/data` |
| RabbitMQ | `/var/lib/rabbitmq` |
| Kafka | `/var/lib/kafka/data`、`/etc/kafka/secrets`、`/mnt/shared/config` |
| RocketMQ NameServer | `/home/rocketmq/logs`、`/home/rocketmq/namesrv` |
| RocketMQ Broker | `/home/rocketmq/logs`、`/home/rocketmq/store` |
| XXL-JOB MySQL / Admin | `/var/lib/mysql`、`/data/applogs` |

启动脚本通过 `scripts/lib/local-component-images.py` 统一准备 `saasforge-local/*:container-storage` 本地镜像，只移除上游镜像的 VOLUME 声明，逐层保留文件系统字节和完整启动配置。准备和复用时核对 RootFS、架构、系统及环境、用户、工作目录、入口、命令等配置；原镜像不修改。未声明 VOLUME 的镜像直接本地标记，已准备且一致的镜像复用。仅为本次启用的组件准备镜像，源镜像仍由原有 `POSTGRES_IMAGE`、`REDIS_IMAGE` 等变量选择。Compose 使用 `pull_policy: never`，不会从外部仓库拉取这些本地镜像。

首次启动请使用 `scripts/local-test-service.sh deps/start/restart`。启动脚本使用 `docker compose up -d --no-recreate`，在库名或镜像配置变化时保留现有容器及其数据。镜像准备完成后，手动使用 Compose 启动也应加 `--no-recreate`。手动启用尚未准备的可选服务前，先运行 `python3 scripts/lib/local-component-images.py <源镜像> saasforge-local/<组件>:container-storage`，指定平台时增加 `--platform <平台>`。XXL-JOB Admin 的准备、拉取、归档与运行使用同一个 `XXL_JOB_ADMIN_PLATFORM`。Kafka 的实际 `log.dirs` 固定为 `/var/lib/kafka/data`。RocketMQ 管理脚本和 XXL-JOB 初始化 SQL 仍只读挂载，它们是配置输入，不保存测试数据。

重建容器后，数据库通过镜像初始化和当前 Flyway 完整迁移链重新创建；管理员按显式本地初始化凭据激活，MinIO 桶在首次上传时由文件存储适配器按需创建。测试定义、文件、会话和消息需要重新创建。

NameServer 的 KV 与动态配置默认写入 `user.home/namesrv`，与 Broker 的消息 store 分开存储，路径依据 [RocketMQ 5.3.2 NamesrvConfig](https://github.com/apache/rocketmq/blob/rocketmq-all-5.3.2/common/src/main/java/org/apache/rocketmq/common/namesrv/NamesrvConfig.java)。

切换到容器内存储时先移除本项目旧组件容器，避免 Compose 重建继承原卷关联，再删除仅属于该项目且没有其他使用者的旧命名/匿名数据卷。禁止全局 `volume prune` 或操作其他工程资源。旧数据与当前基线不匹配时重建本地数据库容器，不通过 Flyway repair、baseline 或忽略校验保留旧结构。容器内存储不定义生产存储；外部数据库、Redis、对象存储和 MQ 由部署环境维护持久化与恢复。

本地脚本按 `ADMIN_WEB_PORT` 为已注册的 `platform-admin-web` 客户端添加精确 `127.0.0.1` 与 `localhost` Origin。`AUTH_CLIENT_ADDITIONAL_ALLOWED_ORIGINS` 使用 `client-code=origin,origin;other-client=origin`，显式空值表示不追加；它不会创建 App/client，不会清空注册客户端的 allowlist。切换 Origin 仍须使用当前 App/client 注册契约。Flyway 不再默认忽略 missing migration。

Kafka 使用 INTERNAL listener（容器 `kafka:9092`）处理 broker 和健康检查，EXTERNAL listener（容器9094，宿主机KAFKA_PORT）返回 `KAFKA_HOST:KAFKA_PORT`，两端覆盖一致。RocketMQ 默认 `ROCKETMQ_HOST=127.0.0.1`，启动时生成 brokerIP1 和 listenPort，Broker/VIP 的容器端口与发布端口一致；自定义 `ROCKETMQ_BROKER_PORT` 时必须同步设置 `ROCKETMQ_BROKER_FAST_PORT=主端口-2`，否则在创建依赖前拒绝。该限制来自 [RocketMQ 5.3.2 BrokerController](https://github.com/apache/rocketmq/blob/rocketmq-all-5.3.2/broker/src/main/java/org/apache/rocketmq/broker/BrokerController.java)。Kafka 内外 listener 配置遵循 [Kafka 3.9 broker 参数](https://kafka.apache.org/39/generated/kafka_config.html)。可选 Broker 配置回归只渲染 Compose 并执行本地 stub launcher，不代表实际 Broker 集成验收。

RocketMQ 本地镜像 JVM 默认较大，启动工具与 Compose 显式设置 `ROCKETMQ_BROKER_JAVA_OPTS="-Xms256m -Xmx512m -Xmn128m -XX:MaxDirectMemorySize=256m"`、`ROCKETMQ_NAMESRV_JAVA_OPTS="-Xms64m -Xmx128m -Xmn32m"`，通过镜像支持的末尾 `JAVA_OPT_EXT` 覆盖。young/direct memory 一同受限，避免只缩小堆而继承大容量 young/direct 设置。它们是开发验证预算，可按负载明确覆盖，不代表生产容量设计。

官方镜像的 `tools.sh` 固定1GiB堆且不读取 `JAVA_OPT_EXT`，因此 namesrv/broker 健康检查与脚本 ready 使用只读挂载的 `scripts/lib/rocketmq-admin.sh`。该工具运行原来的 `MQAdminStartup` 与工具 logback 配置，并独立使用 `ROCKETMQ_TOOLS_JAVA_OPTS="-Xms32m -Xmx64m"`，不会继承 broker 的 `JAVA_OPT_EXT`。手工本地管理命令也应使用 `docker exec saasforge-rocketmq-broker sh /opt/saasforge/rocketmq-admin.sh <command> <args>`；直接调用镜像的 mqadmin 仍使用其原始大堆。限制是 JVM heap/direct 设置，未据此宣称容器总 RSS 或生产性能有固定上限。

RocketMQ 健康检查与脚本 wait 使用 helper 的 `--check-ready` 模式：NameServer 使用 `getNamesrvConfig -n localhost:9876`，必须返回其实际 `listenPort=9876` 与 `bindAddress=0.0.0.0` 配置；该查询直接访问 NameServer，避免 clusterList 进一步访问 Broker 公布的宿主机 loopback 地址，`brokerStatus` 必须返回真实 `bootTimestamp`、`brokerVersionDesc` 和 `brokerActive=true`。两者都拒绝异常输出，因为 MQAdminStartup 可在打印 SubCommandException 后仍退出0；非零 JVM 退出码原样传递。健康检查保留完整输出，wait 超时打印最后一次失败诊断。普通手工命令仍直接传递原输出和退出码，其 exit0 不单独表示就绪。两处 Docker health 使用 timeout20s、interval30s、start_period60s、retries6：真实成功探针约需8秒，20秒允许正常SDK启动/退出完成，60秒启动宽限之后仍按有限失败次数判断unhealthy。结果格式对应 [5.3.2 GetNamesrvConfigCommand](https://github.com/apache/rocketmq/blob/rocketmq-all-5.3.2/tools/src/main/java/org/apache/rocketmq/tools/command/namesrv/GetNamesrvConfigCommand.java) 与 [BrokerStatusSubCommand](https://github.com/apache/rocketmq/blob/rocketmq-all-5.3.2/tools/src/main/java/org/apache/rocketmq/tools/command/broker/BrokerStatusSubCommand.java)。

## 环境用途

| 环境 | 文件 | 用途 | 默认特征 |
|---|---|---|---|
| `local` | `config/env/.env.local` | 日常开发和人工联调 | `19080` / `15173`、本地 PostgreSQL/Redis/MinIO、详细业务日志 |
| `test` | `config/env/.env.test` | 集成测试和隔离验证 | 独立端口、独立数据库和容器名、邮件默认关闭 |
| `prod` | `config/env/.env.prod` | 生产部署参数参考 | 外部数据库/Redis/对象存储、Swagger 默认关闭、必须替换全部 `CHANGE_ME` |

生产环境优先使用部署平台 Secret、Kubernetes Secret 或密钥管理服务注入敏感变量。`.env.prod` 适合受控单机部署，不应上传到共享目录或提交 Git。

`scripts/local-test-service.sh` 的 `start`、`run` 和 `deps` 命令会管理 Docker 本地依赖，默认只用于 `local` 和 `test`。生产部署应由部署平台加载 `.env.prod` 或等价 Secret，不要直接用本地测试脚本拉起生产基础设施。

## 选择与覆盖规则

选择环境有两种方式：

```bash
scripts/local-test-service.sh --env test start
APP_ENV=test scripts/local-test-service.sh start
```

使用自定义文件：

```bash
APP_ENV=test \
APP_ENV_FILE=/secure/path/saasforge-test.env \
scripts/local-test-service.sh start
```

配置优先级从高到低：

1. 启动命令前显式传入的环境变量。
2. 选中环境的 `.env.<environment>` 文件。
3. 启动工具的本地默认值；后端直接启动时使用 `application.yml` 中的默认值。

例如临时覆盖端口但保留文件中的其他配置：

```bash
SERVER_PORT=19180 scripts/local-test-service.sh --env local restart
```

环境文件格式要求：

```text
KEY=value
KEY_WITH_SPACES="quoted value"
# comment
```

- 每行只声明一个变量。
- 支持空行、`#` 注释和可选的 `export` 前缀。
- 不执行命令替换、变量展开或任意 Shell 代码。
- 包含空格的值必须使用单引号或双引号。

## 日志文件输出

后端使用 Spring Boot 默认的 SLF4J + Logback。`saasforge-app` 通过
`logback-spring.xml` 同时输出控制台日志和滚动文件日志，默认文件为
`logs/saasforge-app.log`。

| 变量 | 说明 | 本地默认值 |
|---|---|---|
| `LOG_LEVEL_ROOT` | 根日志级别 | `INFO` |
| `LOG_LEVEL_SAASFORGE` | `io.saasforge` 包日志级别 | `DEBUG` |
| `LOG_LEVEL_MYBATIS` | MyBatis 日志级别 | `WARN` |
| `LOG_FILE` | 应用日志文件路径 | `logs/saasforge-app.log` |
| `LOG_FILE_MAX_SIZE` | 单个滚动日志文件最大大小 | `100MB` |
| `LOG_FILE_MAX_HISTORY` | 按天保留的滚动日志历史数量 | `30` |
| `LOG_FILE_TOTAL_SIZE_CAP` | 滚动日志总大小上限 | `3GB` |

## 服务可观测性

OTel Collector、Prometheus、Grafana、日志平台等基础设施由部署环境提供，后端服务侧只需要在启动时挂载 OpenTelemetry Java Agent，并注入 OTLP 上报参数。数据库仍只保存 `traceId` / `trace_id`，用于从业务记录跳转查询 OTel 链路；不要保存 `traceparent`、`tracestate` 或完整 OTel 上下文。

推荐变量：

```text
JAVA_TOOL_OPTIONS="-javaagent:/opt/otel/opentelemetry-javaagent.jar"
OTEL_SERVICE_NAME=saasforge-app
OTEL_EXPORTER_OTLP_ENDPOINT=http://otel-collector:4318
OTEL_EXPORTER_OTLP_PROTOCOL=http/protobuf
OTEL_PROPAGATORS=tracecontext,baggage
OTEL_RESOURCE_ATTRIBUTES=service.namespace=saasforge,deployment.environment=<env>
OTEL_TRACES_SAMPLER=parentbased_traceidratio
OTEL_TRACES_SAMPLER_ARG=<sampling-ratio>
```

`OTEL_EXPORTER_OTLP_ENDPOINT` 和采样率由现有 OTel 基础设施或部署平台按环境下发；本地可临时设为测试 Collector 地址，生产不要把内网 Collector 地址硬编码进仓库。服务已经暴露 `/actuator/health`、`/actuator/info` 和 `/actuator/prometheus`，采集入口应只允许内网或采集器访问，不纳入业务 API 前缀 `/api/v1/**`。

日志会输出当前 `traceId` 和 `spanId`。metrics tag 只能使用低基数字段，例如模块类型、通道、broker、状态和结果；禁止使用 `traceId`、`tenantId`、`userId`、业务 ID、文件名、手机号、证件号、SQL 或外部响应原文。

## 核心变量

### 外部目录与 SSO 接入

目录同步和扫码登录均由部署方注入配置，仓库不包含默认域名、IP、租户、应用 ID 或企业命名空间。

| 变量 | 用途 |
|---|---|
| `DINGTALK_SYNC_URL` | 外部目录服务的完整同步接口 URL |
| `DINGTALK_SYNC_KEY` | 目录请求签名使用的 Base64 PKCS#8 RSA 私钥 |
| `DINGTALK_ENTERPRISE_NAMESPACE` | 外部目录的稳定命名空间，部署方必须按实际目录设置 |
| `DINGTALK_LOGIN_URL` | 外部身份供应商提供的扫码登录页链接 |

```dotenv
DINGTALK_SYNC_URL=https://directory.example.com/api/users
DINGTALK_SYNC_KEY=<Base64 PKCS#8 私钥>
DINGTALK_ENTERPRISE_NAMESPACE=<部署方目录命名空间>
DINGTALK_LOGIN_URL=https://identity.example.com/login
```

同步 URL 和签名密钥必须成对配置，命名空间在启用同步时必须明确提供。扫码登录只使用部署方的登录页 URL。全部留空时保留原生登录且不注册目录来源。服务拒绝使用请求 Host、Forwarded Header 或客户端 returnUrl 推断回调地址，目录凭据只在服务端使用。

目录来源代码固定为 `employees`，客户端和 App 必须来自持久化注册记录。应用不会创建 App、租户、成员或角色，也不会把 URL 变化当作身份坐标变化。外部身份映射、登录尝试和会话均继续执行现有授权与版本校验。

### 应用与数据库

| 变量 | 说明 | 本地默认值 |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | Spring 环境标识 | 与 `APP_ENV` 相同 |
| `SPRING_MAIN_KEEP_ALIVE` | Spring 主线程保活；虚拟线程或后台任务联调时可保持进程 | `true` |
| `SPRING_THREADS_VIRTUAL_ENABLED` | Spring 虚拟线程开关 | `false` |
| `SPRING_SHUTDOWN_TIMEOUT` | 优雅停机阶段超时 | `30s` |
| `SERVER_PORT` | 后端 HTTP 端口 | `19080` |
| `ADMIN_WEB_PORT` | Vite HTTP 端口；冲突直接失败 | `15173` |
| `ADMIN_WEB_HOST` | Vite 监听地址 | `127.0.0.1` |
| `ADMIN_WEB_BACKEND_URL` | 可选的完整 HTTP(S) 代理地址；否则由 SERVER_PORT 生成 | `http://127.0.0.1:19080` |
| `WEB_TIME_ZONE` | Web 层日期时间展示时区 | `Asia/Shanghai` |
| `WEB_DATETIME_FORMAT` | Web 层日期时间格式 | `yyyy-MM-dd HH:mm:ss` |
| `DB_URL` | 完整 JDBC URL；设置后优先于主机、端口和库名组合 | 未设置 |
| `DB_HOST` | PostgreSQL 主机 | `localhost` |
| `DB_PORT` | PostgreSQL 端口 | `15432` |
| `DB_NAME` | 数据库名 | `saasforge` |
| `DB_USERNAME` | 数据库用户 | `saasforge` |
| `DB_PASSWORD` | 本地示例数据库密码，必须显式替换 | `CHANGE_ME_LOCAL_DB_PASSWORD` |
| `DB_POOL_MIN_IDLE` | Hikari 最小空闲连接 | `2` |
| `DB_POOL_MAX_SIZE` | Hikari 最大连接数 | `20` |
| `DB_CONNECTION_TIMEOUT` | Hikari 获取连接超时，毫秒 | `30000` |
| `DB_IDLE_TIMEOUT` | Hikari 空闲连接回收时间，毫秒 | `600000` |
| `DB_MAX_LIFETIME` | Hikari 连接最大生命周期，毫秒 | `1800000` |
| `FLYWAY_ENABLED` | 是否在应用启动时执行迁移 | `true` |
| `SPRING_CONFIG_IMPORT` | Spring Boot Config Data 外部配置源；Apollo 启用时可声明 namespace，关闭时其中的 `apollo://` 会被剥离 | 空 |

Flyway 迁移采用项目基线策略，启动校验开启，自动 baseline 和乱序迁移关闭。

本地和测试模板中的 PostgreSQL、RabbitMQ、MinIO 与 XXL-JOB 数据库密码都使用 `CHANGE_ME_*` 占位符。启动本地依赖前必须在选中的环境文件或进程环境中提供实际值，仓库不再提供可直接使用的默认密码。

### Apollo 配置中心

Apollo 默认关闭，本地开发、自动化测试和普通部署不依赖 Apollo 服务。

**主开关是 `APOLLO_ENABLED`。** 启动早期的 `ApolloConfigImportEnvironmentPostProcessor` 会在 Spring Boot Config Data 处理 `spring.config.import` 之前：

- `enabled=false`：剥离所有 Apollo 相关项（`apollo://` / `optional:apollo://`，以及裸 namespace 名），即使 `SPRING_CONFIG_IMPORT` 里写了也不会加载。
- `enabled=true`：把裸 namespace（如 `application,econtract`）自动补成 `apollo://...`；若仍无 Apollo 项，再默认补 `apollo://application`。已写 `apollo://` 的项保持不变。

| 变量 | 对应属性 | 说明 | 默认值 |
|---|---|---|---|
| `APOLLO_ENABLED` | `saasforge.apollo.enabled` | **唯一加载开关**；`false` 时不加载 Apollo | `false` |
| `APOLLO_APP_ID` | `app.id` | Apollo App ID，首期使用 `saasforge` | `saasforge` |
| `APOLLO_ENV` | `env` | Apollo 环境标识，例如 `DEV`、`FAT`、`UAT`、`PRO` | `DEV` |
| `APOLLO_META` | `apollo.meta` | Apollo Config Service 地址；启用时必填 | 空 |
| `APOLLO_CLUSTER` | `apollo.cluster` | Apollo 集群名 | `default` |
| `SPRING_CONFIG_IMPORT` | `spring.config.import` | 启用时可选；可写裸 namespace 或 `apollo://`。为空则默认 `application`；关闭时 Apollo 相关项会被剥离 | 空 |

生产启用示例：

```bash
APOLLO_ENABLED=true
APOLLO_APP_ID=saasforge
APOLLO_ENV=PRO
APOLLO_META=http://apollo-config:8080
# SPRING_CONFIG_IMPORT 可省略；需要多 namespace 时可直接写：
# SPRING_CONFIG_IMPORT=application,saasforge.common
```

首期使用 Spring Boot Config Data 接入，不使用旧的 `apollo.bootstrap.*` 配置。多 namespace 可写裸名称（启动时自动加 `apollo://`），也可显式写 `apollo://`；Apollo Config Data 的导入顺序和旧 `apollo.bootstrap.namespaces` 相反，迁移旧配置时要先确认覆盖顺序。

### 认证与验证

| 变量 | 说明 | 本地默认值 |
|---|---|---|
| `AUTH_TOKEN_SECRET` | Token 签名密钥，敏感 | 仅本地开发值 |
| `AUTH_TOKEN_TTL` | Token 有效期 | `2h` |
| `AUTH_OTP_LOGIN_SECRET` | OTP 登录尝试签名密钥，启用该方式时至少提供 32 个 UTF-8 字节 | 未设置时关闭 OTP 登录 |
| `AUTH_SESSION_REFRESH_TOKEN_PEPPER` | Refresh Token 哈希 pepper。正式部署提供稳定 Secret | 模块开发值 |
| `AUTH_CLIENT_ADDITIONAL_ALLOWED_ORIGINS` | 可选浏览器 Origin allowlist；格式 `clientCode=origin1,origin2;clientCode=origin` | 空 |
| `SECURITY_API_KEY_PEPPER` | API Key 哈希 pepper，敏感 | 仅本地开发值 |
| `VERIFICATION_GRANT_SECRET` | Grant 哈希密钥，敏感 | 空 |
| `VERIFICATION_CODE_SECRET` | 验证码哈希密钥，敏感 | 空 |

认证入口必须发送已注册 clientCode，由服务端解析 App/客户端类型；缺少或不匹配拒绝。普通已登录请求不接受 App/Tenant 覆盖值。初始化管理 App 为 `platform`（Platform Console），客户端为 `platform-admin-web`；新 App 注册自己的 client。

前端 `VITE_AUTH_CLIENT_CODE` 选择已注册的登录入口，当前管理宿主默认 `platform-admin-web`。独立平台控制台优先使用 `VITE_PLATFORM_CONSOLE_AUTH_CLIENT_CODE`，其次使用 `VITE_AUTH_CLIENT_CODE`，都未配置时使用同一注册管理客户端。服务端始终查询真实注册记录，不按默认客户端补齐缺失上下文。

初始 `admin` 账号属于内置 ADMIN 租户，保持禁用且没有可用密码。首次部署显式提供 `PLATFORM_ADMIN_BOOTSTRAP_ENABLED=true`、`PLATFORM_ADMIN_BOOTSTRAP_USERNAME=admin`、`PLATFORM_ADMIN_BOOTSTRAP_PASSWORD`（至少 16 字符）和 `PLATFORM_ADMIN_BOOTSTRAP_EXECUTION_ID` 后启动，初始化在同一事务内激活账号并保存真实 SYSTEM 维护主体与 bootstrap 执行引用；当前不追加中央 PLATFORM 摘要，后续接入见[按需设计](../foundation/audit/integration-design.md)。已初始化账号不能通过该入口重置；完成后关闭 bootstrap 并移除密码配置。账号激活与 AppClient 注册独立，登录入口仍受注册状态、允许来源及租户 App 启用关系校验。

Origin allowlist 可来自 sys_app_client 或服务端配置；启用后校验 Origin/Referer，不能以来源推断 App。例如：

```text
AUTH_CLIENT_ADDITIONAL_ALLOWED_ORIGINS="app-a-web=https://app-a.example.com;app-b-web=https://app-b.example.com"
```

通用验证用途、短信模板、收件人和限流策略由已注册配置/端口提供。本脚手架不包含客户微信认证、行业公开目录、企业查询或行业入驻入口，不能通过遗留环境变量启用已经剥离的模块。

### 支付通道

支付是通用能力。业务应收、客户归属和最终业务状态由调用方应用服务维护；支付通道不开启隐含业务认证。

| 变量 | 说明 | 默认值 |
|---|---|---|
| `PAYMENT_MANUAL_ENABLED` | 手工转账通道开关 | `false` |
| `PAYMENT_MANUAL_TRANSFER_INSTRUCTIONS` | 转账说明，可能含敏感收款配置 | 空 |
| `PAYMENT_WECHAT_ENABLED` | 微信 JSAPI 通道开关 | `false` |
| `PAYMENT_WECHAT_APP_ID` | 支付 Provider 的微信 AppID，不是业务 App | 空 |
| `PAYMENT_WECHAT_MERCHANT_ID` | 商户号 | 空 |
| `PAYMENT_WECHAT_MERCHANT_CERTIFICATE_SERIAL_NO` | 商户 API 证书序列号 | 空 |
| `PAYMENT_WECHAT_MERCHANT_PRIVATE_KEY_PATH` | 受控部署私钥路径 | 空 |
| `PAYMENT_WECHAT_API_V3_KEY` | API v3 密钥，敏感 | 空 |
| `PAYMENT_WECHAT_PUBLIC_KEY_ID` | 平台公钥 ID | 空 |
| `PAYMENT_WECHAT_PUBLIC_KEY_PATH` | 平台公钥路径 | 空 |
| `PAYMENT_WECHAT_NOTIFY_URL` | 无 query/fragment 的 HTTPS 回调地址 | 空 |
| `SPRINGDOC_API_DOCS_ENABLED` | OpenAPI JSON 开关 | `true` |
| `SPRINGDOC_API_DOCS_PATH` | OpenAPI JSON 路径 | `/v3/api-docs` |
| `SPRINGDOC_SWAGGER_UI_ENABLED` | Swagger UI 开关 | `true` |
| `SPRINGDOC_SWAGGER_UI_PATH` | Swagger UI 路径 | `/swagger-ui.html` |

启用微信通道时按 PaymentProperties 验证所需值；真实 Provider、商户授权、验签回调和网络另行验收。生产替换 Token secret/API Key pepper，并按部署策略关闭 Swagger。

### 元数据发布的本机 HTTP 联调

向 `http://127.0.0.1:18081` 等本机目标推送时，在**源服务**的环境文件中配置：

```bash
METADATA_RELEASE_ALLOW_LOOPBACK_HTTP=true
```

应用将该变量显式映射到 Spring 属性 `saasforge.metadata-release.allow-loopback-http`。
`local-test-service.sh` 的前台 `run`、后台 `nohup` 和 `launchctl` 启动均支持此变量；
`launchctl` 会从脚本保存的运行配置恢复它。修改后执行 `scripts/local-test-service.sh --env local restart`。
命令行环境变量优先于 `.env` 文件；脚本不会改写 `SPRING_APPLICATION_JSON`。
如果已有 JSON 配置包含同一属性，仍遵循 Spring 的优先级，由 JSON 配置覆盖环境变量。

应用默认使用公共地址上的 HTTPS。该开关为本机受控测试允许回环 HTTP 或 HTTPS，DNS 结果必须全部为回环地址。跨环境发布目标使用当前 App 的通用凭据 keyring。

### BI 与数据交换

BI、Reporting 和 data-exchange 随基础能力装配。报表访问仍受注册及资源授权约束；报表和 BI 的查询使用由 data-exchange 治理的数据源。

| 变量 | 说明 | 本地默认值 |
|---|---|---|
| `REPORTING_CACHE_MAXIMUM_PLANS` | 报表编译计划本地 Caffeine 缓存最大条目数 | `1000` |
| `REPORTING_CACHE_EXPIRE_AFTER_ACCESS` | 报表编译计划本地缓存最后访问后过期时间 | `1h` |
| `REPORTING_CACHE_DISTRIBUTED_ENABLED` | 是否在存在 RedissonClient 时启用 Redis/Redisson 作为报表编译计划 L2 缓存 | `false` |
| `REPORTING_CACHE_DISTRIBUTED_TTL` | 报表编译计划 Redis/Redisson L2 缓存 TTL | `1h` |
| `BI_CACHE_TTL_SECONDS` | BI raw Dataset 缓存 TTL，允许 60–300 秒 | `180` |
| `BI_CACHE_MAXIMUM_BYTES` | BI raw Dataset 缓存总权重上限，最大 64MiB | `67108864` |
| `BI_CACHE_MAXIMUM_ENTRY_BYTES` | 单个 BI 缓存条目字节上限，最大 4MiB | `4194304` |
| `BI_CACHE_MAXIMUM_ENTRY_CELLS` | 单个 BI 缓存条目单元格上限 | `50000` |
| `BI_RESULT_MAXIMUM_ROWS` | BI 查询结果最大行数 | `10000` |
| `BI_RESULT_MAXIMUM_COLUMNS` | BI 查询结果最大列数 | `64` |
| `BI_RESULT_MAXIMUM_STRING_LENGTH` | BI 查询结果单字符串最大长度 | `4096` |
| `BI_RESULT_MAXIMUM_BYTES` | BI 查询结果最大规范化字节数 | `16777216` |
| `BI_DASHBOARD_MAXIMUM_WIDGETS` | Dashboard 发布/运行 Widget 数上限 | `50` |
| `BI_DASHBOARD_MAXIMUM_FILTERS` | Dashboard 筛选器上限 | `20` |
| `BI_DASHBOARD_MAXIMUM_UNIQUE_DATASETS` | Dashboard 唯一 Dataset 上限 | `20` |
| `BI_REQUEST_CONCURRENCY` | Dashboard Dataset 并发查询上限 | `4` |
| `BI_CSV_VALIDITY` | BI CSV 导出文件绑定有效期；首期最大 1 小时 | `1h` |

#### Exchange 外部数据库配置

在控制台登记外部数据源的连接地址、数据库类型和 TLS 模式，并绑定相同归属的用户名密码凭据。新外部数据源保存为 `MANAGED`。支持 PostgreSQL、MySQL 和 ClickHouse，具体连接和执行约束见[实现契约](../foundation/data-exchange/implementation-contract.md#外部数据库支持)。

`current` 只读取应用主库的连接配置。运行配置中应移除旧的 `saasforge.data-exchange.sources.current.*` 覆盖，将独立目标登记为托管外部数据源。连接修订保存引用、资源限额和目标校验摘要，执行时从主库配置读取用户名和密码。历史命名外部数据源通过受控库存文件离线采用，流程见[凭据升级](../security/credential-upgrade.md#外部-jdbc-配置修订)。

MySQL `VERIFY_FULL` 对应驱动 `VERIFY_IDENTITY`。ClickHouse `VERIFY_FULL` 使用 HTTPS 和完整证书校验，`DISABLE` 使用 HTTP，默认端口随 TLS 模式选择 8443 或 8123。私有 CA 由 JVM 信任库配置。

连接账号应只授权读取所需表/视图；MySQL 使用服务器只读事务与游标读取，ClickHouse 使用 readonly=1、allow_ddl=0 和每条语句的服务器预算。ClickHouse 账号的设置约束须允许客户端收紧执行与锁等待上限、使用超时抛错模式；若服务端禁止这些设置，请求会失败，不忽略不支持的设置。各类型的 SQL 子集、隔离方式和精确数值边界见[实现契约](../foundation/data-exchange/implementation-contract.md#外部数据库支持)。

例如，为已通过受控凭据流程创建的 ClickHouse 读取账号配置相应约束（账号及库名按目标环境替换）：

```sql
ALTER USER exchange_reader SETTINGS
    readonly = 1,
    allow_ddl = 0,
    max_execution_time = 30 CHANGEABLE_IN_READONLY,
    lock_acquire_timeout = 5 CHANGEABLE_IN_READONLY,
    timeout_overflow_mode = 'throw' CHANGEABLE_IN_READONLY,
    timeout_before_checking_execution_speed = 0 CHANGEABLE_IN_READONLY;
GRANT SELECT ON reporting.* TO exchange_reader;
```

### Redis 和文件存储

| 变量 | 说明 | 本地默认值 |
|---|---|---|
| `REDIS_ENABLED` | Redis 适配器开关 | `true` |
| `REDIS_ADDRESS` | Redis 地址 | `redis://127.0.0.1:16379` |
| `REDIS_PASSWORD` | Redis 密码，敏感 | 空 |
| `REDIS_DATABASE` | Redis DB | `0` |
| `REDIS_CONNECTION_POOL_SIZE` | Redis 连接池大小 | `64` |
| `REDIS_CONNECTION_MIN_IDLE_SIZE` | Redis 连接池最小空闲连接数 | `8` |
| `REDIS_TIMEOUT` | Redis 命令超时，毫秒 | `3000` |
| `REDIS_LAZY_INITIALIZATION` | Redis 客户端懒初始化开关 | `true` |
| `FILE_OBJECT_KEY_PREFIX` | 对象 Key 前缀模板，支持 `{tenantCode}` / `{yyyy}` / `{MM}` / `{dd}`（日期按 `Asia/Shanghai`） | `{tenantCode}/{yyyy}/{MM}/{dd}` |
| `FILE_PRESIGNED_UPLOAD_TTL` | 预签名上传 URL 有效期 | `15m` |
| `FILE_PRESIGNED_ACCESS_TTL` | 预签名访问 URL 有效期 | `5m` |
| `FILE_MAX_SIZE_BYTES` | 单个文件允许的最大字节数，预签名、直传和内部整包读取统一执行 | `52428800` |
| `SPRING_SERVLET_MULTIPART_MAX_FILE_SIZE` | Web multipart 单文件上限 | `50MB` |
| `SPRING_SERVLET_MULTIPART_MAX_REQUEST_SIZE` | Web multipart 整体请求上限 | `52MB` |
| `FILE_STORAGE_PROVIDER` | `minio` 或 `tencent-cos` | `minio` |
| `FILE_STORAGE_ENDPOINT` | 对象存储地址 | `http://127.0.0.1:19000` |
| `FILE_STORAGE_REGION` | 腾讯 COS 对象存储地域，不用于 MinIO 有界读取签名 | `ap-hongkong` |
| `FILE_STORAGE_MINIO_REGION` | MinIO bucket 的实际地域；有界读取（包括 INLINE 图片传输）必须配置，避免签名时进行无界的地域发现。本地 MinIO 填 `us-east-1`，其他部署按实际地域填写 | 空 |
| `FILE_STORAGE_BUCKET` | Bucket | `saasforge` |
| `FILE_STORAGE_ACCESS_KEY` | 对象存储 Access Key，敏感 | 本地 MinIO 账号 |
| `FILE_STORAGE_SECRET_KEY` | 对象存储 Secret Key，敏感 | 本地 MinIO 密码 |
| `FILE_STORAGE_PATH_STYLE_ACCESS` | S3/MinIO path-style 访问开关 | `true` |

对象存储的网络可达性由宿主机或容器环境保障，应用不提供 COS 专用代理参数或代理选择逻辑。HTTPS 与证书校验保持启用，禁止重定向与 SDK 错误重试的现有配置保持不变。COS SDK 的 `com.qcloud.cos.http.DefaultCosHttpClient` 在连接失败时会输出包含认证头的请求信息，因此应用仅关闭该精确 logger；框架文件存储错误摘要及其他错误日志继续保留。

COS 新对象的服务端写入显式设置 `private` 对象 ACL，避免继承桶的公共读权限。预签名 PUT 也将 `x-cos-acl: private` 纳入签名并随必需请求头返回；上传调用方必须原样传递返回的请求头，浏览器直传的桶 CORS 需允许 `x-cos-acl` 和 `Content-Type`。此行为不修改桶策略或既有对象；部署仍需核对实际授权策略和匿名访问结果。对象 ACL 及其设置方式见[腾讯云访问控制文档](https://cloud.tencent.cn/document/product/436/41912)。

### 异步任务

| 变量 | 说明 | 本地默认值 |
|---|---|---|
| `ASYNC_TASK_RETRY_DELAY` | 失败重试间隔 | `1m`；本地模板为 `10s` |
| `ASYNC_TASK_EXECUTOR_CORE_SIZE` | 线程池核心线程数 | `4` |
| `ASYNC_TASK_EXECUTOR_MAX_SIZE` | 线程池最大线程数 | `16` |
| `ASYNC_TASK_EXECUTOR_QUEUE_CAPACITY` | 任务队列容量 | `1000` |
| `ASYNC_TASK_EXECUTOR_THREAD_NAME_PREFIX` | 异步任务线程名前缀 | `saasforge-async-task-` |
| `ASYNC_TASK_WRITEBACK_TOKEN_ACTIVE_KEY_ID` | 当前 async-job 写回 Token key id；异步远程函数写回时必填 | 空 |
| `ASYNC_TASK_WRITEBACK_TOKEN_TTL` | 写回 Token 有效期 | `2h` |
| `ASYNC_TASK_WRITEBACK_TOKEN_CLOCK_SKEW` | 写回 Token 校验时钟偏差 | `30s` |

通知投递任务当前默认使用 `THREAD` 模式，事务提交后进入上述线程池。

### 统一 MQ

运行时连接、目标和订阅均持久化；同一 App 可以同时使用多套 Kafka、RocketMQ、RabbitMQ。完整 API、认证、目标选择、部署分工和本地登记示例见[多集群配置指南](../foundation/messaging/persistent-clusters.md)。旧单套 `SPRING_KAFKA_*`、`SPRING_RABBITMQ_*`、`MESSAGING_*_BROKER/TOPIC/GROUP` 和全局 publish-mode 不再作为运行来源，也不自动导入数据库。

| 变量 | 用途 | 默认 |
| --- | --- | --- |
| `MESSAGING_ENABLED` | 统一 MQ 执行角色；管理能力不依赖此开关 | `false` |
| `MESSAGING_OUTBOX_ENABLED` | 本节点 Outbox 扫描角色；至少一个发布节点需打开 | `false` |
| `MESSAGING_CONSUMER_ENABLED` | 本进程是否建立分配给自己的订阅句柄 | `false` |
| `MESSAGING_CONSUMER_WORKER_GROUP` | 可选。消费节点使用的执行组，与订阅 `workerGroup` 一致 | `default` |
| `MESSAGING_CONSUMER_PROCESSING_LEASE` | 消费处理租约 | `5m` |
| `MESSAGING_OUTBOX_SCAN_INTERVAL` / `BATCH_SIZE` | 扫描周期和批量 | `5s` / `100` |
| `MESSAGING_OUTBOX_MAX_ATTEMPTS` / `RETRY_DELAY` / `SENDING_LEASE` | 重试和发送租约 | `10` / `30s` / `5m` |
| `SAASFORGE_MESSAGING_LEGACY_CREDENTIAL_KEY_FILE` | 独立凭据采用命令的历史 MQ 密钥文件绝对路径 | 空 |

普通 Java 进程和脚本共用 `MESSAGING_*`。脚本中 `MESSAGING_OUTBOX_ENABLED` 未设时跟随 `MESSAGING_ENABLED`。启用 MQ 时，`MQ_BROKER` 选择本地 Docker 组件，默认 `rabbitmq`，也可选 `kafka`、`rocketmq` 或 `none`。使用已部署的外部 Broker 时设为 `none`。运行路由、连接和订阅在数据库登记。Kafka、RocketMQ、RabbitMQ 的认证材料由通用凭据绑定提供。旧密文的离线采用从上表的历史密钥文件读取版本及材料。

生产者可以关闭消费角色。消费节点和新建订阅默认使用 `default` 执行组。节点标识使用主机名和进程 ID，主机名无法取得时使用进程 ID，每次启动另生成 boot UUID。生产者与消费者共享数据库和通用凭据密钥。管理端空配置可启动且不会连接默认 Broker；通知由持久化发送目标决定：指定目标或有可用 APP 默认时走 MQ；两者未配置走 THREAD；目标失效或读取失败报错。显式 MQ 调用仍必须解析有效目标，不回退 GLOBAL 或 THREAD。旧 `NOTIFICATION_DELIVERY_TRIGGER_MODE` 已移除，不参与判定。配置更改通过修订/激活生效，旧任务及 Outbox 保持原精确引用。

### 定时任务 XXL-JOB

XXL-JOB 适配默认关闭。启用后，SaaSForge 仍是运行计划事实源；后台保存、启停和重试同步会同步 XXL-JOB Admin，执行器回调只接受 `scheduleId` 并重新读取 SaaSForge 运行计划。

本地联调可直接让启动脚本拉起 XXL-JOB 3.4.2：

```bash
XXL_JOB_ENABLED=true scripts/local-test-service.sh start
```

脚本会额外启动 `xxl-job-mysql` 和 `xxl-job-admin`，默认 Admin 地址为 `http://localhost:28080`，登录页为 `http://localhost:28080/auth/login`，并预置本地平台执行器组 `id=3`。XXL-JOB Admin context path 是 `/`。启用前必须设置 `XXL_JOB_MYSQL_ROOT_PASSWORD`、`XXL_JOB_DB_PASSWORD` 和 `SCHEDULED_TASK_XXL_JOB_ADMIN_PASSWORD`，并把初始化 SQL 中的 `CHANGE_ME_LOCAL_XXL_JOB_ADMIN_PASSWORD_SHA256` 替换为对应 SHA-256 摘要。

本地 Docker 启动开关和端口：

| 变量 | 说明 | 本地默认值 |
|---|---|---|
| `XXL_JOB_ENABLED` | `scripts/local-test-service.sh` 是否启动 XXL-JOB MySQL/Admin，并派生后端 XXL-JOB 配置 | `false` |
| `XXL_JOB_MYSQL_PORT` | XXL-JOB MySQL 暴露到宿主机的端口 | `23306` |
| `XXL_JOB_ADMIN_PORT` | XXL-JOB Admin 暴露到宿主机的端口 | `28080` |

本地 Admin 初始化预置执行器组 ID 为 `3`，组的 appname 为 `saasforge-scheduled-task`。脚本开启 `XXL_JOB_ENABLED` 时默认启用后端适配器，派生 Admin 地址、登录配置、执行器端口和注册地址。覆盖执行器 appname 时需同步修改实际 Admin 执行器组。连接外部 Admin 时保持 `XXL_JOB_ENABLED=false`，显式设置下列后端配置。

| 变量 | 对应属性 | 说明 | 默认值 |
|---|---|---|---|
| `SCHEDULED_TASK_DEFAULT_SCHEDULER_TYPE` | `saasforge.scheduled-task.default-scheduler-type` | 未显式指定调度器类型时使用的 scheduled-task 默认调度器，可选 `SPRING`、`XXL_JOB`、`ELASTIC_JOB` | `SPRING` |
| `SCHEDULED_TASK_XXL_JOB_ENABLED` | `saasforge.scheduled-task.xxl-job.enabled` | 是否启用 XXL-JOB executor 和 Admin 同步 | `false` |
| `SCHEDULED_TASK_XXL_JOB_ADMIN_ADDRESSES` | `saasforge.scheduled-task.xxl-job.admin.addresses` | XXL-JOB Admin 基地址；启用时必填；XXL-JOB 3.4.2 使用根地址，例如 `http://localhost:28080` | 空 |
| `SCHEDULED_TASK_XXL_JOB_ADMIN_USERNAME` | `saasforge.scheduled-task.xxl-job.admin.username` | XXL-JOB Admin 登录用户名，敏感 | 空 |
| `SCHEDULED_TASK_XXL_JOB_ADMIN_PASSWORD` | `saasforge.scheduled-task.xxl-job.admin.password` | XXL-JOB Admin 登录密码，敏感 | 空 |
| `SCHEDULED_TASK_XXL_JOB_ADMIN_TIMEOUT` | `saasforge.scheduled-task.xxl-job.admin.timeout` | Admin HTTP 请求超时 | `3s` |
| `SCHEDULED_TASK_XXL_JOB_ADMIN_JOB_GROUP_ID` | `saasforge.scheduled-task.xxl-job.admin.job-group-id` | 同步任务使用的 XXL-JOB 执行器组 ID；启用时必填 | 空 |
| `SCHEDULED_TASK_XXL_JOB_ADMIN_AUTHOR` | `saasforge.scheduled-task.xxl-job.admin.author` | 同步到 XXL-JOB Admin 的 author | `saasforge` |
| `SCHEDULED_TASK_XXL_JOB_EXECUTOR_APPNAME` | `saasforge.scheduled-task.xxl-job.executor.appname` | XXL-JOB 执行器 appname；启用时必填 | `saasforge-scheduled-task` |
| `SCHEDULED_TASK_XXL_JOB_EXECUTOR_ADDRESS` | `saasforge.scheduled-task.xxl-job.executor.address` | XXL-JOB 执行器注册地址；本地容器联调由执行器端口派生为 `http://host.docker.internal:<端口>` | 空 |
| `SCHEDULED_TASK_XXL_JOB_EXECUTOR_IP` | `saasforge.scheduled-task.xxl-job.executor.ip` | XXL-JOB 执行器 IP；为空时自动探测 | 空 |
| `SCHEDULED_TASK_XXL_JOB_EXECUTOR_PORT` | `saasforge.scheduled-task.xxl-job.executor.port` | XXL-JOB 执行器端口 | JAR `9999`，本地脚本 `29999` |
| `SCHEDULED_TASK_XXL_JOB_EXECUTOR_ACCESS_TOKEN` | `saasforge.scheduled-task.xxl-job.executor.access-token` | XXL-JOB executor access token，敏感。本地 Compose Admin 与 JVM 使用同一个变量 | 空 |
| `SCHEDULED_TASK_XXL_JOB_EXECUTOR_LOG_PATH` | `saasforge.scheduled-task.xxl-job.executor.log-path` | XXL-JOB 执行日志目录 | `/tmp/saasforge/xxl-job` |
| `SCHEDULED_TASK_XXL_JOB_EXECUTOR_LOG_RETENTION_DAYS` | `saasforge.scheduled-task.xxl-job.executor.log-retention-days` | XXL-JOB 执行日志保留天数 | `30` |
| `SCHEDULED_TASK_XXL_JOB_EXECUTOR_HANDLER_NAME` | `saasforge.scheduled-task.xxl-job.executor.handler-name` | 固定 handler 名称；自定义值会被拒绝，以匹配编译期 `@XxlJob` 注册 | `saasforgeScheduledTaskHandler` |

### 网易企业邮箱

| 变量 | 说明 | 默认值 |
|---|---|---|
| `NOTIFICATION_EMAIL_ENABLED` | 邮件渠道开关 | `false` |
| `NOTIFICATION_EMAIL_PROVIDER_CODE` | 邮件渠道供应商代码 | `netease-enterprise-smtp` |
| `NOTIFICATION_EMAIL_HOST` | 网易企业邮箱杭州 SMTP 服务器 | `smtphz.qiye.163.com` |
| `NOTIFICATION_EMAIL_PORT` | SSL SMTP 端口 | `994` |
| `NOTIFICATION_EMAIL_OWNER_SCOPE` | SMTP 连接归属，`GLOBAL` 或 `APP` | `GLOBAL` |
| `NOTIFICATION_EMAIL_OWNER_APP_ID` | `APP` 连接的注册 App ID | 空 |
| `NOTIFICATION_EMAIL_CONNECTION_ID` | 连接稳定 ID | `2026110917000001` |
| `NOTIFICATION_EMAIL_CONNECTION_REVISION` | 连接安全修订 | `1` |
| `NOTIFICATION_EMAIL_FROM_ADDRESS` | From 邮箱 | `notification@saasforge.example` |
| `NOTIFICATION_EMAIL_FROM_NAME` | 发件人名称 | `SaaSForge` |
| `NOTIFICATION_EMAIL_TO_ADDRESS` | 受控测试收件人 | `notification@example.invalid` |
| `NOTIFICATION_EMAIL_SSL_ENABLED` | SSL 开关 | `true` |
| `NOTIFICATION_EMAIL_START_TLS_ENABLED` | STARTTLS 开关 | `false` |
| `NOTIFICATION_EMAIL_AUTH_ENABLED` | SMTP AUTH 开关 | `true` |
| `NOTIFICATION_EMAIL_HTML_ENABLED` | HTML 邮件开关 | `true` |
| `NOTIFICATION_EMAIL_CONNECTION_TIMEOUT` | 连接超时 | `10s` |
| `NOTIFICATION_EMAIL_READ_TIMEOUT` | 读取超时 | `10s` |
| `NOTIFICATION_EMAIL_WRITE_TIMEOUT` | 写入超时 | `10s` |

已有 SMTP 配置可按 [SMTP 离线采用](../security/credential-upgrade.md#smtp-认证)导入。新部署可直接在「消息通知 → 邮件设置」选择同归属的用户名密码凭据。SMTP 登录材料保存在通用凭据。认证连接使用系统信任链校验服务器身份，隐式 TLS 和 STARTTLS 二选一。明文认证仅允许受控回环地址。无认证转发继续使用 `NOTIFICATION_EMAIL_AUTH_ENABLED=false`。

真实 SMTP 测试使用单独获准的供应商测试配置。仅为测试进程加载 `NOTIFICATION_EMAIL_USERNAME` 和 `NOTIFICATION_EMAIL_PASSWORD` 后运行受条件保护的测试。

```bash
set -a
source config/env/.env.local
set +a
NOTIFICATION_EMAIL_LIVE_TEST=true \
JAVA_HOME=$(/usr/libexec/java_home -v 21) \
mvn -f backend/pom.xml -pl saasforge-modules/notification -am \
  -Dtest=NeteaseEnterpriseEmailLiveTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

测试和应用日志不得输出邮箱密码、授权码或完整外部供应商响应。

### 阿里云包装 SMS

阿里云包装 SMS 适配器默认关闭，用于部署方提供的短信包装接口和国际短信接口。真实 token、签名、Sender、模板参数和完整手机号都不得写入 `.env.*.example`、日志、投递表或异步任务 payload。

| 变量 | 说明 | 默认值 |
|---|---|---|
| `NOTIFICATION_SMS_ALIYUN_WRAPPER_ENABLED` | 国内包装短信真实端口开关 | `false` |
| `NOTIFICATION_SMS_ALIYUN_WRAPPER_PROVIDER_CODE` | 国内包装短信供应商代码 | `aliyun-wrapper-sms` |
| `NOTIFICATION_SMS_ALIYUN_WRAPPER_ENDPOINT` | 国内包装短信接口地址；启用时必填 | 空 |
| `NOTIFICATION_SMS_ALIYUN_WRAPPER_API_CODE` | 国内包装短信 API code | `959` |
| `NOTIFICATION_SMS_ALIYUN_WRAPPER_RESOURCE_ID` | 国内包装短信凭据绑定使用的注册资源 ID | `2026110919000001` |
| `NOTIFICATION_SMS_ALIYUN_WRAPPER_POLICY_REVISION` | 国内包装短信认证策略修订 | `1` |
| `NOTIFICATION_SMS_ALIYUN_WRAPPER_OWNER_SCOPE` | 国内包装短信材料归属，`APP` 或 `GLOBAL` | `GLOBAL` |
| `NOTIFICATION_SMS_ALIYUN_WRAPPER_OWNER_APP_ID` | 国内包装短信 APP 归属时的显式注册 App ID | 空 |
| `NOTIFICATION_SMS_ALIYUN_WRAPPER_REQUEST_TIMEOUT` | 国内包装短信请求超时 | `10s` |
| `NOTIFICATION_SMS_ALIYUN_WRAPPER_GLOBAL_ENABLED` | 国际包装短信真实端口开关 | `false` |
| `NOTIFICATION_SMS_ALIYUN_WRAPPER_GLOBAL_PROVIDER_CODE` | 国际包装短信供应商代码 | `aliyun-global-sms` |
| `NOTIFICATION_SMS_ALIYUN_WRAPPER_GLOBAL_ENDPOINT` | 国际包装短信接口地址；启用时必填 | 空 |
| `NOTIFICATION_SMS_ALIYUN_WRAPPER_GLOBAL_API_CODE` | 国际包装短信 API code | `960` |
| `NOTIFICATION_SMS_ALIYUN_WRAPPER_GLOBAL_RESOURCE_ID` | 国际包装短信凭据绑定使用的注册资源 ID | `2026110919000002` |
| `NOTIFICATION_SMS_ALIYUN_WRAPPER_GLOBAL_POLICY_REVISION` | 国际包装短信认证策略修订 | `1` |
| `NOTIFICATION_SMS_ALIYUN_WRAPPER_GLOBAL_OWNER_SCOPE` | 国际包装短信材料归属，`APP` 或 `GLOBAL` | `GLOBAL` |
| `NOTIFICATION_SMS_ALIYUN_WRAPPER_GLOBAL_OWNER_APP_ID` | 国际包装短信 APP 归属时的显式注册 App ID | 空 |
| `NOTIFICATION_SMS_ALIYUN_WRAPPER_GLOBAL_FROM` | 国际短信 Sender/From；启用国际通道时必填 | 空 |
| `NOTIFICATION_SMS_ALIYUN_WRAPPER_GLOBAL_SMS_TYPE` | 国际短信类型 | `NOTIFY` |
| `NOTIFICATION_SMS_ALIYUN_WRAPPER_GLOBAL_REGION` | 国际短信区域 | `ap-southeast-5` |
| `NOTIFICATION_SMS_ALIYUN_WRAPPER_GLOBAL_ENDPOINT_OVERRIDE` | 国际短信 endpoint override | `dysmsapi.ap-southeast-5.aliyuncs.com` |
| `NOTIFICATION_SMS_ALIYUN_WRAPPER_GLOBAL_VALIDITY_PERIOD` | 国际短信可选有效期 | 空 |
| `NOTIFICATION_SMS_ALIYUN_WRAPPER_GLOBAL_CHANNEL_ID` | 国际短信可选渠道 ID | 空 |

包装短信通过「消息中心 → 通道账号」分别选择国内和国际路由的 API Key。配置只保存 HTTPS 包装端点、提供方、用途和归属。旧 `NOTIFICATION_SMS_ALIYUN_WRAPPER_TOKEN` 仅由离线维护命令按[包装短信切换](../security/credential-upgrade.md#阿里云包装短信)读取。

### 钉钉群机器人

钉钉群机器人适配器默认关闭。三个 `.env.*.example` 只声明全局开关和请求超时。

| 变量 | 说明 | 默认值 |
|---|---|---|
| `NOTIFICATION_DINGTALK_ROBOT_ENABLED` | 钉钉群机器人真实端口开关 | `false` |
| `NOTIFICATION_DINGTALK_ROBOT_REQUEST_TIMEOUT` | 调用钉钉机器人 webhook 的 HTTP 超时 | `10s` |

机器人令牌和可选签名从通道账号绑定同 App、同租户的通用凭据。存量密文和旧钥匙串由独立[受控升级](../security/credential-upgrade.md#钉钉通知机器人)读取。

多个钉钉群不是通过多个开关或运行时凭证映射配置，而是通过多条 `message_channel_account` 账号记录配置：

- `message_channel_account.channel = DINGTALK`。
- `message_channel_account.provider_code` 保存群编码，例如 `ops-alerts`。
- `message_channel_account.account_name` 保存群展示名。
- `message_channel_account.config_payload.robotName` 可保存机器人展示名，`config_payload.atAll=true` 表示发送时 `@所有人`。
- `notification_dingtalk_robot_credential` 保存公开目标及访问令牌、可选签名的绑定引用。

访问令牌和签名材料由通用凭据库加密保存。发包前，适配器把认证参数追加到公开目标。事件规则继续通过钉钉群下拉选择登记账号。

### 腾讯云 SMS

腾讯云 SMS 适配器默认关闭。三个模板默认关闭旧腾讯短信端口。采用托管配置时，控制台登记供应商修订并为实际 App 授权。

| 变量 | 说明 | 启用时要求 |
|---|---|---|
| `NOTIFICATION_SMS_TENCENT_ENABLED` | 腾讯云 SMS 真实端口开关 | 仅在准备完成后设为 `true` |
| `NOTIFICATION_SMS_TENCENT_PROVIDER_CODE` | 短信供应商代码 | 设为 `tencent-cloud-sms`；未设置属性时使用此默认值 |
| `NOTIFICATION_SMS_TENCENT_SECRET_ID` | 腾讯云 API Secret ID，敏感 | 必填；仅由 Secret 或密钥管理服务注入 |
| `NOTIFICATION_SMS_TENCENT_SECRET_KEY` | 腾讯云 API Secret Key，敏感 | 必填；仅由 Secret 或密钥管理服务注入 |
| `NOTIFICATION_SMS_TENCENT_SDK_APP_ID` | 腾讯云短信应用 SDK AppID | 必填 |
| `NOTIFICATION_SMS_TENCENT_SIGN` | 默认短信签名 | 按腾讯云规则配置；国际号码可以留空 |
| `NOTIFICATION_SMS_TENCENT_SENDER_ID` | 国际、香港、澳门及台湾短信的可选 Sender ID | 按目标地区规则配置 |

上表适用于旧静态接入。启用后按表提供密钥对和 SDK AppID，供应商代码未指定时使用模块默认值。

已有腾讯云短信配置可用 `NOTIFICATION_TENCENT_SMS` 批次[离线采用](../security/credential-upgrade.md#原生-ocr腾讯云短信和微信支付)。本批变更应先停止受影响的发送并排空进行中的投递；保留已落库的投递和未知状态。切换后从应用的所有配置来源移除旧的 `secret-id` 和 `secret-key`。托管派发由 App 的授权和所选修订启用。SDK AppID、地域、签名、Sender ID、已授权模板和凭据绑定由已验证的 GLOBAL 注册提供。新投递在入队前保存自身 App、租户和目标版本。

没有旧腾讯短信配置和投递历史的新环境，可在平台控制台直接登记供应商配置。平台超级管理员须通过 ADMIN 租户的有效 Bearer 会话创建修订、绑定 GLOBAL 范围的腾讯云访问密钥、授权实际 App，并为该 App 选择修订。增加供应商模板 ID 时创建新修订，再绑定凭据和切换需要使用它的 App。已排队投递保留原修订和绑定代次。授权撤销后，受影响 App 的后续派发会被拒绝。

导入命令从 `SAASFORGE_TENCENT_SMS_LEGACY_EFFECTIVE_INPUT` 指定的绝对路径读取受控 JSON。将实际旧部署的配置来源从高到低写入 `propertySources`，保留 Apollo 命名空间和发布坐标、Spring JSON 或环境配置来源的标识。每个来源的 `settings` 使用 `saasforge.notification.sms.tencent` 下实际已解析的 `enabled`、`provider-code`、`sdk-app-id`、`sign`、`sender-id` 属性。每个来源的 `material` 以同前缀的 `secret-id` 和 `secret-key` 为键，其值只填写 `environmentVariable` 或 `file` 引用。用 `deploymentRevision` 关联批准的旧部署版本。原始密钥和收件人手机号映射留在各自受限来源。旧 SDK 使用 `https://sms.tencentcloudapi.com` 和 `ap-guangzhou`，其配置契约仅接受长期密钥对。

收件人当前通过 `saasforge.notification.sms.tencent.recipient-phone-numbers` 的受控映射解析：键可以是收件人 ID 或收件人地址哈希，值必须是 E.164 手机号。解析优先使用收件人 ID，未命中才使用地址哈希。该映射包含完整手机号，不得出现在 `.env.*.example`、版本库、日志、投递表或异步任务 payload；请通过受限 Secret 或配置源提供。E.164 值必须以 `+` 开头，后接非零国家码和最多 15 位数字，不得包含空格、短横线或本地格式。

准备国际、香港、澳门或台湾发送前，须在腾讯云控制台开通短信服务、创建应用、完成签名和模板审核，并为目标国家或地区配置可发送范围及限额。对应号码必须使用国际/港澳台模板。

短信模板继续由 `MessageTemplate.providerTemplateId` 引用腾讯云已审核模板。`MessageTemplate.configPayload.providerParameterKeys` 决定供应商模板参数的顺序：系统按声明顺序从已保存的消息请求变量快照取值，每个声明的键都必须有非空值；不要依赖变量 Map 的迭代顺序。

腾讯云返回 `Ok` 只表示服务接受请求：系统记录 `accepted=true` 并将 `SerialNo` 保存为 `providerMessageId`，不代表运营商最终送达。最终送达或失败须等待后续状态回调或回执拉取，并通过既有回执用例更新投递记录。

### 文档、PDF、合同和 e签宝

文档、PDF 和合同模板元数据以数据库为事实源；本地文件路径只用于开发或受控迁移，不应成为生产运行时依赖。签署主体、签署人、印章和模板在数据库和后台维护。e签宝使用托管模式时通过控制台绑定凭据。仍使用旧部署模式时通过 Secret 注入 AppSecret，可选的独立回调密钥缺省时沿用 AppSecret。

| 变量 | 说明 | 默认值 |
|---|---|---|
| `PDF_STRICT_UNKNOWN_FIELDS` | PDF 映射遇到未知字段是否严格失败 | `false` |
| `PDF_APPEARANCE_FONT_PATH` | PDF AcroForm 外观字体路径 | 空 |
| `DOCUMENT_ALLOW_LOCAL_TEMPLATE_SOURCE` | 文档模板是否允许本地文件源 | `false` |
| `DOCUMENT_LOCAL_TEMPLATE_ROOT` | 本地文档模板根目录 | 空 |
| `ESIGN_PROVIDER` | 电子签服务商，支持 `noop` / `esignbao`；为空时不注册真实服务商 | 空 |
| `ESIGN_ESIGNBAO_CREDENTIAL_MODE` | 设为 `managed` 时使用托管凭据 | 默认旧部署模式 |
| `ESIGN_ESIGNBAO_BASE_URL` | e签宝 OpenAPI 基地址 | 空 |
| `ESIGN_ESIGNBAO_APP_ID` | e签宝 App ID | 空 |
| `ESIGN_ESIGNBAO_APP_SECRET` | e签宝 AppSecret，敏感 | 空 |
| `ESIGN_ESIGNBAO_CALLBACK_SECRET` | e签宝回调验签密钥，敏感 | 空 |
| `ESIGN_ESIGNBAO_REQUEST_TIMEOUT` | e签宝 API 请求超时 | `10s` |
| `ESIGN_ESIGNBAO_SIGN_URL_TTL` | 签署链接本地有效期 | `30m` |
| `ESIGN_ESIGNBAO_NOTIFY_URL` | e签宝回调地址，生产应使用公网 HTTPS | 空 |
| `ESIGN_ESIGNBAO_ALLOWED_DOWNLOAD_HOSTS` | e签宝文件下载精确主机白名单，环境变量使用逗号分隔；空值时仅允许 `BASE_URL` 主机 | 空 |
| `ESIGN_ESIGNBAO_ALLOWED_UPLOAD_HOSTS` | e签宝文件上传精确主机白名单，环境变量使用逗号分隔；空值时仅允许 `BASE_URL` 主机 | 空 |
| `ESIGN_ESIGNBAO_MAX_DOWNLOAD_BYTES` | e签宝单个下载文件最大字节数 | `26214400` |
| `ESIGN_ESIGNBAO_TLS_HANDSHAKE_TIMEOUT` | e签宝 TLS 握手超时 | 主配置跟随 API 请求超时，Apollo 示例为 `10s` |
| `ESIGN_ESIGNBAO_SMS_NOTICE_ENABLED` | 启用 e签宝供应商短信通知 | `true` |

下载/上传白名单应在供应商明确返回 CDN 或上传域名后，填写经过核验的精确主机名；不要猜测或放宽为通配域名。Apollo 属性和对应的环境变量均支持逗号分隔的精确主机名。留空时使用 e签宝基地址的主机。

### 数据交换、OCR 和 AI

数据交换随基础能力装配。OCR 和 AI 执行默认关闭，选用相应 Provider 时再显式启用。外部凭据通过受控配置或已绑定的通用凭据提供。

| 变量 | 说明 | 默认值 |
|---|---|---|
| `DATA_EXCHANGE_PREVIEW_ROWS` | 导入/查询预览最大行数 | `100` |
| `DATA_EXCHANGE_MAX_IMPORT_ROWS` | 单次导入最大行数 | `100000` |
| `DATA_EXCHANGE_MAX_EXPORT_ROWS` | 单次导出最大行数 | `500000` |
| `DATA_EXCHANGE_MAX_POOL_SIZE` | 单个外部数据源连接池最大连接数 | `10` |
| `DATA_EXCHANGE_MAX_CACHED_POOLS` | 外部数据源连接池缓存数量 | `32` |
| `DATA_EXCHANGE_CONNECTION_TIMEOUT_MILLIS` | 外部数据源连接超时 | `30000` |
| `DATA_EXCHANGE_STATEMENT_TIMEOUT_MILLIS` | 外部数据源 SQL 超时 | `30000` |
| `DATA_EXCHANGE_LOCK_TIMEOUT_MILLIS` | 外部数据源锁等待超时 | `5000` |
| `DATA_EXCHANGE_FETCH_SIZE` | 外部数据源 fetch size | `1000` |
| `FILE_PARSING_AI_IMAGE_TRANSFER_MODE` | 多模态图片传输方式：`URL` 使用临时签名地址，模型服务必须能访问存储；`INLINE` 由后端校验请求文件绑定并读取图片，通过 Base64 data URI 发送。仅影响预处理图片的多模态 AI 调用 | `URL` |
| `FILE_PARSING_AI_REQUEST_TIMEOUT` | 文件解析单次 AI 调用的总时限；独立于普通 AI 调用时限，需覆盖多页图片和完整结构化结果生成 | `3m` |
| `FILE_PARSING_AI_MAXIMUM_INLINE_IMAGE_BYTES` | INLINE 单张图片原始字节上限，默认 8 MiB，允许 1 至 16 MiB；读取前校验元数据，读取时限制字节数 | `8388608` |
| `FILE_PARSING_AI_MAXIMUM_INLINE_TOTAL_BYTES` | INLINE 单次模型调用所有图片原始字节合计上限，默认 16 MiB，不能小于单图上限，最高 32 MiB；Base64 后约增加三分之一，需同时满足 Provider 请求大小限制 | `16777216` |
| `FILE_PARSING_MAX_INPUT_BYTES` | 通用文件解析单次输入大小上限；必须覆盖已发布 profile 的 input policy | `52428800` |
| `FILE_PARSING_MAX_PAGES` | 通用文件解析单次输入页数上限；必须覆盖已发布 profile 的 input policy | `200` |
| `FILE_PARSING_REQUEST_TRIGGER_MODE` | 解析请求创建后的 async-job 触发模式：`THREAD` / `MQ` / `SCHEDULED` / `MANUAL`；默认立即进线程池，重启、延迟和重试由 scheduled-task 的通用 `async-job-due-job-scanner` 兜底 | `THREAD` |
| `FILE_PARSING_EXECUTION_VIRTUAL_THREADS_ENABLED` | 是否让本地文件解析 pipeline 和远程阶段投递任务使用解析专用虚拟线程通道；关闭后回到 async-task 通用线程池 | `true` |
| `FILE_PARSING_EXECUTION_MAX_CONCURRENT_JOBS` | 单实例同时执行的文件解析任务全局上限；达到上限的任务保留在 `async_job`，由后续扫描再次投递 | `16` |
| `FILE_PARSING_EXECUTION_MAX_CONCURRENT_JOBS_PER_TENANT` | 单实例、单租户同时执行的文件解析任务上限，不能大于全局任务上限 | `8` |
| `FILE_PARSING_EXECUTION_MAX_CONCURRENT_AI_CALLS` | 单实例文件解析同步 AI 调用全局上限，覆盖结构化文本和多模态解析调用 | `12` |
| `FILE_PARSING_EXECUTION_MAX_CONCURRENT_AI_CALLS_PER_TENANT` | 单实例、单租户文件解析同步 AI 调用上限，不能大于全局 AI 上限 | `4` |
| `FILE_PARSING_EXECUTION_MAX_CONCURRENT_PDF_RENDERS` | 单实例本地 PDF 页面渲染并发上限，用于限制 CPU 和内存峰值 | `4` |
| `FILE_PARSING_EXECUTION_THREAD_NAME_PREFIX` | 文件解析专用虚拟线程名称前缀 | `file-parse-virtual-` |
| `FILE_PARSING_PREPROCESS_LOCAL_PDF_RENDERING_ENABLED` | 是否允许 PREPROCESS 阶段在 Java 进程内渲染 PDF；按部署策略选择本地渲染或远程渲染 | `true` |
| `FILE_PARSING_PREPROCESS_LOCAL_PDF_RENDER_DPI` | 本地 PDF 渲染 DPI，上限由文件解析框架校验 | `96` |
| `FILE_PARSING_PREPROCESS_LOCAL_PDF_RENDER_TIMEOUT` | 单页本地 PDF 渲染超时，上限由文件解析框架校验 | `30s` |
| `FILE_PARSING_PREPROCESS_MAX_ARCHIVE_MEMBERS` | 单个 ZIP 预处理允许展开的最大成员数 | `50` |
| `FILE_PARSING_PREPROCESS_MAX_ARCHIVE_MEMBER_BYTES` | 单个 ZIP 成员最大字节数 | `20971520` |
| `FILE_PARSING_PREPROCESS_MAX_ARCHIVE_TOTAL_BYTES` | 单个 ZIP 展开后总字节数上限 | `20971520` |
| `FILE_PARSING_PREPROCESS_MAX_ARCHIVE_DEPTH` | ZIP 嵌套展开深度上限，默认不允许嵌套 ZIP | `0` |
| `FILE_PARSING_PREPROCESS_MAX_IMAGE_WIDTH` | 图片预处理输出最大宽度 | `8000` |
| `FILE_PARSING_PREPROCESS_MAX_IMAGE_HEIGHT` | 图片预处理输出最大高度 | `8000` |
| `FILE_PARSING_PREPROCESS_MAX_IMAGE_PIXELS` | 图片预处理输出最大像素数 | `40000000` |
| `FILE_PARSING_PREPROCESS_MAX_IMAGE_SOURCE_PIXELS` | 图片预处理输入源最大像素数 | `40000000` |
| `FILE_PARSING_REMOTE_DISPATCH_ENABLED` | 是否为文件解析异步远程阶段提交内部 async-job；每个远程阶段 receipt 对应一个 `file-parsing.remote-stage-dispatch` 任务，触发、重试、超时和兜底扫描复用 async-task | `true` |
| `FILE_PARSING_REMOTE_DISPATCH_TRIGGER_MODE` | 远程阶段 dispatch async-job 的触发模式：`THREAD` / `MQ` / `SCHEDULED` / `MANUAL`；默认立即进线程池，重启、延迟和重试由 async-task 通用扫描兜底 | `THREAD` |
| `FILE_PARSING_REMOTE_DISPATCH_MAX_ATTEMPTS` | 远程阶段 dispatch async-job 最大尝试次数 | `3` |
| `FILE_PARSING_REMOTE_DISPATCH_TIMEOUT` | 单次远程阶段 dispatch async-job 超时时间 | `5m` |
| `OCR_ENABLED` | OCR 模块开关 | `false` |
| `OCR_PROVIDER` | OCR 默认厂家，内置码为 `aliyun`、`tencent`、`volcengine`、`huawei`、`local`、`custom-http`，也可使用外部扩展码；各厂家可同时配置，单家可省略，多家无默认时由调用方指定。见[运行时路由](../foundation/ocr/runtime-routing.md)及[火山接入说明](../foundation/ocr/volcengine-provider.md) | 空 |
| `OCR_REQUEST_TIMEOUT` | OCR 厂家单次请求超时；本地下载有独立预算，见[接入说明](../foundation/ocr/huawei-local-provider.md) | `30s` |
| `OCR_MAX_ATTEMPTS` | OCR 最大尝试次数 | `3` |
| `OCR_ALIYUN_ENDPOINT` | 阿里云 OCR endpoint | `ocr-api.cn-hangzhou.aliyuncs.com` |
| `OCR_ALIYUN_ACCESS_KEY_ID` | 阿里云 Access Key ID，敏感 | 空 |
| `OCR_ALIYUN_ACCESS_KEY_SECRET` | 阿里云 Access Key Secret，敏感 | 空 |
| `OCR_TENCENT_SECRET_ID` | 腾讯云 OCR Secret ID，敏感 | 空 |
| `OCR_TENCENT_SECRET_KEY` | 腾讯云 OCR Secret Key，敏感 | 空 |
| `OCR_TENCENT_REGION` | 腾讯云 OCR 地域 | `ap-hongkong` |
| `OCR_VOLCENGINE_ENDPOINT` | 火山智能视觉 OpenAPI origin；生产使用 HTTPS，禁止携带路径、认证信息、查询或片段 | `https://visual.volcengineapi.com` |
| `OCR_VOLCENGINE_REGION` | 火山 OCR 签名地域 | `cn-north-1` |
| `OCR_VOLCENGINE_ACCESS_KEY_ID` | 火山 OCR Access Key ID，敏感 | 空 |
| `OCR_VOLCENGINE_SECRET_ACCESS_KEY` | 火山 OCR Secret Access Key，敏感 | 空 |
| `OCR_VOLCENGINE_SESSION_TOKEN` | 火山 OCR STS 临时凭据 Token，敏感；使用临时 AK/SK 时必须同时提供；轮换后重启生效 | 空 |
| `OCR_HUAWEI_ENDPOINT` | 华为 OCR HTTPS origin，必须匹配项目地域 | `https://ocr.cn-north-4.myhuaweicloud.com` |
| `OCR_HUAWEI_PROJECT_ID` | 华为项目 ID | 空 |
| `OCR_HUAWEI_ACCESS_KEY_ID` | 华为 AK，敏感 | 空 |
| `OCR_HUAWEI_SECRET_ACCESS_KEY` | 华为 SK，敏感 | 空 |
| `OCR_HUAWEI_SESSION_TOKEN` | 华为临时 AK/SK 的安全 Token，敏感 | 空 |
| `OCR_HUAWEI_TEXT_OPERATION` | GENERAL_TEXT 的原生协议：`GENERAL_TEXT` / `BANK_RECEIPT` | `GENERAL_TEXT` |
| `OCR_HUAWEI_SINGLE_ORIENTATION_MODE` | 回单原生单方向开关 | `false` |
| `OCR_HUAWEI_ERASE_SEAL` | 回单原生去印章开关 | `true` |
| `OCR_LOCAL_ENDPOINT` | tr-run 完整 POST 地址 | 空 |
| `OCR_LOCAL_AUTHORIZATION` | 本地服务 Authorization，敏感 | 空 |
| `OCR_LOCAL_PROTOCOL` | `BASE64_FORM` / `MULTIPART` | `BASE64_FORM` |
| `OCR_LOCAL_SOURCE_ALLOWED_HOSTS` | 图片下载允许的精确主机名，逗号分隔，接入时必填 | 空 |
| `OCR_LOCAL_ALLOW_PRIVATE_SOURCES` | 允许登记主机指向私有网络，仅影响本地 OCR 下载 | `false` |
| `OCR_LOCAL_MAXIMUM_SOURCE_BYTES` | 下载字节上限，最大 10 MiB | `10485760` |
| `OCR_LOCAL_SOURCE_TIMEOUT` | 整个来源下载预算，1ms～120s | `30s` |
| `OCR_CUSTOM_HTTP_BASE_URL` | 自定义 OCR 完整 POST 地址 | 空 |
| `OCR_CUSTOM_HTTP_AUTH_MODE` | 已配置端点须明确使用 `ANONYMOUS` 或 `AUTHENTICATED` | 空 |
| `OCR_CUSTOM_HTTP_PROVIDER_ID` | 托管认证的 Provider 注册 ID。原匿名端点留空 | 空 |
| `OCR_CUSTOM_HTTP_PROVIDER_REVISION` | 托管 OCR Provider 注册修订 | `1` |
| `AI_ENABLED` | AI 模块开关；普通调用正文保存 JSON 文本，不配置正文密钥 | `false` |
| `AI_PROVIDER` | AI 供应商/网关标识，例如 `oneapi`、`azure`。环境变量直连时可省略 | 直连默认 `openai-compatible` |
| `AI_PROTOCOL` | AI 协议适配器：`openai-compatible`（应用进程直连 Chat Completions）或 `managed-function`（经托管函数 `ai.chat-completion` 推理） | `openai-compatible` |
| `AI_MANAGED_FUNCTION_CODE` | `protocol=managed-function` 时调用的函数码 | `ai.chat-completion` |
| `AI_REQUEST_TIMEOUT` | AI 请求超时 | `60s` |
| `AI_MAX_ATTEMPTS` | AI 最大尝试次数 | `3` |
| `AI_OPENAI_COMPATIBLE_BASE_URL` | OpenAI 兼容基地址，例如 `https://gateway.example.test/v1`。环境变量直连支持 HTTPS 和字面回环 HTTP。托管函数仅 LOCAL 路由使用该地址 | 空 |
| `AI_OPENAI_COMPATIBLE_API_KEY` | 环境变量直连使用的原始 API Key。用于 Chat Completions、Agent 和模型目录请求的 Bearer 认证 | 空 |
| `AI_OPENAI_COMPATIBLE_PROVIDER_ID` | 使用通用凭据时选择已登记的 OpenAI 兼容服务商。环境变量直连时留空 | 空 |
| `AI_OPENAI_COMPATIBLE_PROVIDER_REVISION` | 直连 Provider 注册修订 | `1` |
| `AI_OPENAI_COMPATIBLE_AGENT_PROVIDER_ID` | AgentScope 的实际 POST 地址与标准适配器不同时，配置单独的注册 ID | 空 |
| `AI_OPENAI_COMPATIBLE_AGENT_PROVIDER_REVISION` | AgentScope 独立注册修订 | `1` |
| `AI_OPENAI_COMPATIBLE_MODELS_PROVIDER_ID` | 全局模型目录的独立注册 ID，协议为 `OPENAI_COMPATIBLE_MODELS`，授权同一网关基地址的 `GET /models` | 空 |
| `AI_OPENAI_COMPATIBLE_MODELS_PROVIDER_REVISION` | 全局模型目录注册修订 | `1` |
| `AI_MANAGED_FUNCTION_LOCAL_PROVIDER_ID` | 托管函数 LOCAL 的独立 HTTP Provider 注册 ID，协议为 `MANAGED_FUNCTION_OPENAI` | 空 |
| `AI_MANAGED_FUNCTION_LOCAL_PROVIDER_REVISION` | 托管函数 LOCAL 的独立 Provider 注册修订 | `1` |
| `AI_FUNCTION_LLM_BASE_URL` | 云函数 `ai.chat-completion` 的 OpenAI-compatible HTTP(S) Base URL，仅注入该函数环境；公网环境优先使用 HTTPS，内网测试网关可使用 HTTP | 空 |
| `AI_FUNCTION_LLM_API_KEY` | 云函数 `ai.chat-completion` 的 API Key，敏感；仅注入该函数环境 | 空 |
| `AI_FUNCTION_LLM_TIMEOUT_SECONDS` | 云函数调用上游模型超时秒数 | `50` |
| `AI_FUNCTION_ALLOWED_MODELS` | 云函数允许的模型名，逗号分隔；空表示不额外限制 | 空 |
| `AI_MODEL_STRUCTURED_DEFAULT` | 结构化默认模型名 | 空 |
| `AI_MODEL_STRUCTURED_DEFAULT_MAX_INPUT_TOKENS` | 结构化默认模型最大输入 token | `16000` |
| `AI_MODEL_STRUCTURED_DEFAULT_MAX_OUTPUT_TOKENS` | 结构化默认模型最大输出 token | `2000` |
| `AI_MODEL_MULTIMODAL_DEFAULT` | 多模态默认模型名；未配置时使用结构化默认模型 | `AI_MODEL_STRUCTURED_DEFAULT` |
| `AI_MODEL_MULTIMODAL_DEFAULT_MAX_INPUT_TOKENS` | 多模态默认模型最大输入 token | `64000` |
| `AI_MODEL_MULTIMODAL_DEFAULT_MAX_OUTPUT_TOKENS` | 多模态默认模型最大输出 token；需覆盖多页票据的完整结构化结果 | `12000` |

环境变量直连需要设置 `AI_ENABLED=true`、`AI_OPENAI_COMPATIBLE_BASE_URL` 和 `AI_OPENAI_COMPATIBLE_API_KEY`。本地将这些参数写入 Git 忽略的 `config/env/.env.local` 后重启后端。服务商注册 ID 留空即可使用该模式。显式配置服务商注册 ID 时，后端使用该登记绑定的通用凭据。

OCR 支持[直接 URL 输入](../foundation/ocr/source-input.md)。异步保存带 query 的 URL 时，需配置 `saasforge.ocr.url-credentials.active-key-version` 和 `saasforge.ocr.url-credentials.keys-by-version.<版本>`，后者为 Base64 编码的 32 字节 AES 密钥；这些是部署属性，不默认绑定新的短名环境变量。未配置不影响现有文件引用、同步 URL 和普通无 query 异步 URL，带 query 的异步请求明确拒绝受理。轮换期间保留未完成任务使用的旧密钥。

本地 MinIO 使用 `http://127.0.0.1:19000` 时，远程模型无法拉取其签名 URL。可在 `config/env/.env.local` 设置 `FILE_PARSING_AI_IMAGE_TRANSFER_MODE=INLINE`，并填写 `FILE_STORAGE_MINIO_REGION=us-east-1`（本地 MinIO 的实际地域）后重启后端；无需将 MinIO 暴露到公网。默认 URL 模式保持原行为。超过内联大小限制的请求会失败，不会截断图片或自动改用 URL；需缩小图片/分批提交，或配置模型可访问的存储地址并使用 URL 模式。

AI 用例推理不要接到 `EXTERNAL_AUTOMATION_LLM_*`。站点自动化 LLM 只服务验证码求解等外部自动化场景；`protocol=managed-function` 的模型密钥注入同一云函数容器的 `AI_FUNCTION_LLM_*`，由 `ai.chat-completion` handler 使用。

AI 模型可在管理后台按 App 新增、编辑与启停，保存后供业务场景选择，无需重启。`saasforge.ai.model-profiles` 保留为只读部署预置；App 同编码配置优先，停用不会回退预置。网关地址、协议和密钥继续只用上述服务端部署变量，新增模型仅填写网关支持的模型名、输入能力和 Token 限额。输入模态必须按实际模型能力声明。目录、权限、租户场景选择和生效边界见 [AI 模型选择契约](../foundation/ai/model-selection.md)。

### Agent 运行时与 Studio

Agent 运行时、Studio 编辑发布及预览机制默认装配。知识、长期记忆和评测没有内置业务实现或配置 UI，外部接入使用[通用端口](../foundation/agent/external-services-contract.md)。预览与正式运行都受可信 App/租户作用域、发布资源、模型配置及平台执行授权约束。草稿、消息、工具参数和 AgentScope 状态以 canonical JSON 明文保存，并附带内容 SHA-256 摘要。

| 变量 | 说明 | 默认值 |
|---|---|---|
| `AGENT_EXECUTION_ENABLED` | Agent 平台执行策略的显式覆盖。关闭时可提交运行，Worker 会以 `AGENT_EXECUTION_DISABLED` 拒绝进入模型和工具执行 | 跟随 `saasforge.ai.enabled`（由 `AI_ENABLED` 设置） |

Agent 定时执行仍由 scheduled-task 保存定义和触发，由 async-task 持久化执行、重试与恢复；Studio 只提供编排入口，不创建第二套调度器。

### 受控逻辑函数（managed-function）

逻辑函数路由**运行时每次选择都读取 PostgreSQL 当前有效路由**（表 `managed_function_route` / `managed_function_route_target`），支持 `GLOBAL` 全局共享或 `APP` 级共享；站点自动化路由 `external.site-operation` 使用全局共享，不按 App 区分。路由不按 `jobType` 绑定云厂商或 URL；同一函数可配置多个阿里云、腾讯云、华为云、直接 HTTP 或 `LOCAL` 目标，并按权重分流。

`saasforge.managed-function.logical-functions`（或 `SPRING_APPLICATION_JSON` 中的同名键）**仅用于冷启动 bootstrap**：当库中尚无 `GLOBAL + functionCode` 路由时，启动会校验并写入 DB 一次；**库中已有路由时，修改 env/YAML 并重启不会覆盖 DB**。线上调整权重、目标或 endpoint 应通过管理 API `PUT /api/v1/managed-functions/routes/{functionCode}` 整单发布（需 `managed-function:route:publish`），无需重启。

已删除的旧键 `saasforge.external-automation.logical-functions` 若存在任意非空子键，应用会**启动失败**并提示迁移到 `managed-function`。外部自动化模块保留凭证密钥和执行参数；路由表与异步写回基地址由 managed-function 配置。

| 变量或配置 | 说明 | 默认值 |
|---|---|---|
| `MANAGED_FUNCTION_WRITEBACK_BASE_URL` | 异步云函数写回 async-job API 时使用的后端基地址；存在异步 REMOTE 目标时必填 | 空 |
| `MANAGED_FUNCTION_ALLOW_INSECURE_HTTP` | 是否允许 `DIRECT_HTTP` 使用明文 HTTP；仅允许 loopback、RFC1918 或 `trusted-internal-hosts`；生产公网 HTTP 仍会被拒绝 | `false` |
| `saasforge.managed-function.trusted-internal-hosts` | 允许访问私网地址的显式主机名白名单；HTTPS 私网目标必须列入，HTTP 还需同时开启 `allow-insecure-http` | `[]` |
| `saasforge.managed-function.bootstrap-from-config` | 是否允许从静态 `logical-functions` 冷启动灌库；写入为 `GLOBAL` 初始化数据；`false` 时永不从 YAML/env 写入 DB | `true` |
| `saasforge.managed-function.logical-functions` | **GLOBAL bootstrap 源**；库空时导入；非运行时权威，后续以 DB 数据和管理 API 变更为准 | `{}` |

首期常用函数码：

| functionCode | 用途 |
|---|---|
| `demo.echo` | 本地/远程演示函数，验证 LOCAL SYNC 与 LOCAL ASYNC |
| `external.site-operation` | 外部站点受控自动化；站点与 operation 字段仅在 managed `input` 内 |
| `ai.chat-completion` | AI 结构化 Chat Completions 推理；仅 SYNC；挂在现有 `functions/external-automation` runtime，按 `functionCode` 分发 |

**bootstrap 示例**（仅库空时生效一次；生产推荐空 map + 管理 API 发布）：

`functionCode` 含点号（如 `external.site-operation`）时，**必须**使用方括号键，否则 Spring 会把点号当成嵌套路径，bootstrap 无法绑定。

本地首次灌库的最小 DIRECT_HTTP bootstrap（写入忽略的 `.env.local`）：

```dotenv
SPRING_APPLICATION_JSON={"saasforge":{"managed-function":{"logical-functions":{"[external.site-operation]":{"route-config-version":"v1","targets":[{"code":"direct-http","platform":"GENERIC","transport":"DIRECT_HTTP","invocation-mode":"SYNC","weight":1,"enabled":true,"endpoint":"https://external-automation.example/invoke","session-routing-type":"NONE","timeout":"60s"}]}}}}}
```

生产 `.env.prod` 可省略 `SPRING_APPLICATION_JSON` 中的 `logical-functions`（空 map），改由管理 API 或一次性 bootstrap SQL 灌库。查询与发布见 [多云云函数运维手册](../foundation/cloud-function/multi-cloud-operations.md#路由-db-事实源与管理发布)。

可选 transport 为 `LOCAL`、`DIRECT_HTTP`、`ALIYUN_FC`、`TENCENT_SCF`、`HUAWEI_FUNCTIONGRAPH`；调用模式为 `SYNC` 或 `ASYNC`。`LOCAL` 目标无需 `endpoint`；`DIRECT_HTTP` 必须配置完整 `/invoke` URL。生产环境优先 HTTPS；如必须使用 HTTP，须同时开启 `saasforge.managed-function.allow-insecure-http=true`（环境变量 `MANAGED_FUNCTION_ALLOW_INSECURE_HTTP`），并确保域名只解析到 loopback、RFC1918 私网或 `trusted-internal-hosts` 中的显式可信内网主机。

`https://external-automation.example` 或 `example.invalid` 仅是文档中的安全占位地址，不要作为本地
`.env.local` 的实际 `SPRING_APPLICATION_JSON` 值；managed-function 会在启动时校验 endpoint
DNS，不可解析的占位域名会导致启动失败。阿里云、腾讯云和华为云 SDK 客户端凭证由部署环境提供为受控 Bean 或 Secret，不在任务 payload、路由表和普通环境模板中声明。

### 沙箱运行时

沙箱模块默认关闭。启用后，后端会注册沙箱管理 API、持久化适配器、异步任务桥接和云函数 Provider。Provider 控制面凭据通过通用凭据绑定管理。Sandbox 自身的 keyring 用于加密运行绑定和会话中的敏感字段，以及派生 Runtime 令牌，由部署环境注入。

| 变量或配置 | 说明 | 默认值 |
|---|---|---|
| `SANDBOX_ENABLED` / `saasforge.sandbox.enabled` | 沙箱运行时总开关；启用后要求下方 keyring 配置完整 | `false` |
| `SANDBOX_CREDENTIALS_ACTIVE_KEY_VERSION` / `saasforge.sandbox.credentials.active-key-version` | 当前 Sandbox 运行材料加密及 Runtime 令牌派生的密钥版本 | 空；启用时必填 |
| `SANDBOX_CREDENTIALS_KEYS_BY_VERSION_V1` / `saasforge.sandbox.credentials.keys-by-version.v1` | `v1` 版本凭据 AES-GCM 与 HMAC 派生根密钥，Base64 编码 32 字节，敏感 | 空；启用时必填 |
| `saasforge.sandbox.cloud-function.enabled` | 云函数沙箱 Provider 开关；依赖 managed-function 路由 `sandbox.protocol.dispatch` | `false` |
| `saasforge.sandbox.cloud-function.session-idle-timeout` | 单个云函数 Session 空闲上限 | `30m` |
| `saasforge.sandbox.e2b.enabled` | E2B Provider 开关；Control URI、API key 引用和 Template ID 均由 Provider Route 发布 | `false` |
| `SANDBOX_OPENSANDBOX_ENABLED` / `saasforge.sandbox.opensandbox.enabled` | OpenSandbox Provider 开关；本地 `authMode=NONE` 无需控制面 API Key，仍需上方 keyring 保护 Runtime Token | `false` |
| `SAASFORGE_MANAGED_FUNCTION_LEGACY_REFERENCES_FILE` | 离线采用云函数控制面、Runtime 及 LOCAL OpenAI 时使用的原部署引用清单路径 | 空 |

本地真实联调时，需同时满足：

- `.env.local` 设置 `SANDBOX_ENABLED=true`，并注入 `SANDBOX_CREDENTIALS_ACTIVE_KEY_VERSION` 与对应 key。
- 先发布 Template 和 Profile，再发布精确绑定 Template 版本的 Provider Route。
- OpenSandbox 本地调试发布 `apiBaseUri=http://127.0.0.1:18088` 且 `authMode=NONE`；不配置 credential reference。
- 调试 Cloud Function 时，managed-function 路由表存在 Route 所指定的 `functionCode`，并指向本地或云端 `/invoke` 协议入口。

### 后端外部自动化

普通 JAR 的主配置默认启用外部自动化，本地栈脚本和三个示例模板默认关闭。启用后，业务 Handler 通过 `ManagedFunctionService` 调用 `external.site-operation`；路由从 DB 读取，bootstrap 见上一节。

外部自动化的函数目标与路由通过 managed-function 的现行配置契约维护。

| 变量 | 说明 | 默认值 |
|---|---|---|
| `EXTERNAL_AUTOMATION_ENABLED` | 外部自动化模块开关，启用前提供下方密钥 | 主配置 `true`，脚本和模板 `false` |
| `EXTERNAL_AUTOMATION_ENCRYPTION_KEY` | 静态凭证与 MFA 内容的 AES-GCM 密钥，Base64 编码 32 字节，敏感 | 无；启用时必填 |
| `EXTERNAL_AUTOMATION_ENCRYPTION_KEY_VERSION` | 当前静态凭证密钥版本 | `v1` |
| `EXTERNAL_AUTOMATION_CALLBACK_TIMEOUT` | 已受理异步调用等待结果写回的最长时间 | `2h` |
| `EXTERNAL_AUTOMATION_FUNCTION_TRANSPORT_ENCRYPTION_KEY` | 凭证租约 secrets 字段加密密钥，普通元数据明文并受 AAD 绑定；Base64 编码 32 字节，敏感；必须与云函数使用相同值，且必须不同于静态凭证密钥 | 无；启用时必填 |
| `EXTERNAL_AUTOMATION_LOGIN_FINGERPRINT_SECRET` | 外部登录 ID 指纹密钥，敏感；应保持稳定 | 无；启用时必填 |
| `EXTERNAL_AUTOMATION_REQUEST_TIMEOUT` | 后端调用云函数的 HTTP 超时 | `60s` |
| `EXTERNAL_AUTOMATION_CHALLENGE_TTL` | MFA 挑战有效期 | `5m` |
| `EXTERNAL_AUTOMATION_CHECKPOINT_MAX_BYTES` | MFA 会话检查点最大 UTF-8 字节数 | `65536` |
| `EXTERNAL_AUTOMATION_MAX_MFA_ATTEMPTS` | 单个任务的 MFA 最大尝试次数 | `3` |

异步 REMOTE 目标还依赖 async-task 写回 Token：

| 变量或配置 | 说明 | 默认值 |
|---|---|---|
| `ASYNC_TASK_WRITEBACK_TOKEN_ACTIVE_KEY_ID` | 当前签发任务级写回 Token 的 key id；存在异步 REMOTE 目标时必填 | 空 |
| `ASYNC_TASK_WRITEBACK_TOKEN_TTL` | 写回 Token 有效期；必须覆盖云函数最长执行和写回重试窗口 | `2h` |
| `ASYNC_TASK_WRITEBACK_TOKEN_CLOCK_SKEW` | 写回 Token 校验时允许的时钟偏差 | `30s` |
| `saasforge.async-task.writeback-token.keys.<key-id>` | Base64URL 随机密钥映射；至少 256 bit；通过 Secret 或受控配置源注入 | 空 |

密钥只通过本地忽略的 `.env.*`、部署平台 Secret 或密钥管理服务注入，不得写入 `application.yml` 或 `.env.*.example`。

### 外部自动化本地函数

本地云函数启动方式见 [scripts/external-automation/README.md](../../scripts/external-automation/README.md)。脚手架只注册 `mock` 站点。

### 外部自动化云函数环境文件

Python 外部自动化云函数使用独立环境文件，避免后端进程配置和云函数执行端配置混在一起：

```text
functions/external-automation/config/env/.env.local
functions/external-automation/config/env/.env.test
functions/external-automation/config/env/.env.prod
```

实际 `.env.*` 文件不提交 Git，只提交对应模板：

```text
functions/external-automation/config/env/.env.local.example
functions/external-automation/config/env/.env.test.example
functions/external-automation/config/env/.env.prod.example
```

初始化本地文件：

```bash
cp functions/external-automation/config/env/.env.local.example \
  functions/external-automation/config/env/.env.local
```

云函数入口支持两个选择变量：

| 变量 | 说明 | 默认 |
|---|---|---|
| `EXTERNAL_AUTOMATION_ENV` | 选择 `local`、`test` 或 `prod` 对应的默认文件 | `local` |
| `EXTERNAL_AUTOMATION_ENV_FILE` | 指向自定义 env 文件路径；设置后优先于默认文件 | 未设置 |

配置优先级从高到低：

1. Shell、CI 或云平台 Secret 已注入的进程环境变量。
2. `EXTERNAL_AUTOMATION_ENV_FILE` 指定的文件。
3. `functions/external-automation/config/env/.env.<environment>` 默认文件。

默认文件不存在时云函数继续使用进程环境变量，便于容器和云平台直接用 Secret 注入。显式设置 `EXTERNAL_AUTOMATION_ENV_FILE` 时，如果文件不存在或格式非法，云函数会启动失败。

云函数环境文件支持空行、`#` 注释、可选 `export` 前缀、单引号和双引号；不会执行命令替换、变量展开或任意 Shell 代码。当前模板覆盖：

| 变量 | 说明 | 默认 |
|---|---|---|
| `HOST` | 云函数 HTTP 监听地址 | `0.0.0.0` |
| `PORT` | 云函数 HTTP 监听端口；阿里云、腾讯云和直接 HTTP 默认 `9000`，华为云 FunctionGraph 使用 `8000` | `9000` |
| `EXTERNAL_AUTOMATION_LOG_LEVEL` | 云函数标准输出 JSON 日志级别，可选 `DEBUG`、`INFO`、`WARNING`、`ERROR`、`CRITICAL` | `INFO` |
| `EXTERNAL_AUTOMATION_FUNCTION_TRANSPORT_ENCRYPTION_KEY` | 凭证租约 secrets 加密 key，普通元数据明文并受 AAD 绑定；Base64 编码 32 字节，敏感；必须与后端相同 | 无；启用时必填 |
| `EXTERNAL_AUTOMATION_REPLAY_REDIS_ENABLED` | Redis nonce replay 开关 | `false` |
| `EXTERNAL_AUTOMATION_REPLAY_REDIS_URL` | 防重放 nonce Redis 地址，仅开启 Redis replay 时必填 | 空 |
| `EXTERNAL_AUTOMATION_ASYNC_ENABLED` | 云厂商事件式异步执行和 async-job 写回开关 | `false` |
| `EXTERNAL_AUTOMATION_RECEIPT_STORE` | 异步执行 receipt store 类型；默认 `redis`，本地单进程手工测试可显式设为 `inmemory` | `redis` |
| `EXTERNAL_AUTOMATION_RECEIPT_REDIS_URL` | 异步执行 receipt Redis 地址；`RECEIPT_STORE=redis` 时必填，所有函数实例共享，用于重复事件去重和写回续传 | 空；异步 Redis 启用时必填 |
| `EXTERNAL_AUTOMATION_RECEIPT_KEY_PREFIX` | receipt Redis key 前缀；按环境隔离 | `saasforge:external-automation:receipt:` |
| `EXTERNAL_AUTOMATION_RECEIPT_TTL_SECONDS` | receipt TTL；必须覆盖执行租约和写回重试总窗口 | `7200` |
| `EXTERNAL_AUTOMATION_RECEIPT_IN_PROGRESS_LEASE_SECONDS` | 单实例执行中的短租约，避免同一事件并发执行 | `300` |
| `EXTERNAL_AUTOMATION_WRITEBACK_CONNECT_TIMEOUT_SECONDS` | 写回 async-job API 的连接超时 | `2` |
| `EXTERNAL_AUTOMATION_WRITEBACK_TOTAL_TIMEOUT_SECONDS` | 写回 async-job API 的单次总超时 | `5` |
| `EXTERNAL_AUTOMATION_WRITEBACK_MAX_RETRIES` | 写回 async-job API 的重试次数 | `2` |
| `EXTERNAL_AUTOMATION_LLM_BASE_URL` | 外部自动化统一大模型 OpenAI-compatible Base URL；为空时 CAPTCHA 求解保持禁用。**不要**用于 AI 用例推理 | 空 |
| `EXTERNAL_AUTOMATION_LLM_API_KEY` | 外部自动化统一大模型 API Key，敏感。**不要**用于 AI 用例推理 | 空 |
| `EXTERNAL_AUTOMATION_LLM_MODEL` | 外部自动化统一大模型模型名。**不要**用于 AI 用例推理 | 空 |
| `EXTERNAL_AUTOMATION_LLM_TIMEOUT_SECONDS` | 外部自动化统一大模型请求超时秒数 | `15` |

同一个 Python 容器暴露四类入口：`/invoke` 用于直接 HTTP、阿里云和华为云事件执行，`/event-invoke` 用于腾讯云事件执行，`/initialize` 与 `/init` 用于厂商初始化。异步模式下函数只调用现有三个 async-job 写回 API，不配置静态回调地址，也不创建独立调用表：

- `PATCH /api/v1/async-jobs/{jobId}/progress`
- `PUT /api/v1/async-jobs/{jobId}/steps/{stepName}/result`
- `PUT /api/v1/async-jobs/{jobId}/result`

云函数事件入口默认依赖云平台访问控制；账号凭证仍通过加密凭证租约传输，写回权限由后端在调用信封中签发任务级 Token。日志会输出 JSON 行，覆盖启动、HTTP 请求、请求校验、租约与 nonce 防重放、操作路由、外部站点、验证码与 LLM 调用等关键阶段。日志只包含任务标识、站点/操作、状态、耗时、计数和异常类型等安全元数据；不得记录密码、凭证租约、Cookie、Token、API Key、验证码图片或文本、身份证明、请求体、响应体、外部查询值和写回凭证。

生产环境优先使用部署平台 Secret、Kubernetes Secret 或密钥管理服务注入敏感变量。`.env.prod` 只适合作为受控部署参考，不应上传到共享目录或提交 Git。

## 更新已有环境文件

`env-init` 仅创建缺失的文件。已有的 `.env.local`、`.env.test`、`.env.prod` 和部署 Secret 需要迁移键名，再重启对应进程。对实际使用的旧键，迁移时保留原值，随后从原配置来源删除旧键。

| 旧配置 | 当前配置 |
|---|---|
| `AUTH_API_KEY_PEPPER` | `SECURITY_API_KEY_PEPPER`。已有 API Key 继续使用原 pepper。 |
| `METADATARELEASE_ALLOWLOOPBACKHTTP` | `METADATA_RELEASE_ALLOW_LOOPBACK_HTTP` |
| `DATA_EXCHANGE_ACTIVE_KEY_VERSION`、`saasforge.data-exchange.crypto.*` | 应用主库引用迁移后删除旧部署配置。外部 JDBC 使用通用凭据。 |
| `MESSAGING_NODE_REF` | 删除旧部署配置，消费节点自动生成标识。已有非 `default` 订阅的部署仍可通过 `MESSAGING_CONSUMER_WORKER_GROUP` 保留原分组。 |
| `MESSAGING_CREDENTIAL_ACTIVE_KEY_VERSION`、`saasforge.messaging.credentials.*` | 从应用部署配置删除。Broker 使用通用凭据，离线采用从历史密钥文件读取版本。 |
| `saasforge.sandbox.provider-credentials.references.*`、`saasforge.managed-function.control-plane-credentials.*` | 删除旧部署配置。在控制台登记凭据，并按归属绑定 Sandbox 路由或托管函数控制面。 |
| `saasforge.agent.mcp-client.credential-grants` | 删除旧部署配置。Agent MCP 连接维护 API 绑定当前租户凭据。 |
| `MQ_ENABLED`、`MQ_CONSUMER_ENABLED`、`MQ_OUTBOX_ENABLED` | 对应的 `MESSAGING_ENABLED`、`MESSAGING_CONSUMER_ENABLED`、`MESSAGING_OUTBOX_ENABLED`。脚本接外部 Broker 时设置 `MQ_BROKER=none`。 |
| 原本地 Admin 登录与 Executor 别名，例如 `XXL_JOB_ADMIN_USERNAME`、`XXL_JOB_EXECUTOR_PORT` | 使用[定时任务 XXL-JOB](#定时任务-xxl-job)表中的 `SCHEDULED_TASK_XXL_JOB_*`。本地容器启停仍使用 `XXL_JOB_ENABLED`。 |
| `FILE_MAX_MULTIPART_SIZE`、`FILE_MAX_MULTIPART_REQUEST_SIZE` | `SPRING_SERVLET_MULTIPART_MAX_FILE_SIZE`、`SPRING_SERVLET_MULTIPART_MAX_REQUEST_SIZE` |
| `FLYWAY_BASELINE_ON_MIGRATE`、`FLYWAY_VALIDATE_ON_MIGRATE`、`FLYWAY_OUT_OF_ORDER` | 删除，沿用主配置的迁移策略。 |
| `AGENT_ENABLED`、`AGENT_STUDIO_ENABLED`、`AGENT_STUDIO_PREVIEW_ENABLED`、`BI_ENABLED`、`DATA_EXCHANGE_ENABLED`、`REPORTING_ENABLED` | 删除旧模块开关。Agent 执行默认跟随 AI，部署可用 `AGENT_EXECUTION_ENABLED` 覆盖。 |
| `ASYNC_TASK_LOCK_*`、`MQ_PUBLISH_MODE`、`NOTIFICATION_DELIVERY_TRIGGER_MODE`、`DATA_EXCHANGE_LOCAL_DEV_KEY`、`NOTIFICATION_SMS_ALIYUN_WRAPPER_SIGN_NAME` | 删除旧部署键。消息路由由持久化目标决定，外部数据源运行凭据由通用凭据提供。 |
| `KAFKA_BOOTSTRAP_SERVERS`、`RABBITMQ_HOST` | 删除本地脚本中未使用的键。Kafka 对外地址继续用 `KAFKA_HOST` 与 `KAFKA_PORT`，运行连接在后台登记。 |
| `EXTERNAL_AUTOMATION_MAINTENANCE_INTERVAL_MS`、`SAASFORGE_FILE_PARSING_DEBUG_ENABLED`、旧元数据发布及通知通道加密短名 | 从仍保存这些字段的运行配置移除。历史密钥材料按对应凭据迁移契约留存。 |

`SCHEDULED_TASK_XXL_JOB_*`、`ESIGN_ESIGNBAO_*`、`AUTH_CLIENT_ADDITIONAL_ALLOWED_ORIGINS` 和 `NOTIFICATION_SMS_TENCENT_*` 现由应用显式绑定。历史凭据离线采用命令仍按实际旧部署清单读取材料引用。

## 生效与排查

修改环境文件后：

```bash
scripts/local-test-service.sh --env local restart
scripts/local-test-service.sh --env local logs
```

后台进程使用的环境快照位于：

```text
logs/saasforge-backend.env
logs/saasforge-backend-test.env
logs/saasforge-backend-prod.env
```

环境快照权限为 `600`，文件位于已忽略的 `logs/` 目录。它用于 `launchctl` 重启恢复，不应复制、提交或发送给他人。

常见问题：

- 修改后未生效：确认编辑的是 `env-path` 输出的文件，并已执行 `restart`。
- 邮件渠道没有注册时，核对 `NOTIFICATION_EMAIL_ENABLED=true` 及 SMTP 连接与托管凭据绑定。
- 腾讯云 SMS 端口没有注册时，核对托管修订的 App 授权。旧静态模式需设置 `NOTIFICATION_SMS_TENCENT_ENABLED=true`，并提供 Secret ID、Secret Key 和 SDK AppID。
- 测试和本地端口冲突：使用 `test` 模板中的隔离端口和容器名。
- 生产启动仍出现 `CHANGE_ME`：立即停止部署并补齐生产 Secret，不允许带占位值上线。


## 动态缓存 bootstrap

场景模式、TTL 和容量策略在数据库中维护。下列部署项只控制固定的策略加载器和全局资源边界，防止配置缓存递归依赖自身。Redis 连接仍使用已有 Redis 环境变量。

| 变量 | 默认值 | 用途 |
|---|---|---|
| `CACHE_CHECK_INTERVAL` | `5s` | 数据库修订复核间隔，运行时带抖动 |
| `CACHE_MAXIMUM_STALE` | `60s` | 超过此时间未复核时旁路共享缓存 |
| `CACHE_SOURCE_TIMEOUT` | `5s` | 缓存 miss 回源等待上限 |
| `CACHE_POLICY_LOAD_TIMEOUT_SECONDS` | `5` | 策略加载事务/SQL 超时，整数 1–60 秒，独立于业务回源 |
| `CACHE_MAXIMUM_SOURCE_LOADS` | `32` | 缓存 miss 实际回源并发上限 |
| `CACHE_LOCAL_BUDGET_BYTES` | `67108864` | 全进程 L1 估算权重上限 |
| `CACHE_MAXIMUM_SCOPES` | `4096` | 完整配置目录作用域上限 |
| `CACHE_MAXIMUM_POLICIES` | `16384` | 完整配置目录策略行上限 |

详见[动态缓存运维](../foundation/cache/operations.md)。这些变量不保存任何业务配置秘密。

## 基础能力默认提供

基础机制默认装配，详见[基础能力默认装配](./coding-standards.md#基础能力默认装配)。环境模板只保留容量、超时、资源策略、授权约束，以及需要显式连接与凭据的适配器配置。Agent 平台执行策略默认跟随 AI，部署可用 `AGENT_EXECUTION_ENABLED` 显式覆盖。IM 通过 IAM 的有效 App/租户关系和当前角色权限确定访问范围。外部知识、记忆和评测由接入方按可信上下文实施当前授权。

### 目录同步控制面

目录同步只对已注册客户端所属的 App 开放。管理员必须处于管理租户并持有 `iam:identity-sync:read/run/bind/unbind` 对应权限。新增目录不会自动授予普通角色，页面同步和身份绑定不会创建租户成员、角色或组织关系。

手动同步的 `requestId` 在来源、操作 App 和管理租户内幂等。定时任务显式选择管理租户和来源，payload 只包含 `sourceCode`。调度系统、异步任务、分页执行、租约续期和失败重试继续使用现有持久化约束，部署方需要为目录接口提供完整 URL、签名密钥和稳定命名空间。

### 外部身份扫码登录

扫码只配置 `DINGTALK_LOGIN_URL`。客户端和目录来源来自应用注册与同步配置，缺少注册或目录来源时拒绝登录。回调只接受约定的 token 参数，服务端不保存原始外部 token，也不把它传给前端。

服务根据外部 token 中的目录用户标识查找已同步或已绑定的身份，仍复核来源、客户端、用户状态、租户成员和认证版本。外部身份变更会撤销对应旧会话，原生账号资料、密码和独立原生会话保持独立。

会话创建、刷新和租户切换均在服务端复核当前注册客户端、来源策略和本地授权。回调入口设置 no-store/no-referrer，部署网关还应从访问日志中排除 query 和 request line 中的凭据。这里描述的是代码约束，不代表任何外部身份供应商已经完成真实环境验收。

### 扫码尝试与一次性换码

尝试期限 10 分钟、換码期限 60 秒，均同时受外部 token 的期限约束。服务端只保存 challenge/exchange 的 SHA-256 摘要、已匹配本地用户与认证版本，不存原始 access_token、换码或 verifier。callback 的随机 path 从数据库恢复 App/client/来源，不接受浏览器覆盖这些事实。

`/start` 与 `/exchange` 的 Origin 必须等于受控前端回调 origin，并先通过 AppClientResolver 的注册与类型验证；即使 client 目录 allowed_origins 暂为空，也不能绕过此来源绑定。换码消费在短事务独占完成后提交，后续本地授权失败或进程中断时必须重新扫码，不恢复旧代码。callback 校验失败会终结尚未校验的尝试；重复已成功 callback 不破坏可用换码。

应用为三个入口（含失败响应）设置 no-store/no-referrer；callback access_token 参数不写应用日志。正式网关同时需排除 query/request_line 凭据，参见 [Nginx 模板](../../deploy/nginx/dingtalk-callback.conf.example)，该模板覆盖整个 callback 前缀（含错误路径），并关闭可能包含完整请求行的该 location 错误日志，失败状态通过脱敏 access log 观测；另检查上游负载均衡日志。此处为部署契约及受控代码验证，不表示外部身份供应商或网关配置已验收。

### 文件解析本地备用渲染器

持久预处理默认装配，无新增模块 enabled 开关。Poppler 通过服务器 `PopplerPreprocessOperation` Bean 登记绝对可执行路径、精确版本和临时工作目录，不从 Profile 或客户端接收这些值；发布依赖检查失败时拒绝配方，不自动安装或回退。参数、预算和来源规则见[持久预处理](../foundation/file-parsing/preprocessing-recovery.md)。

文件解析资源调度默认装配（无需 enabled）：`saasforge.file-parsing.light-execution-capacity` / `heavy-execution-capacity` 默认各 2，范围 1..32；`light-maximum-input-bytes` 默认 262144，范围 1..2097152。仅可信单文本/CSV/JSON且实际字节数有界时 LIGHT；图/PDF提交时缺少可信页数/像素，保守 HEAVY，不新增文件检查 I/O。分类事实及策略摘要写入任务 payload。`resource-concurrency` 默认 4、`resource-tenant-concurrency` 默认 2、`resource-admissions-per-minute` 默认 60；速率记录获准次数，CAS竞争失利不退速率。APP 为默认池；GLOBAL共享必须由服务端 `FileParseResourceRegistration` 显式注册真实资源标识及允许 App。资源标识不得含 secret。超时/中断保守保留租约至固定截止加30秒宽限；本机制限制出站准入，不控制云服务内部并行。

多模态AI媒体身份采用服务器受理契约：新提交在原AsyncJob安全payload写入 `mediaIdentityContractVersion=1`；执行前按请求关联job、App/tenant、profileVersion及inputDigest核验。旧未标记请求需要新的AI执行时返回 `MEDIA_IDENTITY_RECONCILIATION_REQUIRED`，不在恢复时补版本，不猜测旧签名URL身份；须显式对账或新提交。已有成功stage/unit继续复用，非AI/OCR执行不要求该版本。专用受信媒体API核验当前artifact及真实文件绑定，持久稳定媒体语义并只在真实新尝试使用刷新后的URL；普通AI入口指纹语义不变。


Golden 调试没有新增 enabled 或客户端可调上限。服务器固定 Run 执行截止 30 分钟、最多 100 Case、单文件 20 MiB、Run 全部技术文件及 OUTPUT/DIFF 共 200 MiB、完成后留存 30 天；这些政策随 Run 冻结，续跑不能改写。staging 最长 15 分钟、清理宽限 60 秒、墓碑最小重查间隔 1 小时；UNKNOWN 和 Hold 保护不随这些时间自动解除。配置来源和操作边界见[Golden 契约](../foundation/file-parsing/golden-debug.md)。

资源配置通过 Spring `saasforge.file-parsing.*` 绑定。环境变量使用 `FILE_PARSING_LIGHT_EXECUTION_CAPACITY`、`FILE_PARSING_HEAVY_EXECUTION_CAPACITY`、`FILE_PARSING_LIGHT_MAXIMUM_INPUT_BYTES`、`FILE_PARSING_RESOURCE_CONCURRENCY`、`FILE_PARSING_RESOURCE_TENANT_CONCURRENCY`、`FILE_PARSING_RESOURCE_ADMISSIONS_PER_MINUTE` 和 `FILE_PARSING_RESOURCE_POLICY_GENERATION`。GLOBAL 池和 Poppler Bean 由服务端注册。测试属性 `file.parsing.test.pdftoppm` / `file.parsing.test.poppler-version` 只指定本机测试可执行文件和版本，不是生产安装或配置开关；真实二进制版本/摘要需独立记录。

资源容量变更必须同步提高 `saasforge.file-parsing.resource-policy-generation`（默认 1，正数单调增长），并协调所有节点配置。已使用池在旧租约释放/固定过期后原位升级，保留速率计数与窗口截止；旧代际节点拒绝，UNKNOWN 不提前释放。同代际修改限额仍报策略变更错误，不能靠重启反复覆盖。GLOBAL 注册策略同样显式提高 generation，并重新声明允许 App。操作步骤及迁移首个窗口保守期限见[资源池策略受控升级](../foundation/file-parsing/implementation-contract.md#资源池策略受控升级)。
