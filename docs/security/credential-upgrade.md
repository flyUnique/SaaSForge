# 通用凭据离线采用

普通新安装可直接在控制台登记材料、配置供应商并授权，无需运行离线命令。[数据库初始化](../scope/database-initialization.md)随种子登记 20 条空来源就绪记录。需要采用适配器支持的现有配置或材料时，在**已完成当前初始化**的数据库上使用本手册。离线采用只处理本批已授权的来源，不升级旧库结构或搬移整库数据。

## 运行入口

使用 Java 21 构建应用包，并运行独立的采用入口：

```bash
JAVA_HOME=$(/usr/libexec/java_home -v 21) mvn -f backend/pom.xml -DskipTests package
scripts/credential-upgrade.sh adopt --help
```

脚本通过 `PropertiesLauncher` 运行 `CredentialConsumerAdoptionMain`，不会启动普通 Web 应用。可用 `SAASFORGE_CREDENTIAL_UPGRADE_APP_JAR` 指定已构建的应用包。数据库连接来自 `SAASFORGE_CREDENTIAL_UPGRADE_JDBC_URL`、`SAASFORGE_CREDENTIAL_UPGRADE_USERNAME`、`SAASFORGE_CREDENTIAL_UPGRADE_PASSWORD`。通用凭据 keyring 来自 `SAASFORGE_CREDENTIAL_UPGRADE_NEW_KEYS`（版本名到 Base64 AES key 的 JSON 对象）和 `SAASFORGE_CREDENTIAL_UPGRADE_NEW_ACTIVE_VERSION`，应与目标应用的通用凭据配置一致。各批的原材料引用由所属适配器读取。工具不会生成根密钥或将秘密写入参数、报告或中间文件。

## 消费者批次切换

批次由随发行包注册的适配器决定；未注册的批次返回 `ADOPTION_ADAPTER_REQUIRED`。批次阶段标识只用于协议和回执，不是 Flyway 目标版本。命令要求当前发行的种子成功执行，且发行包内所有 Flyway 脚本均已执行并通过校验。遇到未知的已执行版本、校验值变化或待执行迁移时，拒绝变更。离线采用不执行 Flyway 迁移。

清单只登记已批准的非秘密来源和目标，包含本批探测到的所有仍可执行来源。数据库来源使用 `resourceId`，配置来源使用 `namespace` 与 `code`，都必须显式声明归属和精确修订。所属适配器准备目标和用途，并与清单精确匹配。单批最多 10,000 条来源，清单最多 8 MiB。

以下为一条平台配置来源的格式示例。发行批次提供自己的注册代码、合法身份、用途和安全配置摘要：

```json
{
  "authorizations": [
    {
      "origin": "DEPLOYMENT_VARIABLE",
      "source": {
        "kind": "EXAMPLE_PROVIDER",
        "owner": {"ownerScope": "GLOBAL"},
        "namespace": "provider-config",
        "code": "primary",
        "revision": "7"
      },
      "targetScope": {"ownerScope": "GLOBAL"},
      "binding": {
        "consumerScope": {"ownerScope": "GLOBAL"},
        "consumerType": "EXAMPLE_PROVIDER",
        "purpose": "AUTH",
        "policy": {
          "target": {
            "kind": "NATIVE_PROVIDER",
            "identity": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
          },
          "revision": 7,
          "securityConfigurationDigest": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        },
        "scheme": "API_KEY",
        "materialVersion": 7,
        "pinVersion": true
      }
    }
  ]
}
```

1. 运行 `adopt preflight --batch CODE --manifest /secure/adoption.json`。预检只读，报告当前尝试 ID、精确来源、可用状态和原因码。尚未准备授权清单时可用空清单取得库存及差异；库存缺失或不能核验时停止。
2. 在已授权的维护窗口内停止受影响的写入，按所属能力排空活动工作。每个变更命令提供本次真实的 `--execution-reference` 和 UTC 格式的 `--maintenance-expires-at`。适配器在原生库存锁下复验仍可执行的修订、原生操作和租约。阶段事实、凭据及原生关联在受锁会话内写入。
3. 确认当前尝试。当前已有种子的 `VERIFIED_EMPTY`、而预检发现可采用的来源时，用批准后的清单执行 `adopt restage --batch CODE --manifest /secure/adoption.json --supersedes OLD_ATTEMPT`，其中 ID 取自预检。只有没有既有尝试的适用批次才从 `adopt stage` 进入。
4. 记录准备命令返回的 `attemptId`。用同一批次、同一清单、`--attempt ID` 及各自的维护证明依次运行 `adopt import`、`adopt verify`、`adopt cutover`。导入只读取已授权的实际材料；复验重新检查库存、目标与证明，切换事务更新对应的门禁和原生关联。文件存储等有额外证明要求的批次遵循下文的能力契约。

采用失败的事务整体回滚，失败阶段和安全原因保留供核对。精确重试已提交的 `CUTOVER` 返回既有结果；异清单、旧尝试或错状态请求拒绝。活动或终态 UNKNOWN 遵循所属能力的回执和恢复契约。

### 恢复已准备的批次

已准备、导入、验证或确认空库的批次遇到合法来源变化时，重新预检当前库存并取得对新完整清单的授权。在当前初始化结构的停写窗口运行 `adopt restage --batch CODE --manifest /secure/replacement.json --supersedes OLD_ATTEMPT`，同时提供本次维护执行引用及窗口结束时间。新清单必须精确匹配锁内库存。若材料已换代，所属模块登记对应的新修订，再授权该修订。

恢复在一个事务内保留旧尝试、旧导入证明和原材料。所属模块在原生锁下验证并解除旧尝试建立的精确关联，通用凭据侧只解除该绑定，保留原凭据与其他合法绑定。无法确认原关联可解除时，恢复事务回滚。恢复时若所属适配器发现仍可执行的旧来源或无法确认库存，即使恢复未成功，原先的空库门禁也会关闭。工具回滚所属模块的保存点，在同一个数据库事务内持有阶段锁和旧尝试锁并提交门禁失效记录。随后须重新确证库存为空或完成新尝试的准备。成功后用新报告的 `attemptId` 重新导入、验证和切换。确实已无可执行旧来源时，新尝试可登记 `VERIFIED_EMPTY`。已完成的切换保留原回执。


## 文件解析完成订阅

`FILE_PARSE_DELIVERY` 用于按确切归属采用原部署的完成订阅。普通新安装从维护 API 新建订阅并绑定通用凭据。

维护窗口内从旧部署的有效 `saasforge.file-parsing.delivery.subscriptions` 导出完整 JSON 数组。CLI 通过 `SAASFORGE_FILE_PARSE_DELIVERY_LEGACY_CONFIG` 读取该独立文件，字段为 `appId`、`tenantId`、`code`、`endpoint`、`credentialReference`、`kinds` 和 `active`。通过 `SAASFORGE_FILE_PARSE_DELIVERY_LEGACY_MATERIAL_MAP` 提供另一份 JSON 对象，将旧 resolver reference 映射到明确的维护进程环境变量名。该变量的 Base64 值表示旧 resolver 返回的实际字节。映射文件只记录变量名。停写前可只读预检完整来源清单。进入准备及后续变更阶段时在同一围栏内核验排空。导入和复验读取已授权的实际材料并验证 16 字节最小值，导入保存实际长度事实及回环端点的精确批准。导出不存在或读取失败时，切换无法继续。

按原 `adopt preflight`、准备、导入、验证与切换 流程操作，将预检得到的授权坐标和策略写入单独的批准清单。旧格式的 PENDING、RUNNING 和 WAITING Job 必须先在旧进程正常处理完。切换后移除旧服务端订阅配置，使用维护 API 和凭据控制台管理。终态旧 Job 与原幂等键保留。

## Agent MCP 连接

`AGENT_MCP` 用于按精确 MCP 连接、端点和认证方案采用原材料；运行侧由连接维护 API 绑定当前租户凭据。

从旧部署实际生效的 MCP Grant 导出完整 JSON 数组，将文件路径设为 `SAASFORGE_AGENT_MCP_LEGACY_GRANTS`。每项包含 `reference`、`appId`、`tenantId`、`endpointUri`、`headerName` 和 `envVariableName`。通过 `SAASFORGE_AGENT_MCP_LEGACY_MATERIAL_MAP` 提供另一份 JSON 数组，每项包含同样形状的 `grant` 对象以及经核对的 `scheme`，取值 `API_KEY` 或 `BEARER`。两份文件均只记录元数据和变量名。预检逐一匹配数据库中保存的 Header、引用、完整端点、App 和租户，拒绝大小写等价的歧义授权和未匹配的部署 Grant。

独立授权的维护进程在导入、复验及切换时才读取已匹配变量。原 Header 值按明确约定转换，`API_KEY` 使用原值，`BEARER` 从旧 `Bearer <token>` 值提取令牌。旧进程需要先排空 Agent Run、MCP/Agent Tool 调用、会话租约和运行中的 Workflow TOOL 尝试并退出。切换事务复核绑定及源材料后清除旧连接引用，保留连接身份、CAS、审计字段和发现历史。终态 UNKNOWN 保留原记录。

## 签名 IM HTTP 渠道

签名渠道使用独立 `IM_HTTP` 批次。新渠道在控制台绑定对应的入站与出站用途。

离线 CLI 从 `SAASFORGE_IM_LEGACY_GRANTS` 指向的受控 JSON 文件读取原部署的有效 `saasforge.im.secret-grants`。文件是从当前有效部署配置取得的完整数组，字段使用 `reference`、`appId`、`tenantId`、`destination`、`environmentVariable`。独立维护清单只授权预检列出的精确源修订与用途，密钥原文由离线进程从已批准的原变量读取。预检扫描数据库内所有历史签名渠道，包含停用且可能继续处理保留投递的渠道。每个渠道登记 `IM_INGRESS` 与 `IM_OUTBOUND` 两条用途，来源缺失、部署 grant 不匹配或仍有可执行记录失去渠道时阻止切换。

停止旧进程接收新任务并完成正在运行的派发与领取。以原投递协议完成已领取尝试或处理为 UNKNOWN，再进入切换。未开始的排队投递、HELD 和终态历史继续保留原 ID、目的地、投递键、状态与回执。切换在验证原钥与双用途绑定后清空旧渠道引用，旧部署的运行时 grant 随后从新进程配置移除。仍处于原窗口的已签名自助绑定证明须在切换后重签。已接受的历史绑定保留原样，旧证明摘要缺失时按切换时间加协议最大时钟偏差拒绝可能在旧进程用过的时间戳。此窗口只约束自助绑定，入站消息继续遵守原验签与去重规则。

## 原生 IM 供应商渠道

已有原生供应商渠道首次升级到共享凭据时，在维护窗口内停止旧进程接收、发送和写入，排空原渠道运行租约和已领取的派发、投递。先应用本版本的 Flyway 迁移，再运行离线采用，最后启动新版应用。新安装直接绑定通用凭据。

```bash
scripts/credential-upgrade.sh adopt im-provider \
  --execution-reference "$IM_ADOPTION_EXECUTION_REFERENCE" \
  --maintenance-expires-at "$IM_ADOPTION_MAINTENANCE_EXPIRES_AT"
```

提供实际维护记录的 `credential-adoption:` 执行引用与未来 UTC 到期时间。通用凭据 keyring 必须同时包含所有待采用信封的原密钥版本和新应用使用的活动版本。命令仅读取所指数据库中仍保存完整旧信封的原生渠道，按原 App、租户、渠道 ID 和配置代次解封。每个秘密字段使用原值单独建立一条 `API_KEY` 凭据和精确用途绑定。云之家渠道从原发送地址提取规范化的 HTTPS 来源 `send_origin`，用于固定凭据的目标。完整发送地址及其路径和查询参数保存在凭据库中。一个事务核验全部材料与绑定，写入派生的公开设置并清除对应旧信封。渠道 ID、原公开配置、原创建人、最后维护人、配置代次及投递历史保留。导入与绑定动作沿用通用凭据的 SYSTEM 审计主体、空主体 ID 和实际维护引用。

密钥缺失、信封异常、已存在活跃凭据绑定或仍有运行中的旧渠道会使本次事务整体回滚。命令只报告状态、处理渠道数或安全原因码。成功后再次执行返回零项。回复地址、接入挑战和附件事件继续使用各自的加密记录，旧密钥是否可退役仍取决于这些记录的现存引用。


### SMTP 认证

使用 `NOTIFICATION_SMTP` 批次采用已有 SMTP 配置。旧 SMTP 是部署级共享连接，迁移使用显式 GLOBAL 归属、连接 ID `2026110917000001` 和修订 `1`。托管运行可显式配置 APP 与已注册 App ID。实际发送仍使用持久化投递与 Job 中的来源 App、租户及物理尝试。

预检进程从独立旧部署环境读取 `NOTIFICATION_EMAIL_ENABLED`、服务器、端口、认证与 TLS 开关，以及用户名和密码的环境变量或绝对文件路径。直接部署变量也接受 Spring 的 `SAASFORGE_NOTIFICATION_EMAIL_*` 形式。来自其他配置源的部署应先以 `SAASFORGE_SMTP_LEGACY_INVENTORY` 指定受控文件，记录旧进程的实际生效配置与材料引用。该文件和审批清单分别提供，库存文件不含材料正文。

```json
{
  "enabled": true,
  "providerCode": "netease-enterprise-smtp",
  "host": "smtphz.qiye.163.com",
  "port": 994,
  "sslEnabled": true,
  "startTlsEnabled": false,
  "authEnabled": true,
  "username": { "environmentVariable": "NOTIFICATION_EMAIL_USERNAME" },
  "password": { "file": "/run/secrets/legacy-smtp-password" }
}
```

仅对支持的旧应用环境变量路径，未设置用户名或用户名文件时，迁移读取旧 `application.yml` 的有效默认值 `notification@saasforge.example`。使用独立库存文件的部署应记录实际用户名引用，覆盖默认值的部署应提供对应实际来源。托管进程从凭据绑定加载登录信息。

切换前确认 SMTP 服务证书的签发链受部署 JVM 信任，并且配置主机与证书 SAN 匹配。私有 CA 通过部署的 JVM trust store 配置，密钥和信任材料沿部署管理。主机名不匹配时，给服务器换发包含正确 SAN 的证书，或使用证书已包含且经授权的目标名称并重新核对清单及连接修订。切换前应在获准的环境验证 JVM TLS 配置。

排空运行中的 SMTP Job 和发送尝试后准备、导入、验证与切换。排队及已知未发送的重试记录绑定到已核对的连接修订，原请求、正文快照、状态及已发送标识保持原值。实际未启用的旧部署需提供明确的 `NOTIFICATION_EMAIL_ENABLED=false` 或等价库存，并证明没有仍可执行的邮件投递。启用的无认证转发可登记空认证来源。新进程只接受本批就绪状态，启动环境清除原始用户名、密码、文件变量及旧库存入口。仍可发送的旧投递必须与启动连接的归属、目标、TLS 和修订吻合。已有 DATA 准入事实的投递可以在 SMTP 停用后恢复为 UNKNOWN。

更新目标或认证策略时先排空当前修订，再选择更高连接修订和新凭据。通过 `POST /api/v1/notifications/email-settings/smtp-credential/retire` 解除已排空的旧绑定，提交归属、绑定 ID 及版本。后台「邮件设置」中的绑定动作要求通知维护与对应 App 或平台凭据的读、绑定和取用权限。平台连接要求 ADMIN 管理租户的 SUPER_ADMIN。授权回环接收器适合验证 AUTH、DATA 和结果语义，供应商联调使用独立获准的测试环境。

### 阿里云包装短信

使用独立批次 `NOTIFICATION_WRAPPED_SMS` 采用已有包装短信配置。旧部署是显式 GLOBAL 归属，国内路由资源 `2026110919000001`，国际路由资源 `2026110919000002`，初始修订均为 `1`。两个路由分别绑定各自的完整 HTTPS 端点、API code 与认证策略。同一旧部署只存在一个共享 token 来源，两条授权均从该实际来源取材，导入后可以独立轮换。

预检从独立旧部署读取实际 `NOTIFICATION_SMS_ALIYUN_WRAPPER_*` 环境变量，也接受 Spring 的 `SAASFORGE_NOTIFICATION_SMS_ALIYUN_WRAPPER_*` 形式。缺省值按前一版应用配置求值。Apollo 等其他配置源以 `SAASFORGE_WRAPPED_SMS_LEGACY_INVENTORY` 指向的受控文件导出旧进程的实际生效配置。文件字段为 `enabled`、`providerCode`、`endpoint`、`apiCode`、`requestTimeout`、`globalEnabled`、`globalProviderCode`、`globalEndpoint`、`globalApiCode`、`globalFrom`、`globalSmsType`、`globalRegion`、`globalEndpointOverride`、`globalValidityPeriod`、`globalChannelId` 和共享 `token` 引用。引用使用 `{"environmentVariable":"实际旧变量名"}` 或 `{"file":"/run/secrets/legacy-wrapper-token"}`，库存文件只含来源引用。停写前执行 `adopt preflight`，将输出的精确路由授权放入独立批准清单。

暂停旧进程受理和领取，等待正在运行的包装发送尝试退出，再按上述通用步骤准备、导入、验证与切换。未发出的排队与重试继续走原通知渠道、接收人解析和路由。终态和原幂等键保留。确实未启用的旧部署使用明确的 `NOTIFICATION_SMS_ALIYUN_WRAPPER_ENABLED=false` 或等价库存及空授权清单登记 `VERIFIED_EMPTY`。

新运行环境清除旧 token、文件与库存入口。管理人员在「消息中心 → 通道账号」为路由选择对应归属的 API Key。路由目标、API code 或安全配置变化时递增策略修订并绑定对应材料。后台运行核对原通知投递、Job 物理尝试、App 与租户授权，人工发送使用当前授权会话。发送前将实际目标策略和派发准入作为投递技术事实持久化。对端明确拒绝按原投递重试策略处理，发包后无法确认结果进入 `UNKNOWN` 并阻止重发。用本地受控 TLS 证明协议与准入，外部供应商联调需要独立授权。


## 钉钉通知机器人

选择 `NOTIFICATION_DINGTALK_ROBOT` 批次。按精确 App、租户、账号和旧版本盘点仍可启用的机器人及活动投递。账号只有旧密文或启用状态时也进入盘点，旧数据缺少可核实材料时阻止切换。排空正在发送的投递及已运行的所属 Job 后，保留排队项与历史结果的原身份。

在停写维护窗口给独立升级进程配置 `SAASFORGE_DINGTALK_ROBOT_LEGACY_GRANTS` 和 `SAASFORGE_DINGTALK_ROBOT_LEGACY_KEYRING_FILE`，两者分别指向受保护的 UTF-8 JSON 文件。授权文件是数组，每条记录包含 `appId`、`tenantId`、`accountId`、`accountVersion`、`oldKeyVersion`、`ciphertextDigest`、`publicEndpoint` 和 `signingRequired`。摘要为已存密文字符串的 UTF-8 SHA-256。旧钥匙串是以确切旧密钥版本为键、对应 Base64 AES-GCM 密钥为值的对象。现行凭据库仍使用自身独立钥匙串。授权文件和清单按各自职责准备，任何单一清单都不能授予额外账号或目标。

按上述通用步骤预检、准备、导入、验证与切换。预检独立枚举旧记录，只展示公开目标、源和用途等安全事实。导入和验证仅在资源锁内读取授权版本的旧密文，对单一原 `access_token`、签名选项和公开目标进行精确比对。带凭据参数的公开地址、重复或歧义参数、未获准目标和旧密文不一致均阻止切换。独立批准的历史自定义 HTTPS 路径可按原目标导入。账号保存只允许新增标准钉钉目标或保留已导入的原自定义目标，预检和最终切换都要求旧目标的完整解析结果通过共享公开网络地址检查。仅能解析到私网、回环或其他不允许地址的旧目标阻止切换，保留原密文并返回安全原因 `DINGTALK_LEGACY_TARGET_UNAVAILABLE`。解析证据在数据库行锁之外取得，再于锁内核对原账号、密文版本和目标。实际发送仍会重新解析并固定公开地址，执行 TLS 验证。

切换提交时，清理已经精确验证的旧账号密文及其密钥版本，既有投递与发布制品保留原记录。已导入账号在首个托管策略下继续提供规则群业务引用的原配置版本和证据摘要，改名仍可安装原规则快照。通用原生候选继续使用托管策略版本。实际目标、凭据选择或 @所有人 策略变更后，原规则快照须重新校验和绑定。相同清单和尝试 ID 可读取既有切换回执。应用装配校验该批状态，旧账号加密配置仅供独立升级进程准备原钥匙串。

### 四厂商原生 OCR 的旧进程退出

在执行 `OCR_NATIVE_PROVIDER` 或 `OCR_SIGNED_PROVIDER` 的 `CUTOVER` 前，必须排空并停止仍持有原始 OCR 密钥的旧进程，确认进程已退出。较早发布的二进制缺少派发门禁，仍能使用内存中的密钥签名和发包。含派发门禁的版本在旧适配器签名前取得与采用命令互斥的共享锁，并在对应厂商完成切换后按原导入回执阻断旧派发。

### OpenAI 兼容与自定义 HTTP OCR

选择 `HTTP_PROVIDER` 批次。旧部署的直连网关和已配置 Authorization 的自定义 OCR 属于显式 GLOBAL。AI 资源 ID 为 `49040101`，OCR 为 `49040102`。AgentScope 按 SDK 的规则解析基地址，解码路径并在未指定版本时补 `/v1`。当两条 AI 路径的完整地址不同时，预检为 AgentScope 另列 `49040103`。导入的注册修订均为 `1`。

在独立维护进程提供旧部署的有效 `AI_ENABLED`、`AI_PROTOCOL`、`AI_PROVIDER`、`AI_OPENAI_COMPATIBLE_BASE_URL` 和 `AI_OPENAI_COMPATIBLE_API_KEY`。OCR 使用 `OCR_ENABLED`、`OCR_CUSTOM_HTTP_BASE_URL` 和明确的 `OCR_CUSTOM_HTTP_AUTH_MODE`。原匿名端点使用 `ANONYMOUS`，盘点时校验未提供认证材料。原认证端点使用 `AUTHENTICATED`，必须同时提供原 `OCR_CUSTOM_HTTP_AUTHORIZATION`。独立维护进程原样导入旧字面值或 Bearer 字节。直接 Spring 环境变量形式可加 `SAASFORGE_` 前缀。同一材料只通过一套变量提供。

认证旧端点使用 HTTPS 或已支持的字面回环 HTTP。HTTPS 地址需要保留原有非秘密查询参数时，由维护清单批准完整地址并设置 `HTTP_PROVIDER_LEGACY_OCR_PUBLIC_QUERY=true`。参数名限 `api-version`、`version`、`model`、`region`、`language`、`format`、`deployment`，每个参数只允许出现一次，值为 1 至 80 位字母、数字、点、短横线或下划线，首位须为字母或数字。配置按完整原始路径和查询参数核对。其他旧地址需要先迁至符合规则的 HTTPS 配置，预检阻止切换并给出安全原因。

运行 `adopt preflight` 获取精确的无秘密授权坐标，将其放入独立批准清单。在旧执行排空并停写后，依次执行 准备、导入、验证和切换。采用通用凭据的部署在运行应用时移除原材料变量并保留基地址。使用环境变量直连的 AI 网关可继续配置基地址和 API Key。认证 OCR 同时设置 `AUTHENTICATED` 以及精确的 Provider ID 和修订。匿名 OCR 保留 `ANONYMOUS` 并留空 Provider ID。已验证的旧认证导入事实要求该部署继续使用认证。运行时重新核对选中的注册、地址和修订。原发布摘要只沿用仍与已验证导入绑定一致的注册。

在控制台的“通用凭据”按租户、App 或平台登记 Provider 并选择凭据。后台读权限和凭据读取权限同时校验，绑定操作另需服务商维护及当前归属的绑定、使用权限。新登记使用 HTTPS。切换后，旧环境变量仍由 Batch 3 的托管函数 LOCAL 路由独立管理。


### 跨环境发布目标

选择 `METADATA_RELEASE_TARGET` 批次。在发布窗口停止受影响的源端受理并等待已开始的请求退出，先确认接收版本支持保护协议，再进行源端预检和切换。切换后按同一目标、原接收主体、原幂等键和原包摘要核对收据。参见[接收协议与升级顺序](../foundation/metadata-release/report-promotion-operations.md#接收协议与升级顺序)。

预检输出精确 App、目标 ID、旧安全修订和绑定策略。仅在审核这些坐标后将对应授权项写入清单。导入进程的 `SAASFORGE_METADATA_RELEASE_LEGACY_KEYS` 使用版本名到 Base64 AES 密钥的 JSON，按原密文版本及原 App/目标代码认证上下文解密。新 keyring 沿用通用凭据升级配置。切换成功后活动目标清除旧密文，保留原目标 ID、修订、收据及未确认发布记录。启用门禁在本批完成切换或登记空库状态后通过。

存量目标需具备可从源端访问的受信 HTTPS 地址及有效接收端 API Key。离线预检和切换使用与运行时一致的网络地址规则。仅解析到私网、回环或其它禁用地址时，返回 `RELEASE_LEGACY_TARGET_UNAVAILABLE` 并保留原密文。明确允许本机回环的部署须在独立升级进程设置 `SAASFORGE_METADATA_RELEASE_LEGACY_ALLOW_LOOPBACK=true`，并在源端运行配置设置 `saasforge.metadata-release.allow-loopback-http=true`。仅同一明确回环目标适用，并保留精确接收端身份和 HTTPS 校验。地址证据在数据库锁外获取，锁内核对原 App、目标、安全修订和密文。


### 外部 JDBC 配置修订

选择 `EXCHANGE_JDBC` 批次。在旧进程停止接收任务及写入后，排空活动导出和发布准备，再以该批次执行预检、暂存、导入、验证和切换。普通发布、可固定的历史版本、冻结配置、安装候选及待执行导出都按实际 App、租户及版本核对。已存在的配置修订 ID、密文和原摘要作为离线导入和历史事实保留。运行时只读取安全配置投影和已经验证的关联。

`SAASFORGE_EXCHANGE_JDBC_LEGACY_INVENTORY` 指向受控 JSON 文件。其 `sources` 按历史配置名保存 `databaseType`、`host`、`port`、`database`、`sslMode`、`usernameVariable`、`passwordVariable`。后两项为导入进程的环境变量名称。`keyVariables` 将历史 AES 版本映射到提供 Base64 密钥的环境变量名称。若历史部署修改了上限，`limits` 保存原 `maxPoolSize`、`connectionTimeoutMillis`、`statementTimeoutMillis`、`lockTimeoutMillis` 和 `fetchSize`。文件仅保存连接坐标、限额和变量名称。

切换后从运行时部署配置中移除已导入的命名外部来源。新外部版本使用 `MANAGED` 和相同 owner 的用户名密码凭据。`current` 由应用主库引导配置提供，运行配置应移除 `saasforge.data-exchange.sources.current.*`。指向独立数据库的旧覆盖需登记为托管外部数据源并重新发布引用。主库引用不保存重复密码。

需要处理拒绝版本时，在 `EXCHANGE_JDBC` 核验后使用 `EXCHANGE_JDBC_REJECTED` 预检并采用仍可探测的历史拒绝版本及其冻结配置。先前已核验导入的拒绝版本继续使用原关联。补充批次复用同一个部署库存文件，空来源可直接启用。应用启动核对两个批次及各精确配置关联。

### Kafka 持久连接

选择 `MESSAGING_KAFKA` 批次。停止旧进程接收和写入，排空正在发送、领取和执行的操作。已持久化的待发 Outbox、Job 与订阅继续引用原连接修订。预检包含仍可使用的历史修订和候选，缺失材料会阻止切换。

`SAASFORGE_MESSAGING_LEGACY_CREDENTIAL_KEY_FILE` 指向受控进程可读的绝对文件路径。JSON 的 `activeKeyVersion` 和 `keys` 使用历史 MQ 加密配置。后者按密钥版本保存 Base64 AES 密钥。采用程序用原 owner、连接 ID、修订 ID 和 Kafka 协议解封，验证后将材料固定到原修订的独立关联。应用启动校验批次回执和关联完整性。历史信封及固定引用按原样保留。

已有连接即使已归档，仍须采用待处理 Outbox、固定 Job、启用订阅或其他未完成事实所引用的原修订。归档状态和原执行身份保持，归档连接继续禁止新准入。若预检在已有 `VERIFIED_EMPTY` 的批次发现此类修订，在停写窗口内取得完整清单授权，用预检返回的空收据 ID 运行 `adopt restage --supersedes`，然后完成导入、验证与切换。关联未齐时应用启动仍拒绝。

### RocketMQ 与 RabbitMQ 持久连接

选择 `MESSAGING_ROCKET_RABBIT` 批次。沿用 `SAASFORGE_MESSAGING_LEGACY_CREDENTIAL_KEY_FILE` 及原 owner、连接、修订、Broker 协议 AAD。预检枚举仍可探测、激活或已被执行引用的修订。当前发送、处理、运行中 Job 及节点活跃观察排空后再导入。待处理 Outbox、Job 和订阅保持原目标引用，终态历史保持原快照。

RocketMQ ACCESS_KEY 导入为 `ROCKETMQ_ACL`。RabbitMQ 使用 `BROKER_CONNECTION` 固定 AMQP 认证。配置了管理 HTTP 的修订另使用 `BROKER_TOPOLOGY_READ` 固定只读 Binding 查询。旧 AMQP 账号曾用于两个调用，因此按原信封各导入一条独立用途授权，后续可分别配置账户。批次切换与启动复核按原修订、用途、作用域、目标和材料版本核对。

### 托管函数

选择 `MANAGED_FUNCTION` 批次。离线程序读取 `SAASFORGE_MANAGED_FUNCTION_LEGACY_REFERENCES_FILE` 指向的绝对路径。文件保存非秘密的旧配置快照和环境变量名称。为每个可执行的 Sandbox 路由和实际函数目标登记 `sourceAppId`、`sandboxRouteId`、`routeDigest`、`targetDigest`。运行中的实例以及仍有待完成或 UNKNOWN 操作的实例，按实例原始目标枚举。旧实例须提供其原账号与 profile 快照。

`cloud` 数组中的每项使用两个独立的来源 ID。控制面字段包括 `controlSourceId`、`originalProfile`、`accountId`、`controlReference`、`accessKeyIdEnv` 和 `secretAccessKeyEnv`。旧 STS 还须提供成对的 `sessionTokenEnv` 与 `sessionExpiryEnv`，到期时间使用 ISO-8601 UTC。Runtime 字段为 `runtimeSourceId`、`runtimeReference`、`runtimeEnv`、`runtimeScope`、`runtimeSourceAppId`、`runtimeProvider` 和 `runtimePurpose`。原 APP 引用须和路由 App 一致。显式 GLOBAL 引用的原 App 留空。供应商及用途分别为 `cloud-function` 和 `cloud-function-runtime-invocation`。控制面和 Runtime 分别绑定到原账号与区域、函数和 qualifier，以及原 Direct HTTP URI。

有可执行的 LOCAL 目标时，清单须明确旧部署状态。旧部署启用了托管函数 LOCAL OpenAI 时提供 `local`，其中 `enabled` 为 `true`，`protocol` 为 `managed-function`。 `providerCode`、`baseUrl`、`functionCode` 来自原部署。按原优先级填写 `managedPropertyEnv`、`springOpenAiPropertyEnv`、`directOpenAiEnv`，分别指向旧托管 LOCAL 属性、Spring 生效的 OpenAI 属性和直接环境变量。程序从三层中选择第一个非空值，并验证实际仍有可执行 LOCAL 路由。导入注册 ID 为 `49060101`，修订为 `1`，协议为 `MANAGED_FUNCTION_OPENAI`。启动配置改用 `AI_MANAGED_FUNCTION_LOCAL_PROVIDER_ID` 和 `AI_MANAGED_FUNCTION_LOCAL_PROVIDER_REVISION`。旧变量只交给维护进程。旧部署禁用了 AI 或使用普通 OpenAI 协议时，在 `localDisabled.enabledEnv` 或 `localDisabled.protocolEnv` 指明实际生效的 Spring 配置来源。采用程序按 `SPRING_APPLICATION_JSON`、同名 Spring 属性、`SAASFORGE_AI_*`、`AI_*` 的顺序核对相应属性，拒绝矛盾值。受控旧配置应提供生效值，包括原部署的额外覆盖。启用托管函数 LOCAL 目标的应用启动时，必须找到显式配置的独立服务商修订与精确 endpoint。材料停用或解绑阻断后续取用。

新增 Sandbox 云函数路由时，在已有 APP 配置维护界面选择 Runtime Bearer。控制面由服务端 profile 中的 `source-app-id`、`account-id` 和 `credential-id` 指定，保存时校验维护权限、绑定权限及每个精确函数目标的 allowlist。测试连接使用实际管理会话执行只读探测。沙箱路由草稿可以测试已发布的底层托管函数目标。有同 App、同目标和同当前控制面材料的绑定时复用，否则建立限时控制面绑定。旧目标、已有 Sandbox 实例及待核对操作保留各自的 profile 和材料版本。

## 文件存储存量准备

选择 `FILE_STORAGE_TARGET` 批次。
旧进程退出后，使用原部署的生效目标和持久 File 绑定填报独立库存，再执行
预检、准备、导入与验证。材料只在获准的离线验证和导入中读取。
有存量的批次保持 `VERIFIED`，等待 File owner 的存量接线与旧上传窗口验证。
对象删除需要已核验的原生不可变版本。受控 MinIO `RELEASE.2025-09-07T16-13-09Z` 复验确认，指定不可变版本只删除原版本，并保留后继版本。历史可变对象的 `versionId=null` 删除请求即使携带已过期的 `If-Match`，仍可删除同键后继对象。含此类存量的环境保持切换门禁，原记录和对象继续保留，直至取得受控的原对象所有权证明。
操作字段、状态和拦截条件见[文件存储写入义务](../foundation/file/storage-write-obligation.md#7c-存量库存和离线验证)。

## e签宝出站签名与回调

选择 `ESIGNBAO_PROVIDER` 批次。先停止旧进程受理和领取相关电子签及合同文档 Job，排空已经运行的执行。用 `SAASFORGE_ESIGNBAO_LEGACY_INVENTORY` 指向旧部署实际生效配置的受控绝对文件，包含 Apollo 或部署覆盖后的值。库存保留实际 `provider`、`providerAppId`、`baseUrl`、`callbackUrl`、`revision`、`configuration`、`authorizedApps` 和 `existingFlows`。回调地址使用当前部署的 HTTPS 地址及固定回调路径。应用授权填写已注册 App ID，仍可执行的历史流程逐项填写 `tenantId`、`sourceAppId`、`flowId`、`versionNo`、`providerFlowId`、`providerFileId`。

`outbound` 和 `callback` 分别使用 `{"environmentVariable":"实际旧变量名"}` 或 `{"file":"/run/secrets/legacy-esignbao-callback"}` 引用原字面密钥。旧版回调有效配置回退出站密钥时省略 `callback`。同一来源仍导入两个独立用途与凭据记录。通用凭据的 `NATIVE_HMAC_SHA256` 材料格式是原字面密钥 UTF-8 字节的 Base64。秘密文件以单个末尾换行为文本分隔符，库存文件仅保存来源引用和安全配置。

先用 `adopt preflight` 取得并审核两个用途的精确授权。按上述通用步骤准备、导入、验证与切换。若已有空收据但旧有效配置实际启用，使用预检返回的空收据 ID 和新批准清单执行 `adopt restage --supersedes`。源密钥、流程版本、App 或外部标识漂移会阻止切换。历史终态原样保留，未确认的外部写入继续按原身份核对。新进程移除旧字面密钥和库存入口，配置 `saasforge.esign.provider=esignbao` 与 `saasforge.esign.esignbao.credential-mode=managed`。

平台管理 API 为 `/api/v1/credential-esignbao-providers`。用平台注册及维护权限登记新修订，按明确的 App 清单授权。通过 `/binding` 分别选择出站和回调固定材料版本，再由 `/selection` 以当前选择版本启用。启用新的出站修订后，原流程仍使用原绑定。尚有活动流程时用新的凭据记录绑定新修订，并保留原凭据的材料版本。相同供应商 AppID 与回调地址可在切换时启用五分钟回调密钥重叠。旧密钥仅能验证原修订的已绑定流程，撤销凭据会立即阻断后续取用。持有活动流程时切换到其他回调身份会被拒绝。

按 AUDIT-ACTOR-001，Provider 修订保留不可变的注册主体，当前选择保留创建和最后维护主体，App 授权保留授权主体。离线采用记录实际 SYSTEM 执行引用。流程固定与请求准入是技术事实，准入记录实际 Job 物理尝试或撤销请求的用户与会话。发包后结果未知的写入保留原准入记录，后续执行不会重放。预签名传输继续使用供应商签发的短时 URL 和原目标限制。

分配文件 ID 与上传内容分别保留 `UPLOAD_FILE` 和 `UPLOAD_PUT` 技术事实。分配回执中的短时 URL 加密保存，原文件内容摘要固定到原操作。PUT 发出前失败可沿原分配继续，发出后结果未知时仅查询原文件状态核对。已确认的 PUT 与签署链接都可以在本地写回失败后恢复原结果。签署链接回执按原 App、租户、效果 ID 和用途认证加密，最长保留五分钟，并由统一留存机制按固定期限擦除。供应商链接自身的有效期另行保存。短期密文也纳入通用根密钥退役引用检查。

本地尚无供应商流程 ID 的撤销先锁定原准备 Job，再检查原创建准入。创建未知时保留原事实，已确认时撤销精确的原供应商流程。合同正式生成、模板预览及安装预览保留 `CONTRACT_PDF_CONVERSION_RESULT_UNKNOWN`，该结果停止自动调度重试。

## 原生 OCR、腾讯云短信和微信支付

在当前初始化结构上分别运行各批已批准的采用清单。停止受影响的领取与受理，待工作排空后再切换。每批重入沿用原维护引用、导入事实和绑定代次。

OCR 采用批次为 `OCR_NATIVE_PROVIDER` 与 `OCR_SIGNED_PROVIDER`。受控维护进程读取旧部署的生效 OCR 开关、目标、地域与认证来源。临时令牌和到期时间须成对提供。华为云还需要实际项目、操作选项与超时，供原发布 Flow 的历史目标校验。平台配置完成后，使用控制台给出的 `saasforge.ocr.<vendor>.managed-enabled`、供应商 ID、修订和公开目标设置选择精确注册。App 授权从已核验的原固定记录、实际派发或华为历史发布证据初始化。其余 App 通过管理入口显式授权。

`NOTIFICATION_TENCENT_SMS` 通过 `SAASFORGE_TENCENT_SMS_LEGACY_EFFECTIVE_INPUT` 读取受控绝对文件。按原生效顺序提供 `deploymentRevision`、`propertySources` 与各来源的公开 `settings` 和材料引用 `material`。App 授权和修订选择分别维护，切换保留已固定的原投递。控制台管理入口为 `/api/v1/notifications/sms-providers/tencent-cloud-credentials`。

`WECHAT_PAYMENT_MERCHANT` 需要旧有效商户配置、受控 PEM 根目录、准确部署修订、明确 App 授权和逐笔原支付尝试清单。维护进程分别采用商户签名与回调解密材料。新运行使用 `saasforge.payment.wechat.credential-mode=VAULT`，平台管理入口为 `/api/v1/credential-wechat-merchants`。查询与回调按原商户和尝试对账，未确认的原交易继续保留原准入。
