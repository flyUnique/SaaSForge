# 数据交换内容、候选与审核契约

日期：2026-11-05

## 外部数据库支持

Exchange 通过共用 JDBC 连接、凭据、版本绑定、SQL 校验、推断及流式读取流程接入三种外部数据库。SaaSForge 自身持久化仍使用 PostgreSQL。

| 类型 | 协议与默认端口 | TLS 模式 | 租户隔离 |
| --- | --- | --- | --- |
| `POSTGRESQL` | PostgreSQL JDBC，5432 | DISABLE / ALLOW / PREFER / REQUIRE / VERIFY_CA / VERIFY_FULL | 保留现有 SQL_GUARD、DATABASE_POLICY、TENANT_DEDICATED 契约 |
| `MYSQL` | MySQL 8.0+ JDBC，3306 | DISABLE / REQUIRE / VERIFY_CA / VERIFY_FULL | SQL_GUARD |
| `CLICKHOUSE` | ClickHouse JDBC V2 HTTP(S)，8123 / 8443 | DISABLE / VERIFY_FULL | SQL_GUARD |

三种外部数据库的新版本均使用 `MANAGED` 关联同归属的用户名密码凭据，支持测试连接、输出结构推断、查询预览、流式导出、精确配置修订和安装准备连接。`current` 引用只复用应用主 PostgreSQL 的连接配置。新修订保存引用、资源限额和目标摘要，连接时读取应用主库账号和密码。密码轮换可继续使用原修订，连接地址或用户身份变更需重新验证并建立修订。配置修订的 URL scheme 必须匹配版本中的不可变类型，类型不匹配会在连接前拒绝。配置方式和 Secret 边界见[环境配置](../../scope/environment-variables.md#exchange-外部数据库配置)。

Query SQL 使用目标数据库语法，不自动翻译。只接受能由 AST 守卫完整验证的 SELECT 子集，不包含语句分隔分号；表和视图显式写成 `schema.table`（PostgreSQL）或 `database.table`（MySQL、ClickHouse），并纳入资源白名单。MySQL、ClickHouse 的部门条件使用 `org_id IN (:__orgIds)`；可信部门和岗位集合展开为绑定参数，空集合不匹配记录。租户、App、操作主体和数据范围继续来自可信执行上下文。重复关系、子查询和 UNION 分支分别检查守卫，不允许以外层条件替代内层约束。

MySQL 多语句、可执行注释、变量、OUTFILE/DUMPFILE、`||` 歧义及危险函数被拒绝；ClickHouse 的 SETTINGS、FORMAT、网络表函数等不可绕过资源策略。函数需显式授权，ClickHouse 函数保留大小写。新类型不支持 DATABASE_POLICY 或 TENANT_DEDICATED，不能用它们代替 SQL 守卫。

数值读取保留 BigInteger/BigDecimal，UInt64 不经过有符号 long 或浮点数；HTTP 预览以十进制字符串返回这些精确数值，空值保留 null。数组、Map、Tuple 等复杂输出类型在推断或执行时明确拒绝。后台连接池、源策略和 Query 超时取更小值，固定修订中的较小上限不会因后续放宽环境配置而丢失。实际数据库与浏览器验证范围见多数据库验收记录（历史资料已从开源副本移除）。

流式执行异常时，在归还连接前尝试回滚，保留原始错误分类。MySQL 执行超时（包括服务器错误码 3024）时，连接池淘汰该连接，避免把未读游标数据交给下一次查询。当前查询不自动重放。普通 SQL 错误仍由连接池按原规则判断。

MySQL、ClickHouse 的锁等待配置以秒生效：资源策略和环境上限必须至少 1000ms，剩余毫秒向下取整；小于一秒明确拒绝，不能映射为 ClickHouse 的“无限等待”零值。ClickHouse 每条语句强制 `timeout_overflow_mode=throw`、`timeout_before_checking_execution_speed=0`，避免用户配置的 `break` 返回部分数据被当作成功。[官方执行超时语义](https://clickhouse.com/docs/reference/settings/session-settings/max-execution#max_execution_time)及[锁等待语义](https://clickhouse.com/docs/reference/settings/session-settings/other#lock_acquire_timeout)仍适用：服务器在执行检查点检测超时，不是所有阶段都提供毫秒级硬截止；连接与 socket 预算提供额外客户端边界。发生超时整体读取失败，导出不得以已读取的部分行宣布完成。

## 归属与完整内容

数据源、Query、导入导出模板都支持显式 APP/TENANT 归属。共享资源直接使用 `APP`，资源 `PLATFORM` 已移除；不表示 GLOBAL，也不通过空 App 回退。原始操作租户、元数据归属租户与动作主体分别保留。所属查询和 IAM 权限校验使用明确 owner，不改写调用人的 SecurityContext。

`ExchangeInstallationService` 从选定 owner、资源编码和原生 versionId 读取可执行的精确历史版本。Query 和 Template 依赖保留实际版本、资源编码及归属；同 App 的 APP 依赖可供租户资源使用，租户依赖只能属于消费者的同一租户。安全撤销的版本和依赖不能导出。父资源的启停配置完整保留，但导出内容不授予目标运行权限。

`ExchangePortableContent` 保留数据源的数据库类型、隔离模式和全部资源策略；Query 的 SQL、数据作用域、安全契约、参数/输出 Schema 和行数/超时预算；Template 的方向、处理模式、Query、注册 Handler、提交/执行策略、定义、预算和工作簿逻辑引用。PLATFORM 数据查询不绑定租户安全契约；TENANT 数据查询必须提供真实契约。

源环境的连接地址、数据库、用户、TLS、凭据引用、密钥封装和含凭据的原生摘要不进入 portable 数据源内容。目标环境必须通过所属配置能力完成绑定和验证。

## 安装候选和独立审核

三类原生版本统一使用 `draft(...).seal()`，封存不产生提交、审核或执行事实。封存保留实际创建人与最后编辑人及完整内容。普通作者编辑、提交和审批入口拒绝 SEALED；普通历史查询排除 SEALED，安装准备通过独立 Repository 精确访问。

`ExchangeCandidateRef` 复用统一 `NativeInstallationReference`，显式带安装 ID、计划版本、完整材料摘要，另带资源 owner、类型、父 ID、版本 ID、操作租户和 step。数据库封存和审核查询都核对这些字段。其他 App、租户、计划或材料不能读取或消费候选。

`exchange_installation_candidate` 是不可变技术准备事实，记录真实 SYS_USER 封存动作、原生内容摘要和完整目标绑定摘要。原生版本继续保存在所属历史表，准备过程不写当前发布指针或作者草稿。`exchange_installation_candidate_review` 保存不可变提交事实及一次真实审核决定；快照必须与结构化字段、封存和原生参与人一致。

完整 `ExchangeCandidateBindings` 由所属模块计算摘要并以不可变 JSON 保存，包含原生 owner/version/内容、目标配置修订及配置身份/快照摘要、独立的入包依赖候选身份、启停意图、工作簿 code/checksum/size/type 和 Handler 部署契约摘要。数据源目标凭据在新原生版本 AAD 下重新加密，源凭据不进入传输内容。

`ExchangeInstallationValidationService` 在事务外完成真实目标连接、SQL 安全与输出 Schema 推断、工作簿实际字节与目标盖戳、Handler 代码/契约版本/提交模式检查。原始调用上下文必须通过统一 IAM 重新授权；已发布目标仍检查启停、执行资格、当前授权和配置撤销。准备连接支持明确授权的封存及可执行精确目标，运行时连接的准入规则不变。

校验成功后以短事务锁定并重新核对候选，保存 `exchange_installation_validation` 不可变动作事实，包括实际 SYS_USER、完整候选摘要和最长 600 秒有效期。签发和有效期判断统一使用所属 Repository 提供的数据库时间，避免应用与数据库时钟的微小差异拒绝合法证据；提交、审核等动作时间仍使用注入的 Clock。审核入口及数据库都要求当前有效证据；无证据、过期或不匹配的证据不能提交或批准。验证失败后仍可驳回已提交候选。重跑校验增加事实，不改写旧证据，也不改写封存或审核对象。历史候选不会生成兼容证据，必须实际重验。

`ExchangeInstallationPreparationService` 使用原始调用人和显式目标 owner，精确保存所属准备输入。新父资源保持禁用，已有父指针、启停和作者版本不因准备而变化；重试必须匹配不可变输入才能复用同一封存版本。数据源的目标配置单独授权、重新捕获并绑定新版本身份；源凭据不进入输入或发布包。不同元数据项拥有各自的材料摘要，依赖只共享安装、计划版本和操作租户，提供者的完整原生引用及其独立材料摘要分别核对，不要求与消费者材料相同。

模板准备先由原生服务校验原始调用人的业务权限，再按可信 App/物理租户与精确绑定打开目标工作簿，校验实际长度、SHA-256、MIME 及归属，读取上限为 16 MiB，关闭流后再封存；STRICT_TEMPLATE 在目标分配的原生版本身份下重新盖戳。归档前的 `exchange_installation_file_reservation` 是独立的、最长 600 秒技术文件预留，记录真实 SYS_USER 请求人和完整候选引用，不进入作者历史或运行选版。预留只允许同 App、精确文件租户及角色的内部归档，不能覆盖已封存或已发布版本。正式发布只锁定 File 模块的实际资产及活动绑定并核对冻结描述，不在数据库事务中下载或重盖戳。

`ExchangeInstallationApprovalService.submitCandidate` 使用当前可信操作主体提交。`recordCandidateDecision` 从统一 IAM authority 重新检查目标归属权限；普通审核者不能是创建人、最后编辑人或提交人。受控超管例外必须由当前真实超管明确选择并填写理由，保留实际动作人；旧会话的超管角色不能替代当前 IAM 事实。数据库同时检查特权审核者的实际角色。

审核对象摘要覆盖完整候选身份、计划、材料、原生内容、绑定和创建/编辑事实。重建候选、换计划、改材料、重新盖戳或改目标依赖/文件/配置绑定时，旧审核不能对应新对象。驳回和未审核不能产生原生发布事实。审核只记录决定，不改变原生发布状态或运行指针。

## 接入与验证范围

`ExchangeInstallationFinalizer` 在短数据库事务中发布审核过的同一原生版本，不复制或重新编号。它重新校验调用人的维护及审批权限，按数据源、配置、Query、模板顺序锁定目标事实，再核对完整父状态与作者开放版本基线。CURRENT 显式替换当前指针并采用封存的启停意图，PINNED 保留当前指针和启停状态。CODE 归属不能被 ONLINE 内容接管。Query 的原生配置绑定必须在同一事务中写入；`exchange_installation_publication` 保存实际发布人、完整候选身份及前后状态，不可改写。相同请求重试仍重新检查目标权限、文件、配置撤销及精确依赖，不以旧回执代替当前授权。

数据源、Query 和模板通过 `ExchangeMetadataContributor` 接入跨环境发布，使用显式 APP/TENANT 归属及统一安装协调协议。恢复计划在事务外校验真实旧版本及其配置、SQL、文件和 Handler，在短事务中保存最长 600 秒的不可变证据；恢复提交重新授权并锁定依赖、旧原生状态与当前父/作者基线，再恢复合格原生版本和原启停状态，记录独立 SYS_USER 恢复动作。旧审批主体、时间和原生版本 ID 保持真实，不以回滚人替换原审核人。类型目录、绑定及正式应用操作见[跨环境发布手册](../metadata-release/report-promotion-operations.md)，实际验证范围见验收记录（历史资料已从开源副本移除）；原生候选测试不替代完整跨环境或外部数据库联调。

精确历史正文遵循 [统一缓存规则](../metadata-change/contract.md#统一缓存接入规则)。归属权限、启停、当前指针、原生生命周期、封存、审核和配置撤销事实必须重新读取，不能以缓存的旧状态批准或发布。

## 当前发布与执行入口

数据源、Query、模板通过同一 `ExchangeMetadataContributor` 实现导出、准备、正式应用和受控恢复，使用协议版本 3。目标配置契约必须明确数据库类型；绑定的数据源类型不匹配时在原生连接检查前拒绝。Source、Query、Template 的闭包保留精确原生依赖，Query 准备读取由所属 `ExchangeInstallationQueryReadService` 承接。

已发布安装再次预检时核对原封存、真实审核、发布事实、完整绑定与原生状态，复用同一个版本。若父资源启停、配置或内容变化，必须重新准备相应安装。重复调用不产生新的封存、审核或作者版本。

CODE Query/Template 的复用必须与目标已部署内容完全一致。CODE Query 若沿用部署数据源配置，安装以真实配置快照和实际数据源版本冻结绑定；此事实记录在 `exchange_installation_reuse`，不向代码版本补造在线审批或作者配置行。目标连接、SQL/Schema、模板和依赖仍走真实验证与数据库锁。

报表执行和 BI 数据集传递明确安装 ID，读取接受请求的不可变映射与完整准备引用。原生运行时解析沿用安装中冻结的配置修订。环境绑定修订 ID 不承担安装 ID 的含义，准备中的 SEALED Query 不能进入执行路径。普通 RETIRED 版本仅按原生 `pinnedExecutionAllowed` 支持既有固定引用；安全撤销始终拒绝执行。

## 当前归属与凭据绑定

根数据源、Query、Template 使用 `metadata_scope` / `metadataScope`，资源归属仅支持 APP/TENANT，Domain 保留显式 appId，Repository 写入核对归属与调用 App。查询版本的 `dataScope` 仍支持 TENANT/PLATFORM，和资源共享范围独立。控制台显示“App 共享 / 租户私有”；交换模板的发布查询选择器核验发布版本的 TENANT 数据合同，APP 模板再要求 APP 查询资源。

`SecretContext` 的 AAD v2 同时绑定 appId、tenantId、metadataScope、dataSourceId 和 versionId，ID 按十进制字符串写入规范 UTF-8 JSON。完整 owner 不一致时，在凭据解密和连接测试前拒绝。旧 AAD 没有解密回退；切换迁移拒绝已有 Exchange 事实，不改写密文、摘要或历史。版本正文缓存仍是精确版本内容（codec 2）；HTTP 根视图及执行身份变化不重写原生 portable/nativeState 正文格式。

当前 HTTP 查询选择器使用 `metadataScope`，旧根 scope 明确拒绝。详见统一报告（历史资料已从开源副本移除）。


## 已发布查询选择摘要

控制台查询选择器使用 `GET /api/v1/data-exchange/query-versions/{versionId}/selection`，保持 SYS_USER/Bearer 和 `data-exchange:query:read` 权限。响应仅包含字符串 `queryId`、`versionId`、`metadataScope` 与 `dataScope`，不包含 SQL、连接配置或凭据。它使用完整 App/tenant 读取可见版本、同 App 私有或已授予 grant 的 APP 查询，核验当前发布、TENANT 数据合同、精确数据源快照及当前 grant；撤销或不可见返回 404。

元数据选择与数据执行权限分别校验。摘要不要求实际查询的数据权限，也不因数据源后续版本发布而丢弃仍允许固定执行的批准快照；实际执行继续使用原有数据范围、SQL 安全和再次授权。前端按选项排除已不可用资源，保留其余合法选项。管理版本正文端点的现有权限没有放宽。

导入源文件上传与角色替换由 DataExchangeImportApplicationService 校验当前业务导入权限、任务归属、WAITING_INPUT 和 waiting for import source 阶段；进入校验或等待确认后，导入入口拒绝替换。文件输入仍通过原有 async_job + IMPORT_SOURCE 绑定持久化，未迁入通用任务 payload。
