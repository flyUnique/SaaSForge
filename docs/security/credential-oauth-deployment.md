# 通用凭据 OAuth 授权入口部署约束

本能力用于平台代表已授权连接调用外部服务，不作为平台登录入口。根密钥继续由部署/KMS 提供；业务密码、API Key、Client Secret 和 Token 使用凭据模块的受管密文，不进入环境变量回退路径。

浏览器授权必须配置 `saasforge.credential.oauth.public-origin`，值为唯一可信的 HTTPS Origin（不包含路径、查询或 fragment）。授权服务器登记的 redirect URI 必须精确等于该 Origin 下的 `/api/v1/credential-oauth/callback/{registrationId}`。回调/完成/结果地址由该配置生成，不根据客户端 Host 或 forwarded header 选择目的地址。TLS 在代理终止时，应使用受控的可信代理转发配置，使 Servlet 正确认定 HTTPS；禁止通过允许任意请求头模拟 HTTPS。

默认不允许 query 响应模式。启用之前，运维人员必须完成以下日志配置，并显式设置 `saasforge.credential.oauth.query-logging-sanitized=true`。可参考 [Nginx 配置](../../deploy/nginx/credential-oauth-callback.conf.example)。FORM_POST 模式也必须禁止请求体、Cookie、Set-Cookie、Authorization 和 Location 捕获。

- 代理、负载均衡器、CDN、WAF、应用访问日志只能记录 method、路径模板、状态、耗时和安全关联 ID；不得记录完整请求行、query、请求体或上述认证 Header。
- APM/OTel Agent、错误报告、录屏与网络追踪必须对 `/api/v1/credential-oauth/**` 禁止 query、body、请求/响应认证 Header 捕获。禁用该入口的请求详细日志，检查 exporter、采样处理器及上游是否会在 Servlet 之前导出。应用过滤器会设置隐私响应头并覆盖已知 server-span URL/query/body/cookie/Location 字段，但无法撤回代理或外部 Agent 已导出的秘密。
- 用合成 code/state/错误回调及上游失败验证实际日志和 traces；确认认证数据不出现在告警或失败页。该布尔配置是部署方的明确确认，不等同于平台自动验证了所有上游设施。

仅四个协议 Handler 为匿名白名单：GET/POST callback、GET authorization completion、GET result。授权发起、状态查询、连接撤销均要求 SYS_USER Bearer、有效会话及当前权限。匿名入口仅通过高熵 state 找到已保存作用域；不创建默认 App、默认租户或伪造匿名 SecurityContext。

发起端与回调端各设置一份独立 `__Host-` Cookie（Secure、HttpOnly、SameSite=Lax、Path=/、无 Domain）。FORM_POST 的跨站 POST 不依赖初始 Cookie；它只登记候选并设置第二份 Cookie，再 303 到固定同源 GET 完成页。完成页需要两份证明和原发起会话的当前权限，之后才登记一次性原生授权码交换。页面无第三方资源，结果页不携带 code/state/Token 或可兑换票据。

连接撤销立即在本地作废授权及在途代次。提供方有注册的 RFC7009 端点且存在 Refresh Token 时，可独立登记有界远端撤销；HTTP200 仅表示远端撤销事实，响应体被忽略。远端 NOT_SENT/FAILED/UNKNOWN 与本地 REVOKED 分开呈现，UNKNOWN 不自动重发或恢复本地授权；授权服务器和资源服务器的撤销传播延迟由其实现决定。

## 本地受控 HTTPS 验证

下述命令只创建临时证书、Testcontainers PostgreSQL 和合成账号，不访问真实授权服务器。测试内的 Java TLS 客户端只信任临时身份；浏览器工具的证书异常仅限隔离的测试会话，不改变系统/JVM 全局信任。

先在 `admin-web` 安装锁定的依赖（`corepack pnpm install --frozen-lockfile`）。脚本默认通过 Node.js 使用该项目的 Playwright。浏览器依次使用 `--browser` 指定的可执行文件、环境变量 `PW_CHROMIUM_EXECUTABLE_PATH`、macOS 标准路径下的 Chrome 或 Playwright 已安装的 Chromium。可在 `admin-web` 执行 `corepack pnpm exec playwright install chromium` 安装浏览器，也可显式传入 `--playwright-cli` 使用已有包装器。

在一个终端运行下列命令。请为每次检查创建新的临时目录，将输出的 ready 文件路径用于第二个终端。普通后端测试无需浏览器标记，也会验证 HTTPS 登录、原生授权码交换和撤销。

```bash
ready="$(mktemp -d)/ready.json"
printf '%s\n' "$ready"
JAVA_HOME=$(/usr/libexec/java_home -v 21) mvn -f backend/pom.xml -pl saasforge-app -am test \
  -Dtest=CredentialOAuthHttpsLiveTest -Dsurefire.failIfNoSpecifiedTests=false \
  "-Dsaasforge.oauth.browser.ready=$ready"
```

在另一终端将 `ready` 设为上一步输出的完整路径。等文件写入完成后，从仓库根目录执行以下命令。

```bash
python3 scripts/check_credential_oauth_browser.py "$ready"
```

需要覆盖控制台的授权交互时，先在 `admin-web` 运行 `corepack pnpm build`，再为上述 Python 命令追加 `--console-dir admin-web/dist`。脚本同时核对连接行中的“可用”和服务端的 `READY` 状态。默认运行方式通过标准输入传递测试数据。

ready 文件含合成账号密码，仅当前用户可读，测试结束删除；脚本生成的临时代码自动销毁，不得提交 ready 文件、临时代码或原始工具日志。安全结果和截图保存在 `output/playwright/credential-oauth/`。脚本成功后写入 `.done`，测试结束。为制造抢先完成的确定性时序，仅竞争用例暂停受控 AS 重定向与回调响应；正常 query/form_post 用例使用浏览器自动导航。

## 原生 AsyncJob 执行与期限

OAuth 原生操作使用现有 `credential-oauth-operation` AsyncJob。创建与 operation 同事务提交，`THREAD` 在提交后立即触发；事务回滚不执行。统一异步任务扫描只负责漏触发、容量拒绝和重启恢复，无 OAuth 专属定时器。

Job timeoutAt 与 operation 固定总期限一致，包含排队；Token 的 1..30 秒执行预算（默认 10 秒）从 Worker 实际开始时计算，并取总期限内剩余时间。授权码交换仍不超过回调后的最长 60 秒窗口。`execution_job_id/execution_job_attempt` 保存真实物理 Worker 来源，与 requested_by 分开；旧 attempt、已取消任务和重复触发不能重发原生请求。

现有 AsyncJobExecutionLane 对该 job type 提供有界隔离，配置 `saasforge.credential.oauth.execution.concurrency` 默认 4（1..64），`queue-capacity` 默认 64（1..4096）。这是本地执行器容量，不是跨实例总容量承诺；执行器拒绝的任务留库，由现有统一扫描恢复。无需缩短统一扫描周期。

停止受理或维护前应排空活动 operation 和 IN_FLIGHT Refresh Grant。UNKNOWN 保留且禁止重放。Job 失败/超时仅协调原生事实，RETURNED 仍恢复本地发布，不能改写为未发送或再次调用提供方。
