# 通用凭据与 OAuth2 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 交付独立通用凭据保存、受控使用和完整 OAuth2 生命周期，接入 HTTP 与外部账号，完成控制台和受控迁移。

**Architecture:** `saasforge-credential` 拥有类型化材料、密文/版本、绑定与 OAuth 原生操作事实。HTTP 与外部自动化定义自身端口，由 app 适配器桥接；OAuth 网络通过自身端口复用 common 受控传输，不形成模块依赖环。

**Tech Stack:** Java 21、Spring Boot 4、MyBatis-Plus/PostgreSQL/Flyway、Jackson 3、JDK AES-GCM/Mac、Apache HttpClient 5、React/TypeScript/Ant Design。

**Spec:** [已批准设计](../specs/2026-11-06-generic-credential-capability-design.md)。用户已批准完整范围并要求继续实施；沿用当前会话原生执行，不再请求相同实施授权。计划中的构造函数依赖可按实际 owning source 调整，但公共接口及安全边界变更必须在 ledger 记明。

## Global Constraints

- 新模块 `backend/saasforge-modules/credential` / `io.saasforge.credential`，core/port/adapter/autoconfigure；不依赖 app、HTTP 或外部自动化。
- 所有凭据和运行表精确按 App/租户隔离；无 GLOBAL 或默认 App，外部 JSON ID/CAS 均为字符串。
- 管理服务自行验证可信 SYS_USER Bearer/session，SYSTEM 不伪造主体 ID；创建事实、动作事实、运行来源分别保存。
- 复用 common AES-256-GCM，AAD 包含作用域、credentialId、材料版本、类型、用途；秘密不得进入普通响应/日志/缓存/任务 payload/浏览器存储。
- 材料种类 USERNAME_PASSWORD/BEARER_TOKEN/API_KEY/OAUTH2_CLIENT/CLIENT_CERTIFICATE/SIGNING_KEY/AWS_ACCESS_KEY；NONE 不产生秘密。
- OAuth2 Client Credentials、授权码+S256 PKCE、自动获取/刷新/回调/撤销；不做 Implicit、Password Grant、Device Flow、DPoP、STS 或证书签发。
- state 与浏览器证明各至少 256 位；attempt 10 分钟、code 交换最多 60 秒；Cookie Secure/HttpOnly/SameSite=Lax/Path=/、无 Domain，callback→303 completion 后再授权。
- 每个 connection 唯一 Refresh Grant、家族级派发围栏；Access Token 可按 binding/scope/audience 独立缓存。
- Token 网络默认 10 秒、范围 1..30 秒，响应默认 64 KiB/硬上限 256 KiB；计入业务总预算，401/UNKNOWN 不自动重发业务请求。
- 外部账号验证/job/challenge/lease/回执贯穿 credentialId/materialVersion/accountBindingGeneration；A/v1→B/v1 不复用验证。
- staging/受控导入/cutover；真实服务不自动停写、迁移、重启、push 或部署。历史基线及已交付 48 份迁移不改写、无物理外键。
- 模块无 enabled 总开关，自动配置无同配置核心 Bean 的自条件循环；装配和应用 smoke 分别验证。

## Review Focus

- 同租户双 App、同 App 双租户同名材料/绑定/Token，任何 Repository、AAD、刷新缓存均不串读；Task 1/2/3/5 断言。
- 攻击者 state 在另一浏览器完成授权、form_post 不携带 Lax Cookie、会话已撤销，不能完成授权；Task 6 断言。
- 同一 Refresh Token 被不同 binding/scope/audience 并发消费、迟到结果跨撤销/轮换代次，不能重复派发或复活；Task 5 断言。
- 外部账号 A/v1 换绑 B/v1、旧挑战/函数回执迟到，不能使新凭据已验证；Task 8 断言。
- 迁移缺 key/旧 JSON 无法类型化/在途租约/UNKNOWN/重入/源 CAS 改变，不能部分切换或静默造历史；Task 8/10 断言。

## File Structure 与接口共同约定

- credential core/model：`CredentialKind`、类型化 `CredentialMaterial`、`CredentialScope(appId,tenantId)`、`CredentialRecord`、`CredentialVersion`、`CredentialBinding`、`CredentialUseContext`、`CredentialIdentity(credentialId,materialVersion,bindingGeneration)`。
- credential core/service：`CredentialManagementService`、`CredentialBindingService`、`CredentialAccessService`、`OAuthTokenService`、`OAuthAuthorizationService`；各持久化服务事务经 `CredentialUnitOfWork.required(Supplier<T>)`，网络不在长事务中。
- credential port：分开的 `CredentialRepository`、`CredentialBindingRepository`、`OAuthRepository`、`CredentialConsumerAuthorizationPort`、`OAuthTokenEndpointPort`、`OAuthInitiatorAuthorizationPort`；查询显式接收 CredentialScope。
- adapter/crypto：`KeyringCredentialCipher` / 类型化 `CredentialMaterialCodec`；adapter/persistence/mybatis：按 credential/binding/oauth 子目录放 Entity/Mapper/Converter/Repository，禁止把 13 表平铺为巨型 Repository。
- app/credential：Web DTO/API、HTTP/外部账号消费者桥接、IAM/受控网络适配器、一次性 `CredentialUpgradeCommand`；现有 common 网络实现只扩展机制。
- platform-console：`entities/credential`、`features/credentials`、`shared/api/credentialApi.ts`、`pages/credentials`；原账户和 HTTP 页只组合选择器。
- 数据表按设计第 12 节的 13 张表（含唯一 Refresh Grant 和导入映射）创建；root/config 与技术/动作审计类型分别声明。

### Task 1: 类型化材料、加密和凭据生命周期核心

**Files:** 新 module POM、reactor/dependencyManagement；core/model、core/service/`CredentialManagementService`；port/`CredentialRepository`、`CredentialCipherPort`、`CredentialUnitOfWork`；adapter/crypto；对应测试。

**Interfaces:** `CredentialMaterial` 为密封类型，具体不可变子类型携带类型化字段；`CredentialScope(Long appId,Long tenantId)` 强校验正 ID；`CredentialManagementService.create(SecurityContext,CreateCredentialCommand)`、`rotate(SecurityContext,RotateCredentialCommand)`、`changeStatus(SecurityContext,CredentialScope,id,expectedVersion,status)`、`get/page`。返回记录/安全版本元数据不返回材料。Cipher `encrypt(scope,id,materialVersion,purpose,material)` / `decrypt(...)`；Repository 原子读取/行锁/CAS/版本/动作，UoW 明确事务。

- [x] Step 1: 写 `CredentialMaterialTest`、`CredentialCipherTest`、`CredentialManagementServiceTest`：空白/错种类、32-byte key、随机 nonce、跨 App/tenant/version/purpose 拒解、可信主体、唯一 code、无变化不增 CAS、旧版本不可取用、撤销终态与安全摘要不含秘密；先注册测试所需模块/POM。
- [x] Step 2: 执行 `JAVA_HOME=$(/usr/libexec/java_home -v 21) mvn -f backend/pom.xml -pl saasforge-modules/credential -am test -Dtest=CredentialMaterialTest,CredentialCipherTest,CredentialManagementServiceTest -Dsurefire.failIfNoSpecifiedTests=false`，Expected: 新类型/行为缺失导致 RED。
- [x] Step 3: 实现上述领域/服务和 common AES-GCM 适配器；测试用内存 Repository 只存在 test utilities，生产无内存回退；材料 toString/异常固定脱敏。
- [x] Step 4: 运行同一命令，Expected: 0 failures/errors；补 keyring 缺失和历史真实 SYSTEM 导入审计。
- [x] Step 5: diff check，提交 `feat: add typed encrypted credential core`。

### Task 2: 持久化与默认装配

**Files:** credential adapter/persistence、autoconfigure；新增 staging migration；app POM、platform-owned-tables；schema/装配测试。

**Interfaces:** Task 1 Repository 全部按 scope 传递；密文封装与不可变版本分表。OAuth Repository 存储设计列明的 connection/refresh-grant/token/operation/attempt，使用 owner+generation 的 CAS 和行锁；不接受无 scope 的普通查找。

- [x] Step 1: 写 `CredentialRepositoryPostgresTest`、`CredentialAutoConfigurationTest`：双 App/租户、code 索引竞态、版本 CAS/NULL 清空、13 表零外键、不可变动作、无 key 取用拒绝、独立装配；Expected: 缺 DDL/Mapper/Bean RED。
- [x] Step 2: 实现 staging SQL（独立配置/关联/动作/技术表分别审计，新增 HTTP/账号逻辑引用），MyBatis Mapper/Entity/转换器/UoW；索引、NOT NULL、CHECK 和分页无 CTE。新根主键均 ASSIGN_ID。
- [x] Step 3: 执行 `... mvn -f backend/pom.xml -pl saasforge-app -am test -Dtest=CredentialRepositoryPostgresTest,CredentialAutoConfigurationTest -Dsurefire.failIfNoSpecifiedTests=false`，Expected: 真实 PG/上下文全过。
- [x] Step 4: no-FK/diff checks，提交 `feat: persist scoped credentials and authorization facts`。

### Task 3: 使用绑定、准入许可与撤销

**Files:** core/service/Binding/Access、模型/端口、持久化；app 消费者注册机制和测试。

**Interfaces:** `CredentialBindingService.bind(SecurityContext,BindCredentialCommand)`，`CredentialAccessService.withMaterial(CredentialUseContext,bindingId,CredentialMaterialConsumer<T>)`；消费者端口从真实 consumer resource 恢复范围/目标/权限。许可固定截止<=60s，发送前消费并复核 generation，不向普通 API 输出明文。

- [x] Step 1: `CredentialAccessServiceTest` RED：读不等于用、伪造消费者、目标/策略改变、停用、跨范围、许可过期/撤销/双消费，真实 SYSTEM/NULL job 来源，明文不进 action/useLog。
- [x] Step 2: 实现短事务准入、固定锁序、生命周期清理、真实动作/准入审计；绑定默认跟随当前材料版本但固定 policyGeneration。
- [x] Step 3: 模块测试与 PG 并发 `CredentialBindingPostgresTest`；Expected: 同源资源并发绑定/轮换/撤销仍严格隔离。
- [x] Step 4: 提交 `feat: authorize scoped credential bindings and use permits`。

### Task 4: HTTP 受控认证桥接与基础类型

**Files:** HTTP 自身 `HttpAuthenticationPort`、Profile/DTO/服务/持久化；app/credential/http 桥接；移除旧环境业务凭据解析；对应 tests。

**Interfaces:** `HttpAuthenticationPort.prepare(HttpCallContext,profile,UnsignedHttpRequest,deadline): PreparedHttpAuthentication`，包含认证头/可选 TLS 身份/发送许可，AutoCloseable；app 实现调用 Task 3，不引入 HTTP→credential 依赖。Profile 绑定 credentialBindingId、独立 tlsBindingId；NONE 无材料。

- [x] Step 1: `CredentialHttpAuthenticationTest`、HTTP service/MVC RED：Basic/Bearer/自定义合法 API Header、认证覆盖拒绝、改变 origin 旧绑定失效、无环境变量回退、总预算包括认证准备。
- [x] Step 2: 实现桥接与 Profile 契约，保持路径/DNS/TLS/有界响应及 UNKNOWN，不提供任意解密/执行 API。
- [x] Step 3: HTTP 模块、MVC、`HttpEndpointProfileHttpLiveTest` 和 app smoke；Expected: 保存/重读/实际计划 dispatch 使用新绑定，无业务 HTTP 自动重发。
- [x] Step 4: 提交 `feat: bind HTTP authentication to managed credentials`。

### Task 5: OAuth2 Token 原生事实与自动刷新

**Files:** credential/oauth 模型、Repository/TokenService/TokenEndpointPort；app/credential/oauth 网络适配器、专用 Worker；测试。

**Interfaces:** `OAuthTokenService.acquire(CredentialUseContext,bindingId,deadline)` 获取当前有效材料；`prepareOperation/recordReturn/publish/recover` 显式事务边界。Token 端点返回有界状态与类型化结果；Client Credentials 按完整缓存键合并，REFRESH 按 connection 唯一 refreshGrantId/generation 串行。

- [x] Step 1: `OAuthTokenServiceTest`、`OAuthRefreshConcurrencyPostgresTest` RED：双 scope/audience/binding 刷新共用同一旧 RT 时只派发一次、RT 原子轮换、缺 expires_in、权限缩小、invalid_grant、迟到/撤销/密钥轮换、返回已存未发布恢复、UNKNOWN 不重发。
- [x] Step 2: 实现 CC 获取、受控 endpoint（HTTPS/DNS/TLS/10s、64KiB/256KiB）、密文缓存/原生操作、固定截止、3次/5分钟冷却；专用 job 禁止通用 API 伪造。网络不跨事务。
- [x] Step 3: 真实受控 HTTPS OAuth 服务测试 CC/刷新与进程恢复；Expected: 0 failures/errors，Token 超时未发送业务请求仍 NOT_SENT，401 不重放业务请求。
- [x] Step 4: 提交 `feat: manage OAuth token acquisition and refresh fencing`。

### Task 6: 授权码、浏览器证明、回调和撤销

**Files:** OAuthAuthorizationService、attempt/connection、app Controller/PublicApi/allowlist/IAM 端口；安全日志过滤；测试。

**Interfaces:** start(context,connectionId,expectedVersion) → 安全授权 URL+attemptId+Cookie；receiveCallback(registrationKey,typedParameters) → 固定同源 completion；complete(attemptId,browserProof) 核对真实发起会话/权限后登记 code-exchange；普通状态查询需登录/归属。

- [x] Step 1: `OAuthAuthorizationServiceTest`、`CredentialOAuthControllerWebMvcTest` RED：256位 state/独立 Cookie、S256、10min/60s、跨浏览器诱导拒绝、GET/form_post 两步回调、重复参数/state、会话撤权、issuer 混淆、连接 CAS 改变、5个并发 attempt 限额。
- [x] Step 2: 实现专用匿名白名单端点、Cookie Secure/HttpOnly/Lax/Path=/、state/proof 只存摘要、固定303及 no-store/referrer；回调秘密从代理/应用日志剔除。query 窄例外同步更新规范，非回调 API Key/Token 不入 URL。
- [x] Step 3: 真实 HTTPS 受控授权码服务+浏览器；Expected: 同浏览器完成、另一浏览器/无Cookie拒绝，原请求人/实际SYSTEM来源分开，远端撤销 UNKNOWN 不复活本地。
- [x] Step 4: 提交 `feat: complete OAuth authorization callbacks and revocation`。

### Task 7: mTLS 与标准签名

**Files:** common transport TLS 身份扩展；credential 类型校验/HTTP app 策略；测试。

**Interfaces:** PreparedHttpAuthentication 的 TLS 身份按 App/tenant/材料版本分离 SSLContext/池，原主机校验保留；RFC9421 hmac-sha256 与 AWS SigV4 对最终 URI/headers/body 签名，客户端普通 Header 不可覆盖签名。

- [x] Step 1: `CredentialMtlsTransportTest`、`HttpMessageSignatureTest`、`AwsSigV4Test` RED：真实双向TLS、错证书/主机/过期、跨租户连接不复用身份、官方签名向量、正文/编码路径改变使签名失效。
- [x] Step 2: 实现 JDK/Apache TLS identity 与标准签名策略，128KiB 输入限制，mTLS+OAuth 组合及证书绑定 Token 失效；无 JVM 全局 SSL 修改/证书校验绕过。
- [x] Step 2a: 按已批准设计第7节补齐独立密文重包/CAS/执行引用及 data-retention 接入；旧长期秘密最多24h，OAuth终态和旧Refresh材料及时销毁，UNKNOWN事实保留且不重放。先写生命周期/重包失败测试，核对所有短期密文与必要租约，不能只检查长期秘密表。
- [x] Step 3: 同一测试及 HTTP 集成，Expected: 全过且无隐式重定向/重试。
- [x] Step 4: 提交 `feat: add certificate and standard request signing authentication`。

### Task 8: 外部账号完整身份与受控迁移

**Files:** external-automation 自身凭据端口/模型/服务/Worker/DTO、functions 协议；app 桥接/upgrade CLI；cutover migration；测试。

**Interfaces:** `ExternalAccountCredentialPort` 返回 `CredentialIdentity(credentialId,materialVersion,accountBindingGeneration)` 与短期材料回调。所有 job/challenge/lease/request/result 携带完整身份；绑定代次只增不复用。CredentialUpgradeCommand 提供 stage/preflight/import/verify/cutover，显式旧/新 keyring，无运行时 legacy 回退。

- [x] Step 1: 外部领域/Worker/函数契约 RED：A/v1→B/v1、轮换、旧验证/挑战/回执拒绝；真实当前身份验证可采集。
- [x] Step 2: 实现外部账号秘密引用和所属应用服务边界，保留站点/owner/MFA 语义，移除 Worker 直接解密及旧长期密文字段使用。
- [x] Step 3: `CredentialUpgradePostgresTest` RED：前一完整链、旧 AES 密文重加密、双 App/租户、缺 key/坏 JSON/活动 job/挑战/租约阻止、终态 UNKNOWN 保留、重入/CAS、当前验证迁移证明、旧HTTP grant 精确导入。
- [x] Step 4: 实现持久导入映射和 cutover 门禁；空库完整SQL链可初始化，有数据必须经显式停写排空导入。升级不在普通启动路径替用户执行；新程序拒绝未完成 stage。
- [x] Step 5: 外部模块、真实PG、functions契约、DB/schema门禁；Expected: 无旧路径、无物理外键、历史基线hash不变。
- [x] Step 6: 提交 `refactor: consume managed credentials from external accounts`。

### Task 9: 类型化管理 API、原型与控制台

**Files:** app credential controllers/DTO；platform entities/features/API/pages/routes/menu；web/preview 或既有原型目录；测试。

**Interfaces:** 设计第14节 REST API，字符串ID/CAS，仅返回安全元数据；CredentialSelect 按类型、权限、状态分页，绑定服务二次授权。旧账号密码表单变为凭据选择和维护入口；HTTP支持独立TLS/OAuth connection选择。

- [x] Step 1: 先实现使用合成材料的可运行原型，浏览器检查类型切换、秘密替换、绑定、OAuth失败/恢复；原型不访问真实供应方或提交秘密。
- [x] Step 2: MVC/API/交互测试 RED：秘密不回显、不进入浏览器存储、字段类型/状态、权限、并发提交、失败保留输入、会话/对象迟到响应、授权结果页、分页重试。
- [x] Step 3: 实现类型化 DTO/表单和各入口；后台仅受控具体维护动作，无任意秘密读取或任意URL执行。
- [x] Step 4: admin-web lint/typecheck/test/build/check:design；真实后端浏览器桌面/390px/键盘流程。Expected: 全部退出0，真实/fixture证据分开。
- [x] Step 5: 提交 `feat: expose reusable credential management console`。

### Task 10: 全量验收、文档与独立最终审查

**Files:** 现行架构/数据库目录/审计登记/操作手册/验证报告，必要集成测试。

- [x] Step 1: 真实 PostgreSQL 完整链与升级链、两 App/租户、角色权限指针/秘密生命周期/在途门禁/零外键和基线校验。
- [x] Step 2: `JAVA_HOME=$(/usr/libexec/java_home -v 21) mvn -f backend/pom.xml clean test`；读取最终统计，失败/跳过单独说明，不以 failure-ignore 的 SUCCESS 代表通过。
- [x] Step 3: 前端完整门禁、真实 HTTPS OAuth/mTLS/签名与浏览器、架构测试、`python3 scripts/check_no_physical_foreign_keys.py`、文档链接、`git diff --check`；Expected: 对应命令通过。
- [x] Step 4: 按 executing-plans 进行一次独立全分支审查，集中修复重要问题，各自 RED→GREEN；不反复派审。记录所有裁定/延后小项与验证范围。
- [x] Step 5: 保存本地交付提交，保留受管工作区；本次实施授权不自动推送、合并、停原服务或迁移真实账号。

## 自检与执行决定

设计1..20节均由以上任务覆盖；Task1模型→Task2存储→Task3绑定→Task4认证端口→Task5/6 OAuth→Task7 TLS/签名→Task8账号/迁移→Task9页面→Task10验收的接口顺序一致。跨连接刷新、浏览器证明、外部完整身份和不可恢复 Token 操作均有明确失败测试。

沿用此前原生执行方式，在当前已隔离工作区实施；用户已批准设计并明确“按方案继续实施”，此授权覆盖计划内可逆代码、测试、文档及本地提交，不重复请求计划授权。真实环境破坏性切换与外部发布仍需其对应授权。
