# 通用受控 HTTP 能力抽取设计

日期：2026-11-05

状态：用户已批准，实施中

范围：独立 HTTP Profile 管理与请求执行；定时任务作为首个接入方。

## 目标与已确认选择

用户希望现有定时任务 HTTP Profile 可供通知回调、工作流节点及文件解析工具复用。本次先抽取完整独立能力，并将定时任务接入；其他模块的具体接入在后续任务完成。

已在对话中比较两种方案，用户选择方案一：

| 方案 | 取舍 | 结论 |
| --- | --- | --- |
| 独立 `http-client` 能力模块，迁出 Profile 管理和请求执行 | 配置、权限、存储、执行边界一起解除调度依赖；改动涉及后端、API、前端和追加 migration | 用户已选择 |
| 只抽取底层 HTTP 发送，Profile 继续归定时任务 | 改动较少，但其他模块仍无法独立维护和引用配置 | 不采用 |

用户于 2026-11-05 批准本设计并授权按设计实施；以下命名、界面位置、迁移方式和限制值纳入实施契约。

## 当前实现与约束

- `scheduled-task` 拥有 `ScheduledHttpEndpointProfile`、Repository、管理服务、Mapper、网络校验、HTTP 客户端及密钥解析端口。
- `ScheduledHttpCallbackAsyncJobHandler` 验证 APP 执行、`scheduled_task` 业务引用和 profile 的 App/租户归属，执行目标校验、认证和发送，只向 AsyncJob 保存状态码、耗时和响应摘要。
- Profile 管理 API、权限及前端表单均挂在定时任务之下。
- 当前默认密钥解析器总是返回空；Bearer/API Key 尚无可用的默认凭据接入。
- 当前 JDK HTTP 发送器使用无界字符串响应读取；DNS 校验后由客户端再次解析地址。app 的 `shared/net` 已有固定已批准 DNS 地址、保留原主机 TLS 校验、有界响应读取、禁止自动重试及重定向的实现，可抽取和扩展。
- `scheduled_http_endpoint_profile` 属于可独立维护配置，但当前表和写入命令未保存维护人；抽取时必须声明并处理该既有审计缺口，不能伪造历史作者。
- 已交付 Flyway 文件不可修改。仅追加正常演进 migration；所有表保持零物理外键。

## 本次交付范围

1. 建立 `saasforge-http-client` 模块，按 `core / port / adapter` 组织，使用 `io.saasforge.httpclient` 命名空间。
2. 将 Profile 模型、管理服务、持久化、凭据解析和受控单次请求执行迁入新模块。
3. 提供独立管理 API、权限及控制台入口；定时任务保留 Profile 选择，改为调用通用执行服务。
4. 提供最小可用、按 App/租户/Profile/目标绑定的环境凭据解析适配器，并保留替换端口。
5. 验证配置隔离、网络与凭据边界、定时任务接入和完整应用装配。

本次不实现通知 Webhook 渠道、工作流 HTTP 节点或文件解析 HTTP Tool；不替换其他模块全部 HTTP 客户端；不建立新的调度器、线程执行池、重试系统、调用日志表或持久调用账本；不提供接受任意 URL 的外部执行 API。

## 模块职责与依赖

新模块依赖 common、既有持久化及 HTTP 技术库，不依赖 scheduled-task、notification、workflow、file-parsing 或 app。定时任务通过新模块公开的 core 服务和值对象使用能力；其业务引用校验、AsyncJob 处理和结果摘要继续归定时任务。

| 部分 | 负责内容 |
| --- | --- |
| `core/model` | Profile、认证类型、启停状态、可信作用域、请求和响应值对象 |
| `core/service` | Profile 管理、Profile 解析、访问边界校验、凭据装配及单次调用协调 |
| `port` | Profile Repository、凭据解析、DNS 解析、HTTP transport |
| `adapter/persistence` | MyBatis-Plus Entity、Converter、Mapper 和 Repository |
| `adapter/http` | 固定已批准目标地址的 HTTP transport |
| `adapter/credential` | 显式环境凭据授权配置与解析 |
| `autoconfigure` | 默认装配基础服务、持久化、transport 与凭据适配器 |

app 只保存独立 Controller、安全上下文转换及跨模块装配。无需新增模块 enabled 开关。不存在凭据时仍可使用 NONE 认证；需要凭据的调用明确失败。

`PublicNetworkAddress`、固定地址 HTTP transport 等已被 app 多处使用的通用技术实现迁到 common 或新模块的适当层；所有现有引用同步更新，禁止从新模块反向依赖 app。现有专用调用的协议、预算、认证和错误语义由其适配器保留，不批量改为 Profile 调用。

## Profile 与配置管理契约

资源名称统一为 `HttpEndpointProfile`。保留 code/name、HTTPS Base URL、允许路径模式、方法集合、业务 Header 集合、私网许可、认证类型、secretRef、超时、启停状态与乐观锁版本。

- 本次继续使用精确 `(appId, tenantId, profileId)` 配置归属，code 在同 App/租户唯一。不新增 GLOBAL、跨 App 可见性或租户覆盖规则。
- 所有管理入口从可信 SecurityContext 获得 App、租户和真实 SYS_USER；客户端不能覆盖归属或主体。
- Profile 读写 Repository 显式接受 App、租户；跨作用域与不存在资源统一不可见。
- 所有写入显式传入可信 SecurityContext，应用服务重新解析 SYS_USER/Bearer/session，并核对命令的 App、租户及主体，不能只依赖 Controller 填充。
- 创建、修改、启停经过管理应用服务和事务，持久化真实维护人、时间和版本。维护主体仅允许 SYS_USER；执行该 Profile 的 SYSTEM 不冒充维护人。
- PUT 和启停请求携带字符串 `versionNo` 并执行 CAS；客户端缺少或版本冲突明确拒绝，不能静默覆盖。
- 停用阻止后续调用；已经开始的一次网络请求允许完成，不宣称停用可以撤销已发生的外部效果。
- 首期不提供物理删除 API；引用和历史仍通过稳定 Profile ID 关联。

### 凭据

认证支持 NONE、BEARER_TOKEN 和 API_KEY，后两者分别生成 Authorization 和 X-Api-Key。调用方不能通过业务 Header 覆盖认证 Header。

`HttpCredentialResolver` 接收可信 App、租户、Profile ID、认证类型、精确 HTTPS origin 和 secretRef，而非单独以字符串查秘密。默认适配器通过 `saasforge.http-client.credentials` 的显式 grants，将上述坐标绑定到部署环境变量名。配置不保存秘密本身；环境变量仅在发送前解析。

找不到授权、变量为空或包含 CR/LF 时，拒绝发送。密钥和最终认证 Header 不返回管理 API、不写日志和持久任务载荷，值对象 `toString` 脱敏。该适配器是最小可用实现，后续可替换为凭据服务，不预建凭据管理平台。

## 单次请求执行契约

内部调用入口建议为 `HttpInvocationService.invoke(context, request)`：

- context：可信 App、租户、明确的 executionReference；不含推断出来的默认 App，也不据此推进业务状态。
- request：Profile ID、相对 path（允许 query）、method、业务 Header、请求字节及返回预算。
- response：实际状态码、允许返回的响应 Header、有界原始字节、耗时；业务层可按声明的编码解析字符串或 JSON。

这些值对象和响应正文只在当前调用中传递；通用层不自动将内容持久化。定时任务继续只保存摘要，后续文件解析工具负责将自己的结果和产物按原生协议保存。

### 目标与请求验证

- 必须先读取当前同 App/租户 ACTIVE Profile，验证相对路径、允许方法与 Header，再构造最终 URI。
- Base URL 只允许 HTTPS、主机和可选端口/路径，不允许 userinfo、query、fragment。相对请求 path 可携带 query，禁止绝对 URL、切换 origin、fragment、路径穿越及其编码变体。
- Header 名大小写不敏感地去重和校验，拒绝 CR/LF、Host、连接控制 Header、Cookie 和认证 Header。明确允许的普通业务 Header 仍按 Profile 白名单传递。
- 公网默认校验所有 DNS 返回地址，拒绝私网、本机、链路本地和保留地址。私网许可仍需独立管理权限。
- 使用校验得到的地址建立连接，并保持原始 hostname 的 TLS/SNI 与证书验证；禁止重定向、系统代理绕过、Cookie 管理及 HTTP 库自动重试。
- 复用并扩展既有固定地址 transport，支持当前控制台的 GET/POST/PUT/PATCH/DELETE 集合。其他方法在有具体调用需求时再扩展，不得因抽取重新引入无界响应读取。
- 建议默认请求上限 2 MiB、默认响应上限 1 MiB、单次响应硬上限 16 MiB；Profile 不存放业务正文。调用方可收紧响应预算，不能超过硬上限。
- 建议 timeout 范围 1..300 秒，DNS 单独限制为 2 秒，总请求有固定 deadline。迁移不静默改写超时；不满足新有效范围的现存配置由预检指出并阻止交付，不自动修复。

### 返回、错误与重试

收到完整 HTTP 响应即返回传输结果，非 2xx 也返回原状态码。通用层不把 2xx 等同于业务成功；通知和工具调用方自行解释。

失败区分未发送、已收到响应但结果被拒绝、派发后结果未知。预检/凭据/DNS 拒绝属于未发送；响应超限等保留已知状态和明确拒绝代码；发送开始后的 I/O 中断、总超时等不能确认外部效果时标记 OUTCOME_UNKNOWN。异常与日志只含稳定脱敏错误代码和 executionReference。

通用层不自动重试，也不提供持久去重或 exactly-once 保证。调用方继续拥有重试预算和持久执行身份；后续文件解析不得用该瞬时调用结果替代原生调用账本。

## 定时任务接入

- 保留 `scheduled-http-callback` Job 类型、`scheduled_task` 业务引用和现有 payload 的规范字符串 `profileId`，避免改写已持久化任务与计划。它们是定时任务自己的现行执行契约，并非保留旧通用接口。
- Handler 仍校验 APP scope、真实计划业务引用和可信任务来源，再调用通用服务；不能通过 payload 恢复 App/租户。
- 删除定时任务私有的 Profile 管理模型、Repository、密钥解析、重复网络校验和发送客户端。
- 2xx 成功、非 2xx 按现有任务重试策略处理；Profile 不可用、访问边界拒绝、凭据缺失或响应超限为不可重试失败。
- OUTCOME_UNKNOWN 作为明确错误结束当前自动重试链，避免自动重复已可能生效的回调；不新增伪造成功、自动回放或后台对账。人工重新触发仍是新的明确操作，不承诺撤销旧效果。
- AsyncJob 只保存 statusCode、durationMillis、responseDigest 等摘要，不保存响应原文或认证信息。

## API、权限和控制台

独立管理 API 使用 `/api/v1/http-endpoint-profiles`：分页、受限选项、详情、新增、编辑、activate 和 disable。所有端点只允许 SYS_USER/Bearer，使用既有 RBAC 和数据范围机制，不提供 HTTP execute 端点。

新权限为 `http-client:profile:read`、`http-client:profile:write`、`http-client:profile:private-network`；独立 MENU 聚合为 `http-client:profile:*`。原 scheduled-task HTTP 权限通过追加 migration 以原 ID 改名并更新对应资源和数据范围，保留已有角色关联，不扩大原授权范围，也不保留别名双轨。真实来源为 SYSTEM、空主体 ID、对应 migration 执行引用。

前端建立独立 `httpProfileApi`、类型及 `features/http-profiles` 管理交互。控制台新增“HTTP 端点”入口 `/platform/http-endpoint-profiles`，沿用原表格和编辑表单的视觉与操作模式。定时任务页面移除管理 Tab，计划编辑保留 Profile 选择和管理入口链接；选项来自通用 API，并限制在当前授权 App/租户。

管理列表服务端分页；请求旧响应隔离、编辑 dirty/pending、防重复提交、私网权限展示、字符串 ID/CAS 均沿用既有规范。没有 read 权限时不能因具有计划编辑权限而绕过读取 Profile。表单显示响应预算/超时限制及 Secret Ref 的部署引用说明，不要求用户提供内部实现细节。

## 数据迁移与审计

追加 Flyway migration：

1. 将 `scheduled_http_endpoint_profile` 重命名为 `http_endpoint_profile`，同步索引与约束名称及平台租户删除清单；保留原 ID、code、App/租户、配置、时间和版本，不复制或删除数据。
2. 新增 SYS_USER 维护字段 `created_by`、`updated_by`，正 ID 约束允许现存历史未知值为空。没有可信历史来源时保持空，不以本次操作者或 migration 冒充历史作者。
3. 新建配置强制两个维护字段来自真实可信 SYS_USER；更新/启停保存当前真实修改人，不能改写未知或已知的原创建事实。新库通过所属服务产生的全部配置均有完整主体；迁移前既有历史空值作为原缺口保留，必须按 AUDIT-ACTOR-001 明确登记数量和验证，不宣称全库已合规。
4. 修改 HTTP Profile 权限目录和数据范围资源，保留对应 ID 与关联，所有改动保留真实 migration 维护来源并推进版本。

本次不增加调用日志表。Profile 属于可独立维护配置；权限属于既有可维护目录，角色关联不新增授权。既有历史主体缺口不扩大，新写入不再产生缺口。不改两份基线或任何已交付增量，不添加外键、不执行 repair、不提供旧 API 或旧类型适配层。

## 验证与交付

必须验证：

- 新模块领域/服务行为：配置 CRUD 中的实际创建编辑启停、CAS、无变化处理、访问拒绝、认证、响应正文/预算及错误分类。
- 同租户双 App、同 App 双租户使用相同 code，证明不能串读、串写、引用或解析凭据；缺上下文不能执行。
- 路径与 Header 边界、IPv4/IPv6 私网和保留地址、DNS 地址固定、TLS hostname、禁止重定向/代理/自动重试、有界读取及中断/超时。
- transport 测试使用受控 TLS 本地服务或已有可注入测试设施，不能放宽生产 HTTPS/证书验证来使测试通过。
- Profile/权限 Flyway 演进、真实 Repository、历史 ID/配置保留、可信新主体、历史未知主体不伪造、迁移后零外键及平台表清单一致。
- ApplicationContextRunner 验证基础服务、Mapper 和自动配置；完整应用 context smoke 验证 scheduled-task 能使用通用服务。
- 定时任务 HTTP 回调的真实调用结果、跨范围拒绝、摘要、非 2xx 和 OUTCOME_UNKNOWN 不自动重发；Profile 停用生效。
- 前端管理页和计划选择器验证新 API、权限、分页、CAS 冲突、失败保留输入及会话切换；运行真实浏览器桌面/小屏关键流程。

实施结束运行后端完整测试、前端 lint/typecheck/test/build、`python3 scripts/check_no_physical_foreign_keys.py`、相关设计/文档检查和 `git diff --check`，按最终实际结果记录跳过及环境限制。不因受控 HTTP 测试通过而宣称真实通知供应商或生产环境可用。

## 后续接入边界

通知模块可通过自己的渠道适配器调用通用服务；签名、投递和去重仍归通知。工作流通过已有 executor/resolver 接入；节点输入输出、Attempt 和状态归工作流。文件解析必须注册精确版本的 FileParseTool，保留 Schema、产物、预算、原生调用证明与恢复契约；只配置一个 Profile 不会自动取得工具执行资格。

## 留给实施者的决定

在上述契约不变的前提下，实施者可以决定内部 record/异常名称、已有测试夹具复用方式、文件拆分和精确实现顺序。若发现现有配置超出新增限制、权限迁移冲突或无法诚实保留历史归属/主体，应明确报告，不静默改数据或扩大授权。
