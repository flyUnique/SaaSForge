# 通用受控 HTTP 能力 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 将 HTTP Profile 管理与单次请求执行抽为独立能力，并完成定时任务首个接入。

**Architecture:** 新增 saasforge-http-client，按 core/port/adapter 组织。Profile 精确按 App/租户隔离，HTTP 执行返回有界原始响应，调度和业务状态仍属于调用模块。app 暴露独立管理 API，控制台提供独立管理页面。

**Tech Stack:** Java 21、Spring Boot 4、MyBatis-Plus、PostgreSQL/Flyway、Apache HttpClient 5、Jackson 3、React/TypeScript、Ant Design。

**Spec:** [已批准设计](../specs/2026-11-05-http-client-capability-design.md)

## Global Constraints

- 模块 `saasforge-http-client`，包 `io.saasforge.httpclient`；不依赖 app 或其他调用能力模块。
- Profile 继续使用精确 `(appId, tenantId, profileId)`；维护主体只允许可信 SYS_USER。
- 认证 NONE/BEARER_TOKEN/API_KEY；凭据绑定 App、租户、Profile、origin、authType 和 secretRef。
- HTTPS、固定已批准 DNS、原主机 TLS、禁止自动重试/重定向/代理/Cookie；方法 GET/POST/PUT/PATCH/DELETE。
- 请求上限 2 MiB；响应默认 1 MiB、硬上限 16 MiB；超时 1..300 秒；DNS 2 秒。
- 新 API `/api/v1/http-endpoint-profiles`；权限 `http-client:profile:read/write/private-network`；对外 ID/CAS 均为字符串。
- 保留 `scheduled-http-callback`、`scheduled_task`、规范字符串 payload.profileId；UNKNOWN 不自动重发。
- migration 只追加；原 ID/配置保留；不伪造未知历史作者；无物理外键；无旧 API/类型兼容。
- 用户已批准设计并授权实施；计划在本会话直接执行，不再次请求相同实施授权。

## Review Focus

- 同 App 不同租户、同租户不同 App 的相同 code/Profile/secretRef，必须无法串读或解析他方凭据；Task 1/2 验证。
- 编码路径穿越、重复大小写 Header 和认证覆盖，必须在 transport 前拒绝；Task 2 验证。
- 已返回状态但正文过大与已发送后超时必须区分，后者不导致定时任务再次发送；Task 2/3 验证。
- 历史缺维护人配置不能伪造作者，修改要保留创建事实并写真实修改人；Task 1/5 验证。
- Profile 无 read 权限、选项超过一页及会话切换，计划编辑不能绕过权限或回写旧会话；Task 4 验证。

## File Structure

- `backend/saasforge-modules/http-client/pom.xml`：独立模块与依赖。
- `.../httpclient/core/model/HttpEndpointProfile.java`、`HttpCallContext.java`、`HttpCallRequest.java`、`HttpCallResponse.java`、`HttpCallException.java`：模型与契约。
- `.../httpclient/core/service/HttpEndpointProfileService.java`、`HttpInvocationService.java`：管理和执行协调。
- `.../httpclient/port/HttpEndpointProfileRepository.java`、`HttpCredentialResolver.java`、`HttpTransport.java`、`HttpDnsResolver.java`：基础设施端口。
- `.../httpclient/adapter/persistence/mybatis/httpprofile/`：迁出的持久化实现，表名 http_endpoint_profile。
- `.../httpclient/adapter/http/`、`adapter/credential/`、`autoconfigure/`：固定目标网络发送、凭据授权和默认装配。
- `backend/saasforge-common/.../common/http/`：迁出的共享网络技术实现及原 app 使用点导入调整。
- `backend/saasforge-app/.../httpclient/web/HttpEndpointProfileController.java`：独立管理 API。
- `backend/saasforge-app/src/main/resources/db/migration/V<上海当前时间>__extract_http_client_capability.sql`：改表名、维护字段与权限资源。
- `packages/platform-console/src/features/http-profiles/HttpProfileManager.tsx`、`shared/api/httpProfileApi.ts`、`entities/http-profile/types.ts`：独立交互、API、类型。
- `packages/platform-console/src/pages/http-profiles/HttpProfilesPage.tsx`、pages.tsx、routes.tsx、iam/console-menus.json：独立控制台入口。
- scheduled-task 后端、ScheduledTasksPage 与 API：移除私有能力，保留调用和引用。

### Task 1: 独立 Profile 管理与持久化

**Files:** 新增 http-client 模块、迁出模型/Repository/Entity/Converter/Mapper/管理服务和对应测试；修改 backend/pom.xml、saasforge-modules/pom.xml；新增 migration 和 platform-owned-tables.txt 更新。

**Interfaces:** `HttpEndpointProfileService.create(SecurityContext, CreateHttpEndpointProfileCommand)`；`update(SecurityContext, UpdateHttpEndpointProfileCommand)`；`activate(SecurityContext, appId, tenantId, id, versionNo, actorId)`；`disable(...)`；`get(appId,tenantId,id)`；`page(HttpEndpointProfilePageQuery)`。命令包含可信 actorId；更新命令必须含 versionNo。Repository 保留原契约并显式带 App/租户。

- [x] Step 1: 迁移原 Profile 领域/服务测试，增加 `requiresTrustedMaintainer`、`preservesHistoricalCreatorOnUpdate`、`rejectsStaleVersion`、`isolatesAppsAndTenants`；断言新建缺主体被拒绝、未知创建人不补造、CAS 失败不覆盖。
- [x] Step 2: 运行 `JAVA_HOME=$(/usr/libexec/java_home -v 21) mvn -f backend/pom.xml -pl saasforge-modules/http-client -am test -Dtest=HttpEndpointProfileTest,HttpEndpointProfileServiceTest -Dsurefire.failIfNoSpecifiedTests=false`，观察尚无新实现的失败。
- [x] Step 3: 迁出模型和存储实现，添加可信维护字段与严格 CAS，新增基础自动配置及模块依赖管理；追加改名/主体/权限迁移，不动旧 migration。
- [x] Step 4: 运行同一测试命令，预期 BUILD SUCCESS、无失败；增加真实 Repository/迁移验证由 Task 5 汇总执行。
- [x] Step 5: `git diff --check` 后提交 `feat: extract scoped HTTP endpoint profile management`。

### Task 2: 受控单次 HTTP 调用

**Files:** HttpCallContext/Request/Response/Exception、HttpInvocationService、四个基础端口、网络/凭据适配器、自动配置、共享网络技术类及调用点导入、对应测试。

**Interfaces:** `HttpInvocationService.invoke(HttpCallContext, HttpCallRequest): HttpCallResponse`；context(appId,tenantId,executionReference)；request(profileId,path,method,headers,byte[] body,int maxResponseBytes,Set<String> responseHeaderNames)；response(statusCode,headers,byte[] body,durationMillis)。`HttpCredentialResolver.resolve(profile): Optional<String>` 使用完整 Profile 坐标。`HttpTransport.send(HttpTransport.Request): HttpCallResponse`，Request 包含最终 URI、已批准地址、方法/头/体、超时及响应预算；异常携带 NOT_SENT/RESPONSE_RECEIVED/OUTCOME_UNKNOWN，后者不得重试。

- [x] Step 1: 新增 HttpInvocationServiceTest、EnvironmentHttpCredentialResolverTest、PinnedHttpTransportTest，覆盖范围、认证覆盖/重复 Header、编码穿越、私网/DNS固定、2xx/503 原始响应、1 MiB 默认/16 MiB 硬上限、2 MiB 请求、300 秒超时、响应过大与 UNKNOWN 区分、无隐式重试。
- [x] Step 2: 运行模块测试，确认新契约尚不存在导致失败；实现前记录 RED 证据。
- [x] Step 3: 实现上述接口，复用迁出的共享网络代码，默认环境凭据 grants 精确绑定六个坐标；安全失败只公开稳定错误代码。
- [x] Step 4: 运行 `JAVA_HOME=$(/usr/libexec/java_home -v 21) mvn -f backend/pom.xml -pl saasforge-modules/http-client -am test`，预期 BUILD SUCCESS；受控 TLS 测试不得禁用证书验证。
- [x] Step 5: 提交 `feat: add bounded controlled HTTP invocation`。

### Task 3: 独立 API 与定时任务接入

**Files:** 新 Controller/DTO/MVC tests；ScheduledTaskController、ScheduledHttpCallbackAsyncJobHandler、scheduled-task 自动配置与测试、app context/OpenAPI mocks、POM；删除旧 Profile/网络/凭据类。

**Interfaces:** Controller 只从可信 SecurityContext 派生作用域/主体，所有编辑启停使用字符串 CAS；Handler 调用 Task 2 的 invoke，保留现行 Job 与摘要契约。

- [x] Step 1: 新增 HttpEndpointProfileWebMvcTest 验证权限、私网、字符串 ID/versionNo、拒绝客户端主体；改 Handler 测试为 `unknownOutcomeDoesNotRetry`、`storesDigestWithoutResponseBody`，确认失败。
- [x] Step 2: 将 Profile 管理映射迁到独立 Controller，移除旧 API；使用通用服务替换 Handler，UNKNOWN/permanent 拒绝映射不可重试，已知非 2xx 保留原策略。
- [x] Step 3: 调整自动配置和应用装配，用 ApplicationContextRunner 证明独立能力可用且无同类 Bean 条件循环；增加真实应用 context smoke。
- [x] Step 4: 运行 `JAVA_HOME=$(/usr/libexec/java_home -v 21) mvn -f backend/pom.xml -pl saasforge-app -am test -Dtest=HttpEndpointProfileWebMvcTest,ScheduledHttpCallbackAsyncJobHandlerTest,HttpClientAutoConfigurationTest,SaaSForgeApplicationTest -Dsurefire.failIfNoSpecifiedTests=false`，预期 BUILD SUCCESS。
- [x] Step 5: 提交 `refactor: consume shared HTTP capability from scheduled tasks`。

### Task 4: 独立管理页面与计划引用

**Files:** 新类型/API/feature/page 与测试，ScheduledTasksPage、scheduledTaskApi、pages.tsx、routes.tsx、菜单和路由/宿主相关测试。

**Interfaces:** `listHttpEndpointProfiles(query): Promise<PageResult<HttpEndpointProfile>>`、`getHttpEndpointProfile(id)`、`create/update/activate/disable`；mutation携带字符串 versionNo。页面使用独立 http-client 权限；计划选择由 read 权限控制，支持分页授权选项。

- [x] Step 1: 新增 httpProfileApi.test.ts、HttpProfileManager.test.tsx 验证通用 URL、CAS/私网权限、失败保留输入、会话旧响应丢弃；更新菜单/路由和 ScheduledTasksPage 测试先观察失败。
- [x] Step 2: 抽出原表单/列表为 feature，新增独立页面和导航；移除 scheduled-task Profile 管理交互和旧类型/API，计划保留受授权选择与管理入口。
- [x] Step 3: 在 admin-web 执行 `corepack pnpm test -- ../packages/platform-console/src/shared/api/httpProfileApi.test.ts ../packages/platform-console/src/features/http-profiles/HttpProfileManager.test.tsx`，预期通过；执行 lint/typecheck/check:design，预期退出 0。
- [x] Step 4: 提交 `feat: expose independent HTTP endpoint management console`。

### Task 5: 全量验收、文档与最终审阅

**Files:** 新持久化/装配/TLS 集成测试，现行架构/能力文档/数据库目录/审计登记/环境变量/验收报告；本计划进度。

**Interfaces:** 沿用 Task 1..4 的完整契约，不添加新 API、权限或调用模块。

- [x] Step 1: 真实 PostgreSQL 完整迁移验证改名前后 ID/配置/历史主体、权限角色关联保留、双 App/租户隔离、基线 hash/零外键/平台表清单。
- [x] Step 2: 执行 `JAVA_HOME=$(/usr/libexec/java_home -v 21) mvn -f backend/pom.xml clean test`，读取最终 Surefire 统计，预期无失败；跳过单独记录。
- [x] Step 3: admin-web 执行 `corepack pnpm lint`、`corepack pnpm typecheck`、`corepack pnpm test`、`corepack pnpm build`、`corepack pnpm check:design`，预期退出 0；运行真实浏览器桌面/小屏管理与计划选择关键流程。
- [x] Step 4: 执行 `python3 scripts/check_no_physical_foreign_keys.py`、文档链接检查、`git diff --check`；同步当前文档和验收范围，预期退出 0。
- [x] Step 5: 按 executing-plans 派发一次最终独立代码审阅，处理重要问题并执行必要回归；保存验收提交。保留分支，不自动推送、合并或部署。

**最终验收：** 原始完整后端 14,262 项，3 失败、1 错误、4 跳过；修正及原配置复测后最终聚焦 18 类/120 项通过，按类取最新 14,267 项为 0 失败/0 错误/4 跳过。最终证据为全量快照与聚焦回归组合，不代表一次完整全绿命令。前端 433 文件/3,615 项及其他门禁通过。详见验收报告（历史资料已从开源副本移除）。
