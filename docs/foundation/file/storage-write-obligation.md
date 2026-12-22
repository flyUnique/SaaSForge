# 文件存储写入义务与显式 owner 接线

2026-11-10。本文记录文件持久写入义务、App 凭据授权、平台目标管理和 Task 7b4a 的受控原生接线。测试使用真实 PostgreSQL、独占 MinIO 与受控 COS TLS 端点。平台管理 API 可以登记和选择修订。生产启用仍需验证平台初始化、其余 SYSTEM 执行来源、历史采用和启动门禁。

## 持久事实与主体

`file_storage_target_revision` 是不可变 GLOBAL 存储坐标修订与登记动作。`metadata_scope=GLOBAL`、`app_id=NULL`；独立查询只接受这个形状。显式 PLATFORM SYSTEM 登记保留真实平台租户、维护执行引用与时间，主体 ID、会话及来源 App 为空。平台操作员登记保留实际 SYS_USER、会话、来源 App 及操作租户。配置保存 provider、bucket、endpoint、SDK region，以及单独的 MinIO 有界读签名 region；不得由当前部署参数推断旧值。后续凭据绑定和材料版本另由凭据能力拥有。

`file_storage_write_obligation` 是技术过程。`tenant_id` 为物理文件 owner，`source_app_id` 为原文件绑定 App；原始文件、绑定、业务角色、对象键和目标修订独立于业务事务保存。请求主体来自可信 `SecurityContext` 或已验证的 SYSTEM 执行；SYS_USER/CUSTOMER 保存真实正 ID 与会话，SYSTEM 保存空 ID、独立执行引用。观察、排空、采纳保留各自动作主体与时间。原清理认领 Job 与实际重试 Job 分开；成功删除保存实际 `cleaned_job_id`。无新增或扩大 AUDIT-ACTOR-001 缺口，不替代原文件和绑定的审计。

当前写入契约要求真实执行租户等于物理 owner。APP_SHARED、OWNED_METADATA 和授权引用读取仍由原文件服务授权；`FileStorageOperation` 分别携带实际调用者、物理 owner、原义务、不可变目标与已验证的精确绑定，不能套用写入检查替换原访问语义。classpath 不创建云存储义务。

## 状态与事务

- `reserve` 用独立短事务固定原身份。带稳定幂等键的调用必须先用 `findByIdempotency` 按 App、租户和真实请求主体查找原义务。数据库唯一约束关闭并发重复窗口；冲突后重新读取原事实，禁止生成另一个对象重发。空键表示不同请求。
- `admit` 仅允许一次，保存不可变 dispatch token 和数据库时钟期限。`requireWriteDispatch` 在同一行锁内复核原身份、原执行、token、期限与所有权，并为 DIRECT 原子写入不可变 `wire_started_at`；同一许可只能有一个调用者获准开始 PUT。DIRECT 返回、UNKNOWN、观察与排空必须有真实开始事实。期限最多一分钟，预签名还取该期限与原 URL 最大窗口的较早者；最终交接再次核对窗口。到期不会消除已开始的效果，尚未开始的 DIRECT 可由同一行锁安全转交清理，之后不能开始发包。
- `outsideTransaction` 挂起外围业务事务。显式 owner 在事务外调用存储。受控 managed 路径由 vault 最终事务复核原义务、当前执行和活凭据，提交后才进入对应 SDK。这里没有发包权，也不以持久 token 代替授权。
- 原 `wire_result` 只从 NONE 成为 RETURNED 或 UNKNOWN。迟到原响应可以追加 `returned_at`，原 UNKNOWN 不被改写或重发。完整原 PUT 响应证明该 PUT 排空；签发 URL 的返回不证明实际上传完成。
- DIRECT 固定实际字节数和 checksum。普通 PRESIGNED 保留可选 checksum。BOUNDED_PRESIGNED 固定最大字节数和最大 URL 有效期，初始 MIME 可为占位值；实际对象类型、大小、checksum 是单独的不可变观察事实。现有内部上传验证继续负责允许的 MIME、真实字节与摘要。
- `observed` / `drained` 只记录内部已验证事实。标记字符串不是实际验证器。7a2/7b 必须在原 dispatch、精确目标、原始可信执行和当前 owner/凭据授权下取得真正的对象观察或排空证据。租约到期、超时和缺失响应不能作为排空证据。预签名效果还必须等待最大 URL 窗口结束；窗口结束本身也不能证明已经发出的上传正文排空。
- `adopt` 通过真正的 PROPAGATION_MANDATORY 参与调用方可写事务，在同一义务行锁内执行本地文件/绑定发布，再记录 ADOPTED。回调普通异常也会把共享事务标记为 rollback-only，外层捕获异常不能提交部分可见性。回滚同时撤销业务可见性和采纳；独立原写入事实保留。重复采纳不再次执行发布回调。锁序为已有 active-role 锁、义务、文件/绑定；回调不得做网络 IO。
- 孤儿清理只认领 UNADOPTED；没有发包的预留可清理，已准入效果必须具有排空证明并超过预签名窗口。CLEANUP_CLAIMED 永久排除后续采纳，超时不能恢复为 UNADOPTED。重试使用原 token，并携带真实当前 Job。每次发包前复核原清理 token 和当前真实 Job。

清理和采纳共享义务锁：采纳先提交，清理拒绝；清理先认领，迟到采纳拒绝。新写入对象键与 file code/file ID 不得复用，包括不同存储修订可能别名到同一物理桶的情况。这是对现有生成唯一文件键的保守保护。存量同键别名必须由 7c 明确盘点与处理，不能静默导入或覆盖。

## 显式 owner 与保留清理

7a2 已将创建、预签名、普通与内部完成、替换和制品写回接到此契约，保留现有 11 个同步调用方的同步返回、业务回滚和 active-role 可见性。永久目标关联必须来自原义务，不能从当前 FileProperties 重建。对成功发包但业务回滚的对象使用同一原义务恢复清理；原 DELETED/tombstone、旧删除 Job 与清理来源保持。

`StorageObjectCleanupGuard` 是必需端口。实际实现须在义务锁内重查已提交文件、所有 App 的有效绑定、Hold、当前/发布引用；与原 `RetentionPhysicalCleanupGuard` 合作覆盖实际删除窗口。所有令文件可用的路径必须先取得同一义务锁。`FileStorageCleanupGuard` 使用真实 File Repository 重新检查文件、所有 App 的有效绑定和历史绑定上的实际 native mutation guards；7a2 夹具使用实际文件、绑定、Hold 与 AsyncJob 持久表。旧 ADOPTED 文件的最终删除仍由原文件 tombstone 协议承担，不能直接套用孤儿清理。

`findPending` 为同 App/租户的真实 SYSTEM retention 执行分页列出 UNADOPTED/CLEANUP_CLAIMED，包括仍须对账的 UNKNOWN；查询本身不授予发包或删除权。两个新表均已纳入平台目录，写入义务的 `tenant_id` 与 `execution_tenant_id` 由既有租户删除守卫检查。GLOBAL 修订的 `registered_tenant_id` 是登记来源，不能当作资源归属。`StorageWriteObligationRetentionContributor` 加入已有 `file-internal-upload` 资源的 retention 阶段，按原 reserved_at/file_id 分页发现没有 file_asset 的独立义务。查询不要求 Job，也不授予网络权限；实际删除必须有当前真实 retention Job。`StorageTargetAdmission.requireReservation` 在独立预留事务中由 App 装配锁定活租户、已注册 App/安装与目标；不能以默认 App 或当前部署配置补原目标。受控接线将真实会话和 retention Job 接入原生传输，每次签发 URL 复核授权并受原固定窗口约束。内部 URL 请求每次取得新的短签名许可，在原不可变最大窗口内继续工作，包括原 60 秒许可已到期的情形；原 token/deadline/最大窗口不改写。签名和完成命令显式携带已验证当前 Job、receipt 或 lease 执行，原绑定执行引用只用于 affinity。过期后完成必须走既有原执行结果验证并携带真正当前恢复执行。7c 负责存量前置采用、启动门禁和整体切换验收。7a2 没有新增或修改迁移；原 90 份及第 91 份 SQL 均保持不变。


同步 discard 在 managed 路径只提交原文件 tombstone 和删除 App；`cleanupDiscardedUpload` 在现有 retention 提交精确删除完成凭据之前返回 false。临时到期和内部取消也不能直接删除仍可能上传的对象。预签名最大期结束仍不代表正文排空；必须有适配器对原效果的真实排空证据。ADOPTED 对象保留文件 tombstone 协议；UNADOPTED 对象使用原义务的不可逆清理认领。失败重试不改原 claim Job，成功保存实际当前 Job。清理完成但文件凭据未提交时，同一原 tombstone 可以补交凭据。

跨 App 最终删除同时保护原 App 和删除 App 的 Hold。现有 coordinator 可能已持删除 App 的资源锁，额外原 App 使用同一 PostgreSQL advisory key 的非阻塞 try-lock；锁冲突返回待处理，不反向等待、不绕过 Hold。原始绑定之外的历史 native 引用同样逐 App 重查。classpath 保留原本地读取路径。

## 7b / 7c 交接边界

`ObjectStoragePort` 原 SPI 仍供未激活旧路径及既有测试使用；带 `FileStorageOperation` 的默认方法直接拒绝，绝不回退裸 key。证明只包含 owner 事实和当前执行来源，不含凭据或网络授权。内部重新签名还携带 owner 创建的 `SigningPermit`，明确新的当前执行、短期限、URL 截止时间与原 dispatch；处理 URL 保留已验证的精确 binding ID，不重新挑选另一个有效绑定。真实文件 provider 选择器 `tencent-cos` 与不可变目标 `COS` 显式对应，文件行原值不改写，未知选择器拒绝。生产启用时必须显式装配完整 owner、target admission、native guards 和 retention 三个阶段，不能只启用部分 owner 构造器。受控夹具的固定目标登记不等于真实 credential binding。

受控 managed 路径先在 vault 事务内锁定 owner 和精确文件绑定，再校验活凭据。`ScopedCredentialConsumerPort.confirmAppDispatch` 在同一事务记录唯一 DIRECT start。事务提交前的拒绝保留原义务和 NONE。提交后若凭据期限到达或本地 SDK 关闭，且对象操作已封闭原生 HTTP 交接，保存正向零发包排空证据，保留唯一开始与 NONE。交给原生 HTTP 后的响应丢失保留原义务和 UNKNOWN。传统受控适配器仍使用独立 `requireWriteDispatch`。

审计类型沿用原不可变目标与技术过程分类；没有新增表或主体字段。普通请求使用真实认证主体/会话，内部观察和采纳使用实际当前执行，清理使用真实当前 Job；原始 affinity 不冒充当前 actor。AUDIT-ACTOR-001 无新增或扩大缺口。


### 7b1 已交付的参与式 owner 准入接缝

`StorageWriteLifecycle` 提供 `requireWriteDispatchInTransaction`、`requireSigningDispatchInTransaction`、`requireCleanupDispatchInTransaction` 和 `requireAdoptedDeletionInTransaction`。它们只参加调用方已有的可写事务，缺少事务或只读事务立即拒绝；与独立版本共用原身份、目标、token、时间窗口、状态和清理守卫校验。DIRECT start 与 vault 最终准入一起提交或回滚，不独立开启事务。签名保留原 `SigningPermit` 的实际执行和有界期限，清理保留原 claim Job 与实际执行 Job，不能通过这些接口证明 Job 或会话本身仍有效。

实际 storage credential consumer 后续接线须遵守以下顺序：

1. 在 `lockForAppAdmission` 中校验实际会话/精确 Job、文件与已验证 binding，先持 owner 和对应文件/保留守卫锁，再由 vault 持 credential/binding 锁。DIRECT 与签名可用 `lockOwner`；清理应在这一阶段使用对应参与式删除检查取得原清理/ADOPTED fence，不能用拒绝清理状态的 `lockOwner`。
2. vault 校验当前精确凭据、绑定与材料代次后，`confirmAppDispatch` 使用对应参与式检查；DIRECT 此时消费唯一 start。回调失败、准入日志失败或最后期限校验失败必须回滚同一 start。允许的 owner 拒绝需由所属 adapter 映射为现有稳定应用异常，以记录脱敏拒绝。
3. 事务成功返回后，才调用真实 SDK。`requireWriteDispatch` 等独立接口仍服务现有受控路径，禁止在已持 owner 锁的 vault 事务中调用。

本次证据为真实 PostgreSQL 16/18、真实 `CredentialAccessService`/MyBatis 持久化与一个专用注册的受控 consumer、合成 GLOBAL AWS 材料、独占回环 PUT。它验证事务原子性与 one-use，**不代表实际 session/Job 权限恢复、真实文件/保留验证、PLATFORM bootstrap、COS/MinIO SDK、管理 API 或生产装配已接入**。测试中的 SYSTEM 引用是明确夹具，不构成真实 Job 准入证据。

### 7b1b：实际 App 授权与 typed native 凭据端口（未激活传输）

`StorageManagedCredentialPort` 由 App 的 `ManagedStorageCredentials` 实现，并注册为 `FILE_STORAGE_TARGET` scoped consumer。它只接受 owner 创建的 `FileStorageOperation`、完整注册目标和显式 typed 当前执行；没有裸 key/默认 App/从执行字符串猜权限的分支。AWS 与 Tencent 使用不同回调，前者保留现有 HTTP `AWS_SIGV4` 契约，后者只接受 `TENCENT_ACCESS_KEY` 的 Tencent 材料。回调在 vault 最终准入提交之后执行，临时字符数组在回调结束后清除。固定 binding/material/policy generation 不跟随 latest。

目标策略固定修订、provider、bucket、原始 endpoint、SDK region、MinIO 独立有界读 region、已安装 SDK 版本和传输限制。当前 AWS 允许 HTTPS 或显式回环 HTTP；COS 使用现有 native-provider HTTPS 身份。受控 MinIO 和 COS 传输使用固定 Host、原始 key、限时 material generation，并拒绝不安全的重定向和重发。

已实现的执行类别：

- `Session`：真实 SYS_USER Bearer，由当前 IAM 恢复权限。CUSTOMER 通过已注册的客户解析器与持久会话恢复当前权限。原 `Execution` 必须与实际 App、租户、主体和会话匹配。会话失效映射为稳定的脱敏授权拒绝。
- `Retention`：显式当前 Job ID、Job scope、物理 attempt 与开始时间；重新锁定真实 RUNNING Job，验证类型、取消、期限、所选资源和当前清理 Job。PLATFORM 调度 Job 只能通过这个 typed 委托恢复实际被清理 App/租户的 SYSTEM 执行，原 claim Job 保持原值。当前独立授权入口用真实持久 Job 验证，不等于正常 coordinator 的整条 native 清理已接通。

最终准入先锁实际租户、原物理租户、当前与原 App/安装、会话或 Job、active role、原义务及精确文件/绑定，再锁注册目标、vault root/binding。DIRECT start 仅在 `confirmAppDispatch` 中参加同一事务。读取的实际调用者与原物理 owner/原 App 分开保留，重查 owner 提供的确切绑定，不挑选其他活绑定。删除回调使用现有 physical Hold guard，覆盖整个 IO，并用非阻塞额外原 App 锁保护跨 App 删除。

默认生产装配继续使用当前存储路径。受控接线显式创建 `FileStorageOwner` 和 `ManagedObjectStoragePort`，并传入独立的 `StorageTargetAdmission`。

### 7b3b：平台目标管理

`/api/v1/platform-storage-targets` 在现有平台凭据工作区提供列表、登记、精确修订绑定和解绑。入口使用真实 ADMIN/SUPER_ADMIN Bearer 会话及既有平台凭据读写、绑定和使用权限。相同物理坐标可登记新的修订并绑定独立材料。解绑完成后该修订保留历史，重新配置需要新修订。

`PUT /current` 提交目标修订及绑定 ID、预期当前修订 ID（初始为空）和预期选择版本。选择记录追加真实会话动作，空选择历史表示待配置。选择和解绑按平台选择锁、精确修订行、凭据根及绑定顺序执行。原始对象操作沿用精确修订锁；新写入接线在独立预留事务按同一选择锁和修订锁校验。当前修订及任一 App 的原始未完成义务、活动文件、未完成物理删除或待对账 UNKNOWN 阻止解绑。历史对象保持原 pin。

当前选择是管理事实。真实 PLATFORM 桶初始化由独立的 `FILE_STORAGE_BUCKET_BOOTSTRAP` 准入处理，后续阶段负责运行时激活与存量采用。

后续激活必须先完成：

1. 管理面补 exact registered target 的 list/bind/unbind、当前目标选择和旧 pin 保护。现有 target 唯一约束禁止相同坐标创建第二个 revision，纯材料轮换需要**追加迁移**定义明确的逻辑 target/revision 或等价 generation；旧文件继续固定旧修订，新文件选择新修订，不能修改第 91 份迁移或放松全局对象键防别名保护。
2. 完成其余 SYSTEM 调用的当前执行、取消和归属检查。首批 FileParse 输入和页面读取见下文。Flow/node、原生 receipt/resource lease、tool-debug、异步托管函数及输出、report/BI/export/data-exchange、sandbox artifact、document/esign、独立 AI/OCR 输入和 notification attachment 仍使用现行未切换路径。
3. 完成 PLATFORM bucket bootstrap、原环境导入和历史数据启动门禁，并在同一切换边界启用完整 owner/retention 与管理面目标选择。

### CUSTOMER 会话和使用审计

文件存储在初次授权、vault 准入和最终派发重新检查持久 Bearer 会话。CUSTOMER 的真实主体、会话、来源 App 和租户与调用上下文一致，且请求必须使用文件 owner 颁发的精确操作证明。跨租户的 CUSTOMER 调用被拒绝。读取及签发重新验证当前 App 的确切文件绑定。`RefreshPrincipalContextRegistry` 使用业务接入注册的 CUSTOMER 解析器恢复当前权限，SaaSForge App 测试通过该扩展点注册独占客户目录。

使用准入记录包含真实 CUSTOMER ID 和 `file-storage:session:<id>`。`credential_use_log` 沿用不可变准入事实分类，和凭据或绑定的维护主体分开。现有 SYS_USER 会话、SYSTEM 执行来源和签发期限计算继续按各自契约处理。该切片的 managed owner 接线仅用于受控测试。

### 7b4a 受控 File owner 与原生传输组合

新文件通过显式目标选择器取得一条注册修订，文件 provider、bucket 和义务引用同一目标。预留事务按该目标复核选择。已保存文件按原义务固定修订读取、签名或删除。对象存储端口按修订保留原生适配器和传输资源。每次操作通过 vault 获取对应 AWS 或 Tencent 材料。对象存储端口对远端操作要求 owner 签发的精确证明，classpath 沿用本地读取。

`FileStorageOperation` 提供来自可信 File 入口的会话坐标。App 用持久会话和已注册主体解析器恢复真实 SYS_USER 或 CUSTOMER，并重新校验 App、租户和主体。Retention 使用真实 coordinator 的当前 Job 与物理 Hold 锁生成的单次证明。证明覆盖原 App 和删除 App 的 Hold。vault 确认消费该证明后，由原回调发出单次删除，失败重试继续使用同一持久清理认领和新的真实执行证明。

MinIO 的普通上传签名在声明 checksum 时同时绑定元数据和原生 S3 SHA-256 请求头。客户端应用返回的请求头，MinIO 校验收到的内容。完成操作从原目标请求并复核原生校验值，只有元数据证明的待完成对象继续保持待处理。7c 须使用分阶段取得的真实摘要或原授权窗口安全交接，保留历史有效 MinIO/COS 待完成授权的资格。已打开的有界读流仍受原 use deadline 约束，到期后的缓冲数据也不能交付。实际文件证据包括独占 MinIO、受控 COS TLS、单次响应丢失的原 UNKNOWN，以及业务回滚后的真实 retention 调度。UNKNOWN 的 SDK 本地连接关闭仍须和服务端效果排空证据分别处理。

受控 managed COS 普通预签名完成在原义务、当前 File 绑定及原目标修订的准入下，用一次有界 GET 核对完整正文长度并计算 SHA-256。响应必须带可按版本读取的原生 `x-cos-version-id`。缺失或 `null` 版本及校验不符时，文件保持待完成。观察和采纳与现有 `file_asset.object_version` 同事务提交。读取、签发访问地址和经原排空与 Hold 守卫的保留删除均签入该 `versionId`，同一上传地址后续写出的版本与已采纳文件隔离。现有公开 DTO 和审计类型适用。

生产启用 COS 前须明确对账未采纳与重复上传产生的版本，补足版本化桶内 DIRECT 和有界内部上传的保留契约，并按 7c 保留已有对象和未到期的旧授权。重放可把已采纳版本变成非当前版本，因此桶的非当前版本自动过期规则不能充当这些对象的清理方案。COS 版本控制和精确删除语义见[腾讯云版本控制概述](https://cloud.tencent.com/document/product/436/19883)。

APP_SHARED 有界读取把实际验证的角色及 binding ID 传递到原生准入。绑定在发包前失效时拒绝读取，即使相同业务引用仍有其他活角色。

### 7b4b 首批 FileParse SYSTEM 取用

普通文件解析从真实运行中的 pipeline AsyncJob 和请求代次取得类型化执行证明。阶段处理额外绑定当前 PREPARED receipt。第一组涵盖主输入 URL、INPUT_VALIDATE 内容读取、同步托管函数的主输入 URL，以及新建 PREPROCESS 或 EXTRACT 阶段的 OCR 页面 URL。

File 将命令的实际用途和操作连同文件、角色和类型化执行证明传给 App。App 在 Vault 准入和最终派发中按请求、Job、阶段 receipt、File owner 顺序复核当前状态、App、租户、持久制品、精确绑定及该阶段允许的用途和操作，再锁定目标凭据。Job 截止时间限制取用和签发，同步托管函数的输入 URL 同时受本次调用截止时间约束。用量记录保留实际 Job、尝试和阶段 receipt，SYSTEM 主体 ID 为空。字符串执行引用仅用于审计关联。

本组仍通过受控接线验证。派生文件写入、远程输出的预签名与采纳、Flow 续调与节点 lease、调试和 AI 文件取用分别需要其实际拥有方的授权证明。

### 正式合同生成的 PDF 输出

正常 `contract_generate` Job 由合同实例的受理事务创建。托管 File 输出按原租户、来源 App、
PREPARING 实例版本和真实 RUNNING Job 的尝试及开始时间核对。准入与发包再次核对合同固定的
发布版本、文档模板修订和映射，限定 `CONTRACT_INSTANCE/CONTRACT_GENERATED_FILE` 与实际 PDF
大小及摘要。文件和原写入义务沿用原 Job 的 SYSTEM 执行来源，凭据取用审计另记实际 Job 尝试。

托管输出按实例固定原写入键。重试在渲染前检查原写入及绑定。已返回且已采纳的输出沿用
原 File 和摘要。UNKNOWN 保留原义务，由原对象对账。仅有已返回的写入义务时，缺少原文件名，
需要先对账再恢复采纳。已有旧键的待完成、仍绑定的可用文件或未决写入也阻止创建替代输出。
正式 Job 发布合同及发起签署时锁定合同实例和原 Job，核对尝试、取消状态及截止时间。
人工和自动签署均先锁定合同实例，再通过精确 File 绑定校验 PDF 元数据并创建签署流程。
签署准备 Job 使用自己的类型化执行证明读取原 PDF 字节。
已完成合同沿用实际生成文件，File 采纳仍走原 active-role、保留与变更守卫。
普通模板预览使用独立的受理和输出流程。

受控 PostgreSQL 16 与 MinIO 验证真实 Worker 读取固定模板、用合成 PDF 完成 File 采纳，并记录
原 Job 尝试的凭据审计。合同发布回滚后，重试复用原 File、绑定和摘要。File 采纳回滚、真实 PUT
响应丢失、以及已有旧键的采纳记录均保留原写入事实，重试在渲染和 PUT 前停止。用例也验证
File 采纳后取消的 Job 无法发布合同。受控电子签章实现验证人工和自动签署各自只由真实准备
Job 读取一次原 PDF，两条流程均提交签署地址就绪事件。

### 正式多模态 AI 输出

托管 File 在正式请求受理时给原 Job 固定输出契约版本。直接进程内 `EXTRACT` 和真实 ROOT 单元按租户、App、原请求、固定 Profile、已确认分组和完整有序页摘要受理。当前 Job 尝试、PREPARED receipt 和适用的单元 lease 在凭据准入及 File 采纳时复核。

每组的稳定键复用 governed AI invocation 唯一索引。发包前的原请求快照包含组归属和语义媒体摘要。现有 AI payload codec 保存有界、可校验的请求和响应 JSON。重试先按原键恢复已确认结果，模板和模型路由变更不会生成替代调用。供应商未确认的结果及原 File UNKNOWN 留给原义务对账。HTTP 派发记录已返回但 AI 响应正文未持久化时，原调用在 lease 到期后记为 UNKNOWN，仍需对账。托管输出在校验前拒绝供应商回显的实际输入传输 URL、签名查询或签名与会话凭据值。

`AI_RAW` 与 `EXTRACTED_JSON` 各有一个按组固定的 File 键。首次写入和恢复使用相同的规范 JSON 字节，重放标记保留在运行指标。已确认的原对象可直接采纳，File 和工作区制品关联在同一事务提交。旧请求沿用其历史标识，缺少原受理事实的托管写入需要对账。该证明适用于正式直接与 ROOT 提取。

### BI 看板 CSV 写入

普通 Bearer CSV 导出完成所选组件的已发布查询后，BI 将确切发布版本、组件、原查看者会话和
CSV 大小及摘要交给 File。File 的上传和绑定沿用原内部 SYSTEM 执行引用，凭据使用审计另记
实际查看者。最终准入在同一事务复核当前会话、IAM 授权和看板发布状态，并提交原 File 写入开始事实。
若组织变更正持有该查看者的组织成员行，本次准入立即拒绝并回滚，后续请求按变更后的实际授权处理。

同一租户、来源 App、查看者和看板发布版本存在未决原 CSV 写入时，后续 CSV 请求等待原对象对账。
该限制也适用于同一版本的其他组件或过滤条件。已证实未发送、完成归属或完成清理的记录不阻挡新导出。

### 7c 存量库存和离线验证

`FILE_STORAGE_TARGET` 使用 `credential-upgrade.sh adopt`，在完成当前库初始化、应用与写入进程已排空的维护窗口执行变更步骤。普通空库安装已有就绪记录，可以直接登记新存储目标。维护执行引用及期限、清单和尝试 ID 的传参见[凭据离线采用](../../security/credential-upgrade.md)。

启用托管 File 存储前，在同一停写窗口停止旧导出提交与重试，并按 App、租户排空仍可执行的
`data_exchange_export` 任务及当前 Worker 尝试。新导出由专用入口在提交 Job 的同一事务写入
`exchange_export_acceptance`，随后才由既有提交后触发器交付。托管 File 准入核对确切
App、租户、Job、模板版本和真实受理人。历史任务的请求主体和 payload 无法证明专用入口受理，
因此保留历史任务与原结果供查询和对账。托管接线生效后，通用和专用接口均拒绝重试缺少凭据的
旧任务。需要重新执行时由获授权的用户通过专用导出接口以新幂等键提交，重新核对当前配置与授权。
受理凭据按原终态 Job 留存，在其原 File 写入和物理删除完成对账后由既有删除事务清理。
`UNKNOWN` 写入继续按原对象义务对账。

- 使用 `SAASFORGE_STORAGE_LEGACY_INVENTORY_FILE` 指定绝对路径下的 JSON 文件。
  `targets` 每项包含 `revisionId`、`provider`（`MINIO` 或 `COS`）、`bucket`、
  `endpoint`、`region`、`platformTenantId`、`current`。从原部署核对 MinIO
  SDK 的实际桶 region 和独立的有界读签名 region `boundedReadRegion`，二者分别保存。
  原部署未设置或留空时记录历史有界读不可用，普通对象的原 SDK region 保持原值。
  现行托管目标登记和使用仍要求有界读 region。原 Host 为 `localhost` 的 HTTP MinIO 只有在解析结果全部为
  回环地址时可暂存，并保留原 Host。COS 的 endpoint 必须与安装 SDK 按原桶和 region 解析的 HTTPS Host 一致。
  原当前目标必须在清单内唯一标记 `current: true`。只有确有原始文件或是原当前目标
  的修订才进入清单。
- 每个目标只允许一种原材料来源。可填写 `accessKeyEnv` 和 `secretKeyEnv` 以显式
  引用两项部署变量，或用 `materialFile` 指定绝对路径下的受控 JSON 文件，字段为
  `accessKey` 和 `secretKey`。材料只在离线导入和验证时读取，分别通过 AWS
  SigV4 或 Tencent 结构重新加密并固定版本。清单、源摘要和输出均不包含材料内容。
- `origins` 每项用 `fileId`、`tenantId`、`sourceAppId`、`bindingId`、
  `targetRevisionId` 标识一个原文件。原绑定须与文件创建动作的可信主体和时间对应，
  且在持久记录中唯一。较晚的共享绑定和删除委托 App 不代表原始归属。缺失、歧义、
  同物理键别名、未支持的对象版本和会被 SDK/HTTP 路径归一化的键均停止验证。
  原键与 SDK 原生请求路径分别保存。MinIO SDK 会折叠中间的重复 `//`，
  COS SDK 按其原规则编码。若两条记录指向同一原生路径，准备阶段拒绝。
  classpath 资源沿用原分支。
- `preflight` 只读返回可授权的清单和材料可用性。核对清单后依次执行 `stage`、
  `import` 和 `verify`。准备后重新枚举原文件、历史绑定、Hold、当前目标和固定的
  原上传窗口。原文件、绑定、保留/删除事实和现代写入义务保存于原表。
  `file_storage_legacy_pin` 是关联到本次导入绑定的不可变技术证据，候选记录仅用于
  离线验证。已存入库的候选在切换提交前无法被选为当前目标或经通用托管运行使用。
  合法来源变化后可用新完整清单执行 `restage`。仅已有离线导入回执、坐标完全一致且
  前次绑定已退休的修订可在新尝试导入时复用。坐标变化需要新的修订 ID。
  混有现行写入义务或当前目标选择的部署停止存量准备，等待独立的现行库存验证。
- 新库在没有远端文件、目标和写入义务时登记 `VERIFIED_EMPTY`。有存量的批次可
  验证至 `VERIFIED`，`cutover` 目前返回 `STORAGE_OWNER_CUTOVER_REQUIRED`。
  完成切换前，File owner 仍需消费独立存量证明、保留原有删除/Hold 权限，并通过受控
  实际摘要或安全交接旧授权窗口，使有效的旧 MinIO/COS 待完成上传能继续完成。
  准备流程保留原授权期限，迁移过程不会签发、上传、删除或重放远端调用。

### 7c 受控存量读取

独占夹具为一个已验证的离线采用尝试显式装配读取端口。读取只接受该尝试中原始
`AVAILABLE/DIRECT` 且无旧上传窗口或对象版本的文件。File owner 使用独立存量读取
证明，当前业务绑定与原始持久绑定分别记录。受控读取要求会话 App 和租户与原绑定
一致。Vault 最终派发准入在同一事务内锁定原租户和 App、当前会话、原业务角色、
文件、确切的原始和当前绑定、暂存证据、注册目标、凭据及其绑定。正常 File 绑定变更
也先锁同一文件。构造读取证明前、凭据取用及最终派发准入时，均按原暂存格式复算
文件、全部绑定和相关 Hold 的指纹。每次检查以该 SQL 语句可见的快照为准，发现
来源事实变化就拒绝。当前目标选择独立于该快照，切换选择后原对象仍使用暂存的
固定材料版本和绑定代次。
跨 App、跨租户的存量访问需在后续启用阶段提供独立业务授权与原角色证明。

Hold 作为指纹的一部分按查询时点观察。Hold 的创建或释放可以在最终指纹查询后提交，
例如派发正在等待凭据行锁时。已通过该查询的请求仍可使用同一份读取授权，在期限内
完成原对象的有界读取。之后构造读取证明时，新增或已释放的 Hold 记录会使指纹校验
失败。物理清理继续由原保留锁及 Hold 检查保护。离线核验和切换使用完整清单锁。

MinIO 用原对象键调用 SDK，并在发包边界校验暂存的实际原生路径。旧 `localhost`
保留原 Host，只有全部解析地址和实际连接对端均为回环地址时才发包。原部署无
有界读 region 时，普通读取可以使用旧 SDK region，有界读取保持不可用。
原对象路径、业务绑定或当前凭据失效时拒绝取用。

默认应用装配不启用存量读取端口。受控读取保持批次 `VERIFIED`，拒绝选择新写入目标。
旧幂等键重试沿用原记录。

### 7c 受控普通 MinIO 上传完成

普通 `PENDING_UPLOAD/PRESIGNED` 使用外部 File 完成入口，由原 App 和租户的当前会话
验证确切原业务绑定。File 原记录须保存有效的 SHA-256、字节数、MIME 和仍有效的上传
期限。File owner 经 Vault 使用暂存的原目标与固定凭据，通过 MinIO SDK 对原对象键查到
具体版本后，读取该确切版本的字节，在有界请求内复核版本、字节数、MIME 和实际
SHA-256。验证使用只读 HEAD/GET，复用原生流读取的 128 MiB 上限。签名的用户元数据及
URL 到期本身不足以证明这些事实。

在 File 完成事务内，重新锁定并核对当前会话、原 App/租户、业务绑定、文件、暂存指纹、
原目标和固定凭据。完成事务要求 Vault 的凭据和绑定修订与实际读取准入一致，凭据
停用后重新启用也需要重新验证对象。文件保留原授权期限、原键、幂等键及声明摘要，将真实版本保存到
`file_asset.object_version`。同一事务追加不可变的 `file_storage_legacy_completion`，
记录已核验的实际摘要、完成后的指纹和当前可信主体。Hold 指纹沿用查询时点的观察语义。
完成重试核对同一条凭证，后续读取在原路径上指定该版本。仍有效的旧 PUT 即使再写入
同一原键，也只会推进 MinIO 最新版本。File 完成只采纳已经核验的版本。该版本已被
MinIO 移除时，读取拒绝。

缺少可信已保存摘要、不可变版本或仍有效的原授权窗口时，原记录保持待处理。内部
有界预签名和内部直传有各自的原执行证明，COS、历史旧窗口交接、版本清理、删除和
生产切换仍需要独立验收。受控装配保持批次 `VERIFIED`，不签发新的上传 URL。

### 7c 受控历史 COS 读取

已验证的 `AVAILABLE/DIRECT` 存量对象使用原 COS SDK 区域端点、桶和原始对象键。
普通读取与有界读取通过 File owner 和 Vault 使用原凭据绑定，并校验原始 App、租户和
暂存来源指纹。独占 TLS 夹具仅将原端点的 TCP 连接接到回环端口，核验原 Host、SNI、
SDK 签名和包含重复斜线的确切编码路径。真实存储路由根据原修订读取登记坐标，
校验一致后创建 COS 适配器。切换当前目标到 MinIO 后仍返回旧对象。登记坐标冲突、
错误对象键、另一个 App 的有效绑定和原绑定漂移均拒绝读取。

### MinIO 已采纳版本的保留清理

真实保留任务在派发前复核待清理文件、原对象键和已采纳的版本。文件带有不可变原生版本时，
MinIO SDK 的删除请求指定该版本。独占 MinIO 验证同一键写入两个版本后，清理移除前一个
版本，后一个版本仍可通过当前键读取。原保留和清理回执规则继续生效。

### 7c 历史 MinIO 删除门禁

MinIO SDK 9.0.3 在独占 `RELEASE.2025-09-07T16-13-09Z` 的未版本化桶中，向
`versionId=null` 发出携带已签名 `If-Match` 的 DELETE。对象替换后，用旧 ETag 的
请求仍返回 204，并实际移除了替换后的对象。在另一个验证步骤中，开启桶版本化后同一
显式版本参数保留了较新的真实版本。历史 MinIO 删除继续关闭，等待确切对象身份的
服务端原子校验或可验证的排他写入边界。

### Sandbox 已认证执行的内联输入

普通 Agent 沙箱工具执行在受管 File 存储下，先由原 Sandbox CREATE 固定当前可信
Bearer 会话和完整输入清单摘要。清单包含工作区路径、内容类型、字节数和 SHA-256。
File 准入在原 App、租户、会话、成功 CREATE 和当前实例围栏下验证清单及精确绑定。
File 与工作区输入引用在同一采纳事务中提交，读回使用原 File 对象和绑定，并验证全部字节、
长度和摘要。每个 Sandbox FILE_WRITE 分块在登记事务中锁定实例和已成功的原 CREATE，
重新核对原会话、实例围栏与执行期限。异步派发在记录数据面开始时再次校验这些条件。
持锁确认数据面尚未开始时，授权拒绝终结原操作。E2B 已确认成功的原写入可用持久化证据本地采纳。
仅有发送开始或传输响应的证据时，按原操作保留 UNKNOWN。自动对账扫描跳过仍处于
`DATA_PLANE_PENDING` 的受管内联写入，因为这一阶段没有可查询的原结果。
操作来源保留可恢复的原会话关联，管理响应仅展示操作主体和原因。
只有首次登记 CREATE 的调用者拥有暂存和终止权。完全相同的并发请求读取原状态，
在原执行期限内返回待定结果，超过原期限返回超时。调用中断后，既有实例到期机制负责清理。
原 File 写入结果为 UNKNOWN 时保留原义务，返回 UNKNOWN 并停止进程启动。
历史 CREATE 保留原请求摘要和已确认输出恢复资格。缺少内联清单的旧 CREATE 无法发起受管内联写入。

控制台工作区写入继续通过原 Sandbox FILE_WRITE 操作受理。Workflow 和非捕获式
FileParse SYSTEM 内联暂存仍缺各自原生执行证明。FileParse 原生捕获将输入直接交给
已授权的 Sandbox Provider，由原调用和文件操作契约约束。
