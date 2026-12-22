# 数据留存与资源清理

日期：2026-10-28

集中数据清理只处理 **DELETE**，不再注册或执行正文擦除阶段。原有 DELETE 目标之外，文件解析装配 `file-parse-flow` 以及 `file-parse-debug-staging`、`file-parse-debug-run`、`file-parse-debug-expected` 四个 APP 目标；实际目录由当前装配的 Contributor 决定，未启用外部自动化时没有 `external-auth-challenge`。状态不同的删除阶段仍归入同一资源目标，选择、Hold、任务结果使用同一资源编码。

实施结果见验证报告（历史资料已从开源副本移除），后续本地重启、正文保留、到期删除及凭据流程见仅删除真实流程验证（历史资料已从开源副本移除）；上一轮优化（历史资料已从开源副本移除）和上一轮实测（历史资料已从开源副本移除）保留当时证据，其中正文擦除已退出当前契约。

## 调度、任务与进度

原 `data-retention-cleanup` GLOBAL 定义保持每天凌晨 3:40（`0 40 3 * * *`、`Asia/Shanghai`）触发一次 PLATFORM 清理，沿用集群并发控制和 `SKIP` 错过策略。手工运行仍提交异步任务；错过后等下一次，不新增补跑或超时自动恢复。APP 任务只处理可信来源 App，PLATFORM 任务对既有资源按注册 App 和租户分页；声明为 PLATFORM 的资源按真实 Job 租户、空来源 App 各运行一个分片，不以空 App 补默认应用。

每轮以异步任务创建时间固定截止时间；单次执行达到候选或时间预算，通过已有 RESCHEDULE 延后同一任务。每个有效删除阶段最多在原 `steps_payload` 保存一个检查点，包含作用域、游标和累计计数；不新增扫描进度表。删除和检查点处于同批事务，失败回滚；核对真实任务、状态、attempt 和租约，拒绝旧 Worker。锁等待和 SQL 都计入预算。

被 Hold 或引用阻塞的候选也推进本轮游标。下一轮重新扫描已释放保留、新到期或解除引用的数据。模拟运行保存正常任务状态与结果，但不写扫描检查点、不改变候选。候选数是阶段扫描次数，不是去重对象数。结果与检查点不再写入 `redactedCount`，仅统计删除、保留、阻塞和失败。

## 删除范围与期限

下列为工程默认策略，不代表法律要求。按已保存截止日处理的资源不额外叠加年龄；监管资源没有明确截止日时继续保留。`-platform` 变体是独立资源目标，保护明确的 PLATFORM 历史。

| 资源目标 | 删除或回收条件 | 保护边界 |
|---|---|---|
| `auth-refresh-token` | 到期或撤销的 Token 历史，30 天 | 有效 Token 不进入清理 |
| `auth-refresh-session` | 无剩余 Token 的关闭会话，90 天 | Token 与引用仍存在时保留 |
| `async-job`、`async-job-platform` | 成功/取消 90 天；失败/超时 365 天 | 排除当前和非终态任务；Hold 与业务引用 Guard 保护整个记录和正文；所属事务/锁内复核，不再先擦正文 |
| `scheduled-task-trigger` | 成功/跳过 90 天；失败 365 天 | 任务和所有者引用保护，APP/PLATFORM 均覆盖 |
| `messaging-outbox`、`messaging-outbox-platform` | 已发送 30 天；失败 180 天 | 待发送过程保留 |
| `messaging-consume`、`messaging-consume-platform` | 已成功 30 天；失败 180 天 | 非终态消费保留 |
| `audit-log`、`audit-log-platform` | 按记录已保存的 `retention_until` | 继续按原类别、作用域和 Hold 保护；数据库拒绝任何 UPDATE，包括原来的到期正文擦除 |
| `notification` | 普通终态记录 180 天；安全记录 730 天；监管按显式截止日 | 投递状态和时间重新校验；普通正文在整条删除前保持，不再按 30 天独立清空 |
| `file-parse-flow` | 按实际请求/Run owner 的到期条件回收已终态持久图，不额外叠加年龄 | 当前执行、候选/证明引用、pin、Hold、未确认原生效果阻止清理；同一资源锁与当前 cleanup Job 下复核，先清图再释放所属产物 |
| `file-parse-request` | 删除终态请求的专用派生文件，使用受理时固定 Profile 的 `intermediateDays` | 不清候选、审核与阶段输出正文；保留原始和共享文件、活跃与待审核请求 |
| `contract-template-preview-file` | 临时预览文件，1 天 | 通过文件模块处理，安装请求/证明仍保护关联任务 |
| `file-internal-upload` | 逻辑阶段清理到期的 PENDING_UPLOAD/BLOCKED 内部预留；物理阶段 `file-object-deletion` 清理显式委托给 File 的已提交 DELETED 墓碑 | 两阶段共用原 File Hold 目标；逻辑阶段检查 App/租户、独占绑定与业务守卫；物理阶段精确匹配可信最后删除 App、无任何活动绑定、当前 Hold 与同作用域锁，事务外幂等删除后记录实际 cleanup Job |
| `bi-dashboard-export` | 临时导出文件，1 小时 | App/租户、绑定、Hold 与共享引用检查 |
| `external-auth-challenge` | 已终态历史 180 天；只在外部自动化启用时注册 | 到期和秘密销毁继续由原生异步对账处理，不属于此删除阶段 |
| `data-exchange-job` | 终态任务及所属导入导出资源，365 天 | 通过所属服务处理文件和引用 |
| `report-runtime` | 从完成时间计算 2555 天，回收执行和结果 | 业务/导出引用保护，文件走文件模块，共享绑定保留 |
| `credential-secret-material` | 销毁已到期的租户凭据秘密、OAuth 临时秘密和历史密文 | 按 App/租户核对原期限、状态和关联；不支持 Hold |
| `credential-app-secret-material`、`credential-platform-secret-material` | 销毁已到期的 App 共享和 GLOBAL 长期密文 | 仅 PLATFORM 执行，精确 owner；保留版本和动作，不支持 Hold |
| `sandbox-instance` | 已终结且满足回收条件的历史，30 天 | 未决操作、UNKNOWN、未接收回执、可用快照、文件工作区和远端引用继续阻塞 |

内部上传 grant 清理目标随 grant 表取消；远程上传预留改为普通文件资产和绑定，由所属解析阶段取消，`file-internal-upload` 清理到期未完成或取消后残留的对象。

删除文件后的引用解除属于文件回收的一致性处理，不是正文擦除。数据库事务回滚不等价于远端对象恢复；沙盒保护性跳过仍需所属能力解决未决状态。

以下纯擦除资源退出目录：`verification`、`ai-invocation`、`ocr-recognition`、`agent-scope-session`、`agent-message`、`agent-tool-call`、`agent-approval`。它们不会自动变成整条删除。异步任务正文、审计正文、通知普通/安全正文、文件解析候选/审核/阶段输出的擦除阶段也全部取消；旧阶段编码和退出资源不能再提交执行或新建 Hold。

## 凭据生命周期独立维护

验证码、授权 Grant、Refresh Token、外部认证挑战仍按各自业务入口即时校验截止日、使用/撤销状态和会话。正常消费、撤销、投递结束、来源失效和授权失效时的秘密销毁、派生状态失效处理继续由所属模块负责；不因集中清理取消擦除而放宽读取或认证。

对无人再访问的到期验证码和通知秘密副本，新增独立 GLOBAL/PLATFORM 计划 `credential-secret-maintenance`，每天 3:40、Shanghai、SKIP，执行异步任务 `credential_secret_maintenance`。它不出现在清理目标目录，不受清理资源 Hold 延长凭据有效期。每次各处理最多 200 条验证与通知候选，满批使用已有 RESCHEDULE 续跑同一任务；已销毁秘密不再进入候选，重试幂等，不另建进度表。

维护入口不接受客户端 App/租户覆盖，作用域只从候选持久化记录恢复；缺少或无效作用域拒绝处理，不补默认 App。Owner 在事务内重新核对截止日和状态，通知通过请求锁、投递 CAS 防止迟到回执复活秘密；保留原有过程行、状态与来源事实。普通通知正文不进入秘密销毁候选。外部挑战继续使用既有 reconciliation，Refresh Token 的过期、轮换、撤销路径保持原契约。

## Hold 与配置

有效删除资源仍支持精确 App/租户中的单资源或整个目标 Hold；多个独立 Hold 必须各自释放。创建与删除继续通过资源作用域锁互斥，删除前重查 Hold 与引用 Guard。

当前数据库不保留物理外键。清理不能依赖数据库拒绝悬空引用、自动级联删除或置空：资源所属模块在既有事务和锁协议内显式清理子记录或解除允许解除的引用；跨模块通过端口协调，不由通用清理器直接写其他模块聚合。引用仍需保留时继续阻塞整条删除，不删除发布证明或业务引用来放行清理，也不新增通用触发器模拟外键。既有删除期限、独立历史生命周期和普通正文保留规则保持。设计及本轮实际证据见[当前初始化与逻辑引用边界](../../scope/database-initialization.md)与验证报告（历史资料已从开源副本移除）。

退出目录的资源不再接受新 Hold，但既有 Hold 的创建人、时间、理由与释放事实保持原样，仍可查询并由授权用户释放。本轮不通过迁移伪造释放人，也不删除历史保护记录。

运行配置继续仅保留预算和分页：

```yaml
saasforge:
  data-retention:
    batch-size: 500
    tenant-page-size: 100
    max-rows-per-run: 100000
    max-runtime: PT20M
```

文件解析仅保留有效的 `intermediateDays`。`candidatePayloadDaysAfterTerminal`、`saasforge.file-parsing.candidate-retention` 及对应环境变量和编辑项取消。只支持当前完整格式：持久化读取及可移植导入拒绝退休字段，发布与导出精确校验完整 canonical 摘要，不剥离字段兼容旧快照。正常版本与审计事实继续保留；旧开发数据不自动改写或删除。详见[文件解析契约](../file-parsing/implementation-contract.md)。

当前初始化基线直接创建退出内置服务后的零外键结构，审计不可变保护、索引及清理目标约束由结构基线声明，不执行历史修补或先建后删步骤。现行迁移集合、校验值及旧库边界见[数据库初始化](../../scope/database-initialization.md)；本地空库重建、启动及删除/Hold 验证的历史范围见重建与验证记录（历史资料已从开源副本移除）。正常服务重启不覆盖已保存的清理计划、频率和其他参数；空库重建不恢复已清空的旧计划。历史含退出目标的显式任务选择会拒绝执行，不隐式改成删除其他资源。

## 目录外的普通正文

IM event 以及 Agent State/workspace/输出正文不因 TTL 到期或来源失效而自动清空，也不自动加入删除目录。到期读取拒绝、来源撤权、session fence、租约和用户主动删除继续生效；普通正文保留不能越过期限或授权。验证码、Token 和通知秘密仍按原生生命周期失效与销毁。

知识与长期记忆的正文和生命周期由外部服务负责；SaaSForge 仅保存实际使用的上下文和来源证据，现行保存、撤权和复核边界见[外部服务契约](../agent/external-services-contract.md)。


## Golden 调试产物和原来源依赖

三个 debug 目标复用现有 retention coordinator/AsyncJob，不新增清理调度器。Run 在受理时冻结服务端 30 天期限，从真实完成时刻计算到期；未到期、活动 Job、UNKNOWN OCR/在途 AI、活动复用者、来源/输出 Hold 均阻止释放。清理只释放所选 owner 及其真实依赖，不扩张成共享 Source/Case 的整个历史连通分量。源 request 有活动 pin 时保守保留整个技术闭包，读取授权仍须单独校验。

`file-parse-debug-expected` 仅回收已归档/废弃且没有活动 Run/pin/Hold 的 Golden expected File；保留 Case、不可变 revision 和 action 历史。`file-parse-debug-run` 核对完整已发表 OUTPUT/DIFF/technical File 账本、摘要与预算，解除独立 pin 并记录真实 cleanup job，保留 Run 技术身份，不删除正式候选、审核或采纳。已发表文件进入 OWNED_RECONCILING，由锁外对象清理完成回收。

`file-parse-debug-staging` 保存上传意图，固定最长 15 分钟、清理宽限 60 秒。RECONCILING 墓碑在每次 claim 后至少一小时才能再次进入候选，重复删除任意迟到写入；本地超时不能证明远端写入已终止。此墓碑不会永久绑住已终态 Run，但每次删除仍检查 Hold。SOURCE → Case → Run → Job → File → staging 的锁序和事务内复核保护并发创建引用/清理，远程 I/O 不持有这些锁。

`file_parse_failed_diagnostic_evidence` 随原 request 的技术保留显式清理关联及诊断元数据，历史 RAW 与本次诊断 receipt 分别验证；File 的业务守卫、Hold、共享引用和 debug pin 继续生效。详见[Golden 契约](../file-parsing/golden-debug.md)。

内部批量删除先锁定全部文件/绑定并验证全部 mutation guard，再同事务保存解绑动作、DELETED 墓碑及 `object_deletion_source_app_id`，将物理清理显式委托给 File。该 App 只能来自可信执行上下文的最后删除 App，扫描、复核和完成回执都精确限定该 App 与租户；其他历史绑定 App 不得接管。此字段为空表示保留调用方自身的清理协议，不表示默认 App。Golden 的 `discardOwnUpload` 不委托通用清理，其 RECONCILING/OWNED_RECONCILING 仍由原 reconciler 在每次重试检查完整 owner、Hold 与迟到写入边界。

`file-object-deletion` 是 `file-internal-upload` 公共资源下的第二个内部阶段，由现有 retention 调度恢复，无专用定时器或内存回调依赖。每次实际物理清理通过 retention 端口复用原 File Hold 命名空间、真实 File ID 和同 App/租户资源锁。协调器调用复用已有锁事务，直接调用取得同一把锁；NOT_SUPPORTED 暂停该事务执行远程 IO，暂停的事务仍保留锁，串行化 Hold 创建。终态/委托复核和成功回执分别使用独立事务，对象 IO 不参与逻辑删除业务事务，外层回滚或提交失败不会丢失对象。墓碑与历史 file_binding 不被普通 retention 删除，租户删除守卫仍检查这些行；物理失败保留相同意图。对象可能已删除但完成标记提交失败，此时重试同一 objectKey（原生存储 delete 必须幂等）；这一窗口不恢复可读资产。已提交 DELETED 资产不能重新绑定。物理成功只填写技术完成字段，不覆盖原上传/解绑主体；原 SYS_USER/SYSTEM 及执行来源仍保留。

File 的受控存储凭据准入从协调器继承本批真实 Job 行锁和当前 App 的资源锁。协调器核对持久化 Job 的 scope、attempt、启动时间和截止时间，并记录锁定行的版本。物理清理守卫在持锁下重查当前 Hold。原对象来自另一 App 时，守卫通过既有非阻塞锁复核原 App 的 Hold，原 App 锁竞争或有效 Hold 会让待删记录留待下一轮。凭证只覆盖本批获准的精确资源及同步删除回调，受批次预算和 Job 截止时间约束。凭据准入和实际调用前复核同一凭证，避免重取暂停事务持有的锁。启用对象存储接线仍按[文件存储义务契约](../file/storage-write-obligation.md)执行。

`file-internal-upload` 的逻辑阶段仍仅选择过期 PENDING_UPLOAD/BLOCKED、同 App/租户且独占绑定的上传，先在原锁和守卫事务中提交 DELETED、显式 File 清理委托与 SYSTEM 解绑；不在该事务内删除对象。后续 `file-object-deletion` 执行上述持久清理协议。公共选择和 Hold 使用一个 File 资源目标，内部检查点保留两个阶段；逻辑删除与物理完成计数不能相加解释为独立业务文件数。当前默认完整应用装配有 28 个公共资源目标、42 个内部 policy/stage，具体目标仍以实际启用的适配器和运行目录为准，不能用公共目标数加一推算内部阶段总数。

Tool Flow 清理复用既有 coordinator/AsyncJob 和 Hold 的同一资源锁，每批最多10个实际 Flow。它只删除所属模块的图技术事实，按逻辑依赖顺序解除引用，不依赖物理外键或级联；独立原生来源、共享 File 和仍被引用的证明继续保留。清理范围与完整验证见[Stage Tool Flow 契约](../file-parsing/stage-tool-flow.md)。
