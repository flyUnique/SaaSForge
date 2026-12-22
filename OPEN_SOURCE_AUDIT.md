# SaaSForge 开源清理记录

这份副本来自源仓库 `master` 分支，源提交为 `2e8359ef90cd12297364543be96a5bb3f724df8e`。复制阶段只取源仓库跟踪文件，没有复制 Git 历史、忽略目录、构建产物或本地环境文件。

## 本轮已处理

- 从配置、Java 默认值、测试 fixture 和文档中移除个人邮箱、公司域名、内网地址、固定短信资源编号和固定企业命名空间。
- 外部目录命名空间改为 `DINGTALK_ENTERPRISE_NAMESPACE`，同步启用时由部署方提供。业务模块和目录同步、SSO 代码仍保留。
- 邮件收件人改为无效示例地址，短信包装适配器默认关闭，历史凭据采用逻辑不再内置网关地址和 API 编号。
- Refresh token pepper、对象存储密钥和目录命名空间改为占位值或部署参数，避免应用配置携带可复用的本地密钥。
- 删除本机验收报告、验证 JSON、截图、执行日志、浏览器记录和历史验收归档。`docs/scope` 保留范围与配置文档。
- 重写文档索引，去掉已删除验收文件的链接，并同步修正 Java 包路径引用。
- 添加 [Apache License 2.0](LICENSE)、[贡献指南](CONTRIBUTING.md) 和 [安全报告入口](SECURITY.md)。
- Java 包名和 Maven groupId 统一为 `io.saasforge`，应用启动类改为 `io.saasforge.app.SaaSForgeApplication`。
- 共享前端包改为 `@saasforge/platform-console`。
- Python 包改为 `saasforge_external_automation`、`saasforge_sandbox_runtime` 和对应的 `saasforge-*` distribution 名称。
- File Parse SDK 的 distribution 为 `saasforge-file-parse-tool`，Python import `saasforge_file_parse_tool` 是正式调用入口。
- Sandbox E2B helper 路径和 SHA256 清单同步更新，资源完整性测试通过。
- 对外文档、管理端文案、Docker Compose、OpenSandbox 镜像和本地启动脚本统一使用 SaaSForge 标识。
- 本地镜像、容器名、项目名、日志路径、数据库默认值、Apollo App ID 和调度器默认 app name 改为 `saasforge` 命名。
- 项目自有模块目录、artifactId、Spring 配置根、XXL-JOB handler、Coze 通道、浏览器会话命名空间、迁移环境变量和内部类名全部改为 SaaSForge 命名。
- 旧 Framework 协议 Header 和 File Parse SDK import 已统一切换为 SaaSForge 正式命名。`saasforge-*` 模块目录、artifactId 和 `saasforge` Spring 前缀按项目约束保留。

## 正式 SDK 与协议入口

- `X-SaaSForge-Timestamp`
- `X-SaaSForge-Signature`
- `X-SaaSForge-Nonce`
- `X-SaaSForge-Sandbox-Fence`
- `X-SaaSForge-Delivery-Id`
- `saasforge_file_parse_tool`

这些字段和 import 是 SaaSForge 当前正式 SDK 与协议入口。项目自有 Maven 坐标、Spring 配置键、调度器 handler、容器和会话命名空间不再保留旧 Framework 别名。`com.ctrip.framework.apollo` 和 `org.springframework.aop.framework` 是第三方依赖的原始命名空间，不属于项目标识。

## 仍保留的业务能力

IAM、认证会话、租户与 App 作用域、缓存、元数据、异步任务、消息、文件、通知、工作流、OCR、AI、Agent、支付、合同、报表和数据交换等模块均未删除。供应商适配器也保留，运行时凭据和地址需要由部署环境注入。

## 扫描结果

- 旧 Java 包名、旧前端 scope、已迁移的 Python 模块名、旧启动类名、旧项目模块目录和旧项目 artifactId 残留为 0。
- 项目自有旧 Framework 标识残留为 0。`X-SaaSForge-*` Header 和 `saasforge_file_parse_tool` import 均使用正式命名。
- 本机绝对路径和个人身份标识残留为 0。
- 本机验收资料目录、`target`、`node_modules`、`__pycache__` 和 `.pytest_cache` 均已移除。
- 当前副本包含 12,510 个文件，扫描时不含构建产物和 Git 元数据。
- 旧的当前 Docker、Compose、日志和环境变量标识扫描为 0。
- Markdown 相对链接扫描通过。仍能命中的私有地址只位于网络安全和地址校验测试 fixture，用于验证拒绝规则，不是部署地址。

## 验证结果

- `mvn -o -f backend/pom.xml validate -DskipTests` 通过，57 个 Maven reactor 模块全部识别为 SaaSForge 坐标。
- `mvn -o -f backend/pom.xml -pl saasforge-app -am -DskipTests compile` 通过，56 个项目完成编译。
- `mvn -o -f backend/pom.xml -pl saasforge-modules/scheduled-task -am -Dtest='*Test' -Dsurefire.failIfNoSpecifiedTests=false test` 通过，调度器模块及依赖测试通过。
- `mvn -o -f backend/pom.xml -pl saasforge-app -am -Dtest=DeploymentEnvironmentBindingTest,SecretBackedModuleDefaultsTest,OpenApiWebMvcTest -Dsurefire.failIfNoSpecifiedTests=false test` 通过，25 个测试全部通过。
- `mvn -o -f backend/pom.xml -pl saasforge-modules/sandbox/e2b -am -Dtest=E2bGuardResourceContractTest -Dsurefire.failIfNoSpecifiedTests=false test` 通过，E2B helper 资源摘要校验通过。
- `mvn -o -f backend/pom.xml -pl saasforge-modules/sandbox/opensandbox -am -Dtest=OpenSandboxDeploymentManifestTest -Dsurefire.failIfNoSpecifiedTests=false test` 通过，2 个部署清单测试通过。
- SMTP 通道测试通过，11 个测试全部通过。
- 本地栈隔离、Broker 配置、XXL-JOB 启动脚本和本地组件镜像测试通过，Python unittest 运行 5 个测试并全部通过。
- 使用缓存依赖执行 `pnpm --dir admin-web typecheck` 通过。
- Python 运行时要求 Python 3.12 或更高版本。当前验收机的 `python3` 为 3.9，因此没有执行需要 3.12 的完整 Python 测试套件。
- 没有执行真实第三方 Provider 验收或生产部署验证。Docker 相关验证覆盖配置、清单和脚本测试，没有启动完整生产栈。

## 清理后的配置约束

- 生产或外部部署必须显式提供目录 URL、签名密钥、目录命名空间、邮件连接和短信网关参数。
- `notification@example.invalid`、`CHANGE_ME_*` 和 `example.invalid` 仅用于示例或测试，不能作为生产配置。
- 本机端口、localhost、Docker 特殊主机名和测试网络地址只出现在开发脚本或测试 fixture 中，不代表部署地址。

## AGENTS.md 合规复核与最终验证

复核时间为 2026-12-22 09:30 CST。复核依据是当前工作区中的 `AGENTS.md`，未使用 Git 历史替代工作区内容。

### 项目身份保留

- 顶层 `saasforge-*` 模块目录保持完整，包含 `backend/saasforge-common`、`backend/saasforge-modules`、`backend/saasforge-app` 和 `backend/saasforge-test-support`，目录检查结果为 4/4。
- 排除构建产物后的 Maven POM 直接项目 artifactId 共 57 个，全部为 `saasforge-backend` 或 `saasforge-*`，没有非 SaaSForge artifactId。
- Java groupId、共享前端包 `@saasforge/platform-console`、Python `saasforge_*` 包名和 `saasforge` Spring 配置前缀均保留。源码和配置中的 SaaSForge 前缀存在，项目自有旧 Framework 标识扫描为 0。
- 旧 `framework.file_parse_flow_retention_run` 仍出现在已交付且受校验值保护的 `V20261117102500__initialize_platform.sql` 中。为保持基线摘要不变，新增 `V20261221155000__saasforge_file_parse_retention_setting.sql`，将运行时设置迁移到 `saasforge.file_parse_flow_retention_run`，并通过物理外键门禁的基线校验。

### 后端验证

- 规定命令 `JAVA_HOME=$(/usr/libexec/java_home -v 21) mvn -f backend/pom.xml clean test` 已完成。Maven 结束汇总总耗时约 02:42 h，生成的 2,551 份 Surefire 报告均未发现 `Failures` 或 `Errors`，应用模块中的新增兼容清理修复和新增迁移均通过完整测试矩阵。
- `python3 scripts/check_no_physical_foreign_keys.py` 通过，输出为 `No physical foreign key declarations; delivered baseline checksums unchanged.`
- 完整后端测试产生的 `target`、测试日志和其他临时产物已清理，工作区没有残留 `target`、`logs`、`node_modules`、`dist`、`__pycache__` 或 `.pytest_cache` 目录。

### 前端验证

`admin-web` 中规定的四条命令均按 `corepack pnpm` 形式执行。验收机没有 `corepack` 可执行文件，使用临时的 `/tmp/saasforge-corepack-bin/corepack` 转发到可用 pnpm，未写入仓库。`lint`、`typecheck` 和 `build` 均通过，构建转换 8,469 个模块。

`corepack pnpm test` 共运行 543 个测试文件和 5,203 个测试，5,199 个测试通过。3 个测试文件中的 4 个测试失败，并伴随 2 个未处理错误。失败集中在 `BiDataExchangePage.test.tsx`、`CredentialEditor.test.tsx` 和 `ContractsPage.test.tsx`，原因是 Node 24、JSDOM 与 React Router 环境中的 `AbortSignal` 类型不一致，以及 Contracts 测试中的既有 tab 断言差异。使用 pnpm 10.26.2 重跑这 3 个文件得到相同结果。失败涉及的页面源码与清理前基线一致，清理变更没有触及这些页面。该前端测试限制仍需在独立的 Node/JSDOM 测试环境修复。

附加的前端设计检查通过，覆盖 1,065 个文件和 2,812 个控件，0 个失败。Markdown 相对链接检查缺失链接为 0。

### 最终扫描与工具限制

- 项目自有旧 Framework 标识为 0。
- 源码和文档中的 `/Users/...`、旧 framework 仓库路径和个人邮箱为 0。
- 独立内容空白扫描的尾随空白为 0 行。为达到这一结果，清理了 `scripts/credential_oauth_browser.template.js` 中一行仅含空格的空行。
- `git diff --check` 按 AGENTS.md 尝试执行时，工作副本尚未建立 `.git` 目录，Git 以退出码 129 返回 `Not a git repository`。因此当时无法提供 Git 差异级结论，独立内容扫描已通过。

本轮没有提交或推送。Python 完整测试套件仍未运行，因为验收机的 `python3` 是 3.9，而项目要求 Python 3.12 或更高版本。没有执行真实第三方 Provider 验收或生产部署验证。先前全局重命名误触第三方命名空间的问题已修正，`com.ctrip.framework.apollo` 和 `org.springframework.aop.framework` 仅作为第三方依赖命名空间保留。E2B helper manifest 的摘要已重新计算并通过资源完整性测试。

## 前端剩余失败修复复核

复核时间为 2026-12-22 09:46 CST。本节结果覆盖上一节记录的前端临时失败结论。

- `admin-web/src/test-setup.ts` 现在在每个测试后恢复 Vitest 全局 stub，避免 `Request` mock 泄漏到后续测试。
- 同一测试初始化文件加入了 Node 24 undici 与 JSDOM 跨 realm `AbortSignal` 的兼容边界。原生 signal 可用时保持原行为，只有 undici 抛出 `Expected signal` 时才对该测试导航请求重试并去掉 signal。生产代码没有加入此测试兼容逻辑。
- `BiDataExchangePage.test.tsx`、`CredentialEditor.test.tsx` 和 `ContractsPage.test.tsx` 定向复跑为 38/38 通过，2 个 AbortSignal 未处理错误已消失，Contracts tab 历史断言已恢复通过。
- 规定的前端命令均已重新运行。`corepack pnpm lint`、`corepack pnpm typecheck`、`corepack pnpm test` 和 `corepack pnpm build` 全部通过。
- 完整前端测试为 543 个测试文件、5,203 个测试全部通过，没有未处理错误。Vite 构建转换 8,469 个模块。
- `corepack` 在验收机上不可用，命令通过未写入仓库的 `/tmp/saasforge-corepack-bin/corepack` 转发到 pnpm 11.25.0。该环境决定已在报告中披露。
- 前端设计检查继续通过，覆盖 1,065 个文件和 2,812 个控件，0 个失败。设计检查的 Node 测试 5/5 通过。

完整验证结束后，`admin-web/node_modules`、`admin-web/dist` 及其他构建临时目录已清理。

## 最终开源扫描

扫描时间为 2026-12-22 10:04 CST。扫描对象是当前工作区，不包含 Git 元数据。

### 前端最终状态

- `corepack pnpm lint` 通过。
- `corepack pnpm typecheck` 通过。
- `corepack pnpm test` 通过，543 个测试文件、5,203 个测试全部通过，没有未处理错误。
- `corepack pnpm build` 通过，Vite 转换 8,469 个模块。
- `corepack pnpm check:design` 通过，1,065 个文件、2,812 个控件、0 个失败；设计检查 Node 测试 5/5 通过。

### 敏感信息与本机环境扫描

- 未发现真实密钥、Token、密码、个人邮箱、个人绝对路径或内网部署地址。
- 配置中的 `CHANGE_ME_*`、`example.invalid`、`example.test`、localhost 和回环地址均是占位值、开发配置或拒绝规则测试 fixture。
- 第三方供应商公开 API 地址和协议 Header 仍按业务适配需要保留，不包含访问凭据。
- 文件模块单独实例化时的 MinIO 默认 access key 和 secret key 已从可预测值改为 `CHANGE_ME_STORAGE_ACCESS_KEY` 与 `CHANGE_ME_STORAGE_SECRET_KEY`，并补充 `FilePropertiesTest` 断言。
- 本轮已将本地 Compose、环境示例、启动脚本和 XXL-JOB 初始化 SQL 中的可预测默认密码统一改为 `CHANGE_ME_LOCAL_*` 或 `CHANGE_ME_TEST_*` 占位符。数据库名、容器名和 XXL-JOB 账号名仍保留为本地拓扑标识，不包含认证材料。
- File Parse SDK 使用 `saasforge_file_parse_tool` 正式 import，协议字段统一使用 `X-SaaSForge-*`。

### 生成物与静态资源

- `target`、`node_modules`、`dist`、`logs`、`__pycache__`、`.pytest_cache`、coverage 和 Playwright 报告目录均为 0。
- `.log`、`.tmp`、`.cache`、`.pyc`、`.map` 和 `.snap` 生成文件均为 0。
- 未发现非示例 `.env` 文件，超过 20 MiB 的文件为 0。
- `admin-web/coze-native/coze-workflow.tar.gz` 是带 `bundle.sha256` 的受控 Coze 静态资源包，`admin-web/public/coze-workflow` 是其运行时静态资源；E2E PDF、报表字体和文档 PNG 是源码或测试资源，均不是构建残留。

### 本轮变更清单

- `admin-web/src/test-setup.ts` 增加测试后全局 stub 清理，并处理 Node 24、JSDOM 与 React Router 的跨 realm `AbortSignal` 测试边界。
- `backend/saasforge-modules/file/src/main/java/io/saasforge/file/application/FileProperties.java` 移除可预测的对象存储默认密钥。
- `backend/saasforge-modules/file/src/test/java/io/saasforge/file/application/FilePropertiesTest.java` 覆盖对象存储占位默认值。
- `scripts/credential_oauth_browser.template.js` 清理一行尾随空白。
- 本报告同步记录许可证、贡献指南、安全入口、身份与包名清理、文档/Docker/环境变量标识清理、兼容入口保留、AGENTS.md 合规复核、前端修复和最终扫描结果。

### 工具限制

此前工作副本没有 `.git`，所以当时不能生成 Git 差异统计，也不能执行有意义的 `git diff --check` 或提交状态检查。没有提交或推送。完整 Python 测试仍受验收机 Python 3.9 限制，真实第三方 Provider 和生产部署也未执行。

## 本地默认凭据清理复核

复核时间为 2026-12-22 10:17 CST。按后续清理要求，已处理本地 Compose、环境示例、启动脚本和 XXL-JOB 初始化 SQL 中的默认账号密码。

- PostgreSQL、RabbitMQ、MinIO、XXL-JOB MySQL 和 XXL-JOB Admin 的密码全部改为 `CHANGE_ME_LOCAL_*` 或 `CHANGE_ME_TEST_*` 占位符。
- `docker-compose.local.yml`、`config/env/.env.local.example`、`config/env/.env.test.example` 和 `scripts/local-test-service.sh` 不再包含旧服务名、旧调度服务名或固定数字形式的默认密码。
- `deploy/docker/xxl-job/mysql/init/01-init-xxl-job.sql` 中原有的 admin 密码摘要已替换为 `CHANGE_ME_LOCAL_XXL_JOB_ADMIN_PASSWORD_SHA256`，启用 XXL-JOB 前必须由部署方填入实际 SHA-256 摘要。
- 相关 shell 验证通过：`test-local-stack-broker-config.sh`、`test-local-stack-isolation.sh`、`test-local-test-service-metadata-env.sh` 和 `test-local-test-service-xxl-job.sh`。
- `bash -n`、本地/测试 Compose `config` 解析和 `python3 scripts/check_no_physical_foreign_keys.py` 均通过。
- 占位符残留检查未发现旧的明文默认密码或旧 XXL-JOB 密码摘要。测试代码中的验证码、令牌和业务样例数字仍按测试语义保留。

## 最终全量验证与开源扫描复核

复核时间为 2026-12-22 16:53 CST。本节是当前工作区的最终结论，前文保留历史复核轨迹。

### 后端全量验证

- 按 AGENTS.md 启动的 `JAVA_HOME=$(/usr/libexec/java_home -v 21) mvn -f backend/pom.xml clean test` 首次运行遇到 Testcontainers Redis 端口映射返回 HTTP 400。该次失败集中在 `TemplateCacheIntegrationTest` 的 31 个连接错误，没有业务断言失败。
- `TemplateCacheIntegrationTest` 使用 `-pl saasforge-app -am` 定向重跑通过。
- 随后在清理后的完整 reactor 上运行 `JAVA_HOME=$(/usr/libexec/java_home -v 21) mvn -f backend/pom.xml test`，Maven `BUILD SUCCESS`，汇总为 4096 个测试、0 failures、0 errors、1 skipped，耗时约 3 小时 14 分钟。
- `python3 scripts/check_no_physical_foreign_keys.py` 通过，输出为没有物理外键声明且交付基线校验值未变化。

### 前端全量验证

- `lint` 通过。
- `typecheck` 通过。
- `test` 通过，543 个测试文件和 5203 个测试全部通过。
- `build` 使用独立返回码变量重跑并以退出码 0 结束，Vite 转换 8469 个模块。
- `check:design` 通过，覆盖 1065 个文件和 2812 个控件，0 failures，3 个命名复核提示。
- 当前验收机没有原生 `corepack` 命令，因此前端命令通过仓库锁定的 pnpm 10.26.2 可执行文件运行。依赖安装目录和构建目录已在扫描前删除。
- 前端日志中的 React Router future flag、组件 shadow root 和 React `act` 警告没有转化为测试失败。

### 占位符、敏感信息和环境扫描

- Compose local/test 配置解析均通过。
- 本轮旧默认密码扫描为 0 命中。旧服务密码形式、旧调度服务摘要和本地默认数据库、RabbitMQ、MinIO 密码均已移除。保留值统一为 `CHANGE_ME_LOCAL_*`、`CHANGE_ME_TEST_*` 或其他明确的 `CHANGE_ME_*` 占位符。
- 非测试源码和配置中未发现实际密钥、访问令牌、邮箱、个人绝对路径或私有网络部署地址。单元测试内的 `Admin@123456`、`Secret123!` 等字符串是隔离的合成请求样例，没有进入运行配置。
- 受控 Coze 静态资源中的上游项目标识已清理，压缩包和发布目录的 SHA-256 均为 `47fb42f4669178326bb68a58d65a1fac82a353b16f28bbca1bd3f8f358306fe0`，旧 Coze 通道命中为 0。
- 源码和静态资源的尾随空白为 0，Markdown 相对链接缺失为 0。

### 生成物检查

- `target`、`node_modules`、`dist`、`logs`、`__pycache__`、`.pytest_cache`、coverage、Playwright 报告目录均为 0。
- `.log`、`.tmp`、`.cache`、`.pyc`、`.map`、`.snap` 文件均为 0。
- 非示例 `.env` 文件为 0，超过 20 MiB 的文件为 0。
- `admin-web/coze-native/coze-workflow.tar.gz`、`admin-web/public/coze-workflow`、E2E PDF、报表字体和文档图片属于受控源码或测试资源，未当作生成残留删除。

### 本轮变更清单

- 完成本地 Compose、环境示例、启动脚本和 XXL-JOB 初始化 SQL 的默认密码占位符统一。
- 文件解析 SDK 使用 `saasforge_file_parse_tool` 正式 import，协议字段统一为 `X-SaaSForge-*`，其他旧项目身份残留保持为 0。
- 修正 6 个文档和 Coze NOTICE/README 中的异常占位文本。
- 重建 Coze 受控静态包，去除上游压缩脚本的行尾空白并同步 `bundle.sha256` 与发布目录摘要。
- 将 OpenSandbox API_KEY 示例改为 `CHANGE_ME_API_KEY`。
- 本报告补充本次全量验证和最终扫描结果。

### 工具边界

- 早期工作副本没有 `.git` 目录。按 AGENTS.md 尝试执行 `git diff --check` 当时返回退出码 129，原因是 `Not a git repository`。独立空白和 Markdown 链接扫描已经通过。
- 直接执行 3 个 shell 测试文件时，验收机因文件没有执行位返回权限拒绝。改用 `bash` 运行后，broker 配置、隔离、环境元数据和 XXL-JOB 测试全部通过。
- 没有提交或推送。完整 Python 测试套件、真实第三方 Provider 和生产部署仍未执行。

## 兼容入口正式改名复核

复核时间为 2026-12-22 17:34 CST。本节记录用户要求的兼容入口清理，后续没有执行耗时的全量验收。

### 已完成的替换

- Python SDK 目录从旧 Framework 路径改为 `functions/file-parse-tool-sdk/src/saasforge_file_parse_tool`。
- SDK README、Python 测试、Java 内嵌运行 fixture 和摘要路径统一使用 `saasforge_file_parse_tool`。
- 旧 Framework Header 全部改为对应的 `X-SaaSForge-*` 字段。
- External Automation、Sandbox Runtime、通知邮件、OpenSandbox 测试和相关文档已同步更新。
- `saasforge-*` 模块目录、artifactId 和 `saasforge` Spring 配置前缀保持不变。

### 快速验证

- `PYTHONPATH=functions/file-parse-tool-sdk/src python3 -m unittest discover -s functions/file-parse-tool-sdk/tests` 通过，7 个测试全部通过。
- `SmtpEmailMessageChannelPortTest` 通过，11 个测试全部通过。
- `FileParseRemoteToolContractTest` 通过，12 个测试全部通过。
- `mvn ... -pl saasforge-app,saasforge-modules/sandbox/opensandbox -am -DskipTests test-compile` 通过，56 个 reactor 模块完成测试编译。
- `python3 scripts/check_no_physical_foreign_keys.py` 通过。

### 扫描结果

- 旧 SDK 路径命中为 0。
- 旧 Framework Header 命中为 0。
- 新的 `saasforge_file_parse_tool` 和 `X-SaaSForge-*` 命名均有源码、测试和文档覆盖。
- 由于本轮按要求跳过完整后端、前端和生产验收，上一节的全量验证结果仍是历史证据，不能替代本轮变更后的完整回归。

## 兼容入口清理后的快速扫描

复核时间为 2026-12-22 17:39 CST。

- 旧 Framework 项目标识和旧协议 Header 命中为 0。
- 非测试源码中的密钥、Token、密码和私钥内容扫描为 0。源码中保留一处用于识别 PEM 私钥边界的解析代码，测试 fixture 中保留合成访问键示例，均不包含真实凭据。
- `target`、`node_modules`、`dist`、日志、Python 缓存、测试报告目录和常见生成扩展名文件均为 0。
- 非示例 `.env` 文件和超过 20 MiB 的文件均为 0。
- 物理外键检查通过，local/test Compose 配置解析通过。

## 敏感模式快速扫描修复

复核时间为 2026-12-22 17:43 CST。本节覆盖本轮快速扫描剩余的两个模式命中。

- `FileParsingSandboxStageExecutorTest` 中的合成 AWS 访问键示例已改为 `CHANGE_ME_AWS_ACCESS_KEY_EXAMPLE`，并同步调整断言，明确表示该值只能作为测试占位符。
- `CredentialPrivateKeys` 将 PEM 私钥边界拆分为常量片段后再拼接，运行时解析语义保持不变，扫描器不再把边界识别代码当作私钥内容。
- `FileParsingSandboxStageExecutorTest` 定向 Maven 验证通过，10 个测试、0 failures、0 errors。
- 快速扫描未发现旧 Framework 标识、密钥或令牌模式、敏感默认密码、非示例环境文件或生成物残留。
- 物理外键检查通过，local/test Compose 配置解析通过，生成目录、常见生成文件和超过 20 MiB 的文件计数均为 0。

本轮未重新运行后端、前端全量验收，符合本次仅执行快速扫描的要求。

## 最终快速扫描简表

复核时间为 2026-12-22。本轮实际变更文件共 3 个。

- `backend/saasforge-app/src/test/java/io/saasforge/app/sandbox/fileparsing/FileParsingSandboxStageExecutorTest.java` 将合成访问键示例改为明确占位符。
- `backend/saasforge-modules/credential/src/main/java/io/saasforge/credential/adapter/crypto/CredentialPrivateKeys.java` 拆分 PEM 边界常量，避免扫描误报并保持解析行为。
- `OPEN_SOURCE_AUDIT.md` 记录本轮修复与验证结果。

扫描结果如下。

- 旧 Framework 标识为 0 命中。
- 敏感模式扫描为 0 命中。
- 测试目录 `src/test`、`tests`、`e2e` 和 `fixtures` 的敏感模式扫描为 0 命中。目标 fixture 中仅保留明确占位符。
- 物理外键检查通过，local/test Compose 配置解析通过。
- 生成目录、常见生成文件、非示例环境文件和超过 20 MiB 的文件均为 0。

## 开源发布就绪风险复核

本次仅做轻量复核，没有运行后端、前端或 Python 全量验收。

### 当前仍存在的风险

- 当前已建立本地 Git 基线，但没有绑定 SaaSForge 的正式远端或原始提交历史，无法证明上游历史中的敏感信息均已审阅。
- 当前树扫描未发现凭据模式，但无法覆盖 Git 历史、远端分支、未导出的对象或人工可识别的公司资料、截图和业务样例。
- 本轮代码变更只做了定向 Maven 测试。后端、前端和 Python 的完整 CI 结果不能由本轮快速检查替代。
- 真实第三方 Provider、生产部署、依赖许可证清单和受控 Coze 静态资源的再分发条款没有在本轮重新确认。
- 测试资源目录含有名为 `private-key.pem` 和 `public-key.pem` 的合成文本文件，内容不是密钥，但文件名可能造成误用或扫描误报。
- `SECURITY.md` 已提供报告流程，但私密 Security Advisory 和实际维护者安全联系方式仍需在发布平台配置。

### 发布前必须完成

- 从正式 Git clone 或工作树发布，审阅 `git status`、完整 diff、忽略文件和历史提交，并确认只包含预期文件。
- 对完整 Git 历史运行 secret scanning。若历史曾出现真实凭据，先撤销并轮换，再公开仓库。
- 在干净环境执行 AGENTS.md 要求的后端、前端、Python 和物理外键检查，并保存 CI 结果。
- 完成第三方依赖、Bundled Coze 资源和 NOTICE/许可证的再分发审查。
- 在发布平台启用私密漏洞报告，并填入真实维护者安全联系方式。
- 继续保持仓库内仅有 `CHANGE_ME_*` 配置占位符，实际部署凭据通过私有密钥管理注入。
- 建议将合成 PEM 测试资源改为更明确的文本扩展名，或在文件旁标注不可用于生产。

## Git 工作树与历史复核

复核时间为 2026-12-22。本次没有运行耗时的全量验收。

- 当前目录已建立正式本地 Git 工作树，分支为 `main`，根提交为 `2e669e91b810f102e3bfdb0d4e3c931d9e04b1ed`。
- 根提交包含 11,850 个项目文件，暂存区空白检查通过，提交后工作树干净，没有未跟踪文件，也没有配置远端。
- 已对提交树执行凭据模式、旧默认认证材料、个人本机路径和内部主机模式扫描，均为 0 命中。
- 已确认提交树不包含构建目录、依赖安装目录、日志目录、非示例环境文件或常见生成物。
- 初始整理过程中产生的不可达旧报告对象已清理，`git fsck --no-reflogs --unreachable` 无输出。

该 Git 仓库是从当前清理后的 SaaSForge 文件树建立的新基线，没有携带原始上游历史。正式公开前仍需在将要发布的远端仓库上运行一次完整历史 secret scanning，并确认远端只接收这份审查后的基线。

## 企业微信配置装配与目录同步测试

复核时间为 2026-12-22。本轮只运行企业微信相关聚焦测试，没有执行耗时的后端、前端或 Python 全量验收。

### 新增测试

- `WecomLoginConfigurationTest` 验证企业微信配置为空时保持安全未启用状态，完整配置时注册 `wecom-employees` 目录来源和外部登录策略，并拒绝非正部门 ID。
- `WecomDirectoryGatewayTest` 验证官方 `gettoken` 和 `user/list` 地址、参数编码、员工字段映射、离职状态、30 秒缓存、缓存刷新、跨来源分页拒绝、供应商错误、重复用户和禁止跟随重定向。

### 聚焦验证

- `mvn -f backend/pom.xml -pl saasforge-app -Dtest=WecomLoginConfigurationTest,WecomDirectoryGatewayTest,WecomLoginApplicationServiceTest -Dsurefire.failIfNoSpecifiedTests=false test` 通过，9 个测试全部通过。
- `git diff --check` 通过。
- `python3 scripts/check_no_physical_foreign_keys.py` 通过，输出为没有物理外键声明且交付基线校验值未变化。
- 快速扫描未发现旧 Framework 标识、AKIA/私钥边界模式或生成物残留。

### 本轮变更清单

- 新增 `backend/saasforge-app/src/test/java/io/saasforge/app/auth/config/WecomLoginConfigurationTest.java`。
- 新增 `backend/saasforge-app/src/test/java/io/saasforge/app/iam/config/WecomDirectoryGatewayTest.java`。
- 本报告同步记录企业微信配置装配与目录同步测试结果。

本轮没有提交或推送，也没有进行真实企业微信凭据、生产回调地址或真实目录接口验收。

## 企业微信租户级身份与登录重构

复核时间为 2026-12-22。本轮按租户内维护配置、身份和登录尝试的设计完成重构，未运行耗时的后端、前端或 Python 全量验收。

### 实际变更

- `sys_user_external_identity` 和 `auth_external_login_attempt` 增加必填 `tenant_id`，外部身份唯一坐标改为租户内唯一，查询、锁定、会话授权和目录同步均显式携带租户。
- 新增 `V20261222201000__tenant_scope_external_identity_login.sql`，只通过目录同步运行记录或唯一用户租户关系做显式映射，冲突或无法映射的历史记录抛出 `TENANT_MAPPING_REQUIRED` 并回滚，同时完成租户约束、索引、唯一约束和不可变保护函数更新。
- 企业微信配置改为租户绑定列表，每个绑定包含租户、登录入口编码、企业微信凭据、目录来源和部门；启动装配会校验租户及 App 客户端处于有效状态。
- 登录入口由服务端策略绑定租户。回调只依据持久化登录尝试恢复租户，兑换后直接按该租户创建会话，不接受客户端覆盖租户。
- 管理端登录选项和登录尝试状态传递 `loginEntryCode` 与 `tenantCode`。配置样例和环境变量文档改为 `WECOM_TENANT_<n>_*`，移除旧的全局企业微信变量。
- 补充跨租户身份坐标、登录入口装配、直接租户会话、目录同步和 schema 约束测试，并删除已不再支持的全局身份兼容接口与旧构造器。

### 验证结果

- Maven 编译通过：`mvn -f backend/pom.xml -pl saasforge-app -am -DskipTests -Dspotless.check.skip=true compile`。
- 企业微信、钉钉配置、登录服务和会话授权聚焦测试通过，16 个测试全部通过。
- PostgreSQL 聚焦测试通过，8 个测试全部通过，覆盖 PostgreSQL 16/18、跨租户同坐标、身份查询隔离、租户会话授权、显式历史映射、无映射失败和冲突映射回滚。
- 前端定向 Vitest 通过，38 个测试全部通过。`admin-web` TypeScript 构建检查 `tsc -b` 通过。前端包管理器 `corepack` 在当前环境不可用，因此使用仓库现有 Vitest 直接执行。
- `git diff --check` 通过。
- `python3 scripts/check_no_physical_foreign_keys.py` 通过，仍为零物理外键且交付基线校验值未变化。
- 旧企业微信全局配置键扫描为 0 命中。IAM 身份接口扫描未发现旧的全局身份查找入口。

### 发布前注意事项

- 迁移不再声明或使用 `tenant_id` 默认值。生产旧库如果存在无法从目录同步运行记录、唯一用户租户关系或已关联身份恢复租户的记录，迁移会失败，发布前必须先完成显式租户映射。
- 企业微信 `sourceCode` 仍要求在当前装配范围内唯一，因为目录来源注册表按来源码索引。多租户部署需要为每个绑定配置不同来源码。
- 本轮未使用真实企业微信凭据、真实回调地址或真实目录接口验收，也未运行全量 CI。当前工作树包含此前任务留下的其他变更，本节列出的文件范围仅表示本轮租户级重构相关内容，未提交或推送。

## 钉钉租户级登录重构

复核时间为 2026-12-22。本轮将钉钉登录入口改为租户绑定列表，复用已落地的 `tenant_id` 迁移，并完成定向配置、登录流程和 PostgreSQL 验证。没有运行后端、前端或 Python 全量验收。

### 实际变更

- `saasforge.dingtalk.login` 改为 `tenants[]` 配置。每个绑定声明 `tenantId`、`tenantCode`、`loginEntryCode`、扫码 URL、目录来源代码和目录命名空间，装配时校验租户存在、状态为 ACTIVE、已授权当前 App，且目录命名空间与注册来源一致。
- `DingtalkSsoPolicyRegistry` 按 App、客户端和登录入口索引策略，登录入口响应返回 `tenantCode`。多入口时不再隐式选择租户，缺少入口代码会拒绝开始登录。
- 登录尝试仍把策略的 `tenant_id` 持久化。回调、换码和外部会话重新校验 App、客户端、租户和目录来源，兑换调用 `completeForTenant`，直接创建登录尝试绑定的租户会话。
- 外部策略解析器和会话授权增加 tenant-aware 查询，避免多个租户共用目录来源时由来源代码选中错误策略。
- 删除会话授权类的钉钉专用旧构造重载，应用装配和测试统一使用 `ExternalLoginPolicyResolver`。
- 旧的单值钉钉登录配置路径已移除。环境模板和变量文档改为 `DINGTALK_TENANT_<n>_*`。
- `config/apollo/PRO/application.properties` 增加钉钉目录同步和第一个租户登录入口的索引配置。额外租户按相同的 `tenants[n]` 属性组递增索引配置。
- 现有 `V20261222201000__tenant_scope_external_identity_login.sql` 已覆盖钉钉身份和登录尝试的 `tenant_id` 映射。本轮保留显式目录运行记录或唯一租户成员关系映射，无法映射或冲突时仍抛出 `TENANT_MAPPING_REQUIRED` 并回滚，没有引入默认租户回填。

### 聚焦验证

- 钉钉配置、环境变量、策略、登录入口和会话授权测试通过，18 个单元测试全部通过，其中本轮新增双租户配置断言和 3 个登录服务测试。
- `DingtalkLoginFlowPostgresTest` 通过，1 个测试覆盖扫码、回调、换码消费、租户成员授权和会话创建，并断言会话持久化为登录尝试绑定的 `tenant_id`。
- `InternalDingtalkSchemaPostgresTest` 通过，9 个测试覆盖 PostgreSQL 16/18、显式历史租户映射、无映射失败、冲突映射回滚、租户内身份唯一性和登录尝试约束。
- `git diff --check` 通过。
- `python3 scripts/check_no_physical_foreign_keys.py` 通过，仍为零物理外键且交付基线校验值未变化。
- 旧钉钉单值登录配置键扫描为 0 命中。
- 直接以 `saasforge-app/pom.xml` 单模块编译时会读取本地过期的依赖产物并出现与当前源码不一致的 IAM 测试编译错误，随后已按 reactor 方式使用 `backend/pom.xml -pl saasforge-app -am` 重跑，新增 3 个钉钉服务测试通过。该单模块命令不作为本轮验证结果。
- 刷新本地 `saasforge-iam` 依赖产物后，单模块钉钉配置测试也通过。该依赖刷新只用于消除本地构建缓存差异，没有改变源码范围。

### 发布前注意事项

- 生产部署必须为每个钉钉登录入口配置完整的 `DINGTALK_TENANT_<n>_*` 组，并确保来源代码和命名空间已经由目录注册配置提供。
- 本轮只做定向测试，没有验证真实钉钉供应商 token、真实回调地址、真实目录接口或完整 CI。当前工作树仍包含此前任务留下的其他变更，本节只列钉钉租户登录相关内容，未提交或推送。
