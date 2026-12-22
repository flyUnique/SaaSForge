# 沙箱接入与运维

Sandbox 对业务暴露统一生命周期、进程、PTY、文件、watch、端口、快照和用量契约。业务只通过 `SandboxExecutionFacade` 与生命周期 facade 使用能力，不直接调用 Provider SDK、云函数或运行时数据库。

## Provider 模型

| Provider | 控制面 | Worker / 数据面 | 托管边界 |
| --- | --- | --- | --- |
| OpenSandbox | 本地 OpenSandbox Server | OpenSandbox 创建的实例，内含 `sandbox-function-v1` Runtime | 自托管；Server 管理容器，Runtime 内不再嵌套 Docker |
| E2B | 官方 E2B Control API | 官方 envd REST 与 Connect-RPC，受信进程 helper | 物理实例由 E2B 托管；执行策略由应用随模板和锁定 helper 提供 |
| Cloud Function | Managed Function Session Controller | 阿里 FC / 腾讯 SCF 的 Session 实例本身 | 云厂商托管物理实例；DirectHTTP 固定 Header 或 Cookie 将同一逻辑 Sandbox 路由到同一 Session |

Provider code 固定为 `opensandbox`、`e2b`、`cloud-function`。协议分别固定为 `opensandbox-1.0.19-server-v0.2.2-runtime-v2`、`e2b-587c15fffb2867ff1a66e1b267834e667da304f5`、`saasforge-cloud-function-v3`，每个 Provider 只接受当前唯一 binding 与 session material 契约。

OpenSandbox 的 Server/worker 拆分与典型 controller/worker 架构一致。Cloud Function 不再充当转发器：函数 Session 本身就是物理 worker，`sandbox-function-v1` Runtime 直接在该实例执行用户进程。E2B 不部署 HTTP Runtime sidecar，而是通过固定版本的官方 Control API、envd 与 Connect-RPC 调用校验过 SHA-256 的受信 helper，实现同一进程、文件和端口契约。必须采用[受信模板基线](../../../backend/saasforge-modules/sandbox/e2b/template/README.md)；不能把任意 E2B 默认模板视为已具备本项目的执行隔离和 CPU 策略。

## 数据与安全边界

模板、资源配置和 Provider Route 是 `GLOBAL` 或 `APP` 元数据；实例、操作、进程、事件、端口租约、快照与用量始终携带可信 `tenantId + sourceAppId`。`GLOBAL app_id is null` 只表示显式全局元数据，不能用于推断默认 App。

三类配置历史通过[统一元数据版本契约](../metadata-change/contract.md)查询，类型为 SANDBOX_TEMPLATE、SANDBOX_PROFILE、SANDBOX_PROVIDER_ROUTE，以精确 scope + code 定位，读取所属管理 Repository 的真实版本行和维护事实。历史比较不另存快照；启用和发布状态表示准入，最大版本不代表实例正在使用的版本。实例继续执行已固定的 scope/code/version/digest 绑定，历史浏览不改变该绑定。

Provider binding 和 Session material 由服务端生成，以普通 JSON 保存非凭据字段；`credentialFields` 是明文字段集合，只有 `credentials` 映射中的实际凭据值使用 AES。OpenSandbox 的 `runtimeBearerToken` / `signedHeaders` 与 E2B 的 `envdAccessToken` / `trafficToken` 属于凭据；Cloud Function 的 `affinityValue` 是明文亲和路由元数据，不能证明身份。非 UTF-8 Provider 字节仅做显式 BASE64 编码，恢复按原始字节校验 SHA-256；binding/session 均在回调前核对固定摘要。端口 target 和恢复 metadata 使用直接 JSON。OpenSandbox、E2B 和 Cloud Function 统一从可信实例/操作记录生成明文恢复标识；OpenSandbox/E2B 将非敏感系统标识与摘要编码写入远端 metadata，Cloud Function 将同一 scope 标识用于受信路由绑定。它们用于创建结果不确定时的精确检索与恢复，不需要 Provider 专属 metadata 密钥。Route 只保存 secret reference、Profile code 和 allowlist 内的 endpoint，不保存 API key、Session 路由值或 runtime token。DirectHTTP 的 Authorization 与 Session Header/Cookie 都绑定到已发布 target 的 endpoint digest；重定向、目标变化、换行和保留 Header 会被拒绝，Cookie 值还必须满足 RFC 6265 cookie-octet。

OpenSandbox Route 必须显式选择控制面鉴权模式：`authMode=NONE` 仅允许
`localhost`、`127.0.0.1` 或 `::1`，且 `credentialRef` 必须为空；
`authMode=API_KEY` 必须选择路由归属下的通用 API Key 凭据。鉴权模式与安全引用一同写入不可变 binding，
恢复时不能切换。`NONE` 只关闭 OpenSandbox Server 生命周期 API 的 API Key，不关闭实例 Runtime Bearer Token、
binding/session material 中的凭据字段加密、租户/App scope、lease 或 fencing。统一恢复元数据只包含明文的
租户/App/逻辑沙箱/操作标识和可逆摘要编码，不需要独立密钥。使用 `NONE` 时 SaaSForge 应用进程
不得设置 `OPEN_SANDBOX_API_KEY`。官方 SDK 1.0.19 的控制面传输固定完整 API 基础路径，禁用重定向与自动重发。

云函数目标必须同时满足：

- `platform` 为 `ALIYUN_FC` 或 `TENCENT_SCF`；
- `transport=DIRECT_HTTP`、`invocationMode=SYNC`、`sessionRouting.type=HEADER|COOKIE`；
- 明确填写 `controlPlaneProfileCode`、region、functionName、qualifier、HTTPS endpoint 和路由 `keyName`；
- 控制面 Profile 明确限制 account、region、function 和 qualifier，并只引用受信 credential；
- Session isolation 和持久工作区绑定已经在厂商侧启用。

阿里 FC Session 控制面已通过官方 Java SDK 类型化接入。腾讯 SCF 的 DirectHTTP Header/Cookie 路由契约已建模，但当前固定版官方 Java SDK 没有公开 Session create/inspect/update/pause/resume/terminate API；因此没有注册腾讯 Session Controller，腾讯 target 会在发布/使用前失败关闭。只有取得账号已开通能力对应的官方 API Explorer metadata 并生成固定客户端后，才能解除该门禁，不能猜测 Action 名或请求字段。

## 生命周期与物理轮换

逻辑 Sandbox 不设置 24 小时硬上限。Provider 的物理 Session 有最大 TTL 时，续期跨过物理上限会进入 `ROTATING`：

1. 提升 fencing token，阻止旧 generation 接收新工作；
2. Runtime `PREPARE` 停止进程与 watch、撤销端口租约，并保留持久工作区；
3. 控制面终止旧 Session，以确定性新 ID 创建替代 Session；
4. Runtime `ACTIVATE` 绑定新载体、递增 generation，并恢复到轮换前的 `RUNNING` 或 `PAUSED`；
5. 控制面 readback 与数据面确认都成功后，才提交新 provider reference、Session material 和逻辑到期时间。

轮换只承诺保留工作区文件，不承诺保留 PID、进程内存、PTY、watch cursor、HTTP/WebSocket/TCP 连接或旧端口租约。调用方必须重启进程并重新暴露端口。任一阶段结果不确定时实例保持 `ROTATING`，由 reconciliation 根据持久 effect phase 和确定性 Session ID 收敛；不能把 UNKNOWN 当失败重放。

暂停/恢复使用 Provider 原生 Session 能力。Profile 的 `maximumSessionTtl` 是单个物理 Session 的厂商限制，不是逻辑 Sandbox 限制。`maximumPauseDuration`、是否保留内存和是否动态挂载工作区必须按厂商真实能力填写。

系统会持久化 `provider_session_expires_at`，维护任务默认在物理到期前 1 小时，以当前逻辑 `expires_at` 为目标自动提交续期。E2B/OpenSandbox 在原物理实例上续租；Cloud Function 在当前 Session 已越过单 Session 硬上限时走上述轮换。可用 `saasforge.sandbox.maintenance.physical-renew-ahead` 调整提前量，但不能关闭该维护后仍宣称长生命周期 Sandbox 可用。

## 配置

应用默认不启用任何 Sandbox Provider。下面只展示引用关系，实际 endpoint、账号、函数和 secret binding 必须由每个环境显式发布：

```yaml
saasforge:
  sandbox:
    enabled: true
    maintenance:
      physical-renew-ahead: 1h
    opensandbox:
      enabled: true
    e2b:
      enabled: true
      request-timeout: 30s
    cloud-function:
      enabled: true
      session-idle-timeout: 30m
  managed-function:
    control-planes:
      aliyun-sandbox:
        platform: ALIYUN_FC
        source-app-id: 2
        account-id: 123456789
        credential-id: 50002
        credential-ref: sandbox-control
        allowed-account-ids: ["123456789"]
        allowed-regions: [cn-hongkong]
        allowed-function-names: [sandbox-runtime]
        allowed-qualifiers: [stable]
        dynamic-workspace-mount: true
```

Template snapshot 是 Provider 无关的运行契约，例如
`{"runtimeContract":"saasforge-sandbox-runtime-v1","runtimeFamily":"PYTHON"}`。Provider Route 必须精确绑定
Template scope/code/version/digest，并持久化所有物理路由参数：E2B 使用
`controlBaseUri + apiKeyReference + templateId`，Cloud Function 使用
`functionCode + runtimeCredentialReference + workspaceBinding`，OpenSandbox 使用控制面 endpoint、鉴权模式和 Runtime 配置。
Provider 全局 properties 只保留超时、字节上限等安全上限，不再成为路由事实源。

E2B 与 OpenSandbox API_KEY 由控制台选择同归属的 API Key，发布请求以独立的 `credentialId` 字符串传递选择。
`APP` 路由绑定同 App 的材料，`GLOBAL` 路由绑定平台材料。已发布修订固定材料版本。更新密钥时使用新凭据和新路由修订，旧实例继续按原修订恢复。停用或撤销立即阻断新的取用准入。
运行时按实际实例、操作、围栏和 Job 复核，GLOBAL 路由的用量仍记录执行来源 App 和租户。连接测试使用管理人的真实会话和候选配置。便携发布按目标环境明确选择的已发布路由探测，并为新修订建立独立绑定。
环境中的 E2B 与 OpenSandbox 旧命名引用只在离线采用时读取。实例临时令牌继续由实例绑定和 Session 生命周期管理。

`workspace-binding` 不是描述性标签，而是轮换存储契约。函数部署必须把同一 NAS/CFS 目录挂载到 `SANDBOX_RUNTIME_DIR`，并把相同值写入 `SANDBOX_WORKSPACE_BINDING`；生产 runtime 拒绝 `/tmp`、缺失 binding、错 binding 和错 physical Session 摘要。该共享目录必须支持 POSIX advisory lock，供 operation lock 与 SQLite 串行化使用。函数部署还必须用 `SANDBOX_SESSION_ROUTING_TYPE` 与 `SANDBOX_SESSION_ROUTING_KEY_NAME` 声明平台实际送达的固定 Header/Cookie；Header/Cookie 只作为亲和路由载体，不能作为实例身份。阿里控制面返回的 Session `containerId` 会被摘要写入 Session material 的普通 JSON 字段，Runtime 再用平台保留的 `FC_INSTANCE_ID` 独立计算并校验；缺少任一侧或路由错投均 fail closed。OpenSandbox 的实例绑定摘要则由创建控制面注入。原始 Session 路由值和物理实例 ID 都不进入 Runtime 请求体或状态库。共享根下每个逻辑 Sandbox 使用独立数值 UID/GID 和 `0700` 工作区，避免同一部署内跨租户、跨 App 或跨 Sandbox 猜 ID 读取。

Cloud Function 还需要通过管理台或 API 发布 APP-scoped `sandbox.protocol.dispatch` managed-function route。target 的 `platform` 表示控制面厂商，`transport` 固定为 `DIRECT_HTTP`；两者不是同一个维度。Sandbox Provider Route 同时锁定 function code、Runtime 凭据引用和 workspace binding，而 target endpoint 仍由 managed-function 发布记录管理。

阿里控制面的 Profile 选择同 App 的 `CLOUD_ACCESS_KEY`。材料类型为 `ALIYUN`，STS token 与有效期成对登记。发布 Sandbox 路由时单独选择 `BEARER_TOKEN`，控制面和 Runtime 均保存精确目标与固定材料版本。启用 Cloud Function 时，模块提供默认 `sandbox.protocol.dispatch` 函数契约，只允许持有 Runtime 取用许可的同步 Direct HTTP 绑定调用。可通过同名 `cloudFunctionRuntimeDefinitionProvider` Bean 提供已批准的定义。函数注册表仍拒绝重复函数码。

“测试连接”使用真实管理会话，对已发布的底层托管函数目标执行只读 Session 列表探测。沙箱路由草稿也可以使用该入口。优先复用同 App、同目标和同当前控制面材料的绑定，需要临时绑定时仅授权本次控制面探测。Runtime 数据面的验收使用真实活动实例。未注册官方 Session Controller 的腾讯 SCF 路由发布失败。

托管函数目标修订变化时，重新发布引用它的 Sandbox 路由，并显式选择 Runtime Bearer，为新目标建立控制面和 Runtime 绑定。只修改服务端 Profile 不会把旧实例迁到新账号。两次发布之间可重启 SaaSForge。系统按路由的原发布版本校验完整加权目标集，并单独复核实例固定的目标。新发布前，当前目标未绑定的 CREATE 会拒绝。历史迁移如无法把现有目标记录对应到完整底层目标集，会保守保留这些记录，直到维护人重新发布。

### 存量控制面凭据采用

E2B 与 OpenSandbox 使用通用凭据采用工具的 `SANDBOX_CONTROL` 批次。Cloud Function 存量配置使用 [MANAGED_FUNCTION 批次](../../security/credential-upgrade.md#托管函数)。预检清单包含启用路由及活动实例或未决操作固定的旧修订。维护窗口停止旧进程受理和写入并排空活动 Job，再按就绪回执执行准备、导入、验证与切换。原 UNKNOWN 操作保留原实例、幂等身份和恢复资格。Cloud Function Runtime 已准入的原步骤通过独立的 `RECEIPT_READ` 读取精确回执。Runtime 部署需要支持这个查询才能确认已发送的步骤，旧部署拒绝查询时操作保持 UNKNOWN。已有证据确认前置步骤完成且 Runtime 从未准入时，可以发送原步骤一次。旧 RESUME 需要首次恢复前的原阶段和精确控制面读回。PAUSE/KILL 已有 Runtime 回执和控制面准入事实时直接查询原控制目标。RENEW 有 PREPARE 回执时可核对确定的替换 Session，再准入尚未发送的 CREATE。

设置 `SAASFORGE_SANDBOX_LEGACY_PROVIDER_REFERENCES_FILE` 指向受控的绝对文件路径。文件只复述原部署的引用名、变量名、归属、Provider 和用途。以下配置示例不包含材料原文。

```json
{
  "references": {
    "e2b-control": {
      "envVariableName": "E2B_API_KEY",
      "scope": "GLOBAL",
      "providerCode": "e2b",
      "purpose": "e2b-control"
    }
  }
}
```

APP 声明需要原 `sourceAppId`。OpenSandbox 的用途为 `opensandbox-control`。每个获准的精确修订写入独立的采用证明和固定绑定。清单或材料不齐时，先补齐原部署证据再继续。采用完成后按原清单校验当前结构；停用或撤销后的材料仍保留可验证的绑定历史。

## 控制台交互边界

控制台可创建实例、暂停/恢复/续期、启动结构化命令、读取输出、输入/关闭输入、发送信号、调整 PTY、操作文件和请求已授权 HTTP 端口。所有请求通过 `/api/v1/sandboxes` 应用服务进入原有持久化操作链，App、租户、主体和 Provider 标识由服务端恢复。新交互要求实例运行，历史操作和已持久化结果仍可读取。输入、文件写入和端口请求使用独立幂等键；`UNKNOWN` 只进入核对流程，不自动创建新请求重放。

输出以最多 64 KiB 的 base64 原始字节返回，游标为 `stdoutOffset:stderrOffset`，独立携带 `eof`、`truncated` 和 `gap`；UI 对两个流分别做增量 UTF-8 解码。工作区根统一为 `.`，其他路径相对工作区，拒绝绝对路径和穿越。文件编辑器为有界文本工具，不是整文件 IDE；底层文件契约保留分块、offset 与最终摘要。

端口 HTTP 请求只能由服务器把有效租约解析成确定目标，限制方法、路径、请求头和字节数，禁止重定向及转发 Cookie/Authorization。超时表示可能已执行，不能盲目重放 POST。返回的 HTML 作为普通文本显示，不在控制台同源执行。操作结果要求 operate 权限、可信会话和 ALL 数据范围，响应 `Cache-Control: no-store`；当前结果读取不追加中央审计，也不因中央存储不可用而阻断已授权结果；原生操作、结果、事件与用量继续保存。后续按[明确用例](../audit/integration-design.md)设计摘要，输出正文不能复制到普通日志。

创建幂等身份按租户、来源 App 和 key 原子持久化；并发相同请求返回同一实例，变更 payload 的重放冲突。用量只记录实际 Provider counter 或已测得的时延/文件字节，不以零值伪装未知 CPU、内存或网络用量。逻辑生命周期不增加 24 小时硬截止。

## 运维与恢复

平台定时扫描逻辑到期实例、即将到期的物理 Session 和 UNKNOWN 操作。每条记录从持久化数据恢复 App、租户、binding、Session material、effect phase 和 fence；缺少可信 scope 时拒绝处理。手动 reconcile 使用原 operation identity，不创建新的 Provider 幂等身份。CREATE 使用显式 `reconcileCreate` 核验唯一原资源并恢复会话，不以列表中“存在一个实例”代替创建完成；未恢复可用 Session material 时不得判定成功。投递异常在操作版本和实例 fence 仍匹配时保留为 UNKNOWN，普通失败任务重试不能重新投递未知副作用。

对账必须在同一事务中通过独立 effect CAS 持久化 `RECONCILING`，再读取持久状态、推进操作并提交投递任务。普通操作状态 UPDATE 不写 effect 字段；仅修改内存阶段会导致重启后的客户端继续把操作视为未确认。事务失败时阶段、操作状态和新投递任务必须一起回滚。数据面恢复使用原幂等键和请求摘要读取原收据，即使之后文件或进程已改变，也不能把一次新的执行结果冒充原操作结果。

`sandbox-function-v1` 的列表操作结果是对象数组；Java 在协议边界验证条目、请求 limit、选择条件和身份约束后转换为内部 `ListResult`。空数组表示已确认的空列表，不是缺少响应。对象形式结果仍按对应操作的类型契约检查，不能用空输出或原始数组解析失败代替业务失败。

Sandbox 尚未投入使用，当前只接受上述唯一 binding 与 session material 契约，不提供旧协议解码、活动实例迁移或双版本兼容路径。各环境首次启用时直接按当前配置发布 target、Provider Route 和凭据引用。

## 验收

常规 `clean test` 始终运行 `OpenSandboxProtocolManifestTest`，按固定 SHA-256 校验已提交的 SDK 与两份规范资源，无需远端网络。远端固定 commit 的规范漂移检查单独启用：

```bash
OPEN_SANDBOX_PROTOCOL_LIVE_TEST=true JAVA_HOME=$(/usr/libexec/java_home -v 21) \
  mvn -f backend/pom.xml -pl saasforge-modules/sandbox/opensandbox -am \
  -Dtest=OpenSandboxProtocolDriftGateTest -Dsurefire.failIfNoSpecifiedTests=false test
```

未设置该变量时，远端漂移测试明确跳过，不能算作已通过远端验证。启用后网络错误、非 200 响应或摘要不匹配都使测试失败。

单元和契约测试不能替代真实 Provider gate。放量前至少验证：

- OpenSandbox 本地 Server、实例 Runtime、Server 重启恢复和 scope 隔离；
- E2B 官方 Control API、envd/Connect-RPC、snapshot 和 kill；
- 阿里/腾讯各自的 Session 创建、固定 Header/Cookie 命中同一实例、暂停恢复、终止和控制面 readback；
- Cloud Function 强制物理轮换后文件仍在，旧进程/PTY/watch/端口均不可继续使用；
- 两个 App、两个 tenant 使用相同业务 code 时不串读，旧 generation/fence 的迟到结果被拒绝；
- 日志不出现 API key、runtime token、Session ID/路由值或持久化密文。

腾讯 Controller 未生成或任一真实 gate 缺少凭据、被跳过、失败时，只能启用已通过验收的 Provider Route，不能宣称四 Provider 切换完成。

## 当前元数据归属字段

Template/Profile/Provider Route 根存储字段为 `metadata_scope`，HTTP 请求与配置视图根属性为 `metadataScope`，仅支持 GLOBAL/APP。`templateScope`、部署查找引用中的 scope、执行与存储范围仍是各自角色契约；不能据此覆盖当前入口 App/租户。新旧根属性混用或旧 scope 请求被拒绝。此变更不改 Provider 路由快照及会话密文，外部 Provider 验收边界见统一报告（历史资料已从开源副本移除）。
