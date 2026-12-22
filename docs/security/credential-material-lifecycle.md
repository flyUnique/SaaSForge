# 凭据密文维护与固定保留期限

本说明落实[通用凭据设计](../superpowers/specs/2026-11-06-generic-credential-capability-design.md)第7节。普通管理接口不返回密文、nonce、根密钥或秘密原文。根密钥依旧属于部署引导配置。

## 重包与退役

`CredentialEnvelopeMaintenanceService.rewrap` 按明确归属维护长期材料，每类每批最多 200 份。TENANT 另覆盖 Access Token、唯一 Refresh Grant、PKCE、授权码、原生返回副本和撤销请求。租户密文沿用 v1 AAD，APP 和 GLOBAL 密文使用 v2，绑定显式归属、材料版本、类型与用途。重包使用独立 wrap/crypto CAS 与实际执行引用，保留业务材料版本、策略代次、授权状态与不可变动作历史。冲突跳过并由后续批次重新读取。

旧密钥退役是显式 PLATFORM 内部契约，跨 App 扫描只返回分类计数，不返回密文。`credential_key_retirement` 是 PLATFORM 技术过程表，记录实际维护执行引用、排空期限与最终退役事实；没有伪造用户或默认 App，按 AUDIT-ACTOR-001 无新增主体缺口。尚未合并的本能力 staging migration 增加该表；已交付48份 migration 不变。

生产加解密和所有密文写入取得 PostgreSQL 事务级共享密钥租约。退役取得同一密钥的排他租约，因此等待已开始的加解密完成。每次成功重包还登记至少60秒的快照排空期限，覆盖本能力固定不超过60秒的材料取用许可和不超过30秒的原生 OAuth 操作；期限只能延后，不能续期原始业务操作。迟到的旧快照不能在退役后重新解密或写回。返回副本的发布在所属根锁内读取和解密，与重包串行化。外部函数的传输加密使用独立引导密钥，不属于此根密钥集合。

只有七类持久密文引用为零、快照期限已结束且加解密租约排空后，服务才登记退役。活动写入密钥不能退役。已登记退役的密钥版本不得复用；其他仍持旧配置的实例在加密/持久化时也会被拒绝。操作员在退役成功后才可从全部实例的部署 keyring 移除旧钥。纯计数预览不是可直接移除密钥的凭证，必须执行实际退役检查。维护端口的 app/租户与 PLATFORM 来源由受控调用适配器验证，普通浏览器输入不能充当这些来源。

## 销毁

- 旧长期材料在替换时登记24小时销毁期限；到期只擦除密文，保留版本及动作。已撤销或过期的当前材料采用同样24小时窗口。临时停用、仍有效的当前材料保留，以支持重新启用。
- Access Token 到期清空；Refresh Token 只在其自身到期、替换、连接失效或撤销时清空，不能随任一 Access Token 到期删除。
- attempt 的 code/PKCE 在终态立即清空；未完成的授权最多10分钟，收到 code 后最多60秒。已接受、已发送的 attempt 可只清理交换材料，保留用于发布校验的事实。
- 原生返回副本优先按持久事实恢复发布；若24小时仍不能发布，所属服务转为 UNKNOWN 并清空秘密，授权码/Refresh family 要求重新授权。UNKNOWN 历史不删除，不能从保留事实推导重发资格。

清理复用现有 data-retention 任务。租户材料由 `credential-secret-material` 继续按 App 与租户扫描。App 共享材料由 `credential-app-secret-material` 清理，以每条持久凭据的确切 App 为归属，停用 App 同样覆盖。GLOBAL 材料由 `credential-platform-secret-material` 独立处理。两个共享目标各使用一个 PLATFORM 分片，复用 Job 游标、锁和批次预算。扫描只返回 ID 与期限，销毁及进度同批提交。三个目标均返回 `holdsSupported=false`，不延长认证秘密的固定期限。

## OAuth 证书用途

Token 请求使用注册项的 `OAUTH_TOKEN_TLS` 精确 origin 绑定；证书绑定 Token 的标识包含 App、租户、credentialId、不可变材料版本和证书指纹。资源 HTTP 请求还需自身独立 TLS 绑定且必须匹配该标识。同源撤销可复用同一注册证书用途；撤销端点不同 origin 时，必须为该注册项、同一证书另建 `OAUTH_REVOCATION_TLS` 精确目标绑定，否则发送前拒绝。不会因已登记撤销 URL 而扩大证书绑定的目标授权。

## 绑定与派发

新注册消费者从所属模块核验并锁定真实执行与资源，再锁凭据根和绑定。建立绑定校验材料侧权限、消费者维护权限、认证策略修订、目标身份及安全配置摘要。解除绑定前，所属模块确认原修订已停止接纳新执行且在途执行已排空。活跃绑定固定当前材料版本时，原地轮换返回 `CREDENTIAL_MATERIAL_PINNED`，仍可紧急撤销。

运行时准入和派发前分别核对真实执行、资源策略、绑定代次及材料版本。单次派发许可同时受原请求截止、材料到期和 60 秒限制。APP 使用共享资源时记录真实来源 App 和租户。PLATFORM 准入由资源适配器显式验证，记录平台租户、空来源 App 和真实 SYSTEM 执行引用。租户 HTTP 和 OAuth 沿用既有准入与加锁路径。

当前仅文件存储的已注册 scoped consumer 接受 CUSTOMER 会话。资源适配器复核实际 Bearer 会话、当前 App 和租户权限及精确文件绑定，凭据使用记录保存真实 CUSTOMER ID 与会话引用。凭据配置和绑定维护继续使用各自的 SYS_USER 或受控 SYSTEM 契约。

## 签名材料

`SIGNING_KEY` 可存储 `NATIVE_HMAC_SHA256` 的非空 Base64 密钥。具体消费者在绑定和取用时按其协议校验字节长度。标准 HTTP 消息签名只绑定 `HMAC_SHA256`，至少 32 字节；OAuth 客户端 JWT 私钥仅接受 RSA 或 EC PKCS#8。已有活动绑定时，轮换不得将签名材料替换为不兼容的算法。

`AES_256_GCM_KEY` 接受编码前为 32 字节的 Base64 密钥，使用独立的原生解密用途。原生 RSA 签名使用 RSA PKCS#8。两种绑定都需要确切登记的原生目标修订，并沿用写入后不回显、密文隔离和现有版本规则。

## 审计分类

| 对象 | 分类与主体 |
| --- | --- |
| credential / OAuth registration / connection | 可维护配置，可信 SYS_USER 或允许的 SYSTEM/空 ID 与独立执行引用 |
| credential_version / credential_action | 不可变版本和动作，保留实际维护主体、执行来源与时间 |
| credential_use_log | 不可变准入事实，保留材料归属、消费者归属、实际执行坐标和使用主体。SYS_USER 与获准的 APP CUSTOMER 有实际主体 ID，SYSTEM 保留空 ID 与执行引用 |
| credential_binding | 绑定及解绑关联动作，主体来自可信 SYS_USER 或受控导入 SYSTEM 执行 |
| credential_secret / OAuth 材料列的 crypto CAS | 技术过程，独立重包/销毁执行引用，不伪造维护用户 |
| credential_key_retirement | 显式 PLATFORM 技术过程，排空/退役执行引用、固定截止与发生时间 |
| credential_import_entry | 来源快照、源 CAS/密文及授权摘要、实际导入与验证执行引用；来源字段不代表新的维护人 |
| external_site_account / external_auth_challenge | 账号维护与当前验证身份分开；挑战保留接受身份与真实回答动作，过期清理先锁实际 job 再锁挑战 |

兼容的现有材料可按[离线采用手册](./credential-upgrade.md)导入。

实际密钥移除、真实供应商认证及部署环境的轮换仍需操作员按环境验收；本地受控测试不代表这些操作已执行。
