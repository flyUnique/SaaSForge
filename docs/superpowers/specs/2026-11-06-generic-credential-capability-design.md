# 通用凭据保存与认证能力设计

日期：2026-11-06。状态：用户已于 2026-11-06 批准，实施中；设计提交时未执行代码或数据库变更。

基于源码 `3916eb90`。用户已确定完整通用能力范围，OAuth2 包含自动获取、刷新 Token 和授权回调。设计方案采用独立模块；下文标为“设计取舍”的具体协议范围和迁移方式是本方案的提议，尚不表示已实施。

## 1. 意图与交付范围

将“外部账号维护”中可复用的凭据保存、版本、轮换与取用能力抽到 `saasforge-credential`。提供统一凭据管理入口、类型化表单和受控使用服务，HTTP 与外部自动化为首批调用方。

目标：

- 业务凭据可在后台维护，以密文保存；普通调用模块只绑定凭据，不配置环境变量中的业务秘密。
- 覆盖账号密码/Basic、Bearer、API Key、OAuth2、客户端证书/mTLS，以及明确标准的请求签名。
- OAuth2 实现 Client Credentials、授权码 + PKCE、Token 缓存与自动刷新、授权回调、重新授权和本地撤销。
- 凭据的读取管理、修改、绑定及运行取用分别授权；App/租户隔离贯穿持久化、任务、缓存和审计。
- 外部账号保留站点归属、站点参数、验证、采集及验证码/MFA 流程；秘密存储由通用模块拥有。
- 保持既有 HTTP 路径、DNS、TLS、超时和 UNKNOWN 保护；认证扩展不隐式重发业务 HTTP 请求。

本轮不建设 OAuth 授权服务器或本平台登录/SSO，不实现所有供应商私有登录协议，不做证书自动签发、SSH 执行、AWS STS AssumeRole、SigV4a、DPoP、Device Flow 或 OAuth 动态客户端注册。通知、AI、数据库连接等其他秘密存储后续按消费者逐个接入，不在本次同时迁移。

## 2. 现状与可复用部分

当前外部账号模型 `external_site_account` 同时保存站点归属、认证方式、密文及 `credential_version`；认证方式枚举为 PASSWORD/CERTIFICATE/OAUTH/MFA。管理页面实际主要提交账号密码，后端接受 Map 后整体加密，缺少面向通用认证材料的类型契约。

`ExternalSiteAccountService` 维护凭据替换和账号生命周期；验证/采集 Worker 读取账号密文，再生成绑定 App、租户、job、账号、凭据版本、nonce 和过期时间的短期加密租约。账号版本、验证结果和在途挑战的关系不能在改造中丢失。

当前 HTTP Profile 只有 NONE/BEARER_TOKEN/API_KEY，通过部署 grant 将 App、租户、Profile、origin、认证方式和 secretRef 绑定至进程环境变量。新模块替换该业务秘密解析方式，不增加“数据库失败回退环境变量”的路径。

复用 [common AES-GCM 实现](../../../backend/saasforge-common/src/main/java/io/saasforge/security/crypto/AesGcmCredentialCipher.java)、可信安全上下文、统一 ID、事务、AsyncJob、Outbox、现有受控网络传输。旧外部账号密文格式与 common 的 AAD 封装不同，迁移必须真实解密和重新加密，不能仅复制字段或换表名。

## 3. 方案比较与采用方案

| 方案 | 代价与适用性 |
| --- | --- |
| 扩充 external-automation 的账号字段和认证枚举 | 修改面较小，但通用 HTTP 会依赖站点账号、归属和自动化流程；无法形成业务中立凭据能力，不采用。 |
| 独立 credential 模块，账号与 HTTP 通过端口消费 | 需要迁移和跨能力装配，可统一秘密生命周期并保留各调用方事实源；符合用户已选的完整通用模块方向，采用。 |
| 仅对接外部 Vault/KMS | 可提供额外存储适配器，但不能独自满足后台维护、类型化认证、OAuth2 生命周期和现有账号升级；作为后续替换端口，不作为本次唯一实现。 |

## 4. 分层与依赖方向

```mermaid
flowchart TD
    UI[统一凭据管理 / HTTP Profile / 外部账号] --> APP[saasforge-app API 与跨能力装配]
    APP --> C[saasforge-credential]
    APP --> H[saasforge-http-client]
    APP --> E[external-automation]
    H --> HP[自身 HttpAuthenticationPort]
    E --> EP[自身 ExternalAccountCredentialPort]
    HP --> BR[app 提供的凭据桥接适配器]
    EP --> BR
    BR --> C
    C --> OP[自身 OAuthTokenEndpointPort]
    OP --> NT[app 适配器 / common 受控网络传输]
    C --> CR[common AES-GCM / ID / 错误契约]
```

- 新模块目录 `backend/saasforge-modules/credential`，包 `io.saasforge.credential`，按 core/port/adapter/autoconfigure 组织。
- credential 不依赖 HTTP、external-automation 或 app；两个调用模块不反向依赖对方。
- OAuth2 Token 端点通过 credential 自身端口调用，app 适配器复用 common 的固定 DNS/TLS/有界传输，不调用依赖同一凭据的 `HttpInvocationService`，消除循环依赖。
- 通用纯 URI、Header、DNS 和签名规范化工具抽到 common 复用；不能分别复制一套安全判断。
- 使用方种类由 app 注册的消费者授权端口提供。credential 不固化站点、通知、工作流、文件解析等业务规则或上层权限码。
- 核心能力默认装配，无总 enabled 开关。未配置加密 keyring 时，秘密写入/取用明确报 `CREDENTIAL_KEYRING_UNAVAILABLE`，不伪造密文或成功；配置存在但格式非法时拒绝启动。

## 5. 凭据材料与认证方式

材料类型与如何使用材料分别建模，禁止用一个枚举同时表示密码、MFA 流程和 HTTP 协议。

| CredentialKind | 类型化秘密内容 | 首批用途 |
| --- | --- | --- |
| USERNAME_PASSWORD | username、password | Basic；外部站点密码登录 |
| BEARER_TOKEN | token、可选 expiresAt | 固定 Bearer |
| API_KEY | key | 受控 Header 注入，可配置合法 Header 名及固定前缀 |
| OAUTH2_CLIENT | clientSecret、私钥断言材料或显式无客户端秘密 | Client Credentials、Authorization Code；公开参数另存 OAuth 配置 |
| CLIENT_CERTIFICATE | 私钥、证书链、可选容器口令 | mTLS；站点证书登录 |
| SIGNING_KEY | 明确算法的 HMAC 或非对称私钥 | HTTP Message Signatures；算法与用途严格匹配 |
| AWS_ACCESS_KEY | accessKeyId、secretAccessKey、可选 sessionToken/expiry | SigV4 Header 签名 |

`NONE` 是无需认证的使用方式，不创建空秘密记录。MFA、验证码、扫码等属于交互流程；一次性验证码继续使用现有挑战生命周期，不作为可长期复用的凭据类型。

设计取舍：本轮签名实现 RFC 9421 的 hmac-sha256，以及 AWS SigV4 的普通有界请求 Header 签名；不同供应商的自定义 HMAC 拼接规则通过显式注册策略扩展，不能声称同一个 HMAC 枚举兼容全部供应商。SigV4 不实现流式分块、预签名 URL或 SigV4a。

HTTP 认证方式为 NONE/BASIC/BEARER/API_KEY/OAUTH2_CLIENT_CREDENTIALS/OAUTH2_AUTHORIZATION_CODE/HTTP_MESSAGE_SIGNATURE/AWS_SIGV4。mTLS 是独立 TLS 绑定，可与 Bearer、API Key、OAuth2 等组合。认证策略产生的头与普通允许头分开，调用方不得覆盖认证头。

API Key、密码、长期 Token 不支持放入查询参数；普通请求 URI 不承载秘密。OAuth2 标准回调的短期 code/state 处理见第 9 节的明确例外提议。

## 6. 配置、版本与生命周期

每条凭据精确属于 `(appId, tenantId, credentialId)`，不隐式共享 App 或租户。本轮不提供 GLOBAL 凭据。数据库内部 ID 为 bigint/Long，对外 ID、秘密版本和 CAS 均为规范十进制字符串。

凭据配置包含 code/name/kind/status/currentVersion/policyGeneration/versionNo/expiry；code 在 App/租户内唯一。`ACTIVE → DISABLED → ACTIVE` 支持临时停用；REVOKED 为终态。被引用记录不直接硬删除，审计保留，秘密可按保留策略销毁。

- display name 等无安全含义变更只推进 CAS，不改变秘密版本。
- 替换秘密生成新的不可变版本，currentVersion 前进；调用绑定默认跟随当前版本，不提供旧版本运行选择器。
- 客户端 ID、issuer、认证端点、允许 audience/scope、认证策略等身份/目标变更推进 policyGeneration，使相关绑定需要重新确认、授权码连接需要重新授权。仅有旧绑定不能把旧秘密发送到新目标。
- 纯加密 keyring 轮换只重包密文，不改变业务秘密版本或认证授权。
- 元数据维护、轮换、停用、撤销和授权绑定分别保留不可变动作，不用 updatedBy 替代动作事实。

普通人工入口只接受可信 SYS_USER Bearer 会话；主体由应用服务重新核对。受控迁移可使用 SYSTEM/空 ID 和实际迁移执行引用。运行自动刷新使用真实 job/operation 执行引用，不冒充创建或维护用户。

## 7. 加密、根密钥与秘密保留

采用 common AES-256-GCM 实现，随机 nonce；AAD 固定绑定 App、租户、credentialId、秘密版本、材料类型及用途。OAuth Token、PKCE verifier 和短期 code 使用不同用途标签及其 owner ID，交换密文、跨 App/租户复制或改类型均解密失败。

公开元数据与密文分开；密文、nonce、keyVersion 组合完整写入。秘密先按具体类型解析、验证和序列化，再加密；核心服务不长期传播无类型 Map。证书验证格式、私钥匹配、有效期和大小，私钥不能作为普通 File 资产或对象存储公开附件上传。

根密钥及外部函数的传输加密密钥是基础设施引导配置，仍由部署环境或后续 KMS 端口提供，不能存进由自身加密的凭据库。新写入用活动 keyVersion，读取按记录版本取钥；旧 key 缺失时明确拒绝，不自动重置或回退。

密文重包为独立技术过程，按可信 App/租户分批执行，有自己的 CAS 和执行引用，不产生伪造的凭据维护动作。旧 key 只在全部相应秘密、OAuth 短期材料和必要消费租约完成迁移/过期后才可移除；不得仅检查长期秘密表。

默认保留非当前秘密密文最多 24 小时，且不早于已登记使用许可与 OAuth 操作的固定截止时间；随后销毁秘密材料，版本元数据和动作历史保留。UNKNOWN 操作历史不删除、不重发；技术事实可长期保留，不能成为无限保留秘密的理由。已经发给第三方的秘密无法由本地擦除追回。

授权 attempt 的 code/PKCE/候选回调密文在终态立即销毁；未完成时受 attempt 的 10 分钟固定截止限制，收到 code 后还受最长 60 秒交换窗口限制，取更早期限。操作已持久化的成功返回只在尚待发布/恢复期间保留秘密，发布或明确不可发布后销毁副本。当前 Refresh Grant 在连接有效期间按提供方期限保存，不因某个 Access Token 过期而误删；替换后的旧 Refresh Token 立即销毁，保留其版本与原操作事实。清理接入统一 data-retention 端口，由所属应用服务推进材料状态，不通过定时器直接改核心表。

秘密明文只在执行的短作用域中使用；不进入日志、异常、普通缓存、Outbox、AsyncJob payload 或前端本地存储。普通管理 API 没有查看/导出秘密接口。Java 可变字节缓冲尽力清理；不承诺 JVM 或浏览器字符串具有可证明的内存擦除。

## 8. 使用授权与撤销边界

管理可见性不授予解密或发送权限。绑定需要凭据绑定/使用权限及消费者自身的配置权限，由 app 注册的消费者授权端口核对真实资源，不能相信提交的 consumerType/consumerId、目标 URL 或 actorId。

绑定保存 App、租户、credentialId、消费者身份、规范 origin（含端口）、认证策略、policyGeneration、OAuth connection（如有）、允许 audience/scope 和独立 TLS 用途。记录 boundBy/unboundBy、时间及 CAS；消费者引用存在性、状态、归属由其所属服务校验。

运行取用依次完成：

1. 从可信用户上下文或持久任务/事件恢复 App、租户和实际执行来源。
2. 消费者端口核对实际资源和运行绑定，凭据服务核对当前状态、版本、policyGeneration、用途及目标。
3. 写入不可变的取用准入事实，发放内存中有固定期限的单次使用许可；该事实表示“获准使用”，不冒充业务请求已执行。
4. 发送前消费许可并重新校验撤销代次；之后只向当前受控传输提供材料。默认许可有效期 60 秒且不超过当前操作截止时间，过期重新申请，不能靠续租延长原期限。

配置轮换与许可消费使用所属行锁及固定锁序串行化。撤销阻止此后许可消费；已准入并开始外部发送的请求可能完成，不能宣称本地撤销能召回在途网络请求。外部函数只收到绑定 job/账号/版本/nonce/固定过期时间的加密租约；旧租约不能跨 job 或续期使用。

凭据状态和取用授权实时读取，不放入通用元数据正文缓存。明文 Token 不存 Redis；密文 Token 缓存事实由第 10 节的持久化状态管理。

## 9. OAuth2 授权、回调与安全上下文

### 9.1 OAuth 客户端与连接

OAuth 客户端配置独立保存 issuer、授权/Token/撤销端点、clientId、grantType、客户端认证方式、允许 scope/audience、精确 redirectUri 和 Token 期限策略。Token 客户端认证支持 client_secret_basic、client_secret_post、private_key_jwt；授权码 + PKCE 可显式选择 public client 的 none。mTLS 通过独立证书绑定提供，不能关闭主机 TLS 校验。

一个 OAuth 凭据可有多个显式命名的授权连接。授权码型 HTTP 绑定必须选定 connectionId，不取“最后一次授权”的默认连接，避免另一个人的授权覆盖现有集成。Token 缓存键包含 App、租户、credentialId、材料版本、policyGeneration、connection/binding、scope、audience 和 TLS Token 绑定身份。

连接状态为 PENDING_AUTHORIZATION/READY/REAUTH_REQUIRED/REVOKED；刷新操作和 Token 集合有各自状态，不把正在刷新简单等同于连接失效。

### 9.2 授权码流程

```mermaid
sequenceDiagram
    participant U as 已登录维护者
    participant C as Credential 服务
    participant A as 外部授权服务器
    U->>C: 为指定连接开始授权
    C->>C: 核对权限、会话、配置和代次；保存一次性 attempt
    C-->>U: 已注册授权地址 + state + PKCE challenge
    U->>A: 浏览器跳转并授权
    A->>C: 独立回调，code/state 或 error
    C->>C: 保存短期回调候选，尚不交换 code
    C-->>U: 303 到同源 completion GET
    U->>C: 自动携带发起时的浏览器证明 Cookie
    C->>C: 原子消费 attempt；核对浏览器、会话与可信上下文
    C-->>U: 303 到无秘密的固定结果页
    C->>A: 持久操作发起 code exchange + verifier
    A-->>C: Token 响应
    C->>C: 代次核对，密文保存 Token，再更新指定连接
    U->>C: 登录态查询授权结果
```

授权开始仅 SYS_USER Bearer，明确连接和允许的 scope/audience。生成不少于 256 位随机 state，库中只保存摘要，期限默认 10 分钟；绑定真实 App、租户、请求人、会话、客户端、连接、policyGeneration 和发起时连接 CAS。PKCE 固定 S256，verifier 加密保存，不支持 plain。OAuth2 不用于签发本平台登录 Token。

同一次授权还生成独立 256 位浏览器证明，设置 `__Host-credential-oauth-{attemptId}` Cookie（Secure、HttpOnly、SameSite=Lax、Path=/、无 Domain、最长 10 分钟），attempt 只保存其摘要。每个会话最多 5 个未完成 attempt，终态清除相应 Cookie。发起 API 必须来自已注册控制台 Origin，运行于同源 API/反向代理部署；callback/completion 使用同一个已配置 HTTPS host，不接受客户端指定域名。开发与真实浏览器验收使用受控 HTTPS，不降级生产 Cookie 要求。

实施细化：回调接收时还生成独立的 256 位候选浏览器证明，以另一个 `__Host-` Cookie 返回，只保存其摘要，期限不超过 code 交换窗口。completion 同时验证发起证明与候选证明，防止原发起者凭已知 attemptId/state 在另一个浏览器收到回调后抢先完成。只有有效候选证明的接收浏览器可以因发起证明不匹配而终止该候选；仅猜到 attemptId 或缺少候选 Cookie 的请求不能取消别人的授权。两类 Cookie 均 Secure/HttpOnly/Lax/Path=/、无 Domain，终态清除；每会话最多 5 个逻辑 attempt 的限制不变。

所有回调先通过 state/issuer 校验，以 CAS 保存一次回调候选；此时不授予授权、不交换 Token。随后 303 到固定同源 completion GET，由顶层安全方法导航携带 Lax Cookie，核对浏览器证明、实际发起会话和当前授权后，才将 attempt 原子推进为可交换。这样 form_post 首次跨站 POST 不携带 Lax Cookie 时也不会跳过浏览器关联校验。缺失/不匹配 Cookie、关闭 Cookie 或更换浏览器均失败并要求重新发起，不能仅凭“记录中的会话仍有效”接受回调。攻击者自己的 state 即使诱导他人在授权服务器完成操作，也不能绑定至攻击者的连接。重复候选和 completion 不重复交换。

回调是显式 `@PublicApi` 白名单端点，无需浏览器携带平台 Bearer；只能凭有效一次性 attempt 恢复作用域，不能从路径、header、payload 中的 appId/tenantId/actorId 恢复。重新校验发起用户/会话有效性、App/租户成员关系及开始授权所需权限。会话失效、连接已替换、已撤权、过期、重复或错误 issuer 均拒绝，不发布 Token。

按注册配置支持 GET query 与 POST form_post，严格拒绝重复参数、混合 code/error 和 query/form 冲突。支持 RFC 9207 时必须精确校验 iss；不支持时使用每个客户端注册独立的固定回调 URI 防止授权服务器混淆，不自动接受任意返回 issuer。禁止客户端传入任意回跳地址。

**需要随设计批准的规范取舍：** 现行“敏感数据不进入 URL”原则继续覆盖密码、API Key、长期 Token；为兼容只支持标准 query 回调的 OAuth 提供方，提议仅对一次性授权码回调的短期 code/state 建立专门协议例外。优先采用提供方支持的 form_post。实现时须同步登记这一窄例外：代理/应用/链路追踪不记录回调 query、表单或响应 Location；no-store、Referrer-Policy: no-referrer、固定无第三方资源结果页，立即 303 清除当前地址中的参数。无法控制代理查询日志时，该注册只允许 form_post 或拒绝启用 query 回调。此次设计交付不更改现行规范或开放端点。

completion 完成校验后只原子消费 attempt 并登记专用操作；code 在最短期限内加密保留，后台受控执行交换。响应不把 Token/code/provider 原始错误拼进结果页 URL。错误和状态查询必须重新登录并校验记录归属；单有 attempt ID 不能查看详情。

## 10. OAuth2 自动获取、刷新和未知结果

### 10.1 正常取用

- Client Credentials 首次使用或缓存过期时自动获取 Token；授权码连接首次由授权回调创建 Token，后续自动使用 Refresh Token。
- 有效期按 expires_in 和可信 Clock 计算，默认提前量为 `min(60 秒, TTL 的 10%)`。提供方不返回有效期时，必须由其注册显式配置固定 TTL，否则拒绝缓存，不猜测永久有效。
- scope 规范化去重；返回 scope 缩小不能满足当前绑定时拒绝此次使用，不自动扩大权限。Token 类型本轮只接受 Bearer；其他 sender-constrained 类型必须有已实现且显式声明的策略。
- 可用 Token 直接取用；进入刷新窗口后提交一个刷新操作。旧 Token 尚未到硬截止且绑定有效时可继续使用；硬过期后等待受同一请求剩余预算约束，否则业务请求以 NOT_SENT 结束。

### 10.2 并发与事务

Access Token 缓存可按 binding/scope/audience 分开；**Refresh Token 家族只由 connection 对应的唯一 `oauth_refresh_grant` 拥有**，不复制进多个缓存条目。所有利用这个家族的刷新，不论目标缓存键是什么，都按同一个 refreshGrantId/generation 加锁和取派发围栏；每个家族最多一个在途刷新。Client Credentials 没有共享 Refresh Token，按其完整缓存键合并获取。

短事务取得 connection/refresh-grant 行锁、建立 operation、固定 refreshVersion/generation/credentialVersion 和期限，再提交；网络调用在事务外。返回先作为该 operation 的密文响应事实保存，再在短事务中核对围栏和当前授权状态后，原子发布新的家族 Refresh Token 与本次目标 Access Token。等待其他 audience 的调用只能使用更新后的 Refresh Token 再开操作，不能并发消耗旧值。

Refresh Token 轮换时 Access/Refresh Token、新版本和过期时间原子替换；响应未提供新 Refresh Token 时仅在协议允许下保留当前已知值。不得让并发 Worker 各自使用同一个旧 Refresh Token。旧代次、过期租约和撤销后的迟到响应不能恢复 READY 或覆盖当前 Token。

家族授权范围固定为当前有效 consent；Access Token 响应的 scope 不直接改写 Refresh Token 家族范围。家族 UNKNOWN 或 invalid_grant 使整个连接 REAUTH_REQUIRED，并使其全部 Access Token 缓存不可用；解除单个消费者绑定只失效该绑定缓存，不替其他使用方撤销共享连接。撤销连接时向维护者显示所有受影响绑定。

普通 OAuth 客户端秘密轮换在已有 Token 操作未完成时返回资源忙，避免在轮换 Refresh Token 中途切换秘密；紧急停用/撤销始终允许。clientId/issuer/policy 不变的秘密轮换可保留已确认的授权和 Refresh Token，但旧 Access Token 缓存失效，后续使用新客户端秘密刷新。改变客户端身份/授权目标或 mTLS 绑定的 Refresh Token 所依赖证书时，必须重新授权。

### 10.3 恢复与失败分类

| 情况 | 行为 |
| --- | --- |
| 发送前 DNS/授权/预算失败，确认未发送 | 保留未发送事实，可由受控策略另行调度，不消耗一次性 code/Refresh Token 的外部使用机会。 |
| 收到有效 Token 响应，提交前崩溃 | 从已持久化的密文返回事实恢复发布，核对同一 generation，不再次调用提供方。 |
| 已登记派发后失联，或响应丢失/发送结果不明 | operation 记录 UNKNOWN；不因为租约过期就重发旧 operation。授权码/Refresh Token 操作转 REAUTH_REQUIRED，不再次使用可能已消费的旧值。发送后的 5xx、无法解释的响应或无法持久化的新 Token 也不能证明旧一次性材料未被消费，按同样规则处理。 |
| Client Credentials 操作 UNKNOWN | 原操作保持 UNKNOWN；后续独立需求允许创建新 generation 的获取操作，不伪称恢复了旧请求。 |
| invalid_grant、已撤销或 Refresh Token 失效 | REAUTH_REQUIRED，清除可用缓存，提示重新授权；不无限刷新。 |
| 业务 HTTP 返回 401 | 当前响应原样返回并使相应 Access Token 缓存失效；后续独立调用可刷新，不自动重发当前业务请求。 |

派发记录与实际网络无法形成原子事务；已登记派发但实际未发出的崩溃也可能保守归为 UNKNOWN。本轮不承诺外部 Token 调用恰好一次。异步 payload 只含 operation ID；专用 job type 禁止通用异步 API 伪造、重试或覆写。

Token 端点超时默认 10 秒、配置范围 1..30 秒，并受调用方剩余预算约束；DNS、排队等待和材料准备均计入业务 HTTP 的总预算。Token 端点 UNKNOWN 与业务 HTTP UNKNOWN 分开：尚未发送业务请求时，业务仍是 NOT_SENT，不能因为取 Token 超时就声称业务请求结果未知。

自动获取/刷新以实际使用需求驱动，不持续刷新长期无人使用的连接。Client Credentials 的临时限流/服务不可用按受控注册策略冷却，默认每个缓存键 5 分钟内最多 3 次独立获取，等待遵守当前截止时间；不会因大量并发调用绕过冷却。invalid_client/unauthorized_client 等配置错误不循环重试，需凭据/配置修正。一次性 code/Refresh Token 不适用这种盲重试策略。

## 11. 网络、mTLS 与签名约束

Token/撤销端点和业务资源端点分别授权；必须 HTTPS、固定经验证 DNS、保留主机证书校验、禁止重定向/自动重试/代理/Cookie，并限制目标、Header、正文、响应及总预算。Token 响应默认最多 64 KiB、硬上限 256 KiB；证书/密钥输入单份最多 128 KiB，超界在持久化前拒绝。

OAuth registration 的 endpoint 不能由运行参数覆盖；变更端点推进 policyGeneration 并使旧绑定不可使用。即使拥有普通元数据编辑权，也不能通过换地址向新目标发送旧秘密。授权浏览器端点来自已注册配置，不将令牌端点请求暴露为任意 URL 代理。

mTLS 使用每个材料版本独立的 SSLContext/连接池键，不修改 JVM 全局 TLS 配置，不跨租户复用客户端身份，验证证书和私钥匹配及有效期。OAuth Token 端点与资源端点的证书用途分别授权；证书绑定 Token 的缓存键包括证书身份。

签名覆盖最终 URI、方法、指定 Header 和实际发送的字节；签名后不得再次拼路径、改正文或自动跳转。RFC 9421 签名固定 nonce/created/expires 约束；SigV4 固定注册的 region/service，使用成熟签名实现或官方向量验证。私钥和 sessionToken 不进入请求摘要。

## 12. 数据模型与审计类型

以下是拟新增的逻辑表，不修改已交付 48 份 SQL。除显式 PLATFORM 密钥退役技术过程外，所有凭据及 OAuth 表显式带非空 app_id、tenant_id；外部调用的执行来源单独保存。无物理外键。

| 表 | 主要字段/事实 | 审计类型与主体 |
| --- | --- | --- |
| credential | code/name/kind/status/current_version/policy_generation/version_no/expiry | 独立可变配置；SYS_USER，受控导入允许 SYSTEM/NULL + execution_ref；created/updated 主体分别保存。 |
| credential_version | credential_id/material_version/kind/validity/安全展示快照 | 不可变版本动作；实际 created_by_type/id、created_at、execution_ref；不补造历史。 |
| credential_secret | version_id/ciphertext/nonce/key_version/wrap_version/material_state | 加密封装与销毁技术过程；真实写入/重包/销毁 operation 引用，不套假创建人模板。 |
| credential_key_retirement | scope=PLATFORM/key_version/state/drain_until/retired_at | 实施细化：根密钥排空/退役技术过程，仅实际执行引用与时间；跨 App 查询只返回计数，不返回密文。 |
| credential_binding | consumer_type/id/credential_id/origin/scheme/policy_generation/connection_id/status/CAS | 绑定/解绑动作；bound_by、unbound_by、动作时间与来源，变更保留 action。 |
| credential_action | credential_id/action/version_before/after/actor/execution_ref/time | 不可变维护/撤销历史，SYS_USER 或真实 SYSTEM/NULL 来源。 |
| credential_use_log | binding/version/consumer/execution_ref/admission/outcome_code/time | 不可变取用准入事实，真实执行主体和来源；不保存秘密或业务请求正文。 |
| oauth_client_registration | credential_id/issuer/client_id/grant/auth_method/endpoints/allowed_scopes/audiences/redirect_uri/CAS | 独立可变配置；可信 SYS_USER，安全变更推进 policyGeneration 并记 action。 |
| oauth_authorization_attempt | connection/client/session/requester/state_hash/browser_proof_hash/PKCE 与候选回调封装/expiry/consumed_at/fence | 授权技术过程；真实 requester 与回调执行引用分别保存。 |
| oauth_connection | credential/client/connection_code/consent_scope/audience/status/generation/refresh_grant_id/CAS | 授权连接配置及状态；真实创建/重新授权/撤销动作，自动状态变化为 SYSTEM 来源。 |
| oauth_refresh_grant | connection_id/refresh_version/generation/Refresh Token 密文/consent_scope/state/CAS | 一个连接唯一的可变刷新技术过程，独占 Token 家族与派发围栏；只保存实际 operation/execution_ref。 |
| oauth_token_set | connection/binding/cache_key/token_version/Access Token 密文/expiry/scope/TLS 绑定 | Token 技术事实；operation/execution_ref，不把 Worker 当作请求人。 |
| oauth_token_operation | kind/owner/generation/credential_version/token_version/status/deadline/dispatch/密文返回事实 | 原生认证调用技术过程；真实 requested_by 与实际 SYSTEM 执行来源分开。 |
| credential_import_entry | source_kind/id/CAS/material_version/源密文 SHA-256/目标 credential_id/upgrade_run/status | 一次性导入技术过程；唯一来源映射、实际升级执行引用，不作为运行时旧契约适配器；不保存可枚举的密码明文摘要。 |

唯一性至少包括 `(app_id,tenant_id,code)`、`(app_id,tenant_id,credential_id,material_version)`、有效消费者绑定、每个 connection 的唯一 Refresh Grant，以及 Token 缓存键当前代次。oauth_connection 不保存含糊的单一 current_token_id，改为唯一 refresh_grant 引用，Access Token 经缓存键独立选择。导入来源由 app 注册，核心不固化 external-account 的模型或权限。索引覆盖状态/过期清理、owner/operation、未完成调用和 action 时间分页。运行分页不使用 CTE WITH。

关系变更由应用事务与固定锁序校验：credential → binding/connection → token/operation；多 ID 按升序锁定。消费者本身通过其端口参加变更校验，禁止写跨模块表的通用级联触发器。重包不改不可变版本事实；秘密销毁保留版本、动作和 UNKNOWN 事实。

## 13. 应用服务与扩展端口

拟提供：

- `CredentialManagementService`：创建、修改公开元数据、替换材料、启停/撤销、版本/动作查询。
- `CredentialBindingService`：通过消费者授权端口创建/更新/解除受控绑定。
- `CredentialAccessService`：可信取用上下文 + bindingId + 目标/用途，核对真实消费者后，在短生命周期回调中提供类型化材料；不暴露任意 secretRef→明文的 API。
- `OAuthAuthorizationService`：授权开始、一次性回调受理、连接查询与撤销。
- `OAuthTokenService`：在当前预算内取得可用 Token、合并刷新、发布/恢复原生结果。
- `CredentialCipherPort`/`CredentialKeyringPort`：复用 common 算法，提供持久化 keyring 适配器和后续 KMS 替换点。
- `CredentialConsumerAuthorizationPort`：由 app 注册实现，核对真实使用资源、状态、权限与当前绑定。
- `OAuthTokenEndpointPort`、`OAuthInitiatorAuthorizationPort`：受控网络调用及当前 IAM 会话/权限重校验。

HTTP 定义自己的 `HttpAuthenticationPort.prepare(...)`，结果含已准备的认证头、可选客户端证书和发送许可；app 适配器调用 credential。HTTP 核心不查询 credential 表，不接触站点账号类型。

外部自动化定义 `ExternalAccountCredentialPort`，返回经许可的当前凭据身份/版本及生成租约所需的短生命周期材料。`ExternalSiteAccount` 不再拥有长期密文；验证/采集应用服务负责凭据版本与账号验证事实的关系，Worker 不绕过所属服务直接解密并推进账号状态。

外部账号完整凭据身份固定为 `(credentialId, materialVersion, accountBindingGeneration)`：accountBindingGeneration 在换绑、解除或重新建立绑定时单调递增，不因 A/v1 与 B/v1 的版本数字相同而复用。秘密自身轮换由 materialVersion 区分。验证事实、job payload、挑战、短期租约、函数请求及回执均携带完整身份；提交、执行准入、挑战回答/消费和结果应用分别核对 App/租户/accountId/完整身份及实际 job/attempt。旧验证只能证明旧身份，迟到回执只保存原事实，不能把新身份置为已验证。消费者服务通过所属锁协议校验，不依赖异步事件及时送达才能保证安全。

## 14. 管理 API 与权限

所有普通入口位于 `/api/v1/**`，仅 SYS_USER Bearer；不通过客户端提交 actor/App/tenant。拟采用：

| API | 语义 |
| --- | --- |
| GET/POST /credentials | 分页元数据 / 创建类型化凭据 |
| GET/PUT /credentials/{id} | 详情公开字段 / CAS 修改元数据 |
| POST /credentials/{id}/versions | 整体替换秘密，生成新版本 |
| GET /credentials/{id}/versions、/actions | 安全版本元数据及动作历史，不返回密文或秘密 |
| POST /credentials/{id}/activate、/disable、/revoke | 显式 CAS 动作 |
| POST/DELETE /credential-bindings/{bindingId} | 注册资源绑定的创建/更新或解除，保留动作历史 |
| GET/POST /credentials/{id}/oauth-connections | 连接列表 / 创建指定连接 |
| POST /credential-oauth/connections/{id}/authorizations | 当前用户开始授权 |
| GET /credential-oauth/authorizations/{attemptId} | 登录态查询授权结果 |
| POST /credential-oauth/connections/{id}/revoke | 本地立即撤销；提供方支持时另行登记远端撤销操作 |
| GET/POST /credential-oauth/callback/{registrationKey} | 专用匿名白名单回调，仅按已验证 state 恢复上下文 |
| GET /credential-oauth/authorizations/{attemptId}/complete | 专用匿名白名单 completion，必须核对短期浏览器证明及服务器保存的真实会话后才允许交换 |

绑定创建的确切 REST 形式由实现计划整理，但不得变成任意运行解密/任意目标执行入口。权限按三段编码拆分，例如 `credential:record:read/write/rotate/disable/revoke`、`credential:binding:write`、`credential:material:use`、`credential:oauth:authorize`。注册不自动授予角色；读权限不包含使用权。

远端 OAuth 撤销按提供方已注册端点和 RFC 7009 执行；本地撤销不等于远端已撤销。超时保留远端 UNKNOWN，迟到结果不能重新激活连接。

## 15. 控制台与外部账号页面升级

新增 `/platform/credentials` 为统一管理入口：列表按类型/状态/关键词分页，详情分公开配置、版本/轮换、绑定资源、OAuth 连接和动作历史。各类型使用专用字段表单，不让用户手写无类型秘密 JSON。

秘密字段只用于本次写入，编辑元数据不隐式提交秘密；替换、清除和撤销分别是明确动作。失败保留当前组件内输入，切换对象/会话或关闭后清理；秘密不得进入 localStorage、sessionStorage、通用草稿、URL 或埋点。状态和过期提示不展示原始 Token 或提供方原文。

HTTP Profile 改用带权限与类型过滤的分页凭据选择器，提供独立 mTLS 选择；OAuth 授权码类型额外选连接。列表可见不表示可绑定；服务端始终复核。NONE 无凭据。旧环境变量 secretRef 输入退出当前契约。

外部账号页面继续维护站点、归属、站点参数与验证动作，原“密码/替换凭据”表单改为选择通用凭据及授权维护入口。共享凭据轮换或 A/v1→B/v1 换绑后，账号以前的验证不能继续表示当前身份已验证；展示待验证/身份已变化，采集受理实时比较完整凭据身份与实际验证事实。

OAuth 从指定连接“开始授权”，跳转授权服务器后返回固定结果页，登录态轮询安全结果；错误区分取消、会话失效、配置改变、需要重新授权和提供方不可用。不能以 toast 作为唯一长期状态。

设计批准后、正式前端开发前，先提供可运行原型审阅类型切换、秘密替换、绑定和 OAuth 授权/失败恢复流程。原型使用合成材料，不访问真实认证服务。本次设计不创建原型或改页面。

## 16. 现有数据迁移与切换

不改写两份基线或已交付 migration，不 repair、不补默认 App、不提供运行时旧密文/环境变量兼容回退。正常升级采用新增 staging/cutover SQL 与一次性受控数据迁移工具，最终运行时只使用新契约。

1. 在当前完整迁移版本的副本上预检：统计账号/HTTP Profile ID、App/租户、认证类型、密钥版本、当前凭据版本、在途任务/挑战和实际引用。只输出 ID/原因，不输出登录名、秘密、URL query 或原密文。HTTP 环境变量授权另形成显式待导入清单。
2. 提供分阶段升级工具：先应用 staging migration 建新表与可空逻辑引用；有账号时必须显式提供旧解密 keyring 和新加密 keyring，缺钥或无法类型化的 JSON 按稳定 ID 阻止切换。空库完整 SQL 链无需虚构旧密钥。
3. 在原服务停止写入并取得独占升级锁的受控窗口，每个账号事务内解密、类型校验、用新 AAD 重加密、建立通用凭据和消费者绑定、回写引用。保留账号 ID、App/租户、当前材料版本 N、站点归属和实际验证事实；新绑定代次从 1 开始。只导入真实可见的当前版本 N，不捏造 1..N-1 历史；新凭据的实际创建动作为 SYSTEM/NULL + 升级执行引用，旧账号创建事实保持不变。
4. **协议升级需要先排空旧在途执行。** 停止新验证/采集受理，使用原版本使活动 job、待回答挑战、未到期租约和待回执操作自然结束或按原生协议取消；在这些事实仍活动时阻止 cutover。已经终态的 UNKNOWN 原样保留，不重发、不伪造成功；仍有回执期限/租约的 UNKNOWN 按原协议到固定截止后保留未知终态。新程序不兼容缺少完整身份的旧函数请求/回执，受控函数与 app 同批升级。历史终态 payload/回执保留原格式作为只读事实，不把缺少的新字段编造进旧历史。
5. 账号在导入时的当前已验证材料为 N，且经源 CAS 证明正是本次导入值时，可登记对应 `(新 credentialId,N,1)` 的迁移证明并保留原验证动作来源；旧的非当前 verifiedVersion 仅保留历史，不授予新身份验证。之后所有新 job/挑战/租约/回执使用完整身份。原 SQL trigger 中依赖长期密文/旧版本字段的约束，改为外部能力自身不可变身份保护及应用服务的跨能力锁协议，不建立读取另一模块业务表的伪外键触发器。
6. HTTP Profile 必须显式导入/绑定新凭据；可由升级工具依据原 grant 在当前部署进程读取对应环境变量、创建新凭据并校验六维绑定，禁止猜测同名引用。缺值/未授权目标按 Profile ID 阻止切换。导入不把读取到的秘密写到报告或临时明文文件。
7. 校验全部引用、材料版本、验证事实、作用域、密文可解密及恢复边界后应用 cutover migration：逻辑引用非空约束适用于需要认证的对象，移除外部账号长期密文字段和 HTTP 旧 secretRef 契约。新程序拒绝 staging 未完成状态；旧程序不可继续使用已切换库。
8. 失败重入依据持久化迁移映射与源行 CAS/加密内容安全摘要核对，已导入对象不重复生成版本；源不一致则阻止。每行引用与密文在同一事务提交，最终 cutover 失败保持 staging 数据可审计，不自动逆向改写或以数据库降级恢复。

正式执行升级、服务停写和部署需要对应操作授权；此次只设计，绝不操作原服务或真实账号秘密。具体 SQL 版本号在实施时按 Asia/Shanghai 当前时间生成，表/权限/迁移总数以真实门禁更新，设计文档不提前改写现行数量事实。

## 17. 验收与失败用例

- 类型材料：所有支持类型的成功、缺字段、错算法、空白/超界、非法证书/私钥不匹配、重复 Header、认证覆盖；秘密元数据与明文从未通过普通 API 返回。
- 加密：随机 nonce、AAD 篡改、同租户双 App/同 App 双租户交换密文拒绝；旧 key 缺失、keyring 重包、秘密销毁不改版本历史。
- 授权：读不等于使用，伪造消费者/目标/actor、越权绑定、停用资源、撤权、origin/策略改变及 CAS 竞争拒绝；许可过期和撤销前后线性化边界。
- HTTP：Basic/Bearer/API Key、真实 mTLS（CA 与主机校验保留）、RFC 9421 和 SigV4 官方向量、凭据轮换生效；总预算包含 Token 等待；401/UNKNOWN 均不隐式重发业务请求。
- OAuth2 受控服务：Client Credentials 缓存命中、期限边界、授权码 + PKCE、query/form_post 回调、同浏览器 Cookie 证明、攻击者 state 诱导另一个浏览器授权拒绝、state 一次性/过期/跨 App/会话失效/混淆、明确多连接、scope/audience 和证书绑定隔离。
- OAuth2 并发恢复：同一 connection 下不同 binding/scope/audience 的并发刷新只消费一个旧 Refresh Token，轮换原子提交，进程重启、派发前后崩溃、返回已存未发布、迟到响应、invalid_grant、刷新 UNKNOWN 使整个家族不可用、撤销与秘密轮换竞态；不伪造恰好一次。
- 外部自动化：真实账号绑定/验证/采集、轮换及 A/v1→B/v1 使旧验证和迟到回执失效；旧活动 job/挑战/租约阻止切换，终态 UNKNOWN 保留且不重放。
- 真实 PostgreSQL staging→受控导入→cutover：同名双 App/双租户、真实旧字段密文、缺 key、非规范旧 JSON、失败重入、源行变更、索引/CAS、引用保护、审计类型、零外键和历史基线 hash。
- 装配：ApplicationContextRunner 覆盖模块独立装配、缺 key 的拒绝、两个调用端口和无循环依赖；应用级 context smoke 另跑，不能代替真实 DB/网络验收。
- 前端：类型化表单、失败保留输入、重复提交、会话/对象迟到响应、秘密不落本地存储、授权结果页和分页绑定；桌面/小屏/键盘真实后端浏览器流程。
- 后端全量 clean test、前端 lint/typecheck/test/build/check:design、架构依赖门禁、无物理外键、文档/空白检查，分别保存初始失败、修复、跳过和最终结果；真实供应商的授权、证书/密钥和端点可达性单独验收。

## 18. 实施顺序与设计批准后的产物

本设计属于跨模块项目，可分阶段提交，最终验收覆盖完整范围：

1. 通用凭据领域、typed material、加密封装、版本/动作、Repository 与使用授权端口。
2. 绑定、消费者桥接及 HTTP Basic/Bearer/API Key，默认数据库秘密来源；外部账号秘密引用改造。
3. OAuth 客户端/连接/原生操作账本，Client Credentials 与并发 Token 生命周期。
4. 授权码 + PKCE、回调与重新授权、撤销；真实受控 OAuth 服务与故障注入。
5. mTLS、RFC 9421 HMAC、SigV4 及授权组合验证。
6. 类型化控制台与消费者选择器，先原型，再开发和真实浏览器验收。
7. 受控旧数据迁移、切换、完整回归、架构/安全审查及交付文档。

批准设计后再编写逐任务 TDD 实施计划和迁移操作手册；本设计阶段不编写产品代码、运行真实数据迁移、push 或部署。

## 19. 规范依据

- [OAuth2 框架 RFC 6749](https://www.rfc-editor.org/rfc/rfc6749.html)：Client Credentials、授权码与 Refresh Token 的基础契约。
- [OAuth2 安全最佳实践 RFC 9700](https://www.rfc-editor.org/rfc/rfc9700.html)：PKCE、混淆/注入防护、刷新安全；本轮不实现 Implicit 或 Password Grant。站点密码材料与 OAuth Password Grant 是不同用途。
- [授权服务器识别 RFC 9207](https://www.rfc-editor.org/rfc/rfc9207.html)：回调 issuer 核对。
- [Form Post Response Mode](https://openid.net/specs/oauth-v2-form-post-response-mode-1_0.html)：以表单提交授权响应的协议形式。
- [OAuth2 mTLS RFC 8705](https://www.rfc-editor.org/rfc/rfc8705.html)：客户端证书认证与证书绑定 Token。
- [Token 撤销 RFC 7009](https://www.rfc-editor.org/rfc/rfc7009.html)：提供方支持时的撤销端点。
- [HTTP Message Signatures RFC 9421](https://www.rfc-editor.org/rfc/rfc9421.html)：本轮 HMAC 签名策略的标准形式。
- [AWS SigV4 官方说明](https://docs.aws.amazon.com/IAM/latest/UserGuide/reference_sigv.html)：明确区域/服务及最终请求签名。

项目边界沿用[系统架构](../../architecture/system-architecture.md)、[App/租户作用域](../../architecture/app-tenant-data-scope.md)、[权限设计](../../security/permission-design.md)、[编码规范](../../scope/coding-standards.md)、[审计与质量门禁](../../scope/quality-gates-scope.md)。

## 20. 独立可实施性检查与补充决定

独立审阅提出三项会改变实施计划的问题，均由设计补齐，不留给实现者猜测：

1. 匿名回调如何证明属于发起浏览器：采用每次授权独立的短期 HttpOnly 证明 Cookie，以及 callback→303 completion 的两步处理，见第 9 节。不能仅检查记录中的会话仍有效。
2. 多缓存键是否会并发消费同一 Refresh Token：采用 connection 唯一 Refresh Grant 与家族围栏，Access Token 独立缓存，见第 10、12 节。
3. 外部账号 A/v1→B/v1 如何避免验证/任务身份碰撞：全链路使用 credentialId/materialVersion/accountBindingGeneration；旧活动协议排空后切换，见第 13、16 节。

以上为作者补充的设计决定；代价分别为同源 HTTPS/Cookie 部署约束、同一 Refresh 家族刷新串行化，以及一次需要停写并排空在途执行的受控升级窗口。通用签名协议范围、query 回调窄例外与根密钥管理也须随设计一并审阅。

## 实施细化：密文维护

2026-11-06：第7节落实为七类密文独立技术 CAS、加解密/写入共享数据库密钥租约与退役排他租约。成功重包登记至少60秒的旧快照排空窗口；所有引用清空且租约/窗口排空后方可登记退役，活动密钥与退役版本复用均拒绝。原生返回副本恢复上限24小时，超期由所属服务转为 UNKNOWN 并清除秘密，不重发。统一保留资源对固定认证秘密期限明确不支持 Hold，版本/动作/UNKNOWN 事实继续保留。机制与审计分类见[凭据密文生命周期](../../security/credential-material-lifecycle.md)。这些是已批准保留与重包要求的实施细化，不执行真实密钥移除或数据库切换。
