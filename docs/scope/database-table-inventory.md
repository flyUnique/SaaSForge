# 能力平台数据表用途目录

更新于 2026-12-12

[结构基线](../../backend/saasforge-app/src/main/resources/db/migration/V20261117102500__initialize_platform.sql)定义 **395 张平台表、1 个视图和零物理外键**。独立的[平台种子](../../backend/saasforge-app/src/main/resources/db/migration/V20261117102501__seed_platform.sql)建立 389 行最小目录（368 项权限、10 条菜单），并登记 20 条空库就绪记录。

知识库、长期记忆和评测由外部服务提供，不在本地建立对应业务表或替代表，见[接入契约](../foundation/agent/external-services-contract.md)。

本目录是当前源码导航，不是运行环境验收。初始化、权限及审计来源和旧库校验值边界见[数据库初始化](./database-initialization.md)，实际执行证据见验证记录索引（历史资料已从开源副本移除）。

下表可以按表名在结构基线及追加迁移中检索定义；基线与追加迁移遵守同一外键扫描规则，基线另受校验值门禁保护。

## 如何阅读

- 使用表名在 Flyway 迁移中定位定义；“代码依据”定位所属 Entity、Mapper、Repository、应用服务或数据库维护机制。作用域和主体字段以结构及所属契约为准。
- 完整迁移后的 407 张平台表中，388 张列在下方的模块表格，另 19 张按调试、诊断和回调流程在文末单列。模块表数已包含这些表。
- “职责”是阅读分类：配置、版本内容、运行聚合、技术过程、关联、动作历史、日志、授权凭据、协调状态；不替代正式审计类型登记。全部跨表关联均为逻辑引用，不表示存在物理外键；存在性、状态、作用域、授权和删除规则由所属应用服务及其事务/锁协议维护。
- `app_id` / `source_app_id` 与 `tenant_id` 必须沿可信上下文贯穿查询和执行。字段可空要由该表的 APP/GLOBAL/PLATFORM、App 共享或平台目录契约解释，不表示可默认补 App。
- 子表可能通过父表继承作用域，例如刷新 Token 和 Exchange 原生版本；没有直接 App/Tenant 列不表示可以绕过父表授权。行级维护主体、动作主体和执行来源见[主体字段索引](#主体字段索引)。
- 数据库触发器维护的结构与 Java 直接读写路径分别说明，见[现行接入边界](#现行接入边界)。

## 模块总览

| 能力分组 | 表数 | 主要职责 |
|---|---:|---|
| [IAM：用户、租户、应用与权限](#tables-iam) | 27 | 平台身份、App 注册、租户开通、RBAC、组织及 API Key。用户身份、租户成员关系和租户内授权分别存储。 |
| [认证会话](#tables-auth) | 3 | 刷新会话持有身份、App/Tenant 与撤销状态，刷新 Token 持有轮换和重放检测事实；密码属于 sys_user。 |
| [验证码与验证授权](#tables-verification) | 2 | 挑战与短期验证授权单独保存；尝试状态由挑战过程维护，当前不追加中央安全摘要，不保存验证码原文。 |
| [文件资产与业务绑定](#tables-file) | 7 | file_asset 保存存储资产与上传预留，file_binding 表达 App/业务归属、用途角色及绑定生命周期。 |
| [文件解析](#tables-file-parse) | 44 | Profile/版本定义解析契约；批次与输入组织提交；Request、阶段、检查点和制品负责执行；候选、问题和 Review 负责审核与业务采纳；独立单工具调试保存自己的技术 owner 和文件。 |
| [OCR](#tables-ocr) | 8 | OCR 识别结果单独保存，敏感正文读取校验当前授权且不追加中央摘要；文件来源仍经 File 模块校验 App/租户、绑定和资产状态。 |
| [文档模板与生成](#tables-document) | 7 | 模板根、映射、内容修订与发布动作分开；安装候选和校验/切换记录服务跨环境接入。 |
| [合同](#tables-contract) | 15 | 合同模板、可选签约主体/签署人/印章、签约政策与合同实例分开；安装预览保存目标环境验证事实。 |
| [电子签署](#tables-esign) | 11 | 签署流程、参与人、签署位置和 Provider 绑定/回调事实；业务合同状态由所属应用服务推进。 |
| [支付](#tables-payment) | 9 | 支付单、每次渠道尝试与回调收件事实；不承载调用方的应收、订单或付款后的业务主数据。 |
| [待办](#tables-todo) | 1 | 保存待办实例；规则由 TodoRuleProvider 注册，采用统一注册表执行。 |
| [工作流](#tables-workflow) | 15 | 模板与实例、节点/尝试/Token、分支汇合、审批与信号各自保存运行事实；业务表单主数据由独立业务模块持有。 |
| [异步任务](#tables-async) | 1 | 通用任务生命周期、重试、进度、步骤和发起主体；Worker 通过所属业务应用服务推进业务状态。 |
| [统一 MQ 与 Outbox](#tables-messaging) | 12 | Outbox 记录待投递事件，消费日志记录受理/去重/处理结果；Broker 投递与下游业务成功是不同事实。 |
| [通知与站内信](#tables-notification) | 22 | 通知模板、渠道账户、事件规则、请求、投递及站内信；规则启停校验真实已发布修订，模板原生安装与恢复使用统一原生账本；当前不追加中央摘要。 |
| [定时任务](#tables-scheduled) | 3 | 任务定义、调度与每次触发；元数据作用域和实际执行作用域分别声明。 |
| [审计](#tables-audit) | 1 | 独立中央日志机制与既有历史查询/留存，当前没有业务生产方；行级主体和原生恢复/运行事实独立保留。 |
| [数据留存](#tables-retention) | 1 | 按资源/范围登记保留冻结，供留存清理链路核验。 |
| [资源分享](#tables-sharing) | 1 | 通用资源分享凭据、访问限制、有效期和撤销状态，供所属模块授权读取。 |
| [缓存策略](#tables-cache) | 2 | 当前已发布策略投影与作用域变更计数；统一内容历史和待发布选择由 Metadata 管理，缓存值不在这两张表。 |
| [元数据历史、发布、安装与灰度](#tables-metadata) | 35 | 统一内容修订和发布 head/action；跨环境冻结包、目标绑定、候选材料、预检/准备；正式 APPLY/REVERT 回执、准备资源闭包及统一版本路由；报表选版、固定受理与重试由同一 RouteService 管理。 |
| [数据交换](#tables-exchange) | 20 | 数据源、Query、导入导出模板的原生根/版本；目标环境连接绑定与安装候选、审核、验证、发布和恢复各自持有事实。 |
| [BI 数据集、语义、图表与看板](#tables-bi) | 22 | 数据集固定 Query 版本；维度负责分组/筛选、指标负责聚合；图表/看板保存展示配置。原生封存候选与正式发布/撤回动作分开。 |
| [报表](#tables-report) | 12 | 定义/原生版本与依赖、编译执行、固定结果快照、导出和调度；跨环境发布与固定依赖选择单独登记。 |
| [台账快照与溯源](#tables-ledger) | 2 | 固定查询快照与派生阅读视图；框架通过注册数据源读取业务数据，快照不替代业务主表。 |
| [模型调用与 Prompt](#tables-ai) | 8 | 全局和 App 模型配置及修订、用例与 Prompt 配置、调用主记录、每次尝试及调试快照。敏感读取校验当前授权。Prompt 安装撤回保留合格选择证据。 |
| [Agent、Skill、Capability 与运行](#tables-agent) | 41 | 定义/草稿/发布内容及组合关系；Thread/Message/Run/Step/Tool/审批/结果/用量；MCP、数据范围会话与安装选择。 |
| [IM 渠道与会话](#tables-im) | 29 | 渠道、身份/会话绑定、入站事件/收件、标准消息、Agent 派发、对外投递、交互卡和反馈、附件及临时流状态。 |
| [Sandbox](#tables-sandbox) | 16 | 模板/Profile/Provider Route 与实例分开；操作、进程、回调事件、端口、快照、工作区制品和用量分别记录。 |
| [受控函数路由](#tables-managed-function) | 4 | 逻辑函数路由、整组实际执行目标和受围栏原生调用过程；普通异步结果继续使用 AsyncJob。 |
| [外部站点账户与认证](#tables-external-automation) | 2 | App/租户内外部账户的凭据引用与认证挑战，供受控自动化端口使用。 |
| [通用用量](#tables-usage) | 2 | 统一计量请求与类型化指标；来源和请求主体分开保存，留存与父资源协调。 |
| [通用凭据与 OAuth2](#tables-credential) | 15 | 类型化材料、用途绑定、使用准入、OAuth 原生过程与受控导入；基础设施密钥退役独立为 PLATFORM 协调。 |
| [通用 HTTP 服务商与调用](#tables-http) | 4 | Endpoint Profile、服务商注册修订、用途绑定和独立发包记录。 |
| [入站 MCP Server](#tables-mcp) | 3 | 受租户限制的 Server、工具清单及维护动作。 |
| **合计** | **407** | 完整迁移后的持久化平台表，不含视图和 Flyway 自管理表。 |

## 关键数据链路

身份链路以 `sys_app`、`sys_tenant`、`sys_tenant_app` 注册与开通为入口；`sys_user` 是统一身份，`sys_user_tenant` 是租户成员关系，角色、权限、组织和数据范围决定当前访问档案，`auth_refresh_session` / `auth_refresh_token` 保存登录会话及轮换事实。

元数据链路区分“正文”和“当前生效选择”：原生版本或 `metadata_resource_revision` 保存内容，原生发布表或 `metadata_publication_head` / `metadata_publication_action` 保存选择和动作。跨环境的 Bundle/Artifact 是冻结源材料，Installation/Step/Material/Seal 是目标准备；`READY`、步骤成功和封存不等于正式生效，正式 APPLY/REVERT 由 `metadata_release_application` / `metadata_release_application_item` 和各原生发布事实证明。

运行链路区分“请求、执行、结果、业务采纳”：File 保存资产和业务绑定，File Parse 保存输入、阶段和候选，Review 记录采纳动作；Workflow、AsyncJob 和 MQ 记录编排与执行，业务主数据仍由所属业务模块维护。Agent/AI/IM 的受权上下文、临时流、调用成功和最终接受答案也分别保存，不能互相替代。

## 逐表用途

<a id="tables-iam"></a>

### 1. IAM：用户、租户、应用与权限（27 张）

平台身份、App 注册、租户开通、RBAC、组织及 API Key。用户身份、租户成员关系和租户内授权分别存储。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `sys_api_key` | 保存绑定 App、租户和后台用户的 API Key 哈希、展示片段、限制、过期/撤销及使用和风险信息，用于受控自动化认证。 | **授权凭据。**权限上限由 sys_api_key_permission 限定，同时复验用户权限与端点 API Key 准入；不保存可再次读取的原始 Key。 | `tenant_id`、`app_id` | [IamApiKeyEntity](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/apikey/IamApiKeyEntity.java#L11) |
| `sys_api_key_permission` | 保存一把 API Key 获准使用的权限码集合与授权人，API Key 认证据此收窄其可调用能力。 | **关联。**引用 sys_api_key；有效权限还受所属用户当前 RBAC、App/租户和 sys_permission.api_key_enabled 限制。 | `tenant_id` | [IamApiKeyPermissionEntity](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/apikey/IamApiKeyPermissionEntity.java#L10) |
| `sys_app` | 保存注册 App 的编码、名称、类型、状态与公开配置，提供共享元数据命名空间和可信 AppContext。 | **配置。**App Client 与 Tenant App 都引用此目录；不是第三方服务商应用 ID，也不能用某条 App 记录补齐缺失上下文。 | 平台 App 注册目录。 | [IamAppEntity](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/app/IamAppEntity.java#L11)；[IamAppClientMapper](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/app/IamAppClientMapper.java#L27) |
| `sys_app_client` | 保存注册登录入口的 clientCode、入口类型、允许来源和配置；bootstrap、登录、刷新通过它解析并校验实际 App。 | **配置。**每个客户端属于 sys_app；客户端编码是入口标识，凭证和持续会话分别在认证流程与 auth_refresh_session 中处理。 | `app_id` | [IamAppClientEntity](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/app/IamAppClientEntity.java#L9)；[IamAppClientMapper](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/app/IamAppClientMapper.java#L26) |
| `sys_data_scope` | 保存资源的数据范围规则、scopeType 以及可选绑定类型/对象标识，供角色形成 SecurityDataScope。 | **配置。**角色通过 sys_role_data_scope 引用；此表定义可见数据范围，不保存具体业务记录或直接给用户授予 API 权限。 | `tenant_id` | [IamDataScopeEntity](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/scope/IamDataScopeEntity.java#L11) |
| `sys_menu` | 保存 App 内共享或租户覆盖的菜单树、路由/组件标识、权限码、顺序与展示状态，生成授权后的后台导航。 | **配置。**按 App 选择有效菜单，再结合 sys_permission 和用户权限过滤；菜单显隐不代替后端 API 授权。 | `tenant_id`（可空）、`app_id` | [IamMenuEntity](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/menu/IamMenuEntity.java#L11) |
| `sys_org_member` | 保存用户在租户组织中的成员/岗位关系、主组织标记、负责人标记及生效时段，形成登录组织上下文。 | **关联。**连接 sys_user、sys_org_unit 与可选 sys_position；不同于仅决定能否进入租户的 sys_user_tenant。 | `tenant_id` | [IamOrgMemberEntity](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/organization/IamOrgMemberEntity.java#L11)；[IamOrganizationQueryMapper](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/organization/IamOrganizationQueryMapper.java#L19) |
| `sys_org_unit` | 保存租户组织树的父级、路径、层级、负责人、排序和状态，用于组织维护与组织上下文查询。 | **配置。**sys_org_member 记录人员归属，sys_position 记录岗位；组织节点自身不是登录账号或角色。 | `tenant_id` | [IamOrgUnitEntity](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/organization/IamOrgUnitEntity.java#L11)；[IamOrganizationQueryMapper](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/organization/IamOrganizationQueryMapper.java#L23) |
| `sys_permission` | 保存权限编码、资源/动作、GLOBAL/APP/TENANT 归属、状态及 API Key 准入和风险标记，是有效权限目录。 | **配置。**sys_role_permission 按权限 ID 授权，sys_menu 引用权限码；GLOBAL 目录可共享，但不自动赋予跨 App 或租户权限。 | `tenant_id`（可空）、`app_id`（可空）、`metadata_scope` | [IamPermissionEntity](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/permission/IamPermissionEntity.java#L11)；[IamPermissionMapper](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/permission/IamPermissionMapper.java#L14) |
| `sys_position` | 保存租户岗位的编码、名称、可选所属组织和状态，为人员组织分配提供可选择的岗位目录。 | **配置。**sys_org_member 持有实际岗位分配；岗位定义与组织节点、RBAC 角色分开。 | `tenant_id` | [IamPositionEntity](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/organization/IamPositionEntity.java#L11)；[IamOrganizationQueryMapper](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/organization/IamOrganizationQueryMapper.java#L68) |
| `sys_role` | 保存租户内角色编码、名称、适用用户类型和状态，为后台 RBAC 提供可授予的角色集合。 | **配置。**角色成员通过 sys_user_role 保存，API/菜单权限与数据范围分别通过两类 role 关联表授予。 | `tenant_id` | [IamRoleEntity](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/role/IamRoleEntity.java#L11)；[IamRoleMapper](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/role/IamRoleMapper.java#L13) |
| `sys_role_data_scope` | 保存租户角色到数据范围定义的授予关系，认证时与角色权限一起汇总实际数据访问范围。 | **关联。**连接 sys_role 与 sys_data_scope；与 sys_role_permission 分别回答能执行什么动作、能访问哪些数据。 | `tenant_id` | [IamRoleDataScopeEntity](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/access/IamRoleDataScopeEntity.java#L10)；[IamRoleDataScopeMapper](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/access/IamRoleDataScopeMapper.java#L14) |
| `sys_role_data_scope_action` | 逐项记录范围授予和撤销时的租户、角色、范围、原绑定 ID、来源 App、主体和时间。 | **关联动作。**只追加差集，初始化关联实际执行记录，角色删除保留历史。 | `tenant_id`、`source_app_id` | [IamRoleDataScopeMapper](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/access/IamRoleDataScopeMapper.java) |
| `sys_role_permission` | 保存租户角色与权限目录项的授权关系，登录加载角色后据此计算当前 App 可用权限集合。 | **关联。**连接 sys_role 与 sys_permission；功能授权和数据范围授权分开，后者使用 sys_role_data_scope。 | `tenant_id` | [IamRolePermissionEntity](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/access/IamRolePermissionEntity.java#L10)；[IamRolePermissionMapper](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/access/IamRolePermissionMapper.java#L14) |
| `sys_tenant` | 保存租户编码、名称、类型、状态和隔离模式，是租户治理与可信 TenantContext 的身份目录。 | **配置。**sys_user_tenant 记录成员资格，sys_tenant_app 记录允许使用的 App；租户状态参与登录和运行授权。 | 平台租户注册目录。 | [IamTenantEntity](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/tenant/IamTenantEntity.java#L10)；[IamTenantMapper](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/tenant/IamTenantMapper.java#L15) |
| `sys_tenant_app` | 保存租户启用某个 App 的状态、配置及启用/停用时间，供登录租户选择和 App 使用资格校验。 | **关联。**连接 sys_tenant 与 sys_app；不是用户角色授权，禁用该关系会影响该租户使用对应 App。 | `tenant_id`、`app_id` | [IamTenantAppEntity](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/app/IamTenantAppEntity.java#L12)；[MybatisPlusIamAppClientRepository](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/app/MybatisPlusIamAppClientRepository.java#L45) |
| `sys_tenant_app_initialization_execution` | 保存一次租户/App 初始化的固定模板版本、触发人、幂等键、任务、状态、摘要和错误，支持开通结果查询与重试。 | **技术过程。**将模板版本应用为 sys_role、sys_data_scope 及授权关联等原生 IAM 事实；async_job 仅承担执行调度。 | `tenant_id`、`app_id` | [IamTenantAppInitializationExecutionEntity](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/initialization/IamTenantAppInitializationExecutionEntity.java#L13)；[IamTenantAppInitializationExecutionMapper](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/initialization/IamTenantAppInitializationExecutionMapper.java#L13) |
| `sys_tenant_app_initialization_publication` | 保存初始化模板版本实际发布时的完整快照、摘要、发布主体和时间，为导出、安装及历史资格验证提供不可变事实。 | **动作历史。**精确绑定 App/template/version；与版本内容、父模板激活选择分开，不凭当前状态伪造旧发布事实。 | `app_id` | [IamInitializationPublicationMapper](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/initialization/IamInitializationPublicationMapper.java#L12) |
| `sys_tenant_app_initialization_template` | 保存某 App 的租户初始化模板名称、状态、说明及当前激活版本指针，作为开通租户授权配置的入口。 | **配置。**内容版本在 sys_tenant_app_initialization_template_version；对新租户的实际应用结果在 execution 表。 | `app_id` | [IamTenantAppInitializationTemplateEntity](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/initialization/IamTenantAppInitializationTemplateEntity.java#L12)；[IamTenantAppInitializationTemplateMapper](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/initialization/IamTenantAppInitializationTemplateMapper.java#L11) |
| `sys_tenant_app_initialization_template_version` | 保存初始化模板一个版本的角色、数据范围、角色权限和角色数据范围定义，以及实际创建/发布事实。 | **版本内容。**归属模板与 App；初始化执行固定版本读取，版本内容只追加，不跟随后续模板编辑。 | `app_id` | [IamTenantAppInitializationTemplateVersionEntity](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/initialization/IamTenantAppInitializationTemplateVersionEntity.java#L11)；[IamTenantAppInitializationTemplateVersionMapper](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/initialization/IamTenantAppInitializationTemplateVersionMapper.java#L9) |
| `sys_user` | 保存平台后台账号的登录标识、可空本地密码校验值、显示名、状态、登录时间及可信创建/修改主体，是认证和账号管理的 GLOBAL 主体事实。目录账号默认没有本地密码。 | **运行聚合。**账号本身不绑定单个租户；可进入的租户由 sys_user_tenant 决定，角色由 sys_user_role 分配。 | 平台统一用户身份；成员关系另存 sys_user_tenant。 | [IamUserEntity](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/user/IamUserEntity.java#L11)；[MybatisPlusIamUserRepository](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/user/MybatisPlusIamUserRepository.java#L49) |
| `sys_user_login_identifier` | 汇总每个用户的 username、mobile、email，使用统一 identifier 主键阻止不同账号在不同登录字段间发生标识冲突。 | **协调状态。**sys_user 写入或修改登录字段后由数据库触发器同步；登录查询仍查询 sys_user，此表主要承担数据库唯一性守卫。 | 通过 user_id 归属统一用户身份。 | 结构基线中的用户登录标识同步触发器 |
| `sys_user_role` | 保存某账号在某租户拥有的角色，是人员授权、角色成员查询和撤销角色的关系事实。 | **关联。**连接 sys_user 与 sys_role；不能替代 sys_user_tenant 的有效成员资格或 sys_org_member 的组织归属。 | `tenant_id` | [IamUserRoleEntity](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/access/IamUserRoleEntity.java#L10)；[IamOrganizationQueryMapper](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/organization/IamOrganizationQueryMapper.java#L27) |
| `sys_user_tenant` | 保存账号与租户的成员关系及状态，决定账号可选择、进入和切换哪些有效租户。 | **关联。**连接 sys_user 与 sys_tenant；组织成员和角色授权在选定租户内另由 sys_org_member、sys_user_role 保存。 | `tenant_id` | [IamUserTenantEntity](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/tenant/IamUserTenantEntity.java#L10)；[IamOrganizationQueryMapper](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/adapter/persistence/mybatis/organization/IamOrganizationQueryMapper.java#L17) |
| `sys_user_external_identity` | 公司来源/企业 namespace/外部 UUID 到本地用户的全局唯一映射；维护源状态、绑定方式与认证代次。 | **可变身份聚合。**维护主体 SYS_USER 或带实际执行引用的 SYSTEM；关联 sys_user，绑定不产生租户成员或角色。 | GLOBAL；独立来源坐标 | [ExternalIdentityRepository](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/port/directory/ExternalIdentityRepository.java) |
| `iam_user_directory_sync_run` | 同步执行记录、异步任务关联、租约/围栏、尝试次数与结果计数；明确区分完整扫描、部分异常与任务失败。 | **技术过程。**请求主体和 SYSTEM 实际执行来源分开保存，终态不可变。 | `source_app_id`、操作 `tenant_id`；来源坐标 | [DirectorySyncApplicationService](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/application/directory/DirectorySyncApplicationService.java) |
| `iam_user_directory_sync_item` | 每次尝试逐项新增、更新、无变化、离职、冲突或失败事实；不存通讯录原始响应。 | **不可变动作事实。**实际 SYSTEM 执行引用、发生时间；完整继承 run 的 App/租户/来源坐标。 | `source_app_id`、`tenant_id` | [DirectorySyncItem](../../backend/saasforge-modules/iam/src/main/java/io/saasforge/iam/core/directory/DirectorySyncItem.java) |

<a id="tables-auth"></a>

### 2. 认证会话（3 张）

刷新会话持有身份、App/Tenant 与撤销状态，刷新 Token 持有轮换和重放检测事实；密码属于 sys_user。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `auth_refresh_session` | 保存绑定 App、租户、已认证主体和 clientCode 的持续会话、绝对/闲置到期与撤销状态，供刷新和已登录会话复验。 | **授权凭据。**一个会话具有 auth_refresh_token 轮换链；注销或重放风险可撤销会话及其关联 token。 | `tenant_id`、`app_id` | [AuthRefreshSessionEntity](../../backend/saasforge-modules/auth-session/src/main/java/io/saasforge/authsession/adapter/persistence/mybatis/AuthRefreshSessionEntity.java#L10)；[RefreshSessionService](../../backend/saasforge-modules/auth-session/src/main/java/io/saasforge/authsession/application/RefreshSessionService.java#L45) |
| `auth_refresh_token` | 保存刷新令牌哈希、轮换序号、使用状态、到期及替代 token 引用，识别一次性刷新和旧令牌重放。 | **授权凭据。**归属 auth_refresh_session；刷新创建新 token 并标记旧 token，而主体/App/租户等安全归属保存在会话。 | 通过 session_id 继承 auth_refresh_session 的 App/Tenant。 | [AuthRefreshTokenEntity](../../backend/saasforge-modules/auth-session/src/main/java/io/saasforge/authsession/adapter/persistence/mybatis/AuthRefreshTokenEntity.java#L10)；[RefreshSessionService](../../backend/saasforge-modules/auth-session/src/main/java/io/saasforge/authsession/application/RefreshSessionService.java#L79) |
| `auth_external_login_attempt` | 10 分钟扫码尝试，保存浏览器 challenge 摘要、已验证身份/用户/认证代次、原凭据到期和 60 秒换码摘要。 | **认证技术过程。**匿名请求引用；换码先独立消费再签发会话，失败须重启扫码。无公司 token、换码原文或 verifier。 | `source_app_id`、已注册 `client_code`；选择租户前没有 tenant | [DingtalkLoginApplicationService](../../backend/saasforge-app/src/main/java/io/saasforge/app/auth/dingtalk/DingtalkLoginApplicationService.java) |

<a id="tables-verification"></a>

### 3. 验证码与验证授权（2 张）

挑战与短期验证授权单独保存；尝试状态由挑战过程维护，当前不追加中央安全摘要，不保存验证码原文。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `verification_challenge` | 保存一次短信/邮件验证挑战的用途、主体/业务引用、地址与限流哈希、验证码校验值、有效期和发送/尝试/消费状态。 | **技术过程。**可来自 verification_grant 或已认证主体动作；尝试次数和校验状态由挑战过程维护，当前不追加中央尝试摘要；验证成功仍须显式消费。 | `tenant_id`、`source_app_id` | [VerificationChallengeEntity](../../backend/saasforge-modules/verification/src/main/java/io/saasforge/verification/adapter/persistence/mybatis/VerificationChallengeEntity.java#L10)；[VerificationChallengeMapper](../../backend/saasforge-modules/verification/src/main/java/io/saasforge/verification/adapter/persistence/mybatis/VerificationChallengeMapper.java#L20) |
| `verification_grant` | 保存限定用途、scopes、App/租户和期限的 Grant 哈希及签发/使用/撤销事实，支持 ENTRY、DIRECT 及派生 SESSION 的受控验证访问。 | **授权凭据。**SESSION 使用 parent_grant_id 指向同作用域 ENTRY；verification_challenge 可关联 Grant，但一次验证码挑战与访问授权凭据分开。 | `tenant_id`、`source_app_id` | [VerificationGrantEntity](../../backend/saasforge-modules/verification/src/main/java/io/saasforge/verification/adapter/persistence/mybatis/VerificationGrantEntity.java#L11)；[GrantApplicationService](../../backend/saasforge-modules/verification/src/main/java/io/saasforge/verification/application/GrantApplicationService.java#L97) |

<a id="tables-file"></a>

### 4. 文件资产与业务绑定（7 张）

file_asset 保存存储资产与上传预留，file_binding 表达 App/业务归属、用途角色及绑定生命周期。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `file_asset` | 保存租户文件的 fileCode、名称/类型/大小/摘要、存储提供方和 objectKey、上传方式及资产生命周期，支撑上传完成、读取和删除。 | **运行聚合。**只记录物理文件与资产状态；所属 App/业务对象通过 file_binding 确定；上传预留保存最大字节数、期限和状态，文件字节在对象存储。sensitivityLevel 与普通 visibility 为描述性元数据；OWNER_API 绑定保留给所属能力传输，通用 File 入口不暴露。 | `tenant_id` | [FileAssetEntity](../../backend/saasforge-modules/file/src/main/java/io/saasforge/file/adapter/persistence/mybatis/FileAssetEntity.java#L10)；[FileBindingMapper](../../backend/saasforge-modules/file/src/main/java/io/saasforge/file/adapter/persistence/mybatis/FileBindingMapper.java#L25) |
| `file_binding` | 保存文件资产到业务引用和用途角色的绑定、可见性、排序、来源 App，以及绑定/解绑主体和独立执行来源。 | **关联。**连接 file_asset 与 bizType/bizId/bizRole；一份资产可有多种受控绑定，解绑和物理删除分别处理，下载不能仅凭 fileCode 放行；OWNER_API 绑定只允许所属能力的受控入口传输，不执行业务文件权限策略。 | `tenant_id`、`source_app_id` | [FileBindingEntity](../../backend/saasforge-modules/file/src/main/java/io/saasforge/file/adapter/persistence/mybatis/FileBindingEntity.java#L10)；[FileBindingMapper](../../backend/saasforge-modules/file/src/main/java/io/saasforge/file/adapter/persistence/mybatis/FileBindingMapper.java#L25) |
| `file_storage_legacy_pin` | 保留原文件、确切绑定、目标、原键、实际原生路径和暂存指纹。 | **不可变技术关联。**由显式离线导入建立，动作来自采用批次。 | `tenant_id`、`source_app_id` | [StorageCredentialAdoptionFactory](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/upgrade/StorageCredentialAdoptionFactory.java) |
| `file_storage_legacy_completion` | 固定原存量绑定上已核验的 MinIO 版本、实际 SHA-256 和完成后的 File 指纹。 | **不可变完成动作。**与 File 完成同事务，记录可信 SYS_USER 或 CUSTOMER。 | `tenant_id`、`source_app_id` | [JdbcVerifiedLegacyStorageReadPins](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/storage/JdbcVerifiedLegacyStorageReadPins.java) |
| `file_storage_target_revision` | 保存精确 provider、桶、端点、SDK 区域和有界读区域。 | **不可变配置登记动作。**显式平台 SYSTEM 维护或实际 SYS_USER 维护，来源与归属分开。 | `GLOBAL` | [JdbcStorageWriteRepository](../../backend/saasforge-modules/file/src/main/java/io/saasforge/file/adapter/persistence/jdbc/JdbcStorageWriteRepository.java) |
| `file_storage_target_selection` | 追加精确当前修订、上一修订及固定凭据绑定。 | **不可变选择动作。**记录实际 SYS_USER 会话。空表表示待配置。 | `GLOBAL` | [JdbcPlatformStorageTargets](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/storage/JdbcPlatformStorageTargets.java) |
| `file_storage_write_obligation` | 保存原始对象写入身份、准入、结果、排空及孤儿清理。 | **技术过程。**保留原始目标与文件身份。 | `tenant_id`、`source_app_id` | [JdbcStorageWriteRepository](../../backend/saasforge-modules/file/src/main/java/io/saasforge/file/adapter/persistence/jdbc/JdbcStorageWriteRepository.java) |


<a id="tables-file-parse"></a>

### 5. 文件解析（44 张，含调试与失败诊断）

Profile/版本定义解析契约；批次与输入组织提交；Request、阶段、检查点和制品负责执行；候选、问题和 Review 负责审核与业务采纳。

下表列出解析流程的 28 张表。其余 16 张表见 [Golden 调试](#golden-调试持久化)（10 张）、[失败诊断](#失败诊断关联)（1 张）和[单工具调试](#单工具调试持久化)（5 张）。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `file_parse_artifact` | 登记源输入或阶段生成的文件制品、角色、File 引用、摘要、页码/尺寸、安全摘要及实际产出主体，支持预览与后续处理。 | **技术过程。**连接请求、可选 input_item/stage_receipt 与 File；产物之间的来源关系另在 artifact_relation，业务组合另在 group_item。 | `tenant_id`、`source_app_id` | [FileParseArtifactEntity](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/FileParseArtifactEntity.java#L11)；[MybatisFileParseArtifactRepository](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/MybatisFileParseArtifactRepository.java#L22) |
| `file_parse_artifact_relation` | 保存父子制品的关系类型和顺序及建立来源，表达拆页、派生或组合产物的可追溯关系图。 | **关联。**父子双方引用 file_parse_artifact 且同属请求；不保存制品字节，也不代表人工确认的业务分组。 | `tenant_id`、`source_app_id` | [FileParseArtifactRelationEntity](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/FileParseArtifactRelationEntity.java#L10)；[MybatisFileParseArtifactRelationRepository](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/MybatisFileParseArtifactRelationRepository.java#L26) |
| `file_parse_candidate_item` | 保存单个候选 JSON、Schema/摘要、固定 Profile 版本、质量和阻塞问题、安全摘要、编辑主体及待审核/采纳/拒绝状态。 | **运行聚合。**关联 request/result 和可选 group；可信文件/业务身份由持久关系恢复，编辑 JSON 不能改变归属，采纳结果通过 review 指向业务事实。 | `tenant_id`、`source_app_id` | [FileParseCandidateItemEntity](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/FileParseCandidateItemEntity.java#L12)；[FileParseCandidateItemMapper](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/FileParseCandidateItemMapper.java#L34) |
| `file_parse_checkpoint` | 保存阶段等待人工输入/分组确认的检查点类型、状态、载荷、安全摘要、期限及创建/解决主体，支撑暂停与恢复。 | **协调状态。**绑定 request、async_job 和阶段 attempt；CheckpointApplicationService 完成确认后继续管道，不是候选最终接受/拒绝审核记录。 | `tenant_id`、`source_app_id` | [FileParseCheckpointEntity](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/FileParseCheckpointEntity.java#L12)；[FileParseCheckpointMapper](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/FileParseCheckpointMapper.java#L18) |
| `file_parse_delivery_subscription` | 保存完成事件投递的不可变订阅 ID、编码、目标、事件种类、启停、回环授权、绑定引用及配置 CAS。 | **配置。**SYS_USER 使用可信会话。导入使用 SYSTEM 空 ID 和真实维护执行引用。凭据绑定动作另存 `credential_binding`，实际投递快照保存在 `async_job`。 | `app_id`、`tenant_id` | [JdbcFileParseDeliverySubscriptions](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/delivery/JdbcFileParseDeliverySubscriptions.java) |
| `file_parse_execution_unit` | 保存文档组/页及策略子尝试的冻结目标 Profile、Handler、处理器、来源和配置摘要、租约、attempt/generation、父尝试围栏、结果摘要、修复来源及可重试失败或终止内容失败事实。 | **技术过程。**发起人复制可信请求；实际执行者 SYSTEM ID 为空且保留独立 async-job/unit 来源，作用域和成员引用由所属事务校验；成功复用、旧代次隔离不替代业务采纳。 | `tenant_id`、`source_app_id` | [MybatisFileParseExecutionUnitRepository](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/MybatisFileParseExecutionUnitRepository.java) |
| `file_parse_preprocess_unit` | 真实请求/来源/阶段 receipt 的整批冻结、逐页/成员/裁切恢复；类型化失败与错误码/重试属性在同一租约围栏保存。 | **技术过程。**发起人与独立 SYSTEM 执行来源完整保留。 | `tenant_id + source_app_id` | [持久预处理](../foundation/file-parsing/preprocessing-recovery.md) |
| `file_parse_preprocess_unit_output` | 单元成功输出、角色/顺序、实际制品摘要与执行来源。 | **不可变关联动作。**同请求逻辑引用、无物理外键。 | `tenant_id + source_app_id` | [持久预处理](../foundation/file-parsing/preprocessing-recovery.md) |
| `file_parse_resource_pool_state` | 保存服务端资源身份、APP/GLOBAL 配额归属、策略摘要、速率窗口与协调版本。 | **技术协调过程。**SYSTEM 空主体，以实际 execution_ref 留存执行来源；GLOBAL 独立查询和允许 App 注册，不以空 App 回退。 | 显式 scope / app_id | [资源调度契约](../foundation/file-parsing/implementation-contract.md#执行池资源等待与恢复) |
| `file_parse_resource_lease` | 保存真实 REQUEST/DEBUG_RUN owner、Job/调用、租约 token、固定截止和并发占用；正式 OCR 的 outcome_unknown 独立于配额到期保留，阻止未知调用重发。 | **技术过程。**tenant/sourceApp、execution_ref 与请求者/执行者语义分开，owner 不是 actor；迟到释放不能影响新租约。 | 非空 tenant_id / source_app_id | [资源调度契约](../foundation/file-parsing/implementation-contract.md#执行池资源等待与恢复) |
| `file_parse_group` | 保存解析过程中识别或人工确认的业务分组编码/类型、顺序、状态、置信度及安全摘要，作为后续匹配和候选组织单元。 | **运行聚合。**分组成员由 file_parse_group_item 引用制品；候选可关联 group，组确认通过 checkpoint 推进，分组本身不写入业务主数据。 | `tenant_id`、`source_app_id` | [FileParseGroupEntity](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/FileParseGroupEntity.java#L13)；[FileParseGroupMapper](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/FileParseGroupMapper.java#L12) |
| `file_parse_group_item` | 保存某分组包含哪个制品、成员顺序和在组内的角色，以及可信绑定主体/来源。 | **关联。**连接 file_parse_group 与 file_parse_artifact；与 artifact_relation 的产物来源关系分开，解决文件页如何归组。 | `tenant_id`、`source_app_id` | [FileParseGroupItemEntity](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/FileParseGroupItemEntity.java#L10)；[MybatisFileParseGroupRepository](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/MybatisFileParseGroupRepository.java#L52) |
| `file_parse_input_item` | 保存解析请求收到的源文件或归档展开成员、父输入、文件摘要/属性、顺序和安全路径，建立可信输入清单。 | **技术过程。**归属 file_parse_request 并引用 File fileCode；输入是原始来源，后续拆页/预处理产生的输出由 file_parse_artifact 保存。 | `tenant_id`、`source_app_id` | [FileParseInputItemEntity](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/FileParseInputItemEntity.java#L11)；[MybatisFileParseInputItemRepository](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/MybatisFileParseInputItemRepository.java#L21) |
| `file_parse_issue` | 保存阶段、制品、分组或候选的质量问题、级别、是否阻塞/可重试、安全文案和私有详情引用及发现来源。 | **日志。**同属 request，可精确定位 receipt/artifact/group/candidate；问题事实和阶段执行错误、审核拒绝理由分别保存。 | `tenant_id`、`source_app_id` | [FileParseIssueEntity](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/FileParseIssueEntity.java#L10)；[MybatisFileParseIssueRepository](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/MybatisFileParseIssueRepository.java#L33) |
| `file_parse_profile` | 保存 App 内解析 Profile 的编码、展示名、固定业务 Handler 及当前发布版本指针和启停状态，供解析提交选择。 | **配置。**配置正文在 file_parse_profile_version；框架通过 Handler 扩展处理业务用途，不按文件名自动猜测或注册行业规则。 | `app_id` | [FileParseProfileEntity](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/FileParseProfileEntity.java#L11)；[FileParseProfileMapper](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/FileParseProfileMapper.java#L8) |
| `file_parse_profile_version` | 保存一个解析版本的输入规则、阶段处理配置、候选 Schema、质量/审核/保留策略、内容摘要和发布时展示名与真实发布主体。 | **版本内容。**归属 Profile；file_parse_request 固定已发布版本，草稿/新发布不改变已有请求的阶段和审核契约。 | `app_id` | [FileParseProfileVersionEntity](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/FileParseProfileVersionEntity.java#L12)；[FileParseProfileVersionMapper](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/FileParseProfileVersionMapper.java#L8) |
| `file_parse_request` | 保存一次解析的可信 App/租户和业务引用、固定 Profile/版本、输入摘要、异步任务、幂等键、状态及制品/分组/候选计数。 | **运行聚合。**作为各阶段、输入、制品、候选和审核的共同父记录；async_job 负责执行生命周期，采纳后的业务事实由所属业务模块保存。 | `tenant_id`、`source_app_id` | [FileParseRequestEntity](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/FileParseRequestEntity.java#L11)；[MybatisFileParseRequestRepository](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/MybatisFileParseRequestRepository.java#L41) |
| `file_parse_result` | 保存请求生成候选后的 Schema/摘要、质量分、候选与问题数量及安全摘要，作为请求级结果汇总。 | **技术过程。**具体可审核正文以 file_parse_candidate_item 为唯一单元；此表不复制另一份可独立修改的候选或业务主数据。 | `tenant_id`、`source_app_id` | [FileParseResultEntity](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/FileParseResultEntity.java#L11)；[MybatisFileParseResultRepository](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/MybatisFileParseResultRepository.java#L22) |
| `file_parse_review` | 追加保存候选接受/拒绝时的真实审核人、审核后正文及摘要、改动字段、理由和业务采纳结果引用。<br>**边界：**解析候选与审核技术记录的留存清理不能删除业务模块已采纳的主数据。 | **动作历史。**引用 request/Profile/candidate；接受在同一事务调用业务 Handler 保存所属业务事实并推进候选，此表保留不可变动作证据。 | `tenant_id`、`source_app_id` | [FileParseReviewEntity](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/FileParseReviewEntity.java#L11)；[FileParseReviewApplicationService](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/application/review/FileParseReviewApplicationService.java#L92) |
| `file_parse_stage_receipt` | 保存一次阶段 attempt 的处理器/版本、任务代次、执行目标和调用号、输入输出摘要、制品引用、规范输出正文及回调/错误状态。 | **技术过程。**归属请求并绑定 async_job；用于重启恢复和旧回调 fence，阶段成功不能代替候选审核或业务采纳成功。 | `tenant_id`、`source_app_id` | [FileParseStageReceiptEntity](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/FileParseStageReceiptEntity.java#L12)；[FileParseStageOutputService](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/application/pipeline/FileParseStageOutputService.java#L127) |
| `file_parse_submission_batch` | 保存一次多文件/ZIP 提交的清单摘要、幂等键、预期/受理/失败数量与批次状态，支持部分失败查询和续传重试。 | **技术过程。**批次中的每个输入展开项由 file_parse_submission_item 追踪；一个批次可生成多个实际 file_parse_request。 | `tenant_id`、`source_app_id` | [FileParseSubmissionBatchEntity](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/FileParseSubmissionBatchEntity.java#L11)；[MybatisFileParseSubmissionBatchRepository](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/MybatisFileParseSubmissionBatchRepository.java#L29) |
| `file_parse_submission_item` | 保存批次每项的原始来源、客户端标识、ZIP 成员摘要、文件属性、目标业务角色/请求分组和上传/受理/失败尝试结果。 | **技术过程。**连接 submission_batch、物化后的 fileCode、file_parse_request 与 async_job；用于逐项恢复，不等同于解析请求内部的 input_item。 | `tenant_id`、`source_app_id` | [FileParseSubmissionItemEntity](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/FileParseSubmissionItemEntity.java#L11)；[MybatisFileParseSubmissionBatchRepository](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/MybatisFileParseSubmissionBatchRepository.java#L34) |
| `file_parse_flow_run` | 冻结实际 owner、首次计划/输入、窗口与累计预算。 | **技术过程，保存真实 requested_by 与独立 execution_ref。** | `tenant_id`、`source_app_id` | [FileParseFlowRunEntity](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/toolflow/FileParseFlowRunEntity.java) |
| `file_parse_flow_node` | 保存稳定节点实例、调度和接受事实。 | **技术过程，保存真实执行引用。** | `tenant_id`、`source_app_id` | [FileParseFlowNodeEntity](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/toolflow/FileParseFlowNodeEntity.java) |
| `file_parse_flow_attempt` | 绑定真实子 Job/attempt、租约和原生调用引用。 | **技术尝试，SYSTEM ID 为空，保存独立执行引用。** | `tenant_id`、`source_app_id` | [FileParseFlowAttemptEntity](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/toolflow/FileParseFlowAttemptEntity.java) |
| `file_parse_flow_decision` | 保存分支、集合、EVAL、备用及原生准备/确认的不可变依据。 | **不可变技术事实，发生时间和真实 execution_ref。** | `tenant_id`、`source_app_id` | [FileParseFlowDecisionEntity](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/toolflow/FileParseFlowDecisionEntity.java) |
| `file_parse_flow_item` | 冻结完整 manifest 的真实来源、顺序和内容摘要。 | **不可变展开明细，冻结时间和真实 execution_ref。** | `tenant_id`、`source_app_id` | [FileParseFlowItemEntity](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/toolflow/FileParseFlowItemEntity.java) |
| `file_parse_flow_dependency` | 保存实际 Native/File/Artifact 等来源依赖。 | **不可变关联动作，绑定时间和真实 execution_ref。** | `tenant_id`、`source_app_id` | [FileParseFlowDependencyEntity](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/toolflow/FileParseFlowDependencyEntity.java) |

<a id="tables-ocr"></a>

### 6. OCR（8 张）

OCR 识别结果单独保存，敏感正文读取校验当前授权且不追加中央摘要；文件来源仍经 File 模块校验 App/租户、绑定和资产状态。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `ocr_recognition` | 保存租户/来源 App 的 FILE/URL OCR 请求、识别类型、Provider、服务器能力配置快照、幂等键、实际任务、服务商请求号/错误及完整和安全摘要结果。 | **技术过程。**文件来源通过 File 校验 App/租户、绑定和资产状态，async_job 承担异步执行；OCR 结果是技术识别内容，后续业务采纳或 file-parsing 审核另行完成。 | `tenant_id`、`source_app_id` | [OcrRecognitionEntity](../../backend/saasforge-modules/ocr/src/main/java/io/saasforge/ocr/adapter/persistence/mybatis/OcrRecognitionEntity.java#L11)；[OcrRecognitionMapper](../../backend/saasforge-modules/ocr/src/main/java/io/saasforge/ocr/adapter/persistence/mybatis/OcrRecognitionMapper.java#L22) |
| `ocr_native_provider_registration` | 保存供应商目标、公开配置及精确注册修订。 | **配置。** | 显式 TENANT / APP / GLOBAL；平台管理使用 GLOBAL。 | [NativeOcrDispatchJournal](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/httpprovider/NativeOcrDispatchJournal.java) |
| `ocr_native_provider_app_grant` | 登记授权使用指定供应商注册的 App。 | **关联动作。** | `app_id` | [NativeOcrProviderRegistrations](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/httpprovider/NativeOcrProviderRegistrations.java) |
| `ocr_native_provider_management_action` | 记录注册、绑定、激活和 App 授权变更。 | **动作历史。** | 平台操作；App 授权动作记录目标 `app_id`。 | [NativeOcrProviderRegistrations](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/httpprovider/NativeOcrProviderRegistrations.java) |
| `ocr_native_provider_dispatch` | 保存实际 OCR 调用的发送围栏与远端结果事实。 | **技术过程。** | `tenant_id`、`source_app_id` | [NativeOcrDispatchJournal](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/httpprovider/NativeOcrDispatchJournal.java) |
| `ocr_native_provider_effect_pin` | 将原始 Job 和供应商效果绑定到准确的归属与尝试。 | **技术过程。** | `tenant_id`、`source_app_id` | [NativeOcrDispatchJournal](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/httpprovider/NativeOcrDispatchJournal.java) |
| `ocr_native_provider_result` | 临时保留可核验的原生返回以恢复本地发表。 | **技术过程。** | `tenant_id`、`source_app_id` | [NativeOcrDispatchJournal](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/httpprovider/NativeOcrDispatchJournal.java) |
| `ocr_huawei_historical_target_alias` | 为实际发布流节点记录已验证的华为目标及兼容资格。 | **技术关联。** | `source_app_id` | [HistoricalHuaweiOcrAdoption](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/upgrade/HistoricalHuaweiOcrAdoption.java) |

<a id="tables-document"></a>

### 7. 文档模板与生成（7 张）

模板根、映射、内容修订与发布动作分开；安装候选和校验/切换记录服务跨环境接入。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `document_template` | 保存 App 内通用文档模板的稳定编码/版本标识、类型、File 或本地源、渲染配置、状态及草稿/发布修订指针和维护主体。 | **配置。**映射明细在 document_template_mapping；实际可执行内容从已发布 document_template_revision 读取，PDF/DOCX 渲染器共享此模板机制。 | `app_id` | [DocumentTemplateEntity](../../backend/saasforge-modules/document/src/main/java/io/saasforge/document/adapter/persistence/mybatis/DocumentTemplateEntity.java#L12)；[DocumentTemplateMapper](../../backend/saasforge-modules/document/src/main/java/io/saasforge/document/adapter/persistence/mybatis/DocumentTemplateMapper.java#L12) |
| `document_template_installation_candidate` | 封存跨环境安装准备生成的原生修订、安装/计划/材料、PREPARE 动作、准备前发布选择与基线摘要及真实准备人。 | **技术过程。**引用 document_template_revision 和统一安装准备事实；候选不占用或覆盖作者草稿，正式安装另需目标验证。 | `app_id`、`operation_tenant_id` | [JdbcDocumentTemplateInstallationRepository](../../backend/saasforge-modules/document/src/main/java/io/saasforge/document/adapter/persistence/jdbc/JdbcDocumentTemplateInstallationRepository.java#L100) |
| `document_template_installation_transition` | 保存正式 INSTALL/RESTORE 的真实主体、时间、前后发布修订和行版本，关联本次目标验证与统一安装日志动作。 | **动作历史。**消费 installation_candidate/validation 后切换 document_template 的原生选择；恢复保留作者草稿与全部内容/发布历史。 | `app_id` | [JdbcDocumentTemplateInstallationRepository](../../backend/saasforge-modules/document/src/main/java/io/saasforge/document/adapter/persistence/jdbc/JdbcDocumentTemplateInstallationRepository.java#L133) |
| `document_template_installation_validation` | 追加保存安装或恢复候选在目标环境验证的内容/源文件/预览/基线摘要、真实验证人、操作租户和有效期。 | **技术过程。**精确关联 candidateRevision 及实际 validationRevision；transition 只消费当前有效且匹配的验证，源环境验证不能代替目标验证。 | `app_id`、`operation_tenant_id` | [JdbcDocumentTemplateInstallationRepository](../../backend/saasforge-modules/document/src/main/java/io/saasforge/document/adapter/persistence/jdbc/JdbcDocumentTemplateInstallationRepository.java#L108) |
| `document_template_mapping` | 保存模板某套 mappingCode 的字段映射定义、摘要、状态及维护版本，将调用方数据转换成文档字段。 | **配置。**归属 document_template；完整模板文件、配置和全部 mappings 一起进入原子 revision，避免发布后只更新部分映射。 | `app_id` | [DocumentTemplateMappingEntity](../../backend/saasforge-modules/document/src/main/java/io/saasforge/document/adapter/persistence/mybatis/DocumentTemplateMappingEntity.java#L12)；[DocumentTemplateMappingMapper](../../backend/saasforge-modules/document/src/main/java/io/saasforge/document/adapter/persistence/mybatis/DocumentTemplateMappingMapper.java#L12) |
| `document_template_publication_action` | 保存一次真实发布的 App、模板、精确修订、可信发布人和发布时间，作为历史内容已发布的不可变证据。 | **动作历史。**引用 document_template_revision；发布动作和内容编辑分别记录，初始已发布基线不虚构过去发布人。 | `app_id` | [DocumentTemplateRevisionMapper](../../backend/saasforge-modules/document/src/main/java/io/saasforge/document/adapter/persistence/mybatis/DocumentTemplateRevisionMapper.java#L138) |
| `document_template_revision` | 追加保存模板文件引用、设置和全部字段映射组成的原子内容快照、修订序号、digest、编辑主体和时间。 | **版本内容。**模板的草稿/发布指针引用修订，publication_action 保存独立发布事实；安装候选也引用原生修订，但从普通作者历史中隔离。 | `app_id` | [DocumentTemplateRevisionMapper](../../backend/saasforge-modules/document/src/main/java/io/saasforge/document/adapter/persistence/mybatis/DocumentTemplateRevisionMapper.java#L115) |

<a id="tables-contract"></a>

### 8. 合同（15 张）

合同模板、可选签约主体/签署人/印章、签约政策与合同实例分开；安装预览保存目标环境验证事实。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `contract_installation_preview_proof` | 追加保存目标 AsyncJob 某次 attempt 实际生成的私有 PDF 文件、摘要/页数、输入摘要、验证时间与有效期及 SYSTEM 执行来源。 | **技术过程。**引用 preview_request、async_job 与 File 资产/绑定；读取必须核对任务实际 SUCCEEDED、attempt/结果摘要及当前文件绑定，才可作为安装证据。 | `app_id` | [JdbcContractInstallationPreviewProofRepository](../../backend/saasforge-modules/contract/src/main/java/io/saasforge/contract/adapter/persistence/jdbc/JdbcContractInstallationPreviewProofRepository.java#L61) |
| `contract_installation_preview_request` | 保存目标安装或恢复已发布合同版本的预览请求、真实请求人/会话、候选/依赖输入摘要、目标历史发布事实、短期租约和实际任务引用。 | **技术过程。**请求关联 contract_template_installation_candidate 与 async_job；提交成功只表示任务受理，渲染及 PDF 校验结果另写 proof。 | `app_id`、`operation_tenant_id` | [JdbcContractInstallationPreviewRepository](../../backend/saasforge-modules/contract/src/main/java/io/saasforge/contract/adapter/persistence/jdbc/JdbcContractInstallationPreviewRepository.java#L81) |
| `contract_instance` | 保存租户/来源 App 的合同编号、业务引用、固定模板版本、变量/签署主体/策略/字段快照、生成/已签文件及合同生命周期。 | **运行聚合。**由生成任务和 Contract 应用服务推进；电子签执行事实由 esign_flow/signers 保存，合同快照不等于调用方业务表单或交易主数据。 | `tenant_id`、`source_app_id` | [ContractInstanceEntity](../../backend/saasforge-modules/contract/src/main/java/io/saasforge/contract/adapter/persistence/mybatis/ContractInstanceEntity.java#L11)；[ContractInstanceMapper](../../backend/saasforge-modules/contract/src/main/java/io/saasforge/contract/adapter/persistence/mybatis/ContractInstanceMapper.java#L16) |
| `contract_seal_profile` | 保存某签约主体的印章编码、名称、用途和状态，为合同模板印章选择及服务商映射提供原生印章身份。 | **配置。**归属 contract_signing_entity；实际服务商印章 ID 保存在 esign_provider_seal_binding，不在合同模板中硬编码。 | `app_id` | [ContractSealProfileEntity](../../backend/saasforge-modules/contract/src/main/java/io/saasforge/contract/adapter/persistence/mybatis/ContractSealProfileEntity.java#L11)；[ContractSealProfileMapper](../../backend/saasforge-modules/contract/src/main/java/io/saasforge/contract/adapter/persistence/mybatis/ContractSealProfileMapper.java#L14) |
| `contract_signer_profile` | 保存 App 内签署人的编码、姓名、手机号、邮箱及状态，为签约身份选择和服务商账户映射提供稳定引用。 | **配置。**与 signing_entity 的授权能力/有效期由 entity_signer 关系定义；每次电子签执行的签署人快照和状态在 esign_signer。 | `app_id` | [ContractSignerProfileEntity](../../backend/saasforge-modules/contract/src/main/java/io/saasforge/contract/adapter/persistence/mybatis/ContractSignerProfileEntity.java#L11)；[ContractSignerProfileMapper](../../backend/saasforge-modules/contract/src/main/java/io/saasforge/contract/adapter/persistence/mybatis/ContractSignerProfileMapper.java#L14) |
| `contract_signing_entity` | 保存 App 可维护的合同签约主体名称、登记号、法域、地址和状态，为模板和实例选择提供主体目录。 | **配置。**签署人授权在 contract_signing_entity_signer，印章在 contract_seal_profile；主体是签约身份配置，不等同于平台租户或 sys_user。 | `app_id` | [ContractSigningEntityEntity](../../backend/saasforge-modules/contract/src/main/java/io/saasforge/contract/adapter/persistence/mybatis/ContractSigningEntityEntity.java#L11)；[ContractSigningEntityMapper](../../backend/saasforge-modules/contract/src/main/java/io/saasforge/contract/adapter/persistence/mybatis/ContractSigningEntityMapper.java#L14) |
| `contract_signing_entity_signer` | 保存签署人代表签约主体的身份容量、授权状态和生效时段，明确操作员、法人或授权代表资格。 | **关联。**连接 contract_signing_entity 与 contract_signer_profile；template_signer_option 引用的是此授权关系，而非裸 signerProfile。 | `app_id` | [ContractSigningAuthorizationEntity](../../backend/saasforge-modules/contract/src/main/java/io/saasforge/contract/adapter/persistence/mybatis/ContractSigningAuthorizationEntity.java#L11)；[ContractSigningAuthorizationMapper](../../backend/saasforge-modules/contract/src/main/java/io/saasforge/contract/adapter/persistence/mybatis/ContractSigningAuthorizationMapper.java#L14) |
| `contract_template` | 保存 App 内合同模板编码、名称、用途场景、状态和当前发布版本指针，作为合同生成的模板目录。 | **配置。**正文/变量/签署配置在 contract_template_version；合同模板组织签约规则，文档文件和字段映射由 Document 模块维护。 | `app_id` | [ContractTemplateEntity](../../backend/saasforge-modules/contract/src/main/java/io/saasforge/contract/adapter/persistence/mybatis/ContractTemplateEntity.java#L11)；[ContractTemplateMapper](../../backend/saasforge-modules/contract/src/main/java/io/saasforge/contract/adapter/persistence/mybatis/ContractTemplateMapper.java#L18) |
| `contract_template_change_log` | 追加保存合同模板及版本的创建/维护/发布等动作、真实操作者、快照、理由和时间，保留原生历史证据。 | **动作历史。**按 template/version 关联；安装发布和恢复也校验实际原生发布事实，不能从当前模板指针推造历史动作。 | `app_id` | [ContractTemplateMapper](../../backend/saasforge-modules/contract/src/main/java/io/saasforge/contract/adapter/persistence/mybatis/ContractTemplateMapper.java#L58) |
| `contract_template_entity_option` | 保存合同模板版本允许的签约主体和默认选项，供校验与运行时选择主体。 | **关联。**连接 template_version 与 contract_signing_entity；独立于签署人授权选项和印章选项。 | `app_id` | [ContractTemplateOptionMapper](../../backend/saasforge-modules/contract/src/main/java/io/saasforge/contract/adapter/persistence/mybatis/ContractTemplateOptionMapper.java#L27) |
| `contract_template_installation_candidate` | 封存跨环境合同模板独立候选的预留版本、完整定义和摘要、Document 依赖、安装材料、实际准备人/会话及操作租户。 | **技术过程。**普通作者和运行时查询排除该候选；实际安装先在目标环境发起 preview_request 并消费真实成功 proof，不复制源预览证明。 | `app_id`、`operation_tenant_id` | [JdbcContractTemplateInstallationRepository](../../backend/saasforge-modules/contract/src/main/java/io/saasforge/contract/adapter/persistence/jdbc/JdbcContractTemplateInstallationRepository.java#L96) |
| `contract_template_seal_option` | 保存合同模板版本允许的印章及默认选项，为实例签署配置提供受控印章选择。 | **关联。**连接 template_version 与 contract_seal_profile；实际服务商印章仍由 eSign binding 解析。 | `app_id` | [ContractTemplateOptionMapper](../../backend/saasforge-modules/contract/src/main/java/io/saasforge/contract/adapter/persistence/mybatis/ContractTemplateOptionMapper.java#L53) |
| `contract_template_signer_option` | 保存合同模板版本允许的主体-签署人授权关系及默认选项，限制可使用的实际签署资格。 | **关联。**连接 template_version 与 contract_signing_entity_signer；结合 entity_option 校验所选签约主体，不直接授予系统账号权限。 | `app_id` | [ContractTemplateOptionMapper](../../backend/saasforge-modules/contract/src/main/java/io/saasforge/contract/adapter/persistence/mybatis/ContractTemplateOptionMapper.java#L40) |
| `contract_template_signing_policy` | 保存合同版本的并行/顺序签署方式、签署有效天数和是否允许运行时选择身份，约束创建与发起签约。 | **配置。**归属 contract_template_version；可选择的主体/签署授权/印章分别在三个 option 表，不与策略 JSON 混为一份主数据。 | `app_id` | [ContractTemplateOptionMapper](../../backend/saasforge-modules/contract/src/main/java/io/saasforge/contract/adapter/persistence/mybatis/ContractTemplateOptionMapper.java#L18) |
| `contract_template_version` | 保存合同一个作者版本的变量/签署人/签署区 Schema、样例、Document 精确修订/映射、校验和预览证明及提交/发布/退役事实。 | **版本内容。**归属 contract_template 并关联四类签署策略/选项；contract_instance 固定版本并保存运行快照，已发布历史不跟随后续编辑。 | `app_id` | [ContractTemplateVersionEntity](../../backend/saasforge-modules/contract/src/main/java/io/saasforge/contract/adapter/persistence/mybatis/ContractTemplateVersionEntity.java#L12)；[ContractTemplateVersionMapper](../../backend/saasforge-modules/contract/src/main/java/io/saasforge/contract/adapter/persistence/mybatis/ContractTemplateVersionMapper.java#L14) |

<a id="tables-esign"></a>

### 9. 电子签署（11 张）

签署流程、参与人、签署位置和 Provider 绑定/回调事实；业务合同状态由所属应用服务推进。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `esign_callback_record` | 保存经过服务商验签解析的回调事件 ID、流程引用、载荷摘要/快照、接收和处理结果，用于去重与故障追踪。 | **技术过程。**EsignCallbackApplicationService 根据实际 providerFlowId 恢复流程后推进 eSign/Contract 应用服务；回调事件本身不是最终合同事实。 | `tenant_id` | [EsignCallbackRecordEntity](../../backend/saasforge-modules/esign/src/main/java/io/saasforge/esign/adapter/persistence/mybatis/EsignCallbackRecordEntity.java#L12)；[EsignCallbackRecordMapper](../../backend/saasforge-modules/esign/src/main/java/io/saasforge/esign/adapter/persistence/mybatis/EsignCallbackRecordMapper.java#L11) |
| `esign_flow` | 保存租户/来源 App 的电子签执行单、服务商流程/文件号、签署方式、原始/签后文件、幂等键及完成/拒绝/取消/归档状态。 | **运行聚合。**一个流程拥有 esign_signer 和 esign_sign_field；通过业务引用衔接 Contract 或调用方，服务商终态与签后文件归档分别追踪。 | `tenant_id`、`source_app_id` | [EsignFlowEntity](../../backend/saasforge-modules/esign/src/main/java/io/saasforge/esign/adapter/persistence/mybatis/EsignFlowEntity.java#L12)；[EsignFlowMapper](../../backend/saasforge-modules/esign/src/main/java/io/saasforge/esign/adapter/persistence/mybatis/EsignFlowMapper.java#L11) |
| `esign_provider_seal_binding` | 保存 App 原生印章 Profile 到某电子签服务商印章 ID 的映射和状态，签前校验实际印章可用性。 | **关联。**引用 contract_seal_profile；区别于服务商主体/账户映射以及 esign_signer 的本次执行印章快照。 | `app_id` | [EsignProviderSealBindingEntity](../../backend/saasforge-modules/esign/src/main/java/io/saasforge/esign/adapter/persistence/mybatis/EsignProviderSealBindingEntity.java#L11)；[EsignProviderSealBindingMapper](../../backend/saasforge-modules/esign/src/main/java/io/saasforge/esign/adapter/persistence/mybatis/EsignProviderSealBindingMapper.java#L14) |
| `esign_provider_subject_binding` | 保存 App 内签约主体到服务商组织 ID、签署人 Profile 到服务商账户 ID 的有效映射，支撑签前准备和就绪检查。 | **关联。**subjectType 显式区分 SIGNING_ENTITY 与 SIGNER_PROFILE；原生 Contract 身份与外部 provider 身份分别保存。 | `app_id` | [EsignProviderSubjectBindingEntity](../../backend/saasforge-modules/esign/src/main/java/io/saasforge/esign/adapter/persistence/mybatis/EsignProviderSubjectBindingEntity.java#L11)；[EsignProviderSubjectBindingMapper](../../backend/saasforge-modules/esign/src/main/java/io/saasforge/esign/adapter/persistence/mybatis/EsignProviderSubjectBindingMapper.java#L14) |
| `esign_sign_field` | 保存本次电子签为某签署人设置的签名/印章动作和坐标或关键词定位、尺寸、关键词序次及服务商字段号。 | **配置。**同时关联 flow 和 signer；位置依据本次待签 PDF 固定，与合同模板中的 signFieldSchema 和已签文件分开。 | `tenant_id`、`source_app_id` | [EsignSignFieldEntity](../../backend/saasforge-modules/esign/src/main/java/io/saasforge/esign/adapter/persistence/mybatis/EsignSignFieldEntity.java#L12)；[EsignSignFieldMapper](../../backend/saasforge-modules/esign/src/main/java/io/saasforge/esign/adapter/persistence/mybatis/EsignSignFieldMapper.java#L15) |
| `esign_signer` | 保存一次电子签的签署人/组织和授权身份快照、顺序/必签策略、服务商账户/印章、签署 URL、签署/拒绝及通知状态。 | **运行聚合。**属于 esign_flow；原生身份配置来自 Contract/profile 和 provider bindings，运行快照不会随身份目录修改而改变。 | `tenant_id`、`source_app_id` | [EsignSignerEntity](../../backend/saasforge-modules/esign/src/main/java/io/saasforge/esign/adapter/persistence/mybatis/EsignSignerEntity.java#L12)；[EsignSignerMapper](../../backend/saasforge-modules/esign/src/main/java/io/saasforge/esign/adapter/persistence/mybatis/EsignSignerMapper.java#L16) |
| `esignbao_provider_revision` | 记录 e 签宝公开目标和不可变的注册修订。 | **配置版本。** | GLOBAL | [JdbcEsignbaoCredentials](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/esignbao/JdbcEsignbaoCredentials.java) |
| `esignbao_provider_selection` | 保存当前活动供应商修订与维护事实。 | **配置。** | GLOBAL | [JdbcEsignbaoCredentials](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/esignbao/JdbcEsignbaoCredentials.java) |
| `esignbao_provider_app_grant` | 登记 App 对指定供应商注册的使用授权。 | **关联动作。** | `app_id` | [JdbcEsignbaoCredentials](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/esignbao/JdbcEsignbaoCredentials.java) |
| `esignbao_execution_pin` | 将签署流程固定到精确供应商修订和绑定代次。 | **技术过程。** | `tenant_id`、`source_app_id` | [JdbcEsignbaoCredentials](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/esignbao/JdbcEsignbaoCredentials.java) |
| `esignbao_provider_effect` | 保存物理发包准入、实际请求来源及可恢复返回。 | **技术过程。** | `tenant_id`、`source_app_id` | [JdbcEsignbaoCredentials](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/esignbao/JdbcEsignbaoCredentials.java) |

<a id="tables-payment"></a>

### 10. 支付（9 张）

支付单、每次渠道尝试与回调收件事实；不承载调用方的应收、订单或付款后的业务主数据。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `payment` | 保存支付单号、所属租户/来源 App、可选业务引用、金额币种、过期时间、幂等键和 PENDING/SUCCEEDED/CLOSED 状态。 | **运行聚合。**一个支付单可有多个 payment_attempt；只维护支付事实，业务应收和付款后的业务确认由调用方应用服务维护。 | `tenant_id`、`source_app_id` | [PaymentEntity](../../backend/saasforge-modules/payment/src/main/java/io/saasforge/payment/adapter/persistence/mybatis/PaymentEntity.java#L12)；[PaymentApplicationService](../../backend/saasforge-modules/payment/src/main/java/io/saasforge/payment/application/PaymentApplicationService.java#L82) |
| `payment_attempt` | 保存支付单一次通道启动的渠道、商户配置/交易号、服务商交易号、状态与失败/成功/关闭时间，支持多通道尝试及对账。 | **技术过程。**归属 payment；payment 保存最终支付状态，attempt 保留每次服务商执行事实。 | `tenant_id` | [PaymentAttemptEntity](../../backend/saasforge-modules/payment/src/main/java/io/saasforge/payment/adapter/persistence/mybatis/PaymentAttemptEntity.java#L12) |
| `payment_callback_record` | 保存服务商回调事件 ID、载荷指纹、所属支付单/尝试及处理结果，实现回调去重和处理追踪。 | **技术过程。**按渠道/providerEventId 幂等，验证后的回调由 PaymentApplicationService 推进 payment 与 payment_attempt；不是支付金额主数据。 | `tenant_id` | [PaymentCallbackRecordEntity](../../backend/saasforge-modules/payment/src/main/java/io/saasforge/payment/adapter/persistence/mybatis/PaymentCallbackRecordEntity.java#L11)；[PaymentCallbackRecordMapper](../../backend/saasforge-modules/payment/src/main/java/io/saasforge/payment/adapter/persistence/mybatis/PaymentCallbackRecordMapper.java#L11) |
| `payment_wechat_merchant_revision` | 记录微信商户、公开目标及不可变配置修订。 | **配置版本。** | GLOBAL | [JdbcWechatPaymentState](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/payment/JdbcWechatPaymentState.java) |
| `payment_wechat_merchant_selection` | 保存当前商户修订选择及维护事实。 | **配置。** | GLOBAL | [JdbcWechatPaymentState](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/payment/JdbcWechatPaymentState.java) |
| `payment_wechat_merchant_selection_event` | 保存微信商户选择变更的主体、时间和前后状态。 | **动作历史。** | 平台操作归属。 | [WechatMerchantManagement](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/payment/WechatMerchantManagement.java) |
| `payment_wechat_app_grant` | 登记 App 对微信商户修订的使用授权。 | **关联动作。** | `app_id` | [JdbcWechatPaymentState](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/payment/JdbcWechatPaymentState.java) |
| `payment_wechat_attempt_pin` | 将支付尝试固定到精确商户注册和凭据绑定。 | **技术过程。** | `tenant_id`、`source_app_id` | [JdbcWechatPaymentState](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/payment/JdbcWechatPaymentState.java) |
| `payment_wechat_provider_effect` | 记录原尝试的发包准入和供应商核对事实。 | **技术过程。** | `tenant_id`、`source_app_id` | [JdbcWechatPaymentState](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/payment/JdbcWechatPaymentState.java) |

<a id="tables-todo"></a>

### 11. 待办（1 张）

保存待办实例；规则由 TodoRuleProvider 注册，采用统一注册表执行。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `todo_item` | 保存待办标题、摘要、责任主体、业务引用、来源事件、幂等键、阅读/打开/关闭状态及专门关闭主体和来源。 | **运行聚合。**TodoApplicationService 根据注册规则创建或按业务事件关闭；业务聚合状态由业务服务维护，待办只记录需要处理的工作。 | `tenant_id`、`source_app_id` | [TodoItemEntity](../../backend/saasforge-modules/todo/src/main/java/io/saasforge/todo/adapter/persistence/mybatis/TodoItemEntity.java#L12) |

<a id="tables-workflow"></a>

### 12. 工作流（15 张）

模板与实例、节点/尝试/Token、分支汇合、审批与信号各自保存运行事实；业务表单主数据由独立业务模块持有。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `workflow_approval_decision` | 追加保存某位可信审批主体对审批任务的决定、输出引用、所选端口和决定时间，供人数/策略判定及历史追溯。 | **动作历史。**引用 workflow_approval_task、NodeRun 和 Attempt；审批任务当前状态不能替代实际决定者和每次决定事实。 | `tenant_id` | [WorkflowApprovalDecisionEntity](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/adapter/persistence/mybatis/graph/WorkflowApprovalDecisionEntity.java#L11)；[WorkflowApprovalDecisionMapper](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/adapter/persistence/mybatis/graph/WorkflowApprovalDecisionMapper.java#L13) |
| `workflow_approval_task` | 保存审批节点一次执行的审批策略、候选人、人数门槛、决定 Schema、期限和完成状态，形成持久人工等待任务。 | **技术过程。**绑定实例、NodeRun 和 Attempt；实际每位审批人的决定另在 workflow_approval_decision，不在此表覆盖历史。 | `tenant_id` | [WorkflowApprovalTaskEntity](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/adapter/persistence/mybatis/graph/WorkflowApprovalTaskEntity.java#L11)；[WorkflowApprovalTaskMapper](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/adapter/persistence/mybatis/graph/WorkflowApprovalTaskMapper.java#L16) |
| `workflow_branch_snapshot` | 保存某次分支激活实际选中的边和目标节点，固定当时的路由决策，供收敛预期和运行恢复使用。 | **协调状态。**连接实例、源 NodeRun 与 branchActivationKey；区别于模板的静态图以及已投递的 workflow_token。 | `tenant_id` | [WorkflowBranchSnapshotEntity](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/adapter/persistence/mybatis/graph/WorkflowBranchSnapshotEntity.java#L11) |
| `workflow_instance` | 保存租户流程实例的来源 App、实际模板/版本/hash、GRAPH 模式和开始/完成/取消生命周期，是编排运行根记录。 | **运行聚合。**NodeRun/Attempt/Token 等挂在实例下；业务提交数据保存在所属业务聚合，实例只保留编排事实和引用。 | `tenant_id`、`source_app_id` | [WorkflowInstanceEntity](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/adapter/persistence/mybatis/instance/WorkflowInstanceEntity.java#L11)；[WorkflowInstanceMapper](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/adapter/persistence/mybatis/instance/WorkflowInstanceMapper.java#L14) |
| `workflow_join_arrival` | 保存控制流到达某次 JOIN 的入边、源节点/端口、token 和载荷引用及到达时间，形成去重的汇合输入事实。 | **技术过程。**关联 workflow_join_snapshot 的激活键；引擎将实际到达与冻结预期比较后决定是否启用 JOIN。 | `tenant_id` | [WorkflowJoinArrivalEntity](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/adapter/persistence/mybatis/graph/WorkflowJoinArrivalEntity.java#L11) |
| `workflow_join_snapshot` | 保存某次 JOIN 激活时冻结的预期入边、ALL/ANY/N_OF 模式及所需到达数量，避免恢复时重新猜测汇合条件。 | **协调状态。**workflow_join_arrival 保存实际到达；此表保存应等谁和等多少，按 instance/joinActivationKey 定位。 | `tenant_id` | [WorkflowJoinSnapshotEntity](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/adapter/persistence/mybatis/graph/WorkflowJoinSnapshotEntity.java#L11)；[WorkflowJoinSnapshotMapper](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/adapter/persistence/mybatis/graph/WorkflowJoinSnapshotMapper.java#L13) |
| `workflow_node_attempt` | 保存节点每次执行的 attemptNo、执行器、输入摘要、幂等/投递键、任务、fencing token/租约、回执和结果/错误/用量。 | **技术过程。**归属 NodeRun；重试追加执行 attempt，旧代次不能覆盖当前结果，节点总体状态由 NodeRun 维护。 | `tenant_id` | [WorkflowNodeAttemptEntity](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/adapter/persistence/mybatis/graph/WorkflowNodeAttemptEntity.java#L11)；[WorkflowNodeAttemptMapper](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/adapter/persistence/mybatis/graph/WorkflowNodeAttemptMapper.java#L13) |
| `workflow_node_run` | 保存图节点一次激活的节点类型、分支/循环位置、输入输出引用、端口选择、运行/重试状态和期限，并保存未提交表单草稿。 | **运行聚合。**一个 NodeRun 可有多个 workflow_node_attempt；草稿是待提交缓存，提交由 Handler 调用业务服务并清空草稿，不是业务主数据。 | `tenant_id` | [WorkflowNodeRunEntity](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/adapter/persistence/mybatis/graph/WorkflowNodeRunEntity.java#L11)；[WorkflowNodeRunMapper](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/adapter/persistence/mybatis/graph/WorkflowNodeRunMapper.java#L18) |
| `workflow_run_event` | 按实例内递增 sequence 追加图运行事件及发生时间，供运行详情、增量读取和状态变更追踪。 | **日志。**与实例/节点当前状态互补；此表记录流程执行事件，不等同于跨能力中央 audit_log 或业务聚合事件存储。 | `tenant_id` | [WorkflowRunEventEntity](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/adapter/persistence/mybatis/graph/WorkflowRunEventEntity.java#L11)；[WorkflowRunEventMapper](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/adapter/persistence/mybatis/graph/WorkflowRunEventMapper.java#L15) |
| `workflow_run_execution_authority` | 保存实例创建时的真实 App、主体、认证方式、会话和角色/权限/数据范围/组织摘要，用于后台执行恢复与当前权限复验。手动启动另存请求标识及摘要，防止重复创建实例。 | **技术过程。**位于 app 跨能力桥接，引用 workflow_instance；持久授权来源与图状态分开，不以快照摘要自动授予已被撤销的当前权限。 | `tenant_id`、`source_app_id` | [WorkflowRunExecutionAuthorityEntity](../../backend/saasforge-app/src/main/java/io/saasforge/app/workflow/authority/persistence/WorkflowRunExecutionAuthorityEntity.java#L10)；[MybatisWorkflowRunExecutionAuthorityRepository](../../backend/saasforge-app/src/main/java/io/saasforge/app/workflow/authority/persistence/MybatisWorkflowRunExecutionAuthorityRepository.java#L25) |
| `workflow_signal_inbox` | 保存已接收外部信号的 App/租户、类型/关联键、messageId、载荷和发生/接收时间，支持先到信号、重放去重与恢复。 | **技术过程。**按作用域/关联键匹配 workflow_signal_subscription；未消费消息和等待订阅各自持久，不能把传入载荷中的身份作为可信上下文。 | `source_app_id`、`tenant_id` | [WorkflowSignalInboxEntity](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/adapter/persistence/mybatis/graph/WorkflowSignalInboxEntity.java#L11)；[WorkflowSignalInboxMapper](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/adapter/persistence/mybatis/graph/WorkflowSignalInboxMapper.java#L13) |
| `workflow_signal_subscription` | 保存 WAIT/异步节点等待的信号类型和关联键、成功端口、状态及实际消费的 messageId。 | **协调状态。**绑定实例与 NodeRun；workflow_signal_inbox 保存外部消息，消费订阅和后续调度在事务中衔接。 | `source_app_id`、`tenant_id` | [WorkflowSignalSubscriptionEntity](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/adapter/persistence/mybatis/graph/WorkflowSignalSubscriptionEntity.java#L10)；[WorkflowSignalSubscriptionMapper](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/adapter/persistence/mybatis/graph/WorkflowSignalSubscriptionMapper.java#L15) |
| `workflow_template` | 保存 App 共享或租户私有的 GRAPH 模板版本、节点/图定义、编译结果、设计器内容、执行摘要和发布状态，作为流程启动的固定定义。 | **版本内容。**workflow_instance 固定精确 templateId/版本/hash；创建、修改、发布、归档主体和 template_change_log 配合记录，不保存业务表单主数据。 | `tenant_id`（可空）、`app_id` | [WorkflowTemplateEntity](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/adapter/persistence/mybatis/template/WorkflowTemplateEntity.java#L11)；[WorkflowTemplateMapper](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/adapter/persistence/mybatis/template/WorkflowTemplateMapper.java#L22) |
| `workflow_token` | 保存从源节点/端口到目标节点的控制流 token、分支和循环路径、载荷引用及消费状态，驱动后续节点激活。 | **协调状态。**属于实例并关联 sourceNodeRun；业务数据使用 payloadRefs 引用，JOIN 的实际到达和等待集合另分别保存。 | `tenant_id` | [WorkflowTokenEntity](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/adapter/persistence/mybatis/graph/WorkflowTokenEntity.java#L11)；[WorkflowTokenMapper](../../backend/saasforge-modules/workflow/src/main/java/io/saasforge/workflow/adapter/persistence/mybatis/graph/WorkflowTokenMapper.java#L14) |
| `workflow_http_job` | 关联工作流节点实际尝试与受控 HTTP 异步任务。 | **技术过程。** | `tenant_id`、`source_app_id` | [WorkflowHttpJobStore](../../backend/saasforge-app/src/main/java/io/saasforge/app/workflow/http/WorkflowHttpJobStore.java) |

<a id="tables-async"></a>

### 13. 异步任务（1 张）

通用任务生命周期、重试、进度、步骤和发起主体；Worker 通过所属业务应用服务推进业务状态。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `async_job` | 保存持久后台任务的 APP/PLATFORM 作用域、输入/结果引用、steps JSON、发起人、尝试/重试、进度、等待/取消和期限状态。 | **技术过程。**Worker 通过数据库 claim/CAS 执行 Handler；MQ/定时计划只触发执行，业务状态由所属应用服务推进，SUCCEEDED 不能代替业务结果验收。 | `tenant_id`、`source_app_id`（可空）、`execution_scope` | [AsyncJobEntity](../../backend/saasforge-modules/async-task/src/main/java/io/saasforge/asynctask/adapter/persistence/mybatis/job/AsyncJobEntity.java#L12)；[AsyncJobMapper](../../backend/saasforge-modules/async-task/src/main/java/io/saasforge/asynctask/adapter/persistence/mybatis/job/AsyncJobMapper.java#L36) |

<a id="tables-messaging"></a>

### 14. 统一 MQ 与 Outbox（12 张）

Outbox 记录待投递事件，消费日志记录受理/去重/处理结果；Broker 投递与下游业务成功是不同事实。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `messaging_consume_log` | 保存某消息在某消费者中的作用域、消费状态、尝试次数、首次/最近消费时间及错误，用于幂等控制和重试追踪。 | **技术过程。**关联 messageId/consumerCode，不等同于 Outbox 发送状态；消费成功仅表示该消费处理结束，业务结果仍需检查所属事实源。 | `tenant_id`、`source_app_id`（可空）、`execution_scope` | [MessageConsumeLogEntity](../../backend/saasforge-modules/messaging/core/src/main/java/io/saasforge/messaging/adapter/persistence/mybatis/consume/MessageConsumeLogEntity.java#L11)；[MessageConsumeLogMapper](../../backend/saasforge-modules/messaging/core/src/main/java/io/saasforge/messaging/adapter/persistence/mybatis/consume/MessageConsumeLogMapper.java#L21) |
| `messaging_outbox_message` | 保存事务性待发送消息的 APP/PLATFORM 作用域、消息 ID/键、目的地/headers/payload、Broker、尝试和重试/发送状态。 | **技术过程。**随应用事务入库，由 Outbox dispatcher 原子领取并发送 Broker；区别于通知模块面向用户的 message_delivery 和任务事实 async_job。 | `tenant_id`、`source_app_id`（可空）、`execution_scope` | [MessageOutboxEntity](../../backend/saasforge-modules/messaging/core/src/main/java/io/saasforge/messaging/adapter/persistence/mybatis/outbox/MessageOutboxEntity.java#L12)；[MessageOutboxMapper](../../backend/saasforge-modules/messaging/core/src/main/java/io/saasforge/messaging/adapter/persistence/mybatis/outbox/MessageOutboxMapper.java#L23) |


| 表 | 用途 | 审计与来源 | 作用域 | 代码依据 |
| --- | --- | --- | --- | --- |
| `messaging_broker_credential_revision` | 固定 Broker 连接修订和用途的托管凭据绑定。 | **技术关联。**实际主体和时间由凭据绑定动作记录。 | `scope`、`app_id`（GLOBAL 为空） | [BrokerCredentialSlots](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/broker/BrokerCredentialSlots.java) |
| `messaging_connection` | 精确 owner 配置根与当前激活修订 | 独立配置，created_by/updated_by（仅可信 SYS_USER） | APP/GLOBAL，tenant 不作为配置 owner | `messaging/core/.../config` |
| `messaging_connection_revision` | 配置内容修订，激活动作另存 | 不可变配置事实，changed_by/created_at | APP/GLOBAL，tenant 不作为配置 owner | `messaging/core/.../config` |
| `messaging_binding` | 精确 owner 配置根与当前激活修订 | 独立配置，created_by/updated_by（仅可信 SYS_USER） | APP/GLOBAL，tenant 不作为配置 owner | `messaging/core/.../config` |
| `messaging_binding_revision` | 配置内容修订，激活动作另存 | 不可变配置事实，changed_by/created_at | APP/GLOBAL，tenant 不作为配置 owner | `messaging/core/.../config` |
| `messaging_subscription` | 精确 owner 配置根与当前激活修订 | 独立配置，created_by/updated_by（仅可信 SYS_USER） | APP/GLOBAL，tenant 不作为配置 owner | `messaging/core/.../config` |
| `messaging_subscription_revision` | 配置内容修订，激活动作另存 | 不可变配置事实，changed_by/created_at | APP/GLOBAL，tenant 不作为配置 owner | `messaging/core/.../config` |
| `messaging_configuration_action` | 激活、停用、归档与默认切换事实 | 不可变动作，真实 SYS_USER 及操作 App/租户 | APP/GLOBAL | `messaging/core/.../config` |
| `messaging_async_job_target` | 任务首次受理的精确 MQ 目标 | 不可变技术受理绑定，job/trace/accepted_at | APP/PLATFORM 运行来源 | `messaging/core/.../config` |
| `messaging_subscription_observation` | 节点实际运行状态与心跳 | 技术观察，真实 PLATFORM 租户、node/boot 引用 | 配置 owner 与 PLATFORM 执行来源分开 | `messaging/core/.../config` |

<a id="tables-notification"></a>

### 15. 通知与站内信（22 张，含 HTTP 回调技术事实）

通知模板、渠道账户、事件规则、请求、投递及站内信；规则启停校验真实已发布修订，模板原生安装与恢复使用统一原生账本；当前不追加中央摘要。

下表列出 19 张表。回调受理、调用尝试和人工核对的 3 张表见[通知 HTTP 回调技术事实](#通知-http-回调技术事实)。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `inbox_message` | 保存站内收件人看到的标题、正文、业务跳转动作以及未读/已读/归档状态，供消息中心读取和标记已读。 | **运行聚合。**引用 message_delivery，并通过 delivery/request 限定来源 App；投递技术状态在 delivery，用户阅读状态在此表。 | `tenant_id` | [InboxMessageEntity](../../backend/saasforge-modules/notification/src/main/java/io/saasforge/notification/adapter/persistence/mybatis/InboxMessageEntity.java#L11)；[InboxMessageMapper](../../backend/saasforge-modules/notification/src/main/java/io/saasforge/notification/adapter/persistence/mybatis/InboxMessageMapper.java#L16) |
| `message_channel_account` | 保存 App 共享或租户配置的发送渠道账号、服务商、发件身份、优先级/状态、配额、非敏感配置及加密凭据/secret 引用。 | **配置。**发送时选择账号并在 message_delivery 固定实际 Provider/account；账号配置与消息正文模板、接收人和单次投递结果分开。 | `tenant_id`（可空）、`app_id` | [MessageChannelAccountEntity](../../backend/saasforge-modules/notification/src/main/java/io/saasforge/notification/adapter/persistence/mybatis/MessageChannelAccountEntity.java#L11) |
| `message_delivery` | 保存请求面向一个接收人/渠道的模板版本和渲染内容快照、地址摘要/脱敏值、计划/重试、实际账号及服务商回执状态。 | **技术过程。**归属 message_request；INBOX 成功生成 inbox_message，外部渠道通过 Provider 发送和 recordReceipt 反馈，发送受理不等于最终送达。 | `tenant_id` | [MessageDeliveryEntity](../../backend/saasforge-modules/notification/src/main/java/io/saasforge/notification/adapter/persistence/mybatis/MessageDeliveryEntity.java#L11)；[MessageDeliveryMapper](../../backend/saasforge-modules/notification/src/main/java/io/saasforge/notification/adapter/persistence/mybatis/MessageDeliveryMapper.java#L17) |
| `notification_dingtalk_robot_credential` | 精确 App／租户机器人账号的公开目标和凭据关联。配置动作记录在所属账号，绑定动作记录在凭据绑定。 |
| `notification_wrapped_sms_credential_binding` | 保存包装短信路由、策略修订和凭据绑定的精确关联。 | **关联。**凭据绑定保存实际维护人和时间。投递自身记录真实 Job/会话发包准入和结果。 | 显式 APP/GLOBAL，APP 带 app_id | [包装短信切换](../security/credential-upgrade.md#阿里云包装短信) |
| `message_event_rule` | 保存 App/租户消息触发键、条件、上下文补充、接收人策略、模板绑定、限流/幂等与运行启停配置。 | **配置。**内容草稿/发布由统一元数据 revision/head 协调，运行读取已发布选择；启停追加 status_action，触发后生成 message_request。 | `tenant_id`（可空）、`app_id` | [MessageEventRuleEntity](../../backend/saasforge-modules/notification/src/main/java/io/saasforge/notification/adapter/persistence/mybatis/MessageEventRuleEntity.java#L11)；[MessageEventRuleMapper](../../backend/saasforge-modules/notification/src/main/java/io/saasforge/notification/adapter/persistence/mybatis/MessageEventRuleMapper.java#L8) |
| `message_request` | 保存一次事件或手工发送请求的来源、规则/业务引用、幂等键、变量与接收人快照、状态、可信发起主体和留存信息。 | **技术过程。**一个逻辑请求拆成多个 channel/recipient 的 message_delivery；来源 App 在请求保存，投递与站内消息查询通过请求恢复 App。 | `tenant_id`、`source_app_id` | [MessageRequestEntity](../../backend/saasforge-modules/notification/src/main/java/io/saasforge/notification/adapter/persistence/mybatis/MessageRequestEntity.java#L11)；[MessageRequestMapper](../../backend/saasforge-modules/notification/src/main/java/io/saasforge/notification/adapter/persistence/mybatis/MessageRequestMapper.java#L21) |
| `message_rule_installation_status` | 保存跨环境安装选择对应规则的安装前/安装后启停状态和实际原生版本计数，作为合格恢复的状态事实。 | **关联。**按 headId/publicationVersion 关联统一 metadata_installation_selection_action，再关联 message_event_rule；不另存一份规则正文历史。 | 通过 rule_id 和安装选择动作确定作用域。 | [JdbcMessageInstallationRepository](../../backend/saasforge-modules/notification/src/main/java/io/saasforge/notification/adapter/persistence/jdbc/JdbcMessageInstallationRepository.java#L30) |
| `message_template` | 保存 App 共享或租户私有的消息模板版本、渠道/语言、标题正文、变量 Schema、Provider 模板与渠道配置及实际发布事实。 | **版本内容。**message_event_rule 选择模板，发送时固定模板版本并渲染到 message_delivery；模板编辑/新发布不覆盖已生成的投递内容。 | `tenant_id`（可空）、`app_id` | [MessageTemplateEntity](../../backend/saasforge-modules/notification/src/main/java/io/saasforge/notification/adapter/persistence/mybatis/MessageTemplateEntity.java#L11)；[MessageTemplateMapper](../../backend/saasforge-modules/notification/src/main/java/io/saasforge/notification/adapter/persistence/mybatis/MessageTemplateMapper.java#L8) |
| `message_template_installation_publication` | 追加保存安装正式发布的原生消息模板、精确 owner/材料、发布前状态摘要与完整渠道/作者选择、真实发布人和入口上下文。 | **动作历史。**关联 message_template 与统一安装材料；正文仍由原生模板版本保存，恢复使用真实 previousSelection，不复制来源环境发布主体。 | `app_id`、`owner_tenant_id`（可空）、`entry_app_id`、`entry_tenant_id` | [JdbcMessageInstallationRepository](../../backend/saasforge-modules/notification/src/main/java/io/saasforge/notification/adapter/persistence/jdbc/JdbcMessageInstallationRepository.java#L63) |
| `notification_smtp_credential_binding` | 关联 SMTP 连接修订及已授权用途的用户名密码凭据。 | **关联。** | 显式 APP / GLOBAL。 | [SmtpCredentialSlots](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/smtp/SmtpCredentialSlots.java) |
| `notification_tencent_sms_provider` | 登记腾讯云短信服务商及最新修订。 | **配置。** | GLOBAL | [JdbcTencentSmsOwner](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/tencentsms/JdbcTencentSmsOwner.java) |
| `notification_tencent_sms_registration` | 保存腾讯云短信公开目标和不可变注册策略。 | **配置版本。** | GLOBAL | [JdbcTencentSmsOwner](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/tencentsms/JdbcTencentSmsOwner.java) |
| `notification_tencent_sms_activation` | 记录当前平台活动注册修订和激活来源。 | **配置。** | GLOBAL | [JdbcTencentSmsOwner](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/tencentsms/JdbcTencentSmsOwner.java) |
| `notification_tencent_sms_app_grant` | 登记 App 对腾讯云短信服务商的使用授权。 | **关联动作。** | `app_id` | [JdbcTencentSmsOwner](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/tencentsms/JdbcTencentSmsOwner.java) |
| `notification_tencent_sms_app_selection` | 保存 App 选择的精确供应商注册修订。 | **配置。** | `app_id` | [JdbcTencentSmsOwner](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/tencentsms/JdbcTencentSmsOwner.java) |
| `notification_tencent_sms_action` | 保存腾讯云短信注册、选择及授权操作。 | **动作历史。** | 操作 App 与租户。 | [JdbcTencentSmsOwner](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/tencentsms/JdbcTencentSmsOwner.java) |
| `notification_tencent_sms_delivery_pin` | 将投递固定到实际注册修订、绑定和代次。 | **技术过程。** | `tenant_id`、`source_app_id` | [JdbcTencentSmsOwner](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/tencentsms/JdbcTencentSmsOwner.java) |
| `notification_tencent_sms_effect` | 保存供应商发包准入、执行引用及可确认结果。 | **技术过程。** | `tenant_id`、`source_app_id` | [JdbcTencentSmsOwner](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/tencentsms/JdbcTencentSmsOwner.java) |

<a id="tables-scheduled"></a>

### 16. 定时任务（3 张）

任务定义、调度与每次触发；元数据作用域和实际执行作用域分别声明。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `scheduled_task_definition` | 保存 GLOBAL 或 APP 可引用的任务定义、代码/HTTP 来源、Handler、参数 Schema、默认调度参数、租户可建计划标记和维护主体。 | **配置。**定义只决定可见性与可配置机制；实际租户/App 或平台执行由 scheduled_task_schedule.executionScope 独立声明。 | `app_id`（可空）、`metadata_scope` | [ScheduledTaskDefinitionEntity](../../backend/saasforge-modules/scheduled-task/src/main/java/io/saasforge/scheduledtask/adapter/persistence/mybatis/definition/ScheduledTaskDefinitionEntity.java#L12) |
| `scheduled_task_schedule` | 保存租户 APP 或显式 PLATFORM 的实际运行计划、定义引用、Cron/间隔/时区、参数、并发/错过策略、下次触发及外部调度同步状态。 | **配置。**每次运行追加 trigger_record；GLOBAL 定义不会把 APP 计划变成 PLATFORM，来源 App 和执行作用域从计划贯穿任务。 | `tenant_id`、`source_app_id`（可空）、`execution_scope` | [ScheduledTaskScheduleEntity](../../backend/saasforge-modules/scheduled-task/src/main/java/io/saasforge/scheduledtask/adapter/persistence/mybatis/schedule/ScheduledTaskScheduleEntity.java#L12)；[ScheduledTaskScheduleService](../../backend/saasforge-modules/scheduled-task/src/main/java/io/saasforge/scheduledtask/core/service/ScheduledTaskScheduleService.java#L73) |
| `scheduled_task_trigger_record` | 保存计划一次手工/定时触发的计划与实际时间、调度节点/去重实例键、作用域、状态、任务、结果摘要和错误。 | **技术过程。**引用 definition/schedule 和可选 async_job；区分计划配置、是否触发成功、任务执行与真实业务结果。 | `tenant_id`、`source_app_id`（可空）、`execution_scope` | [ScheduledTaskTriggerRecordEntity](../../backend/saasforge-modules/scheduled-task/src/main/java/io/saasforge/scheduledtask/adapter/persistence/mybatis/trigger/ScheduledTaskTriggerRecordEntity.java#L12)；[ScheduledTaskTriggerRecordMapper](../../backend/saasforge-modules/scheduled-task/src/main/java/io/saasforge/scheduledtask/adapter/persistence/mybatis/trigger/ScheduledTaskTriggerRecordMapper.java#L22) |

<a id="tables-audit"></a>

### 17. 审计（1 张）

独立中央日志机制与既有历史查询/留存，当前没有业务生产方；行级主体和原生恢复/运行事实独立保留。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `audit_log` | 独立机制保存既有跨能力动作事件、APP/PLATFORM 作用域、可信主体及独立执行来源、资源、结果、追踪和受控 payload/留存信息；当前业务不再追加，未来按[明确用例](../foundation/audit/integration-design.md)接入。 | **日志。**事件 ID 在完整作用域内去重；中央审计与各表维护主体、审核/发布历史互补，不能代替领域状态或原生动作事实。 | `source_app_id`（可空）、`tenant_id`、`execution_scope` | [AuditLogEntity](../../backend/saasforge-modules/audit/src/main/java/io/saasforge/audit/adapter/persistence/mybatis/AuditLogEntity.java#L11)；[AuditLogMapper](../../backend/saasforge-modules/audit/src/main/java/io/saasforge/audit/adapter/persistence/mybatis/AuditLogMapper.java#L19) |

<a id="tables-retention"></a>

2026-10-16：清理目标按资源聚合；`data_retention_hold` 的多个真实保留动作可独立共存和释放。扫描进度复用 `async_job.steps_payload`，不新增进度表，平台总表数不变。阶段、期限、业务秘密销毁和任务恢复边界见[数据留存契约](../foundation/retention/resource-retention.md)。

### 18. 数据留存（1 张）

按资源/范围登记保留冻结，供留存清理链路核验。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `data_retention_hold` | 保存 App/租户内某注册清理目标或具体资源的法律/管理保留原因、有效期、状态和建立/解除主体，阻止合格数据被清理。 | **配置。**Retention 策略/目标来自注册表，清理编排使用 async_job；hold 只限制清理，不保存被保留业务内容或自动把主数据注册为清理目标。 | `app_id`、`tenant_id` | [DataRetentionHoldEntity](../../backend/saasforge-modules/data-retention/runtime/src/main/java/io/saasforge/retention/adapter/persistence/mybatis/DataRetentionHoldEntity.java#L11)；[DataRetentionHoldMapper](../../backend/saasforge-modules/data-retention/runtime/src/main/java/io/saasforge/retention/adapter/persistence/mybatis/DataRetentionHoldMapper.java#L19) |

<a id="tables-sharing"></a>

### 19. 资源分享（1 张）

通用资源分享凭据、访问限制、有效期和撤销状态，供所属模块授权读取。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `resource_share_link` | 保存受控分享 Token 哈希、绑定 App/租户快照、场景、资源编码与精确版本/修订、期限及创建/撤销事实。 | **授权凭据。**resolve 校验 token、场景、类型和有效状态后返回资源引用；资源内容由所属能力读取，分享令牌不等同于登录会话、API Key 或验证码 Grant。 | `app_id`、`tenant_id` | [ResourceShareLinkEntity](../../backend/saasforge-modules/share-link/src/main/java/io/saasforge/sharelink/adapter/persistence/mybatis/ResourceShareLinkEntity.java#L12)；[ResourceShareLinkApplicationService](../../backend/saasforge-modules/share-link/src/main/java/io/saasforge/sharelink/application/ResourceShareLinkApplicationService.java#L100) |

<a id="tables-cache"></a>

### 20. 缓存策略（2 张）

当前已发布策略投影与作用域变更计数；统一内容历史和待发布选择由 Metadata 管理，缓存值不在这两张表。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `cache_policy` | 保存 APP 或显式 GLOBAL 下按场景已经发布的缓存运行策略投影：缓存模式、各层/负缓存 TTL、容量和单条预算、回源开关及维护主体，用于运行策略装载和刷新。<br>**边界：**存的是策略，缓存值、命中计数和节点状态不存此表。 | **配置。**按 metadata_scope/App/scene 区分；编辑/恢复先写 metadata_resource_revision 并 stage metadata_publication_head，publish 才更新本运行投影和 cache_policy_scope_revision。 | `metadata_scope`、`app_id`（可空） | [CachePolicyMapper](../../backend/saasforge-modules/cache/src/main/java/io/saasforge/cache/adapter/persistence/mybatis/CachePolicyMapper.java#L11)；[CachePolicyManagementService](../../backend/saasforge-modules/cache/src/main/java/io/saasforge/cache/application/CachePolicyManagementService.java#L82) |
| `cache_policy_scope_revision` | 保存某 APP/GLOBAL 策略集合的单调修订号、最近关联的元数据修订与变更时间，用于作用域锁、CAS 和跨节点发现需要刷新策略。 | **协调状态。**一个作用域协调多条 cache_policy；不保存单条场景正文，也不等同于策略自身的行版本或内容版本。 | `metadata_scope`、`app_id`（可空） | [CachePolicyScopeRevisionMapper](../../backend/saasforge-modules/cache/src/main/java/io/saasforge/cache/adapter/persistence/mybatis/CachePolicyScopeRevisionMapper.java#L12) |

<a id="tables-metadata"></a>

### 21. 元数据历史、发布、安装与灰度（35 张）

统一内容修订和发布 head/action；跨环境冻结包、目标绑定、候选材料、预检/准备；正式 APPLY/REVERT 回执、准备资源闭包及统一版本路由；报表选版、固定受理与重试由同一 RouteService 管理。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `metadata_environment_binding` | 保存某目标安装的逻辑环境依赖槽、当前绑定修订、维护主体/时间和行版本，用于为可迁移内容选择实际目标资源。<br>**边界：**目标配置身份与安装 ID 是不同概念，不能将绑定修订当执行安装身份。 | **配置。**属于 metadata_release_installation；每次实际绑定内容另存 metadata_environment_binding_revision，绑定集合摘要参与预检/准备一致性。 | `app_id` | [EnvironmentBindingMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/EnvironmentBindingMapper.java#L166)；[ReportReleaseObservationAdapter](../../backend/saasforge-app/src/main/java/io/saasforge/app/metadatarelease/adapter/ReportReleaseObservationAdapter.java#L47) |
| `metadata_environment_binding_revision` | 追加保存一次环境绑定的精确类型化目标资源/版本、配置修订与绑定摘要、真实绑定主体或系统来源，用于冻结与重核目标环境依赖。 | **动作历史。**隶属 metadata_environment_binding，指向所属模块的目标资源/配置身份；当前指针由主表维护，历史修订不被覆盖。 | `app_id` | [EnvironmentBindingMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/EnvironmentBindingMapper.java#L189)；[ReportReleaseObservationAdapter](../../backend/saasforge-app/src/main/java/io/saasforge/app/metadatarelease/adapter/ReportReleaseObservationAdapter.java#L54) |
| `metadata_installation_gate_evidence` | 追加保存材料的 VALIDATION/SECURITY/APPROVAL/PREVIEW 等门禁结果、精确目标和依赖/绑定/文件摘要、验证器版本、真实主体、签发及到期时间和证据正文。<br>**边界：**通用证据不替代真实任务完成、原生审批或当前动作授权；过期和对象漂移阻断使用。 | **技术过程。**属于 metadata_installation_material；准备集合据当前有效证据计算 READY，所属模块仍需消费自己真实的校验/审批/预览事实。 | `app_id` | [InstallationMaterialMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/InstallationMaterialMapper.java#L82) |
| `metadata_installation_material` | 保存一个 artifact 在精确安装/计划/操作租户与目标 owner 下的不可变准备材料、portable/依赖/绑定/文件摘要、准备模式和原始请求人/实际执行者。<br>**边界：**材料冻结不授予当前会话权限；PREPARE 后 INSTALL/RESTORE 仍需重新授权。 | **技术过程。**连接 installation、bundle/artifact、material_dependency、material_file、native_candidate 与 gate_evidence；是各所属服务共同消费的精确准备引用。 | `app_id`、`operation_tenant_id`、`owner_tenant_id`（可空） | [InstallationMaterialMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/InstallationMaterialMapper.java#L34) |
| `metadata_installation_material_dependency` | 保存目标消费者材料到依赖材料的精确引用与原生依赖身份，用于保持跨类型准备闭包和最终依赖选版一致。 | **关联。**连接两条 metadata_installation_material；依赖共享安装/计划，但各自完整材料摘要独立，不强制消费者与提供者摘要相等。 | `app_id` | [InstallationMaterialMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/InstallationMaterialMapper.java#L55) |
| `metadata_installation_material_file` | 保存准备材料的逻辑附件槽到已完成目标传输和实际原生 File ID 的固定关联，用于发布/预览重核文件归属及保护材料依赖。 | **关联。**连接 metadata_installation_material、metadata_release_attachment 和 File 资产；不是 portable 附件描述，也不保存文件字节。 | `app_id` | [InstallationMaterialMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/InstallationMaterialMapper.java#L60)；[ReleaseAttachmentMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/ReleaseAttachmentMapper.java#L81) |
| `metadata_installation_native_candidate` | 保存所属模块返回的实际候选资源/版本、类型化原生修订、候选摘要和完整候选引用，用于精确准备重试及门禁对象匹配。<br>**边界：**原生修订可以是计数器或状态摘要，不能一律解释成数据库 row version。 | **技术过程。**属于 metadata_installation_material；候选正文和 SEALED 生命周期仍由原生模块拥有，preparation 引用完整候选集合。 | `app_id` | [InstallationMaterialMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/InstallationMaterialMapper.java#L70) |
| `metadata_installation_preparation` | 保存每次不可变准备尝试的完整候选集合、required gates、验证结果/证据摘要、准备摘要与实际执行主体/时间，用于重启后恢复准备状态和精确重试。<br>**边界：**任务 SUCCEEDED 不直接推导 READY，审批、预览及验证租约仍按当前事实计算。 | **技术过程。**关联 material 与 native_candidate/gate_evidence；保留原请求人在材料中，重试新增准备事实而非覆盖请求来源。 | `app_id`、`operation_tenant_id` | [InstallationMaterialMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/InstallationMaterialMapper.java#L93) |
| `metadata_installation_selection_action` | 保存采用统一发布头的资源在 INSTALL/RESTORE 时真实选择动作、完整安装/计划/材料、前后发布修订、保留的作者草稿及入口/主体/时间。<br>**边界：**恢复追加动作，不能覆盖旧发布事实或借普通停用伪装撤回。 | **动作历史。**关联 metadata_publication_head 和精确内容修订；消息规则等所属状态事实引用本动作，保持作者草稿和安装选择各自独立。 | `entry_app_id`、`entry_tenant_id` | [MetadataPublicationHeadMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/publication/mybatis/MetadataPublicationHeadMapper.java#L92)；[JdbcMessageInstallationRepository](../../backend/saasforge-modules/notification/src/main/java/io/saasforge/notification/adapter/persistence/jdbc/JdbcMessageInstallationRepository.java#L42) |
| `metadata_native_installation_action` | 保存各原生模块共用的 PREPARE/INSTALL/RESTORE/WITHDRAW 安装动作账本、精确 owner/资源/版本/材料、前后投影、状态摘要、实际主体和入口来源。<br>**边界：**前后投影用于核验当前状态和恢复来源，不是第二套原生版本正文；撤回后原安装资格不能被重复消费。 | **动作历史。**由 JdbcNativeInstallationJournal 精确读取；所属资源正文和生命周期仍在各模块权威表，journal 提供合格安装、恢复和撤出事实。 | `owner_tenant_id`（可空）、`entry_app_id`、`operation_tenant_id` | [JdbcNativeInstallationJournal](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/jdbc/JdbcNativeInstallationJournal.java#L51)；[AgentPublicationSelectionMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/metadata/AgentPublicationSelectionMapper.java#L69) |
| `metadata_publication_action` | 追加保存普通原生发布的精确内容修订、真实发布人、时间与发布计数，用于发布资格、历史审计和引用保护。<br>**边界：**初始化已有指针不补造过去发布人或发布动作。 | **动作历史。**属于 metadata_publication_head，指向 metadata_resource_revision；不保存重复正文，区别于跨环境安装的选择/恢复动作。 | 通过 head_id / metadata_revision_id 继承发布资源作用域。 | [MetadataPublicationHeadMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/publication/mybatis/MetadataPublicationHeadMapper.java#L60) |
| `metadata_publication_head` | 保存精确资源身份的作者草稿修订、当前发布修订和 CAS 计数，用于分离内容编辑与运行生效选择。<br>**边界：**本表是选择协调状态，不保存正文，不把当前内容修订自动当已发布。 | **协调状态。**引用 metadata_resource_revision；真实普通发布追加 metadata_publication_action，安装选择追加 metadata_installation_selection_action。 | `metadata_scope`、`app_id`（可空）、`tenant_id`（可空） | [MetadataPublicationHeadMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/publication/mybatis/MetadataPublicationHeadMapper.java#L43)；[JdbcMessageInstallationRepository](../../backend/saasforge-modules/notification/src/main/java/io/saasforge/notification/adapter/persistence/jdbc/JdbcMessageInstallationRepository.java#L31) |
| `metadata_release_application` | 保存一次整组正式 APPLY/REVERT 的实际请求主体、预览、幂等键/请求摘要、理由、完成时间与结果回执，恢复关联被撤回的原应用。<br>**边界：**REVERT 新增独立记录，不改写原应用或原生历史；应用成功须以真实原生结果和完整回执为准。 | **动作历史。**隶属 installation；逐资源不可变回执在 metadata_release_application_item；所属原生发布/恢复与回执在协调事务中完成。 | `app_id`、`operation_tenant_id`（可空） | [MetadataApplicationMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/MetadataApplicationMapper.java#L47)；[ReleaseInstallationMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/ReleaseInstallationMapper.java#L58) |
| `metadata_release_application_item` | 保存整组正式应用逐项不可变回执：精确源 artifact/owner、目标原生版本、动作、发布前后 head/启停/计数、内容/依赖/绑定摘要和原生修订引用。<br>**边界：**支持 ABSENT/EXISTING/SCOPED_ABSENT/NAMESPACE 等真实目标基线，不用资源名或包摘要代替精确事实。 | **技术过程。**属于 metadata_release_application；由各原生 contributor 的实际结果形成，后续依赖项消费精确前序回执，恢复依据旧回执及当前原生事实。 | `app_id`、`owner_tenant_id`（可空） | [MetadataApplicationMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/MetadataApplicationMapper.java#L60)；[InstalledResourceQueryService](../../backend/saasforge-app/src/main/java/io/saasforge/app/metadatarelease/query/InstalledResourceQueryService.java#L78) |
| `metadata_release_application_preview` | 保存正式 APPLY/REVERT 的不可变预览计划、完整安装摘要、当前目标基线、逐项动作与精确版本、请求主体及到期时间，用于用户确认与正式事务重核。<br>**边界：**这是应用计划预览，不是图表查询预览、PDF 渲染成功或已经应用的证据。 | **技术过程。**属于 installation，REVERT 指向原 application；正式执行生成 metadata_release_application，不凭旧预览跳过当前授权和原生状态校验。 | `app_id`、`operation_tenant_id`（可空） | [MetadataApplicationMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/MetadataApplicationMapper.java#L25) |
| `metadata_release_artifact` | 保存发布包内一个精确资源版本的 portable 正文、scope/来源 App/租户身份、资源码、来源域/版本/摘要，以及环境要求、部署能力和逻辑附件描述。<br>**边界：**portable 源版本与目标原生版本不同；附件描述不等于文件传输完成，也不含源存储位置。 | **版本内容。**隶属 metadata_release_bundle；dependency 描述版本依赖，installation_material 在目标转成实际准备材料，resource_mapping 连接目标原生身份。 | `app_id`、`metadata_scope` | [ReleasePromotionMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/ReleasePromotionMapper.java#L107)；[ReleaseInstallationMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/ReleaseInstallationMapper.java#L204) |
| `metadata_release_attachment` | 保存某安装 artifact 逻辑附件在目标的接收/物化/传输生命周期、租约、错误、精确源/目标 owner 与 File 身份、请求人与实际执行者，用于有界文件传输和受控撤回。<br>**边界：**逻辑描述、传输完成、File 资产状态和后续原生文件绑定分开；材料已引用的文件不得随意撤回。 | **技术过程。**来源描述属于 artifact；完成后经 File 模块存真实资产/绑定，metadata_installation_material_file 引用 AVAILABLE 传输与实际文件。 | `app_id`、`operation_tenant_id`、`owner_tenant_id`（可空） | [ReleaseAttachmentMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/ReleaseAttachmentMapper.java#L85)；[InstallationMaterialMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/InstallationMaterialMapper.java#L62) |
| `metadata_release_bundle` | 保存冻结发布包的根与依赖闭包、协议版本、来源包身份、总摘要、计数及实际源操作主体，用于导出、发送、接收与整体完整性验证。<br>**边界：**冻结包只表达可迁移内容与部署要求，源环境连接/密钥不进入包。 | **版本内容。**关联 metadata_release_origin；逐资源正文在 metadata_release_artifact，依赖边在 metadata_release_dependency；目标安装引用同一个包。 | `app_id` | [ReleasePromotionMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/ReleasePromotionMapper.java#L79)；[ReleaseInstallationMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/ReleaseInstallationMapper.java#L186) |
| `metadata_release_dependency` | 保存发布包闭包中消费者 artifact 到其精确依赖 artifact/资源身份、来源版本和 portable 摘要的有向边，用于拓扑排序与依赖完整性验证。 | **关联。**连接 metadata_release_artifact；区别于原生版本的固定依赖和目标材料依赖，分别表达传输图、所属运行图与目标准备图。 | `app_id` | [ReleasePromotionMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/ReleasePromotionMapper.java#L141)；[ReleaseInstallationMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/ReleaseInstallationMapper.java#L231) |
| `metadata_release_installation` | 保存目标接收的发布包及原始操作租户、绑定集合/内容摘要、计划修订和状态、请求人与执行来源、并发计数及前驱安装变体，用于预检、绑定、异步准备和后续正式应用。<br>**边界：**READY 是精确候选及门禁准备就绪，不能直接当所有资源已当前生效；待审核/预览状态需从当前证据重算。 | **技术过程。**关联 bundle、binding、preflight、step、material 与 release_set；正式发布/恢复另由 application/application_item 记录。 | `app_id`、`operation_tenant_id`（可空） | [ReleaseInstallationMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/ReleaseInstallationMapper.java#L20)；[ReleaseInstallationService](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/core/ReleaseInstallationService.java#L148) |
| `metadata_release_origin` | 保存发布包来源域的稳定编码、域名、展示名、启停及创建/修改主体，用于登记和辨识跨环境输入来源。 | **配置。**由 metadata_release_bundle 引用来源；区别于 metadata_release_target，前者描述来源，后者描述发送目的地和认证配置。 | `app_id` | [ReleasePromotionMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/ReleasePromotionMapper.java#L328) |
| `metadata_release_preflight_snapshot` | 保存一次精确安装计划的不可变预检基线：包、绑定、部署能力、来源映射、目标状态和拓扑摘要及逐项验证证据、报告、主体与时间，用于检测准备前后漂移。 | **技术过程。**属于 metadata_release_installation 的 plan_revision；生成有序 step，安装重检必须与此基线一致，不等同于正式应用预览。 | `app_id` | [ReleaseInstallationMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/ReleaseInstallationMapper.java#L272) |
| `metadata_release_promotion` | 保存源端一次包推送的幂等键、目标身份/安装 ID、发送状态、请求人与实际执行来源，用于重试、回执查询和跨环境传输进度。<br>**边界：**传输成功不等于目标原生当前选择已改变。 | **技术过程。**连接 metadata_release_target、bundle 与远端 metadata_release_installation；接收/准备完成与正式目标 APPLY 分开。 | `app_id` | [ReleasePromotionMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/ReleasePromotionMapper.java#L362) |
| `metadata_release_resource_mapping` | 保存 portable 精确身份和摘要到目标本地资源/原生版本、安装材料、物化与安装摘要的不可变映射，用于依赖解析、复用与运行取精确本地版本。<br>**边界：**存在映射不自动代表当前发布指针或可执行资格，仍须重验所属原生状态与授权。 | **关联。**step 与 release_set_member 引用本映射；原生正文保存在所属模块，本表只证明传输身份如何物化到目标身份。 | `app_id`、`metadata_scope` | [ReleaseInstallationMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/ReleaseInstallationMapper.java#L420)；[ReportRouteResource](../../backend/saasforge-app/src/main/java/io/saasforge/app/metadatarelease/adapter/ReportRouteResource.java) |
| `metadata_release_set` | 保存一次安装准备完成的完整资源集合、域与集合摘要、READY/REVOKED 状态和实际登记来源，用于完整原生安装闭包和 PREPARED 运行资格校验。<br>**边界：**READY 集合表达准备与映射事实，灰度/正式生效还要经过对应原生发布和当前权限门禁。 | **版本内容。**成员由 metadata_release_set_member 关联精确 resource_mapping，通用路由精确引用准备材料与原生版本；正式应用仍保留独立 application。 | `app_id` | [ReleaseInstallationMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/ReleaseInstallationMapper.java#L666)；[ReleaseInstallationService](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/core/ReleaseInstallationService.java#L184) |
| `metadata_release_set_member` | 保存一个发布集合内的资源类型、portable 身份/摘要、本地精确资源/版本和安装摘要，用于完整集合检查及按 Report/Dataset/Metric 解析运行选择。 | **关联。**连接 metadata_release_set 与 metadata_release_resource_mapping，不重新保存 portable 或原生版本正文。 | `app_id` | [ReleaseInstallationMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/ReleaseInstallationMapper.java#L714)；[ReportReleaseObservationAdapter](../../backend/saasforge-app/src/main/java/io/saasforge/app/metadatarelease/adapter/ReportReleaseObservationAdapter.java#L53) |
| `metadata_release_step` | 保存安装准备的逐 artifact 步骤、任务/attempt、PENDING/RUNNING/SUCCEEDED/FAILED、原生映射、时间与错误，用于异步抢占、幂等重试和进度聚合。 | **技术过程。**隶属 installation/计划，连接 resource_mapping 和对应 async_job；步骤成功表示准备结果登记，实际业务发布由所属服务和 application 回执证明。 | `app_id` | [ReleaseInstallationMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/ReleaseInstallationMapper.java#L341)；[EnvironmentBindingMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/mybatis/EnvironmentBindingMapper.java#L65) |
| `metadata_release_target` | 保存跨环境目标编码、环境 ID、目标 App、服务地址、状态、当前安全修订引用和维护事实。旧密文列仅供受控导入。 | **配置。**发布与收据保留原目标身份。 | `app_id` | [ReleaseTargetCredentialSlots](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/releasetarget/ReleaseTargetCredentialSlots.java) |
| `metadata_release_target_credential` | 保存目标待验证候选、实际会话或迁移来源、通过验证的安全修订及凭据绑定。 | **技术过程与配置修订。**绑定动作由 `credential_binding` 单独审计。 | `app_id` | [ManagedReleaseTargets](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/releasetarget/ManagedReleaseTargets.java) |
| `metadata_release_credential_dispatch` | 在派发前登记目标修订、实际操作者、操作、请求地址和所属发布。 | **技术过程。**一次未被确认拒绝的发送继续按原发布对账。 | `app_id` | [ReleaseTargetCredentialAuthority](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/releasetarget/ReleaseTargetCredentialAuthority.java) |
| `metadata_resource_head` | 保存 APP/TENANT/GLOBAL 精确资源身份、当前内容修订指针和 CAS 计数，用于把配置变更串成独立、有序的内容历史链。 | **协调状态。**指向 metadata_resource_revision；当前内容指针不等于 metadata_publication_head 的运行发布指针，也不复制原生已自带版本的资源历史。 | `metadata_scope`、`app_id`（可空）、`tenant_id`（可空） | [MetadataResourceHeadMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatachange/adapter/persistence/mybatis/MetadataResourceHeadMapper.java#L10) |
| `metadata_resource_revision` | 追加保存资源 CREATE/UPDATE/DELETE/RESTORE 或系统 BASELINE 的完整内容快照、摘要、前驱与恢复来源、发生主体/时间及入口上下文，用于历史读取、比较、缓存修订和受控内容恢复。<br>**边界：**不可 UPDATE/DELETE；内容恢复形成新修订，不自动等价于激活、审批、发布或历史运行结果恢复。 | **版本内容。**属于 metadata_resource_head 的精确 scope/App/tenant/type/key 链；某些资源的发布头与动作引用这些内容修订，原生版本化资源由所属版本表作权威来源。 | `metadata_scope`、`app_id`（可空）、`tenant_id`（可空）、`entry_app_id`（可空）、`entry_tenant_id`（可空） | [MetadataRevisionMapper](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatachange/adapter/persistence/mybatis/MetadataRevisionMapper.java#L38)；[MessageEventRuleMapper](../../backend/saasforge-modules/notification/src/main/java/io/saasforge/notification/adapter/persistence/mybatis/MessageEventRuleMapper.java#L21) |
| `metadata_version_route_binding` | 保存首次受理的完整资源身份、执行来源 App/租户、环境、幂等键及请求指纹、真实请求人和冻结的精确版本/摘要/依赖/策略修订。<br>**边界：**PREPARED 必须携带完整类型化准备引用；重试重验原引用权限、撤销和依赖，不重新选版。 | **不可变受理事实。**RouteService.bind 在调用方业务事务登记，与执行共同提交；report_execution 和 FIXED report_schedule 使用完整作用域的逻辑引用关联，由受理服务在同一业务事务校验与冻结。 | 资源 `metadata_scope`、`app_id`、`owner_tenant_id`；执行 `source_app_id`、`tenant_id` | [JdbcRouteStore](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/jdbc/JdbcRouteStore.java)；[RouteService](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/core/routing/RouteService.java) |
| `metadata_version_route_policy` | 保存完整 APP/TENANT/GLOBAL 资源身份的编辑/激活修订、暂停状态与 CAS；稳定版本可缺省，由显式原生当前发布权威解析。<br>**边界：**无可用版本、暂停或资格失效均拒绝，不通过最大版本号推断发布。 | **独立配置。**正文与动作在 route_revision；保存、激活、暂停、回滚和正式应用锁定同一资源根，缺失根使用版本 0 CAS。 | `metadata_scope`、`app_id`、`owner_tenant_id`；GLOBAL 使用空资源 App/租户 | [JdbcRouteStore](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/jdbc/JdbcRouteStore.java)；[RouteService](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/core/routing/RouteService.java) |
| `metadata_version_route_revision` | 追加 SAVE/ACTIVATE/PAUSE/ROLLBACK/WITHDRAW_CANDIDATES/NATIVE_CURRENT 实际动作的完整策略与精确版本快照，记录可信操作主体、独立系统来源、时间和原因。 | **不可变动作历史。**所属 policy 决定完整资源作用域；自动观测使用 SYSTEM 空主体 ID 与明确执行引用，不能覆盖旧动作。 | 通过 `policy_id` 继承完整资源归属 | [JdbcRouteStore](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/adapter/persistence/jdbc/JdbcRouteStore.java)；[RouteObservationService](../../backend/saasforge-modules/metadata/src/main/java/io/saasforge/metadatarelease/core/routing/RouteObservationService.java) |

<a id="tables-exchange"></a>

### 22. 数据交换（20 张）

数据源、Query、导入导出模板的原生根/版本；目标环境连接绑定与安装候选、审核、验证、发布和恢复各自持有事实。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `exchange_data_source` | 保存 App 共享或租户私有数据源的稳定编码、归属、启停状态、当前发布版本指针与父状态 CAS，用于目录、授权和运行解析。<br>**边界：**原生 PLATFORM 表示当前 App 共享资源，不表示全局跨 App。 | **配置。**具体数据库连接、资源白名单、隔离策略和凭据载体属于 exchange_data_source_version；共享数据源的租户准入另存 grant。 | `metadata_scope`、`tenant_id`（可空）、`app_id` | [DataSourceEntity](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/DataSourceEntity.java#L6)；[DataSourceMapper](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/DataSourceMapper.java#L78) |
| `exchange_jdbc_credential_revision` | 将精确外部数据源版本和连接修订关联至固定凭据绑定和目标摘要，安装候选可关联同 App 原配置修订。 | **不可变关联。**按实际会话或离线执行来源记录，运行按现行授权核验。 | `metadata_scope`、`app_id`、`tenant_id`（可空） | [ManagedJdbcCredentials](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/jdbc/ManagedJdbcCredentials.java) |
| `exchange_data_source_config_revision` | 保存目标环境中某数据源精确版本的一次不可变配置捕获：连接快照、配置身份/引用摘要、创建人或离线执行来源和撤销时间，用于安装绑定及固定 Query 的连接恢复。<br>**边界：**与 portable 内容版本分开：新外部修订保存目标环境坐标及逻辑凭据关联，历史密文用于离线导入；撤销后运行和发布均须拒绝。 | **版本内容。**同时关联 exchange_data_source 和 exchange_data_source_version；exchange_query_version_binding 将 Query 固定到本配置修订，环境绑定也引用其身份。 | `metadata_scope`、`app_id`、`tenant_id`（可空） | [DataSourceConfigurationRevisionMapper](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/DataSourceConfigurationRevisionMapper.java#L64)；[QueryVersionBindingMapper](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/QueryVersionBindingMapper.java#L37) |
| `exchange_data_source_tenant_grant` | 保存当前 App 的共享数据源对某租户的显式使用授权、授权人、时间和授权版本，用于共享数据源及其 Query/模板依赖的运行准入。 | **关联。**关联 exchange_data_source 与租户；不复制连接、SQL 或发布内容，撤销 grant 不等于删除数据源。 | `tenant_id` | [DataSourceTenantGrantEntity](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/DataSourceTenantGrantEntity.java#L10)；[DataSourceTenantGrantMapper](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/DataSourceTenantGrantMapper.java#L14) |
| `exchange_data_source_version` | 保存数据源原生版本的数据库类型、连接配置、资源政策、租户隔离模式、CONFIG_REF/MANAGED 凭据选择及历史 ENCRYPTED_DB 导入载体、内容摘要和作者/审核/发布/退役事实，用于连接校验和精确执行。<br>**边界：**CODE 与 ONLINE 来源独立治理；源连接和凭据不进入可迁移正文，安全撤销版本不能因固定引用继续执行。 | **版本内容。**隶属 exchange_data_source；Query 固定引用具体版本，目标环境实际配置快照另由 exchange_data_source_config_revision 冻结。 | 通过 data_source_id 继承 exchange_data_source 的 App/归属。 | [DataSourceVersionEntity](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/DataSourceVersionEntity.java#L7)；[DataSourceVersionMapper](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/DataSourceVersionMapper.java#L23) |
| `exchange_installation_candidate` | 保存数据源、Query、模板三类独立原生 SEALED 候选的完整 owner、原生父/版本、安装/计划/材料、操作租户/step、内容与目标绑定摘要及封存人和时间，用于精确准备重试。<br>**边界：**封存不提交、不审核、不发布，不切换当前指针，不改写作者开放版本。 | **技术过程。**原生正文留在各 exchange_*_version；本表固定候选身份，validation、review、publication 均核对同一引用。 | `app_id`、`owner_tenant_id`（可空）、`operation_tenant_id` | [ExchangeInstallationCandidateMapper](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/ExchangeInstallationCandidateMapper.java#L207) |
| `exchange_installation_candidate_review` | 保存精确安装候选的真实提交、作者/最后编辑人基线与一次批准/驳回决定、审核 authority、例外理由及对象快照，用于独立审核准入。<br>**边界：**普通审核者不得是创建人、最后编辑人或提交人；超管例外保留真实角色、主体与理由。 | **动作历史。**关联 exchange_installation_candidate 和其有效目标验证；批准只记录决定，正式原生发布由 finalizer 与 publication 表完成。 | `app_id`、`owner_tenant_id`（可空）、`operation_tenant_id` | [ExchangeInstallationCandidateMapper](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/ExchangeInstallationCandidateMapper.java#L319) |
| `exchange_installation_file_reservation` | 保存模板准备中针对目标原生版本的临时工作簿文件预留、精确文件租户、请求人、快照与短有效期，用于归档前内部文件预留和重新盖戳。<br>**边界：**最多 600 秒；不允许覆盖已封存或已发布版本，不能替代完成的文件物化事实。 | **技术过程。**关联目标模板资源/版本与实际 File 资产，后续形成封存候选；不进入作者历史或运行选版。 | `app_id` | [ExchangeInstallationCandidateMapper](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/ExchangeInstallationCandidateMapper.java#L110) |
| `exchange_installation_input` | 保存准备过程由所属模块计算的不可变无凭据输入投影和摘要，用于按 preparation key 精确重试并拒绝相同身份下输入漂移。<br>**边界：**不复制源环境凭据、不伪造历史准备输入。 | **技术过程。**与已有 exchange_installation_candidate 在 App、安装、操作租户、类型和版本上相连；动作主体来自真实封存，区别于跨模块 metadata_installation_material。 | `app_id`、`operation_tenant_id` | [ExchangeInstallationCandidateMapper](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/ExchangeInstallationCandidateMapper.java#L136) |
| `exchange_installation_publication` | 保存经独立审核后同一原生版本真实发布的完整候选引用、CURRENT/PINNED 意图、实际发布人/时间以及父选择、启停和作者基线的前后快照。<br>**边界：**CURRENT 显式切换选择，PINNED 保持当前指针/启停；发布不能重新编号或补造旧审批。 | **动作历史。**连接 exchange_installation_candidate/review 与原生版本；Query 配置绑定在同事务登记，restoration 从本表实际前后状态生成计划。 | `app_id`、`owner_tenant_id`（可空）、`operation_tenant_id` | [ExchangeInstallationCandidateMapper](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/ExchangeInstallationCandidateMapper.java#L281)；[TemplateVersionMapper](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/TemplateVersionMapper.java#L27) |
| `exchange_installation_restoration` | 追加保存原生 Exchange 安装的真实恢复/受控撤出动作、恢复计划摘要、实际恢复人和时间、前后状态快照，用于幂等恢复和历史追溯。<br>**边界：**保留旧原生版本 ID、审核者与审核时间；恢复人不能覆盖原审批事实。 | **动作历史。**对应实际 exchange_installation_publication 和合格 restoration_validation，恢复当前旧选择或撤出本次 PINNED 资格。 | `app_id`、`operation_tenant_id` | [ExchangeInstallationCandidateMapper](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/ExchangeInstallationCandidateMapper.java#L100) |
| `exchange_installation_restoration_validation` | 保存恢复前针对真实旧版本、配置、SQL、工作簿和 Handler 进行校验的不可变证据、完整恢复计划摘要、实际验证者与短租约。<br>**边界：**最长 600 秒；空旧选择也明确表达，不虚构旧版本或验证结果。 | **技术过程。**恢复计划来源是 exchange_installation_publication 的实际前后状态，提交恢复由 exchange_installation_restoration 另记。 | `app_id`、`operation_tenant_id` | [ExchangeInstallationCandidateMapper](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/ExchangeInstallationCandidateMapper.java#L76) |
| `exchange_installation_reuse` | 保存数据源、Query、模板精确复用合格既有原生版本的安装选择、完整引用、冻结配置/依赖和选择人快照，用于重复准备和运行绑定核验；包括目标已部署 CODE 内容的受控复用。<br>**边界：**必须指定并重验同一个精确版本及真实目标依赖，不能仅凭相同摘要任选另一版本。 | **技术过程。**与候选安装引用具有相同 owner/安装/计划/材料范围；避免向已有代码版本写入伪造的 ONLINE 作者、审核或配置事实。 | `app_id`、`owner_tenant_id`（可空）、`operation_tenant_id` | [ExchangeInstallationCandidateMapper](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/ExchangeInstallationCandidateMapper.java#L41) |
| `exchange_installation_validation` | 追加保存真实目标连接、SQL/Schema、工作簿或 Handler 校验成功的证据、校验契约、完整候选/绑定摘要、验证人和有效期，用于候选提交、审核与正式发布重核。<br>**边界：**有效期最多 600 秒；技术验证不是审批决定，也不证明已正式发布。 | **技术过程。**精确关联 exchange_installation_candidate；每次重验新增记录而非改写封存/审核对象。 | `app_id`、`owner_tenant_id`（可空）、`operation_tenant_id` | [ExchangeInstallationCandidateMapper](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/ExchangeInstallationCandidateMapper.java#L307) |
| `exchange_query` | 保存 Query 的稳定编码、App/私有租户归属、启停、当前发布版本与父状态 CAS，用于管理入口和已发布查询解析。<br>**边界：**原生 PLATFORM 是 App 共享归属，TENANT 是明确私有归属。 | **配置。**SQL、Schema、安全范围契约和数据源依赖属于 exchange_query_version；原生 Query 的配置绑定另存 exchange_query_version_binding。 | `metadata_scope`、`tenant_id`（可空）、`app_id` | [QueryEntity](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/QueryEntity.java#L6)；[QueryMapper](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/QueryMapper.java#L115) |
| `exchange_query_version` | 保存原生 Query 版本的 SQL、参数/输出 Schema、数据范围与安全契约、精确数据源版本和摘要、行数/超时预算及作者/审核/发布/归档事实，用于校验、Schema 推断和受治理查询执行。<br>**边界：**SEALED 只用于独立安装候选，普通作者历史与执行入口排除；安全撤销与允许既有固定引用的普通退役分开。 | **版本内容。**隶属 exchange_query；BI 数据集与导出模板引用本表精确版本，目标环境连接配置通过 exchange_query_version_binding 固定。 | 通过 query_id 继承 exchange_query 的 App/归属。 | [QueryVersionEntity](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/QueryVersionEntity.java#L7)；[QueryVersionMapper](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/QueryVersionMapper.java#L158) |
| `exchange_query_version_binding` | 保存某原生 Query 版本与精确数据源版本、目标配置修订的不可变绑定摘要及实际绑定主体，用于已发布查询恢复安装中冻结的目标连接。 | **关联。**连接 exchange_query_version 与 exchange_data_source_config_revision；在原生发布事务中登记，不把环境绑定修订 ID 当安装 ID。 | `app_id` | [QueryVersionBindingMapper](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/QueryVersionBindingMapper.java#L30) |
| `exchange_template` | 保存导入/导出模板的稳定编码、方向、App/租户归属、启停与当前发布版本指针，用于模板目录和执行入口。 | **配置。**处理模式、Query/Handler、工作簿与列映射等正文属于 exchange_template_version；不保存一次导入或导出的结果。 | `metadata_scope`、`tenant_id`（可空）、`app_id` | [TemplateEntity](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/TemplateEntity.java#L6)；[TemplateMapper](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/TemplateMapper.java#L76) |
| `exchange_template_version` | 保存模板原生版本的 DIRECT_WRITE/TEMPLATE_FILL/STRICT_TEMPLATE 模式、工作簿逻辑引用、Query 或注册导入 Handler、提交/执行策略、结构定义与预算，以及作者、审核和发布事实。<br>**边界：**STRICT_TEMPLATE 的目标工作簿重新盖戳，原生版本正文不承载真实业务导入主数据。 | **版本内容。**隶属 exchange_template；导出引用精确 Query，导入调用部署的受控 Handler，工作簿由 File 模块保存并校验作用域和绑定；安装审核/发布动作另存统一 Exchange 安装表。 | 通过 template_id 继承 exchange_template 的 App/归属。 | [TemplateVersionEntity](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/TemplateVersionEntity.java#L7)；[TemplateVersionMapper](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/TemplateVersionMapper.java#L23) |
| `exchange_export_acceptance` | 保存导出专用入口的真实受理、精确模板版本和实际任务。 | **不可变技术事实。** | `tenant_id`、`source_app_id` | [ExportAcceptanceMapper](../../backend/saasforge-modules/data-exchange/src/main/java/io/saasforge/dataexchange/adapter/persistence/mybatis/ExportAcceptanceMapper.java) |

<a id="tables-bi"></a>

### 23. BI 数据集、语义、图表与看板（22 张）

数据集固定 Query 版本；维度负责分组/筛选、指标负责聚合；图表/看板保存展示配置。原生封存候选与正式发布/撤回动作分开。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `bi_chart` | 保存 App 内图表的图表编码、名称、说明、启停状态和当前发布版本指针，用于创建、维护、启停与按编码选择已发布资源。 | **配置。**具体图表类型、数据集与维度/指标绑定属于 bi_chart_version；本表供管理目录和运行入口定位。 | `app_id` | [BiChartEntity](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/chart/BiChartEntity.java#L9)；[BiChartMapper](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/chart/BiChartMapper.java#L11) |
| `bi_chart_dimension_binding` | 保存某图表版本使用的精确数据集/维度版本、绑定角色、顺序与时间粒度，用于按轴/分组角色编译和执行图表。 | **关联。**由 bi_chart_version 聚合维护，引用 bi_dimension_version；只表达图表怎样使用维度，维度内容由原生维度版本拥有。 | `app_id` | [BiChartDimensionBindingEntity](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/chart/BiChartDimensionBindingEntity.java#L9)；[BiChartDimensionBindingMapper](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/chart/BiChartDimensionBindingMapper.java#L11) |
| `bi_chart_metric_binding` | 保存某图表版本使用的精确数据集/指标版本、绑定角色和顺序，用于确定图表的数值系列或 KPI。 | **关联。**由 bi_chart_version 聚合维护，引用 bi_metric_version；与维度绑定分开保存数值计算角色。 | `app_id` | [BiChartMetricBindingEntity](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/chart/BiChartMetricBindingEntity.java#L9)；[BiChartMetricBindingMapper](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/chart/BiChartMetricBindingMapper.java#L11) |
| `bi_chart_version` | 保存图表原生内容修订：数据集版本、图表类型、排序、Top N、样式与内容摘要及校验/发布事实；用于图表校验、预览和已发布图表查询。<br>**边界：**作者草稿可编辑；安装 SEALED 候选与正式发布/撤销资格分别管理。创建、最后修改与发布主体是不同事实。 | **版本内容。**隶属 bi_chart，维度和指标明细分别在 bi_chart_dimension_binding/bi_chart_metric_binding；看板组件固定引用图表版本。 | `app_id` | [BiChartVersionEntity](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/chart/BiChartVersionEntity.java#L11)；[BiChartVersionMapper](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/chart/BiChartVersionMapper.java#L10) |
| `bi_chart_version_seal` | 保存跨环境安装准备时独立封存的图表候选引用、计划版本、材料摘要、完整父配置/原生内容快照和真实封存动作，用于精确重试和最终发布核对。<br>**边界：**不消费或改写作者草稿，缺少完整快照的历史记录不得作为可执行准备事实。 | **技术过程。**连接 metadata_release_installation 的精确计划/材料与 bi_chart_version 的 SEALED 候选；候选正文仍属于原生版本表，封存不切换父表当前发布指针。 | `app_id` | [BiChartVersionMapper](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/chart/BiChartVersionMapper.java#L27) |
| `bi_dashboard` | 保存 App 内仪表盘的看板编码、名称、说明、启停、默认看板、展示顺序与当前发布版本指针，用于创建、维护、启停与按编码选择已发布资源。 | **配置。**看板版本组合具体图表组件和过滤器；父表控制 App 内导航和当前看板身份。 | `app_id` | [BiDashboardEntity](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/dashboard/BiDashboardEntity.java#L9)；[BiDashboardMapper](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/dashboard/BiDashboardMapper.java#L11) |
| `bi_dashboard_filter` | 保存看板版本声明的全局过滤控件：键、标签、值类型、操作符、必填、默认值与顺序，用于生成过滤表单和校验用户输入。 | **版本内容。**属于 bi_dashboard_version；只定义过滤器本身，其实际作用到哪些组件、维度或 Query 参数由 bi_dashboard_filter_binding 保存。 | `app_id` | [BiDashboardFilterEntity](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/dashboard/BiDashboardFilterEntity.java#L11)；[BiDashboardFilterMapper](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/dashboard/BiDashboardFilterMapper.java#L11) |
| `bi_dashboard_filter_binding` | 保存看板过滤器对具体组件的作用目标，绑定精确图表/数据集及维度版本，或 Query 参数名，用于把全局筛选输入传给组件查询。 | **关联。**连接 bi_dashboard_filter 与 bi_dashboard_widget；维度目标和 Query 参数目标互斥，不重复保存过滤器定义或图表内容。 | `app_id` | [BiDashboardFilterBindingEntity](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/dashboard/BiDashboardFilterBindingEntity.java#L9)；[BiDashboardFilterBindingMapper](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/dashboard/BiDashboardFilterBindingMapper.java#L11) |
| `bi_dashboard_version` | 保存看板原生内容修订：标题、说明、查看权限、网格布局参数和 GRID/CUSTOM 呈现器契约，以及内容摘要、校验与发布事实；用于看板校验、预览和运行呈现。<br>**边界：**作者草稿可编辑；安装 SEALED 候选与正式发布/撤销资格分别管理。创建、最后修改与发布主体是不同事实。 | **版本内容。**隶属 bi_dashboard；组件、过滤器和过滤目标绑定另存明细表，本表保存版本整体设置；CUSTOM 只能引用已部署的可信呈现器。 | `app_id` | [BiDashboardVersionEntity](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/dashboard/BiDashboardVersionEntity.java#L11)；[BiDashboardVersionMapper](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/dashboard/BiDashboardVersionMapper.java#L13) |
| `bi_dashboard_version_seal` | 保存跨环境安装准备时独立封存的看板候选引用、计划版本、材料摘要、完整父配置/原生内容快照和真实封存动作，用于精确重试和最终发布核对。<br>**边界：**不消费或改写作者草稿，缺少完整快照的历史记录不得作为可执行准备事实。 | **技术过程。**连接 metadata_release_installation 的精确计划/材料与 bi_dashboard_version 的 SEALED 候选；候选正文仍属于原生版本表，封存不切换父表当前发布指针。 | `app_id` | [BiDashboardVersionMapper](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/dashboard/BiDashboardVersionMapper.java#L27) |
| `bi_dashboard_widget` | 保存看板版本中的组件槽位、精确图表版本、网格坐标和尺寸、标题覆盖、可见性、刷新周期与排列顺序，用于布局和逐组件查询。 | **关联。**属于 bi_dashboard_version；引用 bi_chart_version，过滤器到组件的映射由 bi_dashboard_filter_binding 表达。 | `app_id` | [BiDashboardWidgetEntity](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/dashboard/BiDashboardWidgetEntity.java#L9)；[BiDashboardWidgetMapper](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/dashboard/BiDashboardWidgetMapper.java#L11) |
| `bi_dataset` | 保存 App 内数据集的统一逻辑编码、名称、说明、启停状态和当前发布版本指针，用于创建、维护、启停与按编码选择已发布资源。 | **配置。**版本把受治理的 Exchange Query/数据源契约固化成 BI 可查询数据集；本表只管理资源身份与当前选择。 | `app_id` | [BiDatasetEntity](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/dataset/BiDatasetEntity.java#L9)；[BiDatasetMapper](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/dataset/BiDatasetMapper.java#L11) |
| `bi_dataset_version` | 保存数据集的原生内容修订：精确 Exchange Query/数据源版本与摘要、参数/输出 Schema、参数绑定、数据范围执行契约及行数、超时、缓存预算；用于校验、发布和运行查询。<br>**边界：**作者草稿可编辑；安装 SEALED 候选与正式发布/撤销资格分别管理。创建、最后修改与发布主体是不同事实。 | **版本内容。**隶属 bi_dataset；上游是 exchange_query_version/exchange_data_source_version，下游是维度、指标、图表与报表依赖，保存查询契约而非查询结果。 | `app_id` | [BiDatasetVersionEntity](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/dataset/BiDatasetVersionEntity.java#L11)；[BiDatasetVersionMapper](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/dataset/BiDatasetVersionMapper.java#L22) |
| `bi_dataset_version_seal` | 保存跨环境安装准备时独立封存的数据集候选引用、计划版本、材料摘要、完整父配置/原生内容快照和真实封存动作，用于精确重试和最终发布核对。<br>**边界：**不消费或改写作者草稿，缺少完整快照的历史记录不得作为可执行准备事实。 | **技术过程。**连接 metadata_release_installation 的精确计划/材料与 bi_dataset_version 的 SEALED 候选；候选正文仍属于原生版本表，封存不切换父表当前发布指针。 | `app_id` | [BiDatasetVersionMapper](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/dataset/BiDatasetVersionMapper.java#L51) |
| `bi_dimension` | 保存 App 内维度的所属数据集、维度编码、名称、说明、启停状态和当前发布版本指针，用于创建、维护、启停与按编码选择已发布资源。 | **配置。**从数据集列定义分组、时间与筛选语义；具体列和语义保存在 bi_dimension_version，区别于计算数值的指标。 | `app_id` | [BiDimensionEntity](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/semantic/BiDimensionEntity.java#L9)；[BiSemanticMapper](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/semantic/BiSemanticMapper.java#L11) |
| `bi_dimension_version` | 保存维度的原生内容修订：精确数据集版本、来源列、值类型、分类/时间/标识语义、时间粒度与时区、允许过滤操作及格式；用于分析分组、筛选与图表校验。<br>**边界：**作者草稿可编辑；安装 SEALED 候选与正式发布/撤销资格分别管理。创建、最后修改与发布主体是不同事实。 | **版本内容。**隶属 bi_dimension 并绑定 bi_dataset_version；图表和看板过滤绑定引用本表的精确版本，区别于指标聚合配置。 | `app_id` | [BiDimensionVersionEntity](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/semantic/BiDimensionVersionEntity.java#L11)；[BiDimensionVersionMapper](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/semantic/BiDimensionVersionMapper.java#L11) |
| `bi_dimension_version_seal` | 保存跨环境安装准备时独立封存的维度候选引用、计划版本、材料摘要、完整父配置/原生内容快照和真实封存动作，用于精确重试和最终发布核对。<br>**边界：**不消费或改写作者草稿，缺少完整快照的历史记录不得作为可执行准备事实。 | **技术过程。**连接 metadata_release_installation 的精确计划/材料与 bi_dimension_version 的 SEALED 候选；候选正文仍属于原生版本表，封存不切换父表当前发布指针。 | `app_id` | [BiDimensionVersionMapper](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/semantic/BiDimensionVersionMapper.java#L34) |
| `bi_metric` | 保存 App 内指标的所属数据集、指标编码、名称、说明、启停状态和当前发布版本指针，用于创建、维护、启停与按编码选择已发布资源。 | **配置。**具体聚合、结果类型和空值策略保存在 bi_metric_version；与维度的分组/过滤职责不同。 | `app_id` | [BiMetricEntity](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/semantic/BiMetricEntity.java#L9)；[BiMetricMapper](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/semantic/BiMetricMapper.java#L11) |
| `bi_metric_version` | 保存指标的原生内容修订：精确数据集版本、来源列、聚合函数、结果类型、格式与空值政策；用于数值计算、图表呈现和报表编译。<br>**边界：**作者草稿可编辑；安装 SEALED 候选与正式发布/撤销资格分别管理。创建、最后修改与发布主体是不同事实。 | **版本内容。**隶属 bi_metric 并绑定 bi_dataset_version；图表指标绑定和报表依赖引用具体版本，不存运行计算结果。 | `app_id` | [BiMetricVersionEntity](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/semantic/BiMetricVersionEntity.java#L11)；[BiMetricVersionMapper](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/semantic/BiMetricVersionMapper.java#L22) |
| `bi_metric_version_seal` | 保存跨环境安装准备时独立封存的指标候选引用、计划版本、材料摘要、完整父配置/原生内容快照和真实封存动作，用于精确重试和最终发布核对。<br>**边界：**不消费或改写作者草稿，缺少完整快照的历史记录不得作为可执行准备事实。 | **技术过程。**连接 metadata_release_installation 的精确计划/材料与 bi_metric_version 的 SEALED 候选；候选正文仍属于原生版本表，封存不切换父表当前发布指针。 | `app_id` | [BiMetricVersionMapper](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/semantic/BiMetricVersionMapper.java#L51) |
| `bi_native_publication` | 保存 Dataset/Metric/Dimension/Chart/Dashboard 的真实安装发布动作：原生实际版本、候选版本、内容摘要、材料/计划与 CURRENT/PINNED 意图及发布人和时间。<br>**边界：**指定既有版本的精确复用不会凭空补写新的原生发布动作。 | **动作历史。**连接五类原生版本与其封存材料；CURRENT 可推进父指针，PINNED 保留父选择；本表提供安装发布资格，撤销另写 bi_native_publication_withdrawal。 | `app_id` | [BiNativePublicationMapper](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/release/BiNativePublicationMapper.java#L12) |
| `bi_native_publication_withdrawal` | 追加记录原生 BI 安装版本的真实撤销人、时间与理由，用于阻止该版本再次执行、复用或复活。 | **动作历史。**按 App、BI 类型和版本关联 bi_native_publication；保留原发布事实，区别于父资源普通停用或原内容归档。 | `app_id` | [BiNativePublicationMapper](../../backend/saasforge-modules/bi/src/main/java/io/saasforge/bi/adapter/persistence/mybatis/release/BiNativePublicationMapper.java#L27) |

<a id="tables-report"></a>

### 24. 报表（12 张）

定义/原生版本与依赖、编译执行、固定结果快照、导出和调度；跨环境发布与固定依赖选择单独登记。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `report_definition` | 保存 App 内报表的稳定编码、名称、说明、启停/归档、作者草稿和当前发布版本指针及维护审计，用于报表目录、草稿管理和按编码运行选择。 | **配置。**原始定义、编译计划、renderer 和依赖属于 report_version/report_version_dependency；执行和结果按租户另存。 | `app_id` | [ReportDefinitionEntity](../../backend/saasforge-modules/reporting/src/main/java/io/saasforge/reporting/adapter/persistence/mybatis/entity/ReportDefinitionEntity.java#L10)；[ReportDefinitionMapper](../../backend/saasforge-modules/reporting/src/main/java/io/saasforge/reporting/adapter/persistence/mybatis/mapper/ReportDefinitionMapper.java#L28) |
| `report_execution` | 保存租户一次精确报表执行的版本、参数与数据范围/安全/编译摘要、发起人及委托执行身份、异步任务、幂等键、状态、时序和错误，用于提交、Worker、取消和结果管理。<br>**边界：**requested_by 不是 Worker 自身的执行主体；运行恢复和读取须重验当前作用域/权限。 | **运行聚合。**使用不可为空的 route_binding_id 关联首次受理版本；依赖 report_version；成功结果属于 report_result_snapshot，业务引用在 report_runtime_reference，实际 async_job 生命周期与报表执行状态分别校验。 | `source_app_id`、`tenant_id` | [ReportExecutionEntity](../../backend/saasforge-modules/reporting/src/main/java/io/saasforge/reporting/adapter/persistence/mybatis/entity/ReportExecutionEntity.java#L10)；[ReportExecutionMapper](../../backend/saasforge-modules/reporting/src/main/java/io/saasforge/reporting/adapter/persistence/mybatis/mapper/ReportExecutionMapper.java#L18) |
| `report_export` | 保存从固定报表快照生成 XLSX/PDF 等文件的异步导出请求、格式、状态、任务、文件 code/摘要、错误、时序、发起人与业务水印/注释快照。 | **技术过程。**引用 report_result_snapshot；导出 Worker 从已有结果生成文件，经 File 模块保存资产与业务绑定；不再次查询上游产生另一份数据。 | `source_app_id`、`tenant_id` | [ReportExportEntity](../../backend/saasforge-modules/reporting/src/main/java/io/saasforge/reporting/adapter/persistence/mybatis/entity/ReportExportEntity.java#L9)；[ReportExportMapper](../../backend/saasforge-modules/reporting/src/main/java/io/saasforge/reporting/adapter/persistence/mybatis/mapper/ReportExportMapper.java#L11) |
| `report_native_dependency_selection` | 保存一个已安装发布报表对每个精确 Dataset/Metric 版本采用 CURRENT 或 PINNED 的不可变选版事实，用于正式校验、启用、运行和恢复沿用原约束。<br>**边界：**存在安装发布却缺失此集合时拒绝处理，不能降成普通作者出版物；PINNED 依赖也须拒绝撤销版本。 | **关联。**关联 report_native_publication/report_version 与 report_version_dependency 的真实依赖集合；它表达选版意图，依赖正文和版本资格仍由 BI 原生表维护。 | `app_id` | [ReportNativePublicationMapper](../../backend/saasforge-modules/reporting/src/main/java/io/saasforge/reporting/adapter/persistence/mybatis/mapper/ReportNativePublicationMapper.java#L29) |
| `report_native_publication` | 保存报表安装真实发布的实际原生版本、候选版本、定义/编译计划摘要、完整材料/计划、CURRENT/PINNED 意图与发布主体/时间，用于原生发布资格和精确复用。<br>**边界：**指定既有版本的合法复用不创建新的虚构发布事实。 | **动作历史。**关联 report_version 与 seal；依赖选择在 report_native_dependency_selection，撤销动作在 report_native_publication_withdrawal。 | `app_id` | [ReportNativePublicationMapper](../../backend/saasforge-modules/reporting/src/main/java/io/saasforge/reporting/adapter/persistence/mybatis/mapper/ReportNativePublicationMapper.java#L14) |
| `report_native_publication_withdrawal` | 追加记录报表原生安装版本的真实撤销主体、时间与理由，保留原发布事实并阻止再次执行、删除或复活。 | **动作历史。**按 App/版本对应 report_native_publication，原版本推进 WITHDRAWN；与父报表普通停用和内容 ARCHIVED 不同。 | `app_id` | [ReportNativePublicationMapper](../../backend/saasforge-modules/reporting/src/main/java/io/saasforge/reporting/adapter/persistence/mybatis/mapper/ReportNativePublicationMapper.java#L44) |
| `report_result_snapshot` | 保存一次成功执行的不可变结果证据：精确报表/编译/数据范围/安全摘要、manifest、完整或外部化结果引用、正文摘要与创建时间，用于展示、分页、导出和历史溯源。<br>**边界：**快照固定数据与计算基线，但读取/分享/导出仍重新授权；不重新跑查询冒充旧结果。 | **运行聚合。**对应 report_execution 的固定结果；大正文由 ReportSnapshotStore 经 File 模块外部化，report_export 和业务 runtime_reference 保护仍需保留的结果。 | `source_app_id`、`tenant_id` | [ReportResultSnapshotEntity](../../backend/saasforge-modules/reporting/src/main/java/io/saasforge/reporting/adapter/persistence/mybatis/entity/ReportResultSnapshotEntity.java#L10)；[ReportResultSnapshotMapper](../../backend/saasforge-modules/reporting/src/main/java/io/saasforge/reporting/adapter/persistence/mybatis/mapper/ReportResultSnapshotMapper.java#L17) |
| `report_runtime_reference` | 保存外部业务对象 biz_type/biz_id 对某报表执行的绑定动作、实际绑定主体或明确执行来源和时间，用于按业务归属访问固定结果与防止留存清理误删。 | **关联。**关联 report_execution 并保护其 report_result_snapshot/report_export；业务主数据仍归独立业务模块，平台通过端口和逻辑引用协作。 | `source_app_id`、`tenant_id` | [JdbcReportRuntimeReferenceAdapter](../../backend/saasforge-modules/reporting/src/main/java/io/saasforge/reporting/adapter/persistence/reference/JdbcReportRuntimeReferenceAdapter.java#L21)；[ReportResultSnapshotMapper](../../backend/saasforge-modules/reporting/src/main/java/io/saasforge/reporting/adapter/persistence/mybatis/mapper/ReportResultSnapshotMapper.java#L79) |
| `report_schedule` | 保存租户报表定时计划的时区/cron、参数、执行身份、通知/分享政策、FOLLOW/FIXED 选版、调度平台引用、启停和最近执行/快照/触发信息，用于计划维护与定时提交。<br>**边界：**定时触发从持久上下文恢复 App/租户并重新授权，不把计划最后状态当结果成功。 | **配置。**关联 report_definition/report_version、scheduled_task_schedule，FIXED 必须保存真实 metadata_version_route_binding 和精确版本，FOLLOW 在每次触发时选择并冻结执行绑定；真实执行和结果仍在 execution/snapshot。 | `tenant_id`、`source_app_id` | [ReportScheduleEntity](../../backend/saasforge-modules/reporting/src/main/java/io/saasforge/reporting/adapter/persistence/mybatis/entity/ReportScheduleEntity.java#L9)；[ReportScheduleMapper](../../backend/saasforge-modules/reporting/src/main/java/io/saasforge/reporting/adapter/persistence/mybatis/mapper/ReportScheduleMapper.java#L17) |
| `report_version` | 保存报表原生版本的结构化定义、编译计划、两者摘要、呈现器契约、校验报告和创建/修改/发布/归档/封存事实，用于编辑、编译、发布与精确运行。<br>**边界：**SEALED 候选不能执行；WITHDRAWN 撤销版本保留历史并拒绝执行或复活，作者草稿与当前选择独立。 | **版本内容。**隶属 report_definition；固定 Dataset/Metric 与函数/renderer 等依赖快照在 report_version_dependency；安装封存与真实原生发布资格另存 seal/native_publication。 | `app_id` | [ReportVersionEntity](../../backend/saasforge-modules/reporting/src/main/java/io/saasforge/reporting/adapter/persistence/mybatis/entity/ReportVersionEntity.java#L10)；[ReportVersionMapper](../../backend/saasforge-modules/reporting/src/main/java/io/saasforge/reporting/adapter/persistence/mybatis/mapper/ReportVersionMapper.java#L38) |
| `report_version_dependency` | 保存报表版本编译后使用的真实依赖类型、资源/版本身份、契约版本和摘要，用于编译/执行一致性与依赖引用保护。 | **关联。**属于 report_version；记录唯一真实 Dataset/Metric 等依赖事实，不把多个别名重复当不同版本；安装 CURRENT/PINNED 意图另存 report_native_dependency_selection。 | `app_id` | [ReportVersionDependencyEntity](../../backend/saasforge-modules/reporting/src/main/java/io/saasforge/reporting/adapter/persistence/mybatis/entity/ReportVersionDependencyEntity.java#L10)；[ReportVersionDependencyMapper](../../backend/saasforge-modules/reporting/src/main/java/io/saasforge/reporting/adapter/persistence/mybatis/mapper/ReportVersionDependencyMapper.java#L28) |
| `report_version_seal` | 保存跨环境报表独立 SEALED 候选与完整安装/计划/材料、step、安装摘要、父定义快照及真实封存人/时间的固定关系，用于预览和 finalizer 精确消费。<br>**边界：**缺少完整材料/计划/父内容引用的历史 seal 不可消费；不等同于真实发布。 | **技术过程。**关联 metadata_release_installation 和 report_version；正文与编译计划在原生版本表，当前父指针和作者草稿不因准备变化。 | `app_id` | [ReportVersionMapper](../../backend/saasforge-modules/reporting/src/main/java/io/saasforge/reporting/adapter/persistence/mybatis/mapper/ReportVersionMapper.java#L203) |

<a id="tables-ledger"></a>

### 25. 台账快照与溯源（2 张）

固定查询快照与派生阅读视图；框架通过注册数据源读取业务数据，快照不替代业务主表。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `ledger_snapshot` | 保存受限台账查询一次性固定快照、请求摘要/幂等键、发起人和会话、正文摘要及到期时间，用于重复请求、分页、钻取和溯源时保持同一数据基线。<br>**边界：**默认临时读取快照，不能当永久业务归档；当前拒绝过期读取，文档明确尚无物理清理任务。 | **技术过程。**归属可信 source_app_id/tenant_id/requested_by；派生阅读路径保存在 ledger_view，数据来自注册 Ledger 数据源而非框架业务主表。 | `source_app_id`、`tenant_id` | [JdbcLedgerStore](../../backend/saasforge-modules/ledger/src/main/java/io/saasforge/ledger/adapter/persistence/JdbcLedgerStore.java#L31) |
| `ledger_view` | 保存同一台账快照下某钻取路径的派生视图及路径/正文摘要，用于分页重读、继续钻取和回看行级来源。 | **技术过程。**指向 ledger_snapshot；同 App/租户/请求人/快照/路径摘要幂等，视图复用已有固定快照，不重新查询上游业务数据。 | `source_app_id`、`tenant_id` | [JdbcLedgerStore](../../backend/saasforge-modules/ledger/src/main/java/io/saasforge/ledger/adapter/persistence/JdbcLedgerStore.java#L48) |

<a id="tables-ai"></a>

### 26. 模型调用与 Prompt（8 张）

全局和 App 模型配置及修订、用例与 Prompt 配置、调用主记录、每次尝试及调试快照。敏感读取校验当前授权。Prompt 安装撤回保留合格选择证据。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `ai_model_profile` | 保存 App 手动维护和网关全局同步的模型编码、原始模型名、输入能力、Token 限额与启停。 | **可独立维护配置。**记录真实 SYS_USER 和乐观锁版本，同事务产生完整修订。凭据独立管理。 | `APP` 按 App 和编码唯一。 `GLOBAL` 使用空 `app_id`，按网关指纹和编码或模型名唯一。 | [AiModelProfileMapper](../../backend/saasforge-modules/ai/src/main/java/io/saasforge/ai/adapter/persistence/mybatis/AiModelProfileMapper.java) |
| `ai_model_profile_revision` | 保存模型创建、修改、启用、停用的完整结果修订、真实动作人与时间。 | **不可变维护动作。**精确匹配主表作用域、归属、编码和版本。数据库拒绝改写历史或缺少修订的主表变更。 | `APP` 使用非空 `app_id`。 `GLOBAL` 使用空 `app_id` 与网关指纹。 | [AiModelProfileRevision](../../backend/saasforge-modules/ai/src/main/java/io/saasforge/ai/core/AiModelProfileRevision.java) |
| `ai_invocation` | 保存一次同步/异步模型调用的固定用例/模板/模型、业务逻辑引用、请求/响应正文与摘要、提供方回执、重试租约和终态，支持幂等执行与保留清理。<br>**边界：**biz_type/biz_id 为通用业务引用；普通正文按保留策略保存，不能从任务成功推断业务成功。 | **技术过程。**异步时关联 async_job；attempt 保存每次尝试，debug_snapshot 保存准备事实，access_log 保存敏感原文读取。 | `tenant_id`、`source_app_id` | [AiInvocationMapper](../../backend/saasforge-modules/ai/src/main/java/io/saasforge/ai/adapter/persistence/mybatis/AiInvocationMapper.java#L22) |
| `ai_invocation_attempt` | 保存单个 Invocation 每次实际尝试的编号、状态、提供方请求号、安全错误、摘要和耗时，用于辨别重试与结果不确定。 | **技术过程。**归属 ai_invocation；主表是总生命周期，本表是 RUNNING/成功/可重试失败/未知结果的尝试事实。 | `source_app_id`、`tenant_id` | [AiInvocationAttemptMapper](../../backend/saasforge-modules/ai/src/main/java/io/saasforge/ai/adapter/persistence/mybatis/AiInvocationAttemptMapper.java#L14) |
| `ai_invocation_debug_snapshot` | 保存调用准备时的请求摘要及受控调试快照，供诊断当时模板/模型等固定执行事实。 | **技术过程。**invocation_id 指向 ai_invocation；MybatisPlusAiInvocationDebugRepository 与 attempts 配合读写，不是当前配置的再计算结果。 | `source_app_id`、`tenant_id` | [MybatisPlusAiInvocationDebugRepository](../../backend/saasforge-modules/ai/src/main/java/io/saasforge/ai/adapter/persistence/mybatis/MybatisPlusAiInvocationDebugRepository.java#L28)；[AiInvocationDebugSnapshotEntity](../../backend/saasforge-modules/ai/src/main/java/io/saasforge/ai/adapter/persistence/mybatis/AiInvocationDebugSnapshotEntity.java#L11) |
| `ai_prompt_installation_withdrawal` | 保存某次原生安装撤回后用例的精确行 ID/计数器与恢复动作，作为运行选择中的合格逻辑撤出标记。<br>**边界：**区别于普通 disabled 覆盖：合格租户覆盖撤回可恢复 App 共享选择，普通禁用仍屏蔽共享。 | **协调状态。**关联 ai_use_case 与 metadata_native_installation_action；AI Mapper 实际读写此标记并验证归属/计数器。 | `app_id`、`tenant_id`（可空） | [AiPromptInstallationMapper](../../backend/saasforge-modules/ai/src/main/java/io/saasforge/ai/adapter/persistence/mybatis/AiPromptInstallationMapper.java#L31)；[MybatisPlusAiUseCaseRepository](../../backend/saasforge-modules/ai/src/main/java/io/saasforge/ai/adapter/persistence/mybatis/MybatisPlusAiUseCaseRepository.java#L121) |
| `ai_prompt_template` | 保存 App 共享或租户覆盖的分版本系统/用户提示词、变量/output schema、温度和输出上限及草稿/激活/退役状态，用于结构化调用编译。<br>**边界：**已发布/退役正文保留；普通提示词内容与密钥采用不同存储策略。 | **版本内容。**按 app_id、tenant_id、use_case_code 与 ai_use_case 的 active_template_version 配合；历史模板不随当前模型配置改变。 | `tenant_id`（可空）、`app_id` | [AiPromptTemplateMapper](../../backend/saasforge-modules/ai/src/main/java/io/saasforge/ai/adapter/persistence/mybatis/AiPromptTemplateMapper.java#L8) |
| `ai_use_case` | 保存可维护的 AI 用例执行模式、原始输入准入、敏感权限、模型档案、活动模板和启停，用于可信 App/租户解析后续调用配置。<br>**边界：**模型目录按当前 App 的后台配置优先，部署预置为只读补充；保存模型选择不会自动激活提示词或重写历史调用。 | **配置。**连接同作用域 use_case_code 的 ai_prompt_template；显式租户覆盖在同 App 下选择，已创建 Invocation 保留旧快照。 | `tenant_id`（可空）、`app_id` | [MybatisPlusAiUseCaseRepository](../../backend/saasforge-modules/ai/src/main/java/io/saasforge/ai/adapter/persistence/mybatis/MybatisPlusAiUseCaseRepository.java#L44)；[AiUseCaseEntity](../../backend/saasforge-modules/ai/src/main/java/io/saasforge/ai/adapter/persistence/mybatis/AiUseCaseEntity.java#L12) |

<a id="tables-agent"></a>

### 27. Agent、Skill、Capability 与运行（41 张）

定义/草稿/发布内容及组合关系；Thread/Message/Run/Step/Tool/审批/结果/用量；MCP、数据范围会话与安装选择。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `agent_alias` | 保存 Agent 定义的可变执行别名、启停状态及其精确 Release 指针，用于生产提交时解析可执行版本并以版本 CAS 切换。<br>**边界：**别名只能指向可用发布版本，不能以同 code 的最新版本替代已绑定版本。 | **配置。**definition_id 归属 agent_definition，release_id 指向同 App 的 agent_release；区别于冻结版本正文和元数据 CURRENT 选择。 | `app_id`、`tenant_id`（可空） | [AgentAliasMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/metadata/AgentAliasMapper.java#L33) |
| `agent_approval` | 保存一次工具执行的审批单、单人/双人门槛、当前决策计数、冻结参数与资源前置条件，用于暂停 Run、审核和一次性消费批准。<br>**边界：**原始参数按保留期限保存；消费前仍须核对当前权限、参数摘要与资源版本。 | **技术过程。**绑定 agent_run、agent_run_step、agent_tool_call；独立决策事实在 agent_approval_decision，批准不等于工具执行完成。 | `tenant_id`、`source_app_id` | [AgentApprovalMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/governance/AgentApprovalMapper.java#L50) |
| `agent_approval_decision` | 保存审批槽位上每次同意或拒绝的真实审核人、事件幂等键、决策摘要、原因及时间，用于双人审批与决定重放。 | **动作历史。**approval_id 指向 agent_approval；主表保存整体状态，本表保存不可变的独立决策事实。 | `tenant_id`、`source_app_id` | [AgentApprovalDecisionMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/governance/AgentApprovalDecisionMapper.java#L30) |
| `agent_budget_reservation` | 保存 Run、模型轮次或工具调用执行前的额度预占、消费量、预占组、幂等键与结算/释放/不确定状态，防止并发超预算。<br>**边界：**额度单位为轮次、Token、调用、写动作、时间和字节，不能解释为财务金额结算。 | **协调状态。**绑定 agent_run，按 scope 关联 step 或 tool_call；已结算消耗由 agent_usage_ledger 留痕。 | `tenant_id`、`source_app_id` | [AgentBudgetReservationMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/governance/AgentBudgetReservationMapper.java#L37) |
| `agent_capability` | 保存工具能力的稳定编码、名称、类型和目录启停状态，用于能力管理与检索。<br>**边界：**当前数据库能力类型约束为 TOOL；业务规则由执行器或独立业务模块提供。 | **配置。**agent_capability_version 保存真实执行契约；Agent/Skill 绑定精确版本，不直接执行本目录行。 | `app_id`、`tenant_id`（可空） | [AgentCapabilityMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/metadata/AgentCapabilityMapper.java#L32) |
| `agent_capability_version` | 保存能力的精确发布版本、执行目标、输入输出 schema、权限/主体要求、风险审批、幂等重试、费用限额及补偿引用，供网关准入和执行。<br>**边界：**执行目标涵盖本地受信、MCP、受控函数、Sandbox、Workflow；版本存在不证明外部执行目标可用。 | **版本内容。**capability_id 归属 agent_capability；Release/Skill 绑定此版本，补偿指向另一 capability_version。 | `app_id`、`tenant_id`（可空） | [AgentCapabilityVersionMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/metadata/AgentCapabilityVersionMapper.java#L119) |
| `agent_definition` | 保存 Agent 稳定编码、名称、描述、启停和发布序号分配计数，作为配置管理的根对象。 | **配置。**agent_draft 是可编辑内容，agent_release 是冻结版本，agent_alias 是执行选择；本表不保存运行会话。 | `app_id`、`tenant_id`（可空） | [AgentDefinitionMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/metadata/AgentDefinitionMapper.java#L37) |
| `agent_draft` | 保存 Agent Studio 唯一可变草稿的规范正文、摘要、安全概要、基准与物化 Release 引用、mutation 幂等信息，用于 CAS 编辑和预览物化。<br>**边界：**草稿修改不会自动改变生产 alias 或既有 Release。 | **配置。**归属 agent_definition；能力与 Skill 草稿绑定在各自 draft 子表；物化后生成 STAGED agent_release。 | `app_id`、`tenant_id`（可空） | [AgentDraftMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/metadata/AgentDraftMapper.java#L27) |
| `agent_draft_capability` | 保存草稿所选能力精确版本及排序，用于编辑读取、依赖校验和物化白名单。 | **关联。**draft_id 指向 agent_draft，capability_version_id 指向 agent_capability_version；发布冻结结果另存 agent_release_capability。 | `app_id`、`tenant_id`（可空） | [AgentDraftCapabilityMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/metadata/AgentDraftCapabilityMapper.java#L16) |
| `agent_draft_deletion` | 保存删除草稿的精确标识与修订、原因、请求摘要和幂等回执。 | **不可变动作历史。**原草稿删除后仍保留操作主体和版本记录，防止旧编辑请求覆盖重建草稿。 | `app_id`、`tenant_id`（可空）、`operation_tenant_id` | [草稿删除迁移](../../backend/saasforge-app/src/main/resources/db/migration/V20261212220454__agent_draft_deletion.sql) |
| `agent_draft_skill` | 保存草稿引用的精确 Skill Release 及排序，用于编辑读取与递归依赖校验。 | **关联。**关联 agent_draft 与 agent_skill_release；物化后的独立固定引用在 agent_release_skill。 | `app_id`、`tenant_id`（可空） | [AgentDraftSkillMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/metadata/AgentDraftSkillMapper.java#L16) |
| `agent_mcp_auth_binding` | 保存精确连接、规范 Header、认证方式和托管绑定 ID。 | **技术关联。**绑定/解绑主体及材料使用事实保存在通用凭据模块。 | `app_id`、`tenant_id` | [AgentMcpCredentialSlots](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/mcp/AgentMcpCredentialSlots.java) |
| `agent_mcp_capability_snapshot` | 保存某次 MCP 发现的 tools/resources/prompts/resource templates、schema 摘要、成功/失败及发现主体，供能力预览和发布工具时精确校验。<br>**边界：**发现快照是远端能力声明，不能自动降低风险、授权工具或证明实际调用成功。 | **技术过程。**connection_id 与 connection_version_no 绑定 agent_mcp_connection 的当时配置；发布产物进入 agent_capability_version。 | `app_id`、`tenant_id` | [AgentMcpDiscoverySnapshotMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/metadata/AgentMcpDiscoverySnapshotMapper.java#L12) |
| `agent_mcp_connection` | 保存租户/App 的 MCP 连接编码、传输方式、端点、安全修订、出站策略与启停，用于受控发现和调用连接解析。认证 Header 关联单独保存。 | **配置。**发现历史在 agent_mcp_capability_snapshot；工具发布版本冻结连接/发现绑定，运行仍核对当前配置。 | `app_id`、`tenant_id` | [AgentMcpConnectionMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/metadata/AgentMcpConnectionMapper.java#L23) |
| `agent_message` | 保存 Thread 中有序的用户输入与已接受助手消息正文、摘要、数据分类、安全概要和保留期限，用于对话展示、历史读取与运行输入/结果。<br>**边界：**助手消息的 SYSTEM 主体 ID 可为空，执行来源由 Run 保留；正文过期清除后摘要和元数据仍可保留。 | **日志。**thread_id 关联 agent_thread，run_id 关联 agent_run；SDK 内部状态在 scope_session_state，临时输出在 run_event。 | `tenant_id`、`source_app_id` | [AgentMessageMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/runtime/AgentMessageMapper.java#L34) |
| `agent_metadata_installation_publication` | 保存真实 INSTALL 动作与原生精确版本、完整安装材料/计划、CURRENT/PINNED 意图及原选择状态的不可变坐标，供安装核验和撤回恢复。<br>**边界：**不复制原生内容历史；必须绑定真实动作和完整材料，PINNED 与 CURRENT 的恢复边界不同。 | **技术过程。**installation_action_id 关联 metadata_native_installation_action；版本正文与发布/退役主体仍由原生 Agent/Skill/Capability 历史拥有。 | `app_id`、`tenant_id`（可空） | [AgentPublicationSelectionMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/metadata/AgentPublicationSelectionMapper.java#L63) |
| `agent_metadata_publication_selection` | 保存 Agent/Skill/Capability 精确 App/owner/code 的 CURRENT 版本指针、作者不存在标记、协调 revision、选择人/时间或初始化来源，用于当前目录与安装恢复。<br>**边界：**PINNED 安装不移动 CURRENT 或 alias；不通过最大 ACTIVE 版本隐式推断当前版本。 | **协调状态。**parent_id 指向对应原生根，selected_version_id 指向原生版本；publication 保留安装坐标，agent_alias 保持独立执行语义。 | `app_id`、`tenant_id`（可空） | [AgentPublicationSelectionMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/metadata/AgentPublicationSelectionMapper.java#L49) |
| `agent_policy` | 保存 App、租户、特定 Release 或 Capability Version 的分版本执行开关、风险审批下限和各类运行限额，供每次模型/工具执行收敛有效策略。<br>**边界：**策略创建即 ACTIVE，仅允许退役到 RETIRED。有效策略同时叠加平台硬约束与当前 ACTIVE 各层策略，不能把单行限额解释为最终许可。 | **配置。**scope_ref_id 按 policy_scope 指向 Release 或能力版本；实际消耗在 budget_reservation/usage_ledger。 | `app_id`、`tenant_id`（可空） | [AgentPolicyMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/metadata/AgentPolicyMapper.java#L57) |
| `agent_release` | 保存 Agent 的冻结模型/提示词/执行策略正文、内容摘要、发布序号、幂等请求及 STAGED/ACTIVE/RETIRED/ABANDONED 生命周期事实，供标准运行绑定。<br>**边界：**STAGED 用于受限预览；生产执行依赖有效发布版本，不以修改草稿替换历史内容。 | **版本内容。**归属 agent_definition；精确能力、Skill 绑定在 release 子表；alias 与 publication_selection 分别承担执行别名和 CURRENT 选择。 | `app_id`、`tenant_id`（可空） | [AgentReleaseMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/metadata/AgentReleaseMapper.java#L37) |
| `agent_release_capability` | 保存发布版本的有序能力白名单，固定具体 Capability Version，用于发布依赖校验与运行网关允许范围。 | **关联。**连接 agent_release 与 agent_capability_version；区别于可变草稿绑定和 Capability 目录。 | `app_id`、`tenant_id`（可空） | [AgentReleaseCapabilityMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/metadata/AgentReleaseCapabilityMapper.java#L30) |
| `agent_release_skill` | 保存 Agent Release 引用的精确 Skill Release、code、发布号、内容 hash 和排序，供发布闭包校验与原生 Skill 加载。 | **关联。**连接 agent_release 与 agent_skill_release；冻结字段必须与真实依赖一致，不引用同 code 的最新 Skill。 | `app_id`、`tenant_id`（可空） | [AgentReleaseSkillMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/metadata/AgentReleaseSkillMapper.java#L28) |
| `agent_run` | 保存一次 Agent 提交的 Thread/Release/输入、请求幂等摘要、可信身份权限摘要、来源 App、异步任务、期限及状态/终态事实，用于生命周期与恢复。<br>**边界：**当前输出证据不使用本表旧 final_message_id 推断；运行状态、任务状态与业务处理成功需要分别判断。 | **运行聚合。**关联 agent_thread、release、message、run_step、tool_call、approval；权威已接受最终输出在 agent_run_result。 | `tenant_id`、`source_app_id` | [AgentRunMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/runtime/AgentRunMapper.java#L24) |
| `agent_run_event` | 保存 Run 单调序列的生命周期、审批、工具与原生输出观察事件，供前端游标重连、诊断和输出重放。<br>**边界：**safe_payload 可含有期限的输出正文，仍须作用域、来源和当前授权；临时文本不等于最终答案。 | **日志。**关联 run 及可选 step/tool_call/approval；临时输出携带观察/attempt/局部序列，最终结果由 run_result 接受。 | `tenant_id`、`source_app_id` | [AgentRunEventMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/runtime/AgentRunEventMapper.java#L20) |
| `agent_run_replay` | 保存终态源 Run 与新 Run 的 REPLAY/FORK 关系、请求幂等键、真实发起人和时间，用于调试重跑溯源。<br>**边界：**这是新执行，可能再次调用模型/工具；不表示重放旧运行事件或恢复原 SDK 会话。 | **关联。**source_run_id 与 replay_run_id 都关联 agent_run；服务复用原输入或显式新输入，创建新的标准执行。 | `source_app_id`、`tenant_id` | [MybatisAgentRunReplayRepository](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/runtime/MybatisAgentRunReplayRepository.java#L22)；[AgentRunReplayService](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/application/AgentRunReplayService.java#L92) |
| `agent_run_result` | 保存宿主原子接受的最终消息、最后模型观察、SDK session/state revision/turn、最终摘要、接受主体与任务引用，作为完成输出权威。<br>**边界：**接受必须绑定已提交的完整原生状态；区别于 run_event 临时输出和 Run 的旧最终消息字段。 | **技术过程。**精确关联 agent_run、agent_message、MODEL run_step 与 agent_scope_session；引用读取通过此结果核对。 | `tenant_id`、`source_app_id` | [AgentRunResultMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/runtime/AgentRunResultMapper.java#L16) |
| `agent_run_step` | 保存 Run 中 CONTEXT、MODEL、TOOL 步骤的序号、状态、输入输出引用/摘要、时间与终止原因，供执行诊断与模型观察关联。 | **技术过程。**run_id 指向 agent_run；tool_call 与 approval 固定所属步骤，run_result 指向真实 MODEL 观察。 | `tenant_id`、`source_app_id` | [AgentRunStepMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/runtime/AgentRunStepMapper.java#L20) |
| `agent_schedule_binding` | 保存定时任务与 Agent 定义/执行别名、固定输入及可信创建者身份权限摘要的绑定，用于通用调度触发标准 Agent Run。<br>**边界：**触发时重验创建者当前会话与权限并解析 alias；通用任务 SYSTEM requester 不作为 Agent 执行者。 | **关联。**schedule_id 关联 scheduled_task_schedule，definition_id 关联 agent_definition；调度 payload 只携带 binding id。 | `app_id`、`tenant_id` | [JdbcAgentScheduleBindingRepository](../../backend/saasforge-app/src/main/java/io/saasforge/app/agent/schedule/JdbcAgentScheduleBindingRepository.java#L35) |
| `agent_scope_session` | 保存按 App/租户/主体/Thread/Release 固定的 SDK 会话、当前 Run/job、数据库租约与 fence、来源失效和执行阻断事实，保护单写者执行。<br>**边界：**失效或旧 fence 不能继续读写；开始执行后失败/取消可能禁止此会话再次执行。 | **协调状态。**关联 agent_thread、release、active_run；state、workspace 和 source_dependency 由本 session 统一约束。 | `tenant_id`、`source_app_id` | [AgentSessionMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/session/AgentSessionMapper.java#L67) |
| `agent_scope_session_state` | 保存 SDK 命名状态键的规范 payload、摘要、revision/fence、原生 turn、编码版本与 TTL/墓碑，用于持久恢复和完整轮次提交。<br>**边界：**删除保留版本墓碑；只有完整 revision 集合与 turn/suspension manifest 才能支持完成或审批恢复。 | **协调状态。**session_id 关联 agent_scope_session，turn_run_id 关联 Run；来源依赖与租约共同约束读取，不是业务表单。 | `tenant_id`、`source_app_id` | [AgentScopeStateMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/session/AgentScopeStateMapper.java#L42) |
| `agent_scope_source_dependency` | 保存 session/state/workspace 使用的来源种类、ID、版本、消费 Run、发生时间和最早期限的保守依赖集合，用于来源撤权/变更/过期校验。<br>**边界：**SDK 压缩或转存不移除此授权依赖集合；来源失效会增加 fence 并清理派生正文。 | **关联。**关联 agent_scope_session 与 agent_run；来源正文仍在受保护原模块，影响派生 state/workspace/输出访问。 | `tenant_id`、`source_app_id` | [AgentSessionSourceMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/session/AgentSessionSourceMapper.java#L52) |
| `agent_scope_workspace_entry` | 保存 SDK 虚拟 workspace 的 namespace/path、规范载荷、摘要、revision/fence、turn、编码版本和期限/墓碑，用于大工具结果等受控持久内容。 | **协调状态。**session_id 关联 agent_scope_session；来源校验复用 source_dependency；区别于 Sandbox 的物理工作区与文件产物。 | `tenant_id`、`source_app_id` | [AgentScopeWorkspaceMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/session/AgentScopeWorkspaceMapper.java#L42) |
| `agent_skill_definition` | 保存 Skill 稳定编码、名称、描述、启停和发布序号计数，作为可复用 Skill 的管理根。 | **配置。**具体指令、资源和适用条件在 agent_skill_release；被 Agent/其他 Skill 引用的是精确 Release。 | `app_id`、`tenant_id`（可空） | [AgentSkillDefinitionMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/metadata/AgentSkillDefinitionMapper.java#L39) |
| `agent_directory_action` | 保存定义、别名、能力、Skill 目录与 MCP 连接启停时的精确目标、原因、修订、影响计数和幂等回执。 | **动作历史。**仅管理租户中经认证的 SYS_USER 可操作，只允许追加。操作租户和资源归属分开记录，回执按原作用域、操作者和类型核对。 | `app_id`、`tenant_id`（APP 为空）、`operation_tenant_id` | [JdbcAgentDirectoryRepository](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/directory/JdbcAgentDirectoryRepository.java) |
| `agent_lifecycle_action` | 保存 Agent 定义、能力版本的退役和废弃、空资源删除和别名解绑的精确目标、原因、修订、引用快照与幂等回执。 | **不可变动作历史。**仅允许可信管理租户 SYS_USER 追加，资源归属和执行租户独立记录。 | `app_id`、`tenant_id`（APP 为空）、`operation_tenant_id` | [JdbcAgentLifecycleRepository](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/directory/JdbcAgentLifecycleRepository.java) |
| `agent_skill_lifecycle_action` | 保存 Skill 普通退役、安全退役和空目录删除的原生动作事实、原因、预期及结果修订、影响快照与幂等回执。 | **动作历史。**只追加，允许的主体为经认证的 SYS_USER。目录删除后仍按原操作人、操作租户及元数据归属核对，外部回执不含原因和内部影响快照。 | `app_id`、`tenant_id`（APP 为空）、`operation_tenant_id` | [AgentSkillLifecycleMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/metadata/AgentSkillLifecycleMapper.java) |
| `agent_skill_release` | 保存 Skill 的冻结正文、资源引用、适用条件、摘要、幂等请求与发布/退役事实，未发布版本允许显式废弃，用于递归依赖校验和原生 middleware 按需加载。<br>**边界：**可复用内容不直接等于工具授权，加载仍须校验作用域、当前状态、hash 和来源期限。 | **版本内容。**归属 agent_skill_definition；精确能力和 Skill 依赖分别在 release_capability、release_skill；Agent 绑定在 agent_release_skill。 | `app_id`、`tenant_id`（可空） | [AgentSkillReleaseMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/metadata/AgentSkillReleaseMapper.java#L59) |
| `agent_skill_release_capability` | 保存 Skill Release 使用的精确 Capability Version、code/version 与排序，构成可执行依赖闭包。 | **关联。**连接 agent_skill_release 与 agent_capability_version；不是全局能力目录或运行调用记录。 | `app_id`、`tenant_id`（可空） | [AgentSkillReleaseCapabilityMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/metadata/AgentSkillReleaseCapabilityMapper.java#L27) |
| `agent_skill_release_skill` | 保存 Skill Release 依赖的精确其他 Skill Release、编码/发布号及排序，用于递归闭包与循环依赖检查。 | **关联。**同表 release 自关联；Agent 发布与加载校验整条依赖闭包，不通过当前最新版本重建。 | `app_id`、`tenant_id`（可空） | [AgentSkillReleaseSkillMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/metadata/AgentSkillReleaseSkillMapper.java#L27) |
| `agent_thread` | 保存 Agent 对话 Thread 的定义/Release、可信创建主体和认证方式、创建幂等摘要、消息序号及执行用途，用于连续标准提交。<br>**边界：**PRODUCTION、PREVIEW、EVALUATION 等用途影响准入和用量分类，不能混同执行。 | **运行聚合。**message 与 run 归属此 Thread；SDK session 进一步绑定主体与 Release，IM 通过 im_thread_binding 复用。 | `tenant_id`、`source_app_id` | [AgentThreadMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/runtime/AgentThreadMapper.java#L46) |
| `agent_tool_call` | 保存模型要求的一次能力调用：精确能力版本、SDK call id、参数/结果摘要与正文、风险审批、资源前置条件、幂等键、回执和执行状态。<br>**边界：**UNKNOWN/不确定回执不能当作确定失败盲目重试；参数与结果各有独立保留期限。 | **技术过程。**关联 run、TOOL step、capability_version 及 approval；费用结算由 reservation/ledger 承担。 | `tenant_id`、`source_app_id` | [AgentToolCallMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/runtime/AgentToolCallMapper.java#L22) |
| `agent_usage_ledger` | 保存真实 Run、模型或工具消费的不可重复用量事实、单位/数量、预占引用、AI Invocation 和执行用途，用于预算汇总及运维统计。<br>**边界：**是真实可观测消耗，不等于金额账单；PREVIEW/EVALUATION 与生产用途分别统计。 | **日志。**关联 budget_reservation、run/step/tool/capability 和可选 ai_invocation；区别于尚未结算的额度预占。 | `tenant_id`、`source_app_id` | [AgentUsageLedgerMapper](../../backend/saasforge-modules/agent/src/main/java/io/saasforge/agent/adapter/persistence/mybatis/governance/AgentUsageLedgerMapper.java#L20) |

<a id="tables-knowledge"></a>

### 28. 外部知识与长期记忆（不持有本地表）

原知识/记忆表、上下文捕获和接受来源表已退出。通用 Agent 来源依赖继续存在，外部服务适配器需满足[来源和结果契约](../foundation/agent/external-services-contract.md)。

<a id="tables-im"></a>

### 29. IM 渠道与会话（29 张）

渠道、身份/会话绑定、入站事件/收件、标准消息、Agent 派发、对外投递、交互卡和反馈、附件及临时流状态。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `im_action` | 保存某会话中绑定实际 Run/Approval、指定主体和期限的一次性动作引用及 claim 事实，用于审批卡校验和消费。<br>**边界：**动作 ID 不是审批通过事实，决定仍由 Agent 审批服务授权并执行。 | **授权凭据。**关联 im_conversation，run_id/approval_id 逻辑绑定 Agent 治理；卡片消息映射在 im_action_card。 | `tenant_id`、`source_app_id` | [ImActionMapper](../../backend/saasforge-modules/im/src/main/java/io/saasforge/im/adapter/persistence/ImActionMapper.java#L17) |
| `im_action_card` | 保存实际动作卡发布到哪条 IM 消息、发布主体与时间，供动作引用和卡片展示追溯。 | **关联。**action_id 指向 im_action，message_id 指向 im_message；动作授权和审批状态由原表/Agent 保持权威。 | `tenant_id`、`source_app_id` | [ImApprovalBridge](../../backend/saasforge-app/src/main/java/io/saasforge/app/im/agent/ImApprovalBridge.java#L108) |
| `im_attachment_draft` | 保存原生会话内上传附件的服务端草稿、真实申请人和 24 小时有效期，用于附件接受与丢弃的 owner、会话和有效期校验。<br>**边界：**消息接受和丢弃保持真实 owner 及草稿锁；文件读取不再由草稿 owner 或消息可见性授权，File 保留作用域/绑定和生命周期检查。 | **技术过程。**归属 im_conversation；发送后的精确文件/消息绑定在 im_attachment_message，字节由 File 模块拥有。 | `tenant_id`、`source_app_id` | [ImAttachmentDraftService](../../backend/saasforge-app/src/main/java/io/saasforge/app/im/files/ImAttachmentDraftService.java#L60) |
| `im_attachment_message` | 保存已发送附件草稿与消息/file_code 的精确关联及真实关联人/时间，用于按消息可见性授权附件访问。 | **关联。**关联 im_attachment_draft 与 im_message 的实际内容；不是文件元数据/对象字节存储。 | `tenant_id`、`source_app_id` | [ImAttachmentDraftService](../../backend/saasforge-app/src/main/java/io/saasforge/app/im/files/ImAttachmentDraftService.java#L133) |
| `im_binding_history` | 保存外部身份绑定的提议、自助绑定、激活、撤销独立动作和真实 actor/time，用于安全治理追溯。 | **动作历史。**binding_id 关联 im_external_binding；当前绑定行保存状态，本表保留历史决定。 | `tenant_id`、`source_app_id` | [ImConfigurationMapper](../../backend/saasforge-modules/im/src/main/java/io/saasforge/im/adapter/persistence/ImConfigurationMapper.java#L106) |
| `im_channel` | 保存当前租户/App 的原生或签名 HTTP 通道配置、Agent 定义/alias、目的地、收件去重方式和启停，用于入口与投递选择。<br>**边界：**public_key 用于识别通道，签名密钥经独立的两条托管用途关联取用；配置存在不表示通道已满足 readiness。 | **配置。**im_conversation 和 external_binding 归属通道，delivery 使用具体通道；不保存会话消息或提供方执行结果。 | `tenant_id`、`source_app_id` | [ImConfigurationMapper](../../backend/saasforge-modules/im/src/main/java/io/saasforge/im/adapter/persistence/ImConfigurationMapper.java#L20) |
| `im_channel_credential_binding` | 保存渠道入站与出站的当前托管绑定 ID。 | **技术关联。**真实绑定、解绑、迁移和使用主体由通用凭据事实记录。 | `tenant_id`、`source_app_id` | [ImChannelCredentialSlots](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/im/ImChannelCredentialSlots.java) |
| `im_conversation` | 保存通道中的会话身份、外部 key、BOT/WAIT_HUMAN/HUMAN 接管模式、handler、消息序号和当前 dispatch，用于串行编排与人工接管。 | **运行聚合。**关联 im_channel、participant、message 与 active im_dispatch；接管/成员等独立动作留在 im_history。 | `tenant_id`、`source_app_id` | [ImConversationMapper](../../backend/saasforge-modules/im/src/main/java/io/saasforge/im/adapter/persistence/ImConversationMapper.java#L20) |
| `im_delivery` | 保存正式消息向通道外发的幂等键、等待/claim/重试/held/接受/拒绝/未知状态、尝试与回执，用于有限投递和不确定结果恢复。<br>**边界：**UNKNOWN 和 unresolved_acceptance 是提供方结果不确定事实，不能当成确定失败重复发送。 | **技术过程。**关联 conversation、message、dispatch 与 channel；dispatch 管 Agent 执行，本表管外部发送。 | `tenant_id`、`source_app_id` | [ImDeliveryMapper](../../backend/saasforge-modules/im/src/main/java/io/saasforge/im/adapter/persistence/ImDeliveryMapper.java#L22) |
| `im_dispatch` | 保存一条输入消息发起 Agent 的持久派发、真实用户/session/身份引用、外部绑定、Thread/Run、租约重试和取消请求，用于串行消费与重启恢复。 | **技术过程。**关联 im_conversation、im_message、external_binding，运行落到 agent_run；im_delivery 独立负责答案外发。 | `tenant_id`、`source_app_id` | [ImDispatchMapper](../../backend/saasforge-modules/im/src/main/java/io/saasforge/im/adapter/persistence/ImDispatchMapper.java#L19) |
| `im_event` | 保存会话统一游标上的消息、运行、审批、投递和原生流式事件及临时正文/期限，供 SSE 与断线重放。<br>**边界：**读取重验成员、消息可见性与来源授权；过期正文不因游标重放重新暴露。 | **日志。**归属 im_event_cursor；包含真实 run/invocation/attempt/局部 sequence，正式消息仍由 im_message 保存。 | `tenant_id`、`source_app_id` | [ImEventBatchWriter](../../backend/saasforge-app/src/main/java/io/saasforge/app/im/stream/ImEventBatchWriter.java#L80) |
| `im_event_cursor` | 保存每个会话最新统一事件游标，批量写事件时原子分配连续序号，保证前端重连顺序。 | **协调状态。**关联 im_conversation；im_event 是实际事件集合，本表只有协调计数，不存消息正文。 | `tenant_id`、`source_app_id` | [ImEventBatchWriter](../../backend/saasforge-app/src/main/java/io/saasforge/app/im/stream/ImEventBatchWriter.java#L50) |
| `im_external_binding` | 保存外部通道 subject 与实际平台 principal 的待确认/激活/撤销关系、身份快照/session 和各动作主体，用于外部入站可信身份恢复。<br>**边界：**知道 external_subject 或绑定 ID 不等于有效授权，使用前核对当前绑定和平台会话。 | **关联。**归属 im_channel；dispatch 固定引用此绑定，binding_history 保留完整治理动作。 | `tenant_id`、`source_app_id` | [ImConfigurationMapper](../../backend/saasforge-modules/im/src/main/java/io/saasforge/im/adapter/persistence/ImConfigurationMapper.java#L48) |
| `im_feedback_revision` | 保存可读 BOT/HUMAN 答案上的有序反馈修订、评分/原因、真实提交人/session 和操作幂等摘要，用于反馈追溯与诊断。 | **动作历史。**关联同会话 im_message；不覆盖历史反馈，也不自动作为评测输入或训练标注。 | `tenant_id`、`source_app_id` | [ImFeedbackMapper](../../backend/saasforge-modules/im/src/main/java/io/saasforge/im/adapter/persistence/ImFeedbackMapper.java#L23) |
| `im_history` | 保存会话接管、参与关系和其他治理动作的真实 actor、target 和发生时间，用于独立动作审计。 | **动作历史。**conversation_id 归属 im_conversation，target_id 按动作语义引用目标；不同于消息正文与实时 event 游标。 | `tenant_id`、`source_app_id` | [ImConversationMapper](../../backend/saasforge-modules/im/src/main/java/io/saasforge/im/adapter/persistence/ImConversationMapper.java#L75) |
| `im_identity_snapshot` | 保存从可信 AgentRunIdentitySnapshot 捕获的 App/租户/principal/session 与权限身份摘要 JSON，供异步 dispatch 恢复真实执行身份。<br>**边界：**快照不保存 Bearer token；恢复后还须刷新当前会话、成员关系、权限和数据范围。 | **技术过程。**dispatch/external_binding 通过 identity_reference 使用；读取同时限定 scope、principal 与 session。 | `tenant_id`、`source_app_id` | [PersistentImIdentitySnapshotStore](../../backend/saasforge-app/src/main/java/io/saasforge/app/im/security/PersistentImIdentitySnapshotStore.java#L29) |
| `im_inbox` | 保存外部消息 key、指纹、已生成 message/dispatch 与真实接收事实，用于入站签名验证后的幂等接收和重复内容冲突检查。 | **协调状态。**关联 channel、im_message、im_dispatch；不代替消息正文或外发 delivery。 | `tenant_id`、`source_app_id` | [ImMessageMapper](../../backend/saasforge-modules/im/src/main/java/io/saasforge/im/adapter/persistence/ImMessageMapper.java#L34) |
| `im_message` | 保存会话有序 USER/BOT/HUMAN 消息内容、发/收方、公开或指定收件人可见性、held draft、回复与 Run/result 关联，构成正式会话历史。<br>**边界：**BOT/流式临时片段不自动成为正式答案；附件、动作和引用仍各自重新授权。 | **日志。**归属 im_conversation；inbox 负责入站去重，dispatch 负责 Agent 执行，delivery 负责外发，feedback_revision 保存反馈。 | `tenant_id`、`source_app_id` | [ImMessageMapper](../../backend/saasforge-modules/im/src/main/java/io/saasforge/im/adapter/persistence/ImMessageMapper.java#L18) |
| `im_participant` | 保存会话成员的 principal、handler/active 状态、已读序号及绑定/解绑/读取动作主体和时间，用于会话可见性授权。 | **关联。**归属 im_conversation；消息内容在 im_message，完整会话动作在 im_history。 | `tenant_id`、`source_app_id` | [ImConversationMapper](../../backend/saasforge-modules/im/src/main/java/io/saasforge/im/adapter/persistence/ImConversationMapper.java#L48) |
| `im_provider_attachment_inbox` | 暂存已鉴权的供应商附件事件，以及同一路由后续待处理的普通消息。 | **技术过程。**保留原外部事件键、绑定、会话和处理租约。事件信封加密并在处理结束时清除。 | `tenant_id`、`source_app_id` | [ImProviderAttachmentInbox](../../backend/saasforge-app/src/main/java/io/saasforge/app/im/provider/ImProviderAttachmentInbox.java) |
| `im_provider_channel` | 保存 IM 平台的连接方式、账号和群白名单。长期密钥按渠道和用途通过 `credential_binding` 关联通用凭据。 | **独立配置。**真实 SYS_USER 维护；轮询与长连接独占上游账号。 | `tenant_id`、`source_app_id` | [ImProviderStore](../../backend/saasforge-app/src/main/java/io/saasforge/app/im/provider/ImProviderStore.java) |
| `im_provider_dingtalk_card` | 保存原始派发对应的钉钉卡片标识、状态及供应商回执。 | **技术过程。**归属已验证的派发与逻辑 Run，每次供应商操作保留实际尝试标识。 | `tenant_id`、`source_app_id` | [DingTalkCardStore](../../backend/saasforge-app/src/main/java/io/saasforge/app/im/provider/DingTalkCardStore.java) |
| `im_provider_enrollment` | 保存扫码授权的发起会话、接入进度、加密临时授权材料与结果。 | **技术过程。**结束后清除临时授权材料，接入结果关联已创建渠道。 | `tenant_id`、`source_app_id` | [ImProviderEnrollmentService](../../backend/saasforge-app/src/main/java/io/saasforge/app/im/provider/ImProviderEnrollmentService.java) |
| `im_provider_reply_address` | 为原始入站消息保存加密的供应商回复地址。 | **不可变技术事实。**回复时关联原入站消息，密钥重包保持该事实不变。 | `tenant_id`、`source_app_id` | [ImProviderStore](../../backend/saasforge-app/src/main/java/io/saasforge/app/im/provider/ImProviderStore.java) |
| `im_provider_route` | 保存供应商渠道、发送人和话题的当前会话代次。 | **技术过程。**推进代次的来源为同事务提交的系统回执消息。 | `tenant_id`、`source_app_id` | [ImProviderCommands](../../backend/saasforge-app/src/main/java/io/saasforge/app/im/provider/command/ImProviderCommands.java) |
| `im_provider_runtime` | 保存渠道运行租约、平台游标及回调观测。 | **技术过程。**租约代次限制运行时更新及断线续传。 | `tenant_id`、`source_app_id` | [ImProviderRuntime](../../backend/saasforge-app/src/main/java/io/saasforge/app/im/provider/ImProviderRuntime.java) |
| `im_stream_attempt` | 保存每会话 Run/模型 step/invocation attempt 的 ACTIVE/VALIDATED/ABORTED/CANONICAL 状态、最后片段序号、字节数和正文期限，用于原生流式生命周期收敛。<br>**边界：**临时流不能越过来源授权与最终接受边界，断线不自动取消标准 Agent 运行。 | **协调状态。**与 im_event 同步维护；绑定真实 Agent 模型观察，正式答案由 canonical im_message 与 Agent run_result 决定。 | `tenant_id`、`source_app_id` | [ImNativeOutputObserver](../../backend/saasforge-app/src/main/java/io/saasforge/app/im/stream/ImNativeOutputObserver.java#L87) |
| `im_thread_binding` | 保存会话内某 principal 与 Agent Thread 的固定关系、真实关联主体与时间，用于连续对话复用正确执行身份。 | **关联。**关联 im_conversation 与逻辑 agent_thread；dispatch 使用对应 Thread，本表不保存 SDK 状态。 | `tenant_id`、`source_app_id` | [ImDispatchMapper](../../backend/saasforge-modules/im/src/main/java/io/saasforge/im/adapter/persistence/ImDispatchMapper.java#L63) |
| `im_work_job` | 保存 IM dispatch/delivery 工作与当前通用 AsyncJob、generation、真实 requester 的关联，用于同事务投递、校验和恢复替代任务。<br>**边界：**Worker 必须校验当前 job/generation/requester，旧 job 不能重复推进 IM 工作。 | **协调状态。**work_kind/work_id 定位 im_dispatch 或 im_delivery；current_job_id 指向 async_job。 | `tenant_id`、`source_app_id` | [ImDurableWorkScheduler](../../backend/saasforge-app/src/main/java/io/saasforge/app/im/jobs/ImDurableWorkScheduler.java#L73) |

<a id="tables-sandbox"></a>

### 30. Sandbox（16 张）

模板/Profile/Provider Route 与实例分开；操作、进程、回调事件、端口、快照、工作区制品和用量分别记录。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `sandbox_creation_request` | 保存创建请求的 tenant/source App/幂等键、规范请求摘要、预分配 sandbox_id、真实 requester 和执行来源，用于先占位再恢复同一次创建。 | **协调状态。**sandbox_id 对应 sandbox_instance；具体生命周期调用在 sandbox_operation，重复请求必须匹配原摘要。 | `tenant_id`、`source_app_id` | [SandboxInstanceMapper](../../backend/saasforge-modules/sandbox/runtime/src/main/java/io/saasforge/sandbox/adapter/persistence/mybatis/runtime/SandboxInstanceMapper.java#L20) |
| `sandbox_event` | 保存已接受的 Sandbox Provider 事件序列、事件/规范摘要、操作类型、binding/nonce/fence 与 payload，用于操作状态推进与有序查询。<br>**边界：**逻辑沙箱事件不能替代业务状态；旧 generation 或不匹配 binding/fence 不能推进实例。 | **日志。**关联 sandbox_instance 与 operation；provider_inbox 先去重和校验入站身份，本表保存归一事件事实。 | `tenant_id`、`source_app_id` | [SandboxEventEntity](../../backend/saasforge-modules/sandbox/runtime/src/main/java/io/saasforge/sandbox/adapter/persistence/mybatis/runtime/SandboxEventEntity.java#L11)；[MybatisSandboxEventRepository](../../backend/saasforge-modules/sandbox/runtime/src/main/java/io/saasforge/sandbox/adapter/persistence/mybatis/runtime/MybatisSandboxEventRepository.java#L22) |
| `sandbox_execution` | 所属复合原生执行的准备、一次派发、UNKNOWN 和真实实例/进程/操作/读取返回。 | **技术过程。**可信 requester、SYSTEM 执行引用与调用方生命周期分开；回查实际原生结果，不用远程回声推进状态。 | `tenant_id`、`source_app_id` | [JdbcSandboxNativeExecutionRepository](../../backend/saasforge-modules/sandbox/runtime/src/main/java/io/saasforge/sandbox/adapter/persistence/mybatis/runtime/JdbcSandboxNativeExecutionRepository.java) |
| `sandbox_instance` | 保存逻辑 Sandbox 的 tenant/source App/owner、固定模板/profile/route 摘要、Provider binding/物理 Session、生命周期、fence、TTL 和版本，作为隔离执行根。<br>**边界：**普通 binding/session 字段保存 JSON，实际凭据字段加密；逻辑实例与可轮换的物理 Session 有独立生命周期。 | **运行聚合。**操作/进程/事件/端口/快照/产物/用量归属此实例；元数据更新不改写已固定的版本绑定。 | `tenant_id`、`source_app_id` | [SandboxInstanceEntity](../../backend/saasforge-modules/sandbox/runtime/src/main/java/io/saasforge/sandbox/adapter/persistence/mybatis/runtime/SandboxInstanceEntity.java#L12)；[MybatisSandboxInstanceRepository](../../backend/saasforge-modules/sandbox/runtime/src/main/java/io/saasforge/sandbox/adapter/persistence/mybatis/runtime/MybatisSandboxInstanceRepository.java#L49) |
| `sandbox_operation` | 保存 Sandbox 生命周期或交互请求的类型、规范 request/摘要、真实 requester/来源、幂等状态、provider 回执/效果阶段与 fence，用于异步执行和 UNKNOWN 收敛。<br>**边界：**UNKNOWN 不当作失败直接重放；control/data plane 与清理阶段用于恢复真实外部效果。 | **技术过程。**归属 sandbox_instance，关联 AsyncJob；result、process、port lease、snapshot、artifact 是对应具体产物。 | `tenant_id`、`source_app_id` | [SandboxOperationEntity](../../backend/saasforge-modules/sandbox/runtime/src/main/java/io/saasforge/sandbox/adapter/persistence/mybatis/runtime/SandboxOperationEntity.java#L12) |
| `sandbox_operation_result` | 保存某个已执行操作的类型化结果 payload、摘要、可选 process 与创建时间，供命令/文件/交互结果精确查询和幂等返回。 | **技术过程。**关联 sandbox_instance、sandbox_operation 与可选 sandbox_process；操作主表保存生命周期，本表保存结果内容。 | `tenant_id`、`source_app_id` | [SandboxOperationResultMapper](../../backend/saasforge-modules/sandbox/runtime/src/main/java/io/saasforge/sandbox/adapter/persistence/mybatis/runtime/SandboxOperationResultMapper.java#L15) |
| `sandbox_port_lease` | 保存实例某物理 Session/operation 创建的端口访问租约、provider binding/session 摘要和版本、target/期限与撤销事实，用于受控访问和轮换回收。 | **授权凭据。**归属 sandbox_instance 和 operation；物理 Session 轮换按 session version 撤销旧租约，不代表长期公开端口。 | `tenant_id`、`source_app_id` | [SandboxPortLeaseEntity](../../backend/saasforge-modules/sandbox/runtime/src/main/java/io/saasforge/sandbox/adapter/persistence/mybatis/runtime/SandboxPortLeaseEntity.java#L10)；[MybatisSandboxPortLeaseRepository](../../backend/saasforge-modules/sandbox/runtime/src/main/java/io/saasforge/sandbox/adapter/persistence/mybatis/runtime/MybatisSandboxPortLeaseRepository.java#L24) |
| `sandbox_process` | 保存 Provider 进程 ID 与实例/operation/binding 的映射、进程状态、exit_code 和版本，用于查询、控制和未知状态恢复。<br>**边界：**物理 Session 轮换不承诺保留 PID 或进程内存。 | **技术过程。**归属 sandbox_instance，起源为 sandbox_operation；输出结果/工作区产物分别另存，不等于业务任务状态。 | `tenant_id`、`source_app_id` | [SandboxProcessEntity](../../backend/saasforge-modules/sandbox/runtime/src/main/java/io/saasforge/sandbox/adapter/persistence/mybatis/runtime/SandboxProcessEntity.java#L10)；[MybatisSandboxProcessRepository](../../backend/saasforge-modules/sandbox/runtime/src/main/java/io/saasforge/sandbox/adapter/persistence/mybatis/runtime/MybatisSandboxProcessRepository.java#L51) |
| `sandbox_profile` | 保存 GLOBAL/APP 资源配置版本、TTL、网络/后台进程准入、内容摘要、发布/启停及维护主体，用于创建前资源策略解析。<br>**边界：**历史最大版本不代表既有实例正在使用的版本。 | **配置。**sandbox_instance 固定 profile_code/version/digest；模板定义载体，Provider Route 定义执行连接。 | `metadata_scope`、`app_id`（可空） | [SandboxProfileMapper](../../backend/saasforge-modules/sandbox/runtime/src/main/java/io/saasforge/sandbox/adapter/persistence/mybatis/metadata/SandboxProfileMapper.java#L15) |
| `sandbox_provider_inbox` | 保存 Provider 入站事件的 binding/nonce/序列/事件 ID/摘要、operation/fence 和接受事实，用于幂等接收与冲突/陈旧事件拒绝。 | **协调状态。**绑定同作用域 sandbox_instance 与 operation；验证后的归一事件在 sandbox_event，不能只按 provider_event_id 信任回调。 | `tenant_id`、`source_app_id` | [SandboxProviderInboxMapper](../../backend/saasforge-modules/sandbox/runtime/src/main/java/io/saasforge/sandbox/adapter/persistence/mybatis/runtime/SandboxProviderInboxMapper.java#L12) |
| `sandbox_provider_credential` | 关联精确 Provider 路由修订、目标与凭据绑定。管理探测关联真实会话与原始期限。 | **技术关联。**归属与绑定动作分别记录，运行时取用按真实实例、操作及 Job 校验。 | `scope`、`app_id`（GLOBAL 为空）、探测的 `candidate_tenant_id` | [SandboxControlRoutes](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/sandbox/SandboxControlRoutes.java) |
| `sandbox_provider_route` | 保存 GLOBAL/APP 的版本化 Provider code/protocol、固定路由快照/摘要和精确模板绑定及启停发布事实，用于创建或恢复时解析真实执行适配器。<br>**边界：**路由配置不是外部 Provider 可用性证明，需具体适配器与部署验收。 | **配置。**关联 sandbox_template 的 scope/App/code/version/digest；实例冻结实际 route/binding，不随当前配置自动切换。 | `metadata_scope`、`app_id`（可空） | [SandboxProviderRouteMapper](../../backend/saasforge-modules/sandbox/runtime/src/main/java/io/saasforge/sandbox/adapter/persistence/mybatis/metadata/SandboxProviderRouteMapper.java#L15) |
| `sandbox_snapshot` | 保存快照名称、Provider snapshot ID、摘要、状态与版本，跟踪 snapshot 操作的可恢复制品。 | **技术过程。**关联 sandbox_instance 与创建该快照的 sandbox_operation；区别于 Agent SDK 状态和元数据内容历史。 | `tenant_id`、`source_app_id` | [SandboxSnapshotEntity](../../backend/saasforge-modules/sandbox/runtime/src/main/java/io/saasforge/sandbox/adapter/persistence/mybatis/runtime/SandboxSnapshotEntity.java#L10)；[MybatisSandboxSnapshotRepository](../../backend/saasforge-modules/sandbox/runtime/src/main/java/io/saasforge/sandbox/adapter/persistence/mybatis/runtime/MybatisSandboxSnapshotRepository.java#L22) |
| `sandbox_template` | 保存 GLOBAL/APP 的 Sandbox 模板版本、完整 template snapshot、摘要、发布/启停与维护主体，用于选择执行载体和固定模板内容。 | **配置。**sandbox_provider_route 固定精确模板版本，sandbox_instance 保存使用的 code/version/digest；资源准入另由 profile 提供。 | `metadata_scope`、`app_id`（可空） | [SandboxTemplateMapper](../../backend/saasforge-modules/sandbox/runtime/src/main/java/io/saasforge/sandbox/adapter/persistence/mybatis/metadata/SandboxTemplateMapper.java#L15) |
| `sandbox_workspace_artifact` | 保存工作区输入/输出制品的 role/path、受控 file_code、MIME、大小、摘要和产生操作，用于 Sandbox 与 File 模块间的文件溯源。 | **关联。**关联 sandbox_instance 与 operation，实际字节及下载的作用域/绑定校验由 File 模块负责；不等于 SDK 虚拟 workspace_entry。 | `tenant_id`、`source_app_id` | [SandboxWorkspaceArtifactEntity](../../backend/saasforge-modules/sandbox/runtime/src/main/java/io/saasforge/sandbox/adapter/persistence/mybatis/runtime/SandboxWorkspaceArtifactEntity.java#L10)；[MybatisSandboxWorkspaceArtifactRepository](../../backend/saasforge-modules/sandbox/runtime/src/main/java/io/saasforge/sandbox/adapter/persistence/mybatis/runtime/MybatisSandboxWorkspaceArtifactRepository.java#L24) |
| `sandbox_cloud_function_publication` | 记录 Sandbox 路由的确切发布版本、整组函数目标摘要与派发资格。 | **技术事实。** | `app_id` | [CloudFunctionCredentialSlots](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/sandbox/CloudFunctionCredentialSlots.java) |

<a id="tables-managed-function"></a>

### 31. 受控函数路由（4 张）

逻辑函数路由与整组实际执行目标；调用异步结果使用通用 AsyncJob。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `managed_function_route` | 保存受控逻辑函数在 GLOBAL 或 APP 下的路由根、配置版本及维护主体，用于运行时从数据库选择当前有效执行路由。<br>**边界：**显式 GLOBAL 的 app_id 为空；部署 YAML 仅用于缺失全局路由的 bootstrap，不覆盖既有数据库配置。 | **配置。**多个 managed_function_route_target 保存具体目标；函数异步任务结果由通用 async_job 保持权威。 | `app_id`（可空）、`metadata_scope` | [ManagedFunctionRouteEntity](../../backend/saasforge-modules/managed-function/src/main/java/io/saasforge/managedfunction/adapter/persistence/mybatis/ManagedFunctionRouteEntity.java#L11)；[MybatisManagedFunctionRouteRepository](../../backend/saasforge-modules/managed-function/src/main/java/io/saasforge/managedfunction/adapter/persistence/mybatis/MybatisManagedFunctionRouteRepository.java#L42) |
| `managed_function_invocation` | 原生准备、一次派发、UNKNOWN 与原始实际返回；晚回调不恢复调用方状态。 | **技术过程。**可信 requested_by 与 SYSTEM execution_reference 分开；原始身份和返回不可变，不保存 URL/头/令牌。 | `tenant_id`、`source_app_id` | [JdbcManagedFunctionNativeInvocationRepository](../../backend/saasforge-modules/managed-function/src/main/java/io/saasforge/managedfunction/adapter/persistence/mybatis/JdbcManagedFunctionNativeInvocationRepository.java) |
| `managed_function_route_target` | 保存一个逻辑函数的实际候选目标、厂商/传输/同步异步、endpoint/函数定位、权重启停、超时和 Session 路由/控制面档案，用于受控目标分流。<br>**边界：**配置可表达多云目标，实际执行仍受相应 adapter、凭据和厂商 Session 能力支持约束。 | **配置。**route_id 归属 managed_function_route，更新路由时替换整组 target；不保存每次调用/回写记录。 | 通过 route_id 继承 route 的 APP/GLOBAL 作用域。 | [ManagedFunctionRouteTargetEntity](../../backend/saasforge-modules/managed-function/src/main/java/io/saasforge/managedfunction/adapter/persistence/mybatis/ManagedFunctionRouteTargetEntity.java#L10)；[MybatisManagedFunctionRouteRepository](../../backend/saasforge-modules/managed-function/src/main/java/io/saasforge/managedfunction/adapter/persistence/mybatis/MybatisManagedFunctionRouteRepository.java#L196) |
| `managed_function_credential_slot` | 按固定控制面档案修订和用途关联凭据绑定。 | **关联。** | 显式 APP / GLOBAL。 | [CloudFunctionCredentialSlots](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/sandbox/CloudFunctionCredentialSlots.java) |

<a id="tables-external-automation"></a>

### 32. 外部站点账户与认证（2 张）

租户内外部账户的凭据与认证挑战，供受控自动化端口使用。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `external_auth_challenge` | 保存站点任务需要人工认证时的挑战类型、期限、尝试/状态、加密 checkpoint 与回答、密钥版本及真实回答人，用于 MFA 暂停、恢复和清理。<br>**边界：**checkpoint/验证码属于认证材料，按明确密钥版本加密；任务/消费者 ID 不能代替回答主体。 | **技术过程。**关联 external_site_account、job_id 和业务逻辑引用；账户引用通用凭据，本表保存一次认证交互。 | `source_app_id`、`tenant_id` | [ExternalAuthChallengeEntity](../../backend/saasforge-modules/external-automation/src/main/java/io/saasforge/externalautomation/adapter/persistence/mybatis/ExternalAuthChallengeEntity.java#L12)；[ExternalAuthChallengeService](../../backend/saasforge-modules/external-automation/src/main/java/io/saasforge/externalautomation/application/ExternalAuthChallengeService.java#L75) |
| `external_site_account` | 保存 App/租户内外部站点账户的通用 owner、注册站点、别名、登录展示和通用凭据完整身份/验证状态。<br>**边界：**长期材料已迁至 credential；本表仅引用 credentialId/materialVersion/accountBindingGeneration，可附 OAuth connection；owner 与可信维护主体分开。 | **可维护配置。**external_auth_challenge 关联账户和具体 async_job；长期材料由 credential 拥有，owner 与可信维护主体分开，外部站点执行仍由独立执行端完成。 | `app_id`、`tenant_id` | [MybatisPlusExternalSiteAccountRepository](../../backend/saasforge-modules/external-automation/src/main/java/io/saasforge/externalautomation/adapter/persistence/mybatis/MybatisPlusExternalSiteAccountRepository.java#L24)；[ExternalSiteAccountEntity](../../backend/saasforge-modules/external-automation/src/main/java/io/saasforge/externalautomation/adapter/persistence/mybatis/ExternalSiteAccountEntity.java#L13) |

<a id="tables-usage"></a>

### 33. 通用用量（2 张）

模型与 Sandbox 通过公共端口保存真实请求主体、执行引用和类型化指标；Agent 预算账本仍保存其独立核算事实。

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `usage_record` | 保存真实计量请求的来源、资源、执行引用、用途、指纹、请求主体/已知会话和开始/完成状态；初始摘要核对追加幂等。 | **技术过程。**STARTED 只能完成一次；保留中的用量阻止 Sandbox 父资源清理。 | 非空 `source_app_id`、`tenant_id` | [JdbcUsageStore](../../backend/saasforge-modules/usage/src/main/java/io/saasforge/usage/adapter/persistence/JdbcUsageStore.java) |
| `usage_measurement` | 保存指标名称、Long 数量和明确单位；未测量为 NULL，测量为零为 0。 | **计量明细。**按记录/指标唯一，由所属写入路径校验父记录及同 App/租户，删除时显式清理明细；终态不可改写。 | 非空 `source_app_id`、`tenant_id` | [JdbcUsageStore](../../backend/saasforge-modules/usage/src/main/java/io/saasforge/usage/adapter/persistence/JdbcUsageStore.java) |

<a id="tables-credential"></a>

### 34. 通用凭据与 OAuth2（15 张）

所有关联均经同作用域应用事务及所属锁协议验证，无物理外键。密文包装版本与材料语义版本独立；短期材料按期限销毁，UNKNOWN 和不可变历史保留。

| 表 | 用途 | 审计职责 | 作用域 |
|---|---|---|---|
| `credential` | 类型化凭据根、当前材料版本、生命周期与 CAS | 可独立维护配置 | owner_scope、app_id、tenant_id |
| `credential_version` | 只追加的材料版本摘要与真实维护主体，不提供秘密读取 | 不可变版本事实 | owner_scope、app_id、tenant_id |
| `credential_secret` | AES-GCM 长期材料封装与独立密文 CAS | 技术过程 | owner_scope、app_id、tenant_id |
| `credential_key_retirement` | 根密钥退役、固定快照排空和真实执行来源 | PLATFORM 技术协调 | 显式 PLATFORM；无业务 App/租户 |
| `credential_action` | 创建、改名、轮换、状态与导入的真实动作 | 不可变动作历史 | owner_scope、app_id、tenant_id |
| `credential_binding` | 真实注册消费者、用途、目标身份、策略修订、可选固定材料版本与绑定/解绑代次 | 关联动作 | 材料归属与消费者归属各自保存 scope、App 和租户 |
| `credential_use_log` | 单次准入的许可、材料和绑定身份 | 不可变准入事实 | 材料和消费者归属独立于执行 scope、来源 App 和执行租户 |
| `oauth_client_registration` | OAuth 公共端点、认证方式、允许 scope/audience、TLS 绑定与政策代次 | 可独立维护配置 | app_id、tenant_id |
| `oauth_connection` | 命名连接、授权状态和撤销代次，不保存公开可读令牌 | 可独立维护配置 | app_id、tenant_id |
| `oauth_refresh_grant` | 连接级刷新族的密文、代次和独占派发 | 技术过程 | app_id、tenant_id |
| `oauth_token_set` | 精确绑定/scope/audience/TLS/代次缓存的令牌密文 | 技术过程 | app_id、tenant_id |
| `oauth_authorization_attempt` | state/PKCE、两个浏览器证明摘要、短期候选与期限 | 技术过程 | app_id、tenant_id |
| `oauth_token_operation` | 单次原生派发、RETURNED 恢复和 UNKNOWN 终止事实；实际执行超时快照、Worker Job/attempt 与开始/截止时间 | 技术过程，原始请求人与实际执行来源分开 | app_id、tenant_id |
| `credential_import_entry` | 受控离线采用的批次、尝试、来源坐标和修订、目标绑定、非秘密授权摘要及实际执行引用 | 技术过程 | PLATFORM；独立登记来源与目标 TENANT / APP / GLOBAL |
| `credential_adoption_batch` | 批次阶段标识、当前与被取代的尝试、完整清单摘要、验证状态和维护执行来源 | 技术过程 | PLATFORM，无 App / 租户 |

代码依据：[credential 模块](../../backend/saasforge-modules/credential/src/main/java/io/saasforge/credential)、[审计登记](quality-gates-scope.md)、[运维与权限](../security/credential-console.md)。

<a id="tables-http"></a>

### 通用 HTTP 服务商与调用（4 张）

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `http_endpoint_profile` | 保存 App/租户受控 HTTP 端点的 baseUrl、允许路径/方法/Header、内网准入、所绑定的凭据及用途、超时和状态。 | **配置。**被 HTTP 类型任务/计划引用，运行请求须受配置边界限制；不是任意客户端 URL 或外部调用结果记录。 | `app_id`、`tenant_id` | [HttpEndpointProfileEntity](../../backend/saasforge-modules/http-client/src/main/java/io/saasforge/httpclient/adapter/persistence/mybatis/httpprofile/HttpEndpointProfileEntity.java) |
| `http_provider_registration` | 登记 HTTP 服务商目标、认证方案及固定注册修订。 | **配置版本。** | 显式 TENANT / APP / GLOBAL。 | [HttpProviderRegistrations](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/httpprovider/HttpProviderRegistrations.java) |
| `http_provider_credential_binding` | 关联 HTTP 注册修订及对应认证用途的凭据绑定。 | **关联。** | 继承注册归属。 | [HttpProviderRegistrations](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/httpprovider/HttpProviderRegistrations.java) |
| `http_provider_dispatch` | 固化逻辑调用与实际 HTTP 发包准入和结果。 | **技术过程。** | `tenant_id`、`source_app_id`。 | [HttpProviderExecutions](../../backend/saasforge-app/src/main/java/io/saasforge/app/credential/httpprovider/HttpProviderExecutions.java) |

<a id="tables-mcp"></a>

### 入站 MCP Server（3 张）

| 表 | 用途 | 职责及关键关联 | 作用域字段 / 归属 | 代码依据 |
|---|---|---|---|---|
| `mcp_server` | 保存入站 MCP Server 的App、租户归属和启用状态。 | **可维护配置。** | `app_id`、`tenant_id` | [McpServerRepository](../../backend/saasforge-app/src/main/java/io/saasforge/app/mcp/McpServerRepository.java) |
| `mcp_server_tool` | 保存 Server 暴露的精确工具清单。 | **聚合明细。** | `app_id`、`tenant_id` | [McpServerRepository](../../backend/saasforge-app/src/main/java/io/saasforge/app/mcp/McpServerRepository.java) |
| `mcp_server_action` | 保存入站 MCP Server 创建、配置、启停和删除的实际操作主体与版本。 | **动作历史。** | `app_id`、`tenant_id` | [McpServerRepository](../../backend/saasforge-app/src/main/java/io/saasforge/app/mcp/McpServerRepository.java) |

## 现行接入边界

下面是静态读写核对中确认的现行区别。结构基线不包含已退出的本地知识库、长期记忆和评测表，也没有内部上传 grant 表。目录不替代运行链路或实际部署数据库验收。

| 表或结构 | 当前用途边界 |
|---|---|
| `sys_user_login_identifier` | 虽无 Java 表名读写引用，但由 `sys_user` 数据库同步函数/触发器维护，承担统一登录标识冲突约束，不能归入未使用结构。 |
| `metadata_version_route_*` | 统一运行选版权威，报表已实际注册并使用；原生资源显式声明能力，保留其合法 alias/channel/固定版本选择。资源 owner 与执行来源 App/Tenant 分开，缺失资格直接拒绝。 |

## 不计入平台表总数的数据库对象

| 对象 | 类型 | 用途与依据 |
|---|---|---|
| `im_canonical_stream_run` | 视图 | 联结标准 IM BOT 消息、成功 Agent Run、精确 RunResult 与最终 Agent Message，表达标准接受输出关系；生产 [ImEventService](../../backend/saasforge-app/src/main/java/io/saasforge/app/im/stream/ImEventService.java#L142) 用于 SSE 重放，[ImStreamLifecycleReconciliation](../../backend/saasforge-app/src/main/java/io/saasforge/app/im/stream/ImStreamLifecycleReconciliation.java#L23) 用于流生命周期清理判定。[视图定义](../../backend/saasforge-app/src/main/resources/db/migration/V20261117102500__initialize_platform.sql)。 |
| `flyway_schema_history` | Flyway 自管理表 | 记录实际迁移版本、脚本校验和、执行结果等；不由本仓库平台 CREATE TABLE 声明，部署数据库中单独核验。 |

## 普通内容与凭据存储

普通消息、调用、解析候选及运行快照直接保存 JSON 或文本。IM 的 `content` / `body` 和解析候选/阶段输出使用 JSONB。AI/Agent 受控内容保留 JSON TEXT，以保留 SHA-256 校验依赖的精确序列化字节；初始化结构增加 JSON 格式检查。

Sandbox 的 binding/session 保存普通 JSON，`content` 是原始 JSON/text，`credentialFields` 是 Provider 显式声明的凭据字段集合，`credentials` 仅保存这些字段的 AES-GCM 密文。不属于 UTF-8 的不透明 Provider 字节使用显式 BASE64 编码精确保留；编码不进行加密。恢复后在进入 Provider 回调前核对原始字节 SHA-256。端口目标保存普通 JSON。普通文件资产没有 `encryption_mode` 字段。

外部账号和受管 HTTP 使用通用凭据与已授权绑定，OAuth 令牌保存于所属技术过程密文槽；外部 MFA checkpoint/回答继续使用独立短期传输密钥。外部 JDBC、托管通知渠道和跨环境发布使用各自的精确通用凭据关联。运行能力仍需真实目标配置及授权。

## 主体字段索引

以下列出当前完整迁移生效结构的行级维护、动作主体与执行来源字段，便于查表时继续核对真实写入路径。无所列字段不表示免审计：运行身份、会话、父记录、事件上下文及专用日志须按所属契约查阅；本索引也不等于 AUDIT-ACTOR-001 合规结论。

每张平台基表单列一行。任务、会话、父记录和凭据绑定等引用用于追溯来源，不能充当操作人 ID。业务归属、收件人、签署对象和分派对象等字段按各表契约解释。

| 表 | 主体与执行来源字段 |
|---|---|
| `agent_alias` | `created_by`、`updated_by` |
| `agent_approval` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `agent_approval_decision` | `decision_event_id`、`decided_by_type`、`decided_by_id` |
| `agent_budget_reservation` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `agent_capability` | `created_by`、`updated_by` |
| `agent_capability_version` | `created_by`、`retired_by` |
| `agent_definition` | `created_by`、`updated_by` |
| `agent_directory_action` | `actor_type`、`actor_id`、`operation_tenant_id`、`trace_id`、`occurred_at` |
| `agent_lifecycle_action` | `actor_type`、`actor_id`、`operation_tenant_id`、`trace_id`、`occurred_at` |
| `agent_draft` | `created_by`、`updated_by` |
| `agent_draft_deletion` | `actor_type`、`actor_id`、`operation_tenant_id`、`trace_id`、`occurred_at` |
| `agent_draft_capability` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `agent_draft_skill` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `agent_mcp_auth_binding` | 技术关联由 `binding_id` 定位。主体和执行来源通过 credential_binding 与 credential_use_log 表留存。 |
| `agent_mcp_capability_snapshot` | `discovered_by_type`、`discovered_by_id` |
| `agent_mcp_connection` | `created_by_type`、`created_by_id`、`updated_by_type`、`updated_by_id` |
| `agent_message` | `created_by_type`、`created_by_id` |
| `agent_metadata_installation_publication` | `installation_action_id` |
| `agent_metadata_publication_selection` | `selected_by`、`selection_execution_reference` |
| `agent_policy` | `created_by`、`retired_by`、`activated_by` |
| `agent_release` | `created_by`、`published_by`、`retired_by`、`abandoned_by_type`、`abandoned_by_id`、`abandonment_reference` |
| `agent_release_capability` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `agent_release_skill` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `agent_run` | `terminal_actor_id`、`async_job_id`、`principal_type`、`principal_id`、`session_id` |
| `agent_run_event` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `agent_run_replay` | `requested_by_type`、`requested_by_id` |
| `agent_run_result` | `session_id`、`accepted_by_type`、`accepted_by_id`、`async_job_id` |
| `agent_run_step` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `agent_schedule_binding` | `created_by_type`、`created_by_id`、`updated_by_type`、`updated_by_id`、`principal_type`、`principal_id`、`session_id` |
| `agent_scope_session` | `requested_by_type`、`requested_by_id`、`async_job_id`、`invalidation_job_id` |
| `agent_scope_session_state` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `agent_scope_source_dependency` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `agent_scope_workspace_entry` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `agent_skill_definition` | `created_by_type`、`created_by_id`、`updated_by_type`、`updated_by_id` |
| `agent_skill_lifecycle_action` | `actor_type`、`actor_id`、`operation_tenant_id`、`trace_id`、`occurred_at` |
| `agent_skill_release` | `created_by_type`、`created_by_id`、`published_by_type`、`published_by_id`、`retired_by_type`、`retired_by_id` |
| `agent_skill_release_capability` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `agent_skill_release_skill` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `agent_thread` | `created_by_type`、`created_by_id` |
| `agent_tool_call` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `agent_usage_ledger` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `ai_invocation` | `async_job_id`、`native_requested_by_type`、`native_requested_by_id` |
| `ai_invocation_attempt` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `ai_invocation_debug_snapshot` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `ai_model_profile` | `created_by`、`updated_by`；仅可信 SYS_USER 维护。 |
| `ai_model_profile_revision` | `actor_id`、`occurred_at` 为不可变维护动作。另保存结果配置的 `created_by`、`updated_by` 快照。 |
| `ai_prompt_installation_withdrawal` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `ai_prompt_template` | `created_by`、`updated_by` |
| `ai_use_case` | `created_by`、`updated_by` |
| `async_job` | `requested_by_type`、`requested_by_id`、`trigger_reference` |
| `audit_log` | `actor_type`、`actor_id`、`execution_reference`、`actor_name` |
| `auth_external_login_attempt` | `request_reference`、`requested_at` 为匿名请求执行事实；后续 verified_user_id / external_identity_id / verified_authentication_version 为验证结果，不是客户端操作主体。 |
| `auth_refresh_session` | `principal_type` / `principal_id` 表示已认证主体；撤销原因与时间保存实际事件执行引用。origin 与 authentication_version 是认证事实，不替代审计主体。 |
| `auth_refresh_token` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `bi_chart` | `created_by`、`updated_by` |
| `bi_chart_dimension_binding` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `bi_chart_metric_binding` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `bi_chart_version` | `created_by`、`published_by`、`updated_by_type`、`updated_by` |
| `bi_chart_version_seal` | `sealed_by` |
| `bi_dashboard` | `created_by`、`updated_by` |
| `bi_dashboard_filter` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `bi_dashboard_filter_binding` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `bi_dashboard_version` | `created_by`、`published_by`、`updated_by_type`、`updated_by` |
| `bi_dashboard_version_seal` | `sealed_by` |
| `bi_dashboard_widget` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `bi_dataset` | `created_by`、`updated_by` |
| `bi_dataset_version` | `created_by`、`published_by`、`updated_by_type`、`updated_by` |
| `bi_dataset_version_seal` | `sealed_by` |
| `bi_dimension` | `created_by`、`updated_by` |
| `bi_dimension_version` | `created_by`、`published_by`、`updated_by_type`、`updated_by` |
| `bi_dimension_version_seal` | `sealed_by` |
| `bi_metric` | `created_by`、`updated_by` |
| `bi_metric_version` | `created_by`、`published_by`、`updated_by_type`、`updated_by` |
| `bi_metric_version_seal` | `sealed_by` |
| `bi_native_publication` | `published_by` |
| `bi_native_publication_withdrawal` | `withdrawn_by` |
| `cache_policy` | `created_by`、`updated_by` |
| `cache_policy_scope_revision` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `contract_installation_preview_proof` | `execution_reference`、`async_job_id`、`executed_by_type`、`executed_by_id` |
| `contract_installation_preview_request` | `requested_by`、`async_job_id` |
| `contract_instance` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `contract_seal_profile` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `contract_signer_profile` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `contract_signing_entity` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `contract_signing_entity_signer` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `contract_template` | `created_by`、`updated_by` |
| `contract_template_change_log` | `operator_id` |
| `contract_template_entity_option` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `contract_template_installation_candidate` | `prepared_by` |
| `contract_template_seal_option` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `contract_template_signer_option` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `contract_template_signing_policy` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `contract_template_version` | `created_by`、`updated_by`、`published_by`、`retired_by`、`submitted_by` |
| `credential` | `created_by_type`、`created_by_id`、`created_execution_reference`、`created_at`、`updated_by_type`、`updated_by_id`、`updated_execution_reference`、`updated_at`。普通维护为可信 SYS_USER，受控导入或执行为 SYSTEM、空主体 ID 和明确引用。 |
| `credential_action` | `actor_type`、`actor_id`、`execution_reference`、`occurred_at`。不可变维护或动作主体、时间及真实执行引用。 |
| `credential_adoption_batch` | `stage_execution_reference`、`import_execution_reference`、`verify_execution_reference`、`cutover_execution_reference`、`last_failure_execution_reference`、`superseded_execution_reference`。离线导入记录实际执行引用，不伪造创建人。 |
| `credential_binding` | `bound_by_type`、`bound_by_id`、`bound_execution_reference`、`bound_at`、`unbound_by_type`、`unbound_by_id`、`unbound_execution_reference`、`unbound_at`。分别记录绑定和解绑的主体、执行引用及发生时间。 |
| `credential_import_entry` | `upgrade_run_reference`、`verified_at`、`verified_execution_reference`。离线导入记录实际执行引用，不伪造创建人。 |
| `credential_key_retirement` | `execution_reference`、`retired_at`。退役使用真实执行引用，不伪造创建人。 |
| `credential_secret` | `write_execution_reference`。重包、销毁等技术写入记录实际执行来源。 |
| `credential_use_log` | `actor_type`、`actor_id`、`execution_reference`、`occurred_at`。保存准入主体及执行来源。 |
| `credential_version` | `actor_type`、`actor_id`、`execution_reference`、`created_at`。不可变维护或动作主体、时间及真实执行引用。 |
| `data_retention_hold` | `created_by`、`released_by` |
| `document_template` | `created_by_type`、`created_by_id`、`created_execution_reference`、`updated_by_type`、`updated_by_id`、`updated_execution_reference` |
| `document_template_installation_candidate` | `prepared_by` |
| `document_template_installation_transition` | `acted_by` |
| `document_template_installation_validation` | `validated_by` |
| `document_template_mapping` | `created_by_type`、`created_by_id`、`created_execution_reference`、`updated_by_type`、`updated_by_id`、`updated_execution_reference` |
| `document_template_publication_action` | `published_by` |
| `document_template_revision` | `changed_by_type`、`changed_by`、`execution_reference` |
| `esign_callback_record` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `esign_flow` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `esign_provider_seal_binding` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `esign_provider_subject_binding` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `esign_sign_field` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `esign_signer` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `esignbao_execution_pin` | 技术来源或关联字段为 `owner_kind`、`owner_id`、`revision_id`、`binding_id`。 |
| `esignbao_provider_app_grant` | `granted_by_type`、`granted_by_id`、`grant_execution_ref` |
| `esignbao_provider_effect` | `job_id`、`job_attempt`、`requested_by`、`requested_session_id`、`receipt_destroy_execution_ref` |
| `esignbao_provider_revision` | `created_by_type`、`created_by_id`、`registration_execution_ref` |
| `esignbao_provider_selection` | `created_by_type`、`created_by_id`、`updated_by_type`、`updated_by_id`、`execution_reference` |
| `exchange_data_source` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `exchange_data_source_config_revision` | `created_by`、`legacy_import_reference` |
| `exchange_data_source_tenant_grant` | `granted_by` |
| `exchange_data_source_version` | `created_by`、`code_registration_actor_type`、`code_registration_actor_id`、`code_publication_actor_type`、`code_publication_actor_id`、`code_retirement_actor_type`、`code_retirement_actor_id`、`last_edited_by`、`submitted_by`、`approved_by`、`code_registration_execution_ref`、`code_publication_execution_ref`、`code_retirement_execution_ref` |
| `exchange_export_acceptance` | `job_id`、`accepted_by` |
| `exchange_installation_candidate` | `sealed_by` |
| `exchange_installation_candidate_review` | `created_by`、`reviewed_by`、`last_edited_by`、`submitted_by` |
| `exchange_installation_file_reservation` | `reserved_by` |
| `exchange_installation_input` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `exchange_installation_publication` | `published_by` |
| `exchange_installation_restoration` | `restored_by` |
| `exchange_installation_restoration_validation` | `validated_by` |
| `exchange_installation_reuse` | `selected_by` |
| `exchange_installation_validation` | `validated_by` |
| `exchange_jdbc_credential_revision` | 技术来源或关联字段为 `config_revision_id`、`binding_id`。 |
| `exchange_query` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `exchange_query_version` | `created_by`、`code_registration_actor_type`、`code_registration_actor_id`、`code_publication_actor_type`、`code_publication_actor_id`、`code_retirement_actor_type`、`code_retirement_actor_id`、`last_edited_by`、`submitted_by`、`approved_by`、`code_registration_execution_ref`、`code_publication_execution_ref`、`code_retirement_execution_ref` |
| `exchange_query_version_binding` | `bound_by_type`、`bound_by_id` |
| `exchange_template` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `exchange_template_version` | `created_by`、`code_registration_actor_type`、`code_registration_actor_id`、`code_publication_actor_type`、`code_publication_actor_id`、`code_retirement_actor_type`、`code_retirement_actor_id`、`last_edited_by`、`submitted_by`、`approved_by`、`code_registration_execution_ref`、`code_publication_execution_ref`、`code_retirement_execution_ref` |
| `external_auth_challenge` | `job_id`、`answered_by`、`answered_by_type` |
| `external_site_account` | `created_by_type`、`created_by_id`、`updated_by_type`、`updated_by_id`、`updated_execution_reference` |
| `file_asset` | `created_by_type`、`created_by_id`、`object_deletion_job_id` |
| `file_binding` | `bound_by_type`、`bound_by_id`、`bound_execution_reference`、`unbound_by_type`、`unbound_by_id`、`unbound_execution_reference` |
| `file_parse_artifact` | `produced_by_type`、`produced_by_id`、`produced_by_ref` |
| `file_parse_artifact_relation` | `created_by_type`、`created_by_id`、`created_by_ref` |
| `file_parse_candidate_item` | `created_by_type`、`created_by_id`、`created_by_ref`、`updated_by_type`、`updated_by_id`、`updated_by_ref` |
| `file_parse_checkpoint` | `created_by_type`、`created_by_id`、`created_by_ref`、`async_job_id`、`resolved_by_type`、`resolved_by_id`、`resolved_by_ref` |
| `file_parse_debug_case` | `created_by`、`updated_by` |
| `file_parse_debug_case_action` | `action_by`、`action_at` |
| `file_parse_debug_case_revision` | `action_by`、`action_at` |
| `file_parse_debug_ocr_call` | `run_id`、`run_case_id`、`async_job_id`、`execution_reference` |
| `file_parse_debug_run` | `requested_by`、`async_job_id`、`execution_ref`、`cancelled_by`、`retention_cleanup_job_id`、`failure_job_id` |
| `file_parse_debug_run_case` | 技术来源或关联字段为 `run_id`、`revision_id`、`reused_from_run_case_id`。 |
| `file_parse_debug_run_source` | 技术来源或关联字段为 `run_id`、`source_request_id`。 |
| `file_parse_debug_source_pin` | `bound_by_type`、`bound_by_id`、`bound_execution_ref`、`bound_at`、`unbound_by_type`、`unbound_by_id`、`unbound_execution_ref`、`unbound_at` |
| `file_parse_debug_staging` | `run_id`、`async_job_id`、`execution_actor_id`、`execution_reference`、`requested_by`、`cleanup_job_id`、`flow_attempt_id` |
| `file_parse_debug_technical_file` | `run_id`、`execution_reference`、`ai_invocation_id`、`flow_attempt_id` |
| `file_parse_delivery_subscription` | `created_by_type`、`created_by_id`、`created_execution_reference`、`updated_by_type`、`updated_by_id`、`updated_execution_reference` |
| `file_parse_execution_unit` | `requested_by_type`、`requested_by_id`、`executed_by_type`、`executed_by_id`、`execution_ref` |
| `file_parse_failed_diagnostic_evidence` | `request_id`、`stage_receipt_id`、`execution_reference` |
| `file_parse_flow_attempt` | `flow_run_id`、`parent_job_id`、`job_id`、`job_attempt`、`stage_receipt_id`、`executed_by_type`、`executed_by_id`、`execution_ref` |
| `file_parse_flow_decision` | `flow_run_id`、`original_attempt_id`、`occurred_at`、`execution_ref` |
| `file_parse_flow_dependency` | `flow_run_id`、`execution_ref` |
| `file_parse_flow_item` | `flow_run_id`、`execution_ref` |
| `file_parse_flow_node` | `flow_run_id`、`current_job_id`、`execution_ref` |
| `file_parse_flow_run` | `production_request_id`、`debug_run_id`、`parent_job_id`、`requested_by_type`、`requested_by_id`、`requested_by_ref`、`execution_ref` |
| `file_parse_group` | `created_by_type`、`created_by_id`、`created_by_ref`、`updated_by_type`、`updated_by_id`、`updated_by_ref` |
| `file_parse_group_item` | `bound_by_type`、`bound_by_id`、`bound_by_ref` |
| `file_parse_input_item` | `created_by_type`、`created_by_id` |
| `file_parse_issue` | `raised_by_type`、`raised_by_id`、`raised_by_ref` |
| `file_parse_preprocess_unit` | `requested_by_type`、`requested_by_id`、`execution_ref`（独立 SYSTEM 执行来源）、`native_published_by_flow_attempt_id` |
| `file_parse_preprocess_unit_output` | `execution_ref`、`created_at`（不可变成功产物关联动作） |
| `file_parse_profile` | `created_by_type`、`created_by_id`、`created_by_ref`、`updated_by_type`、`updated_by_id`、`updated_by_ref` |
| `file_parse_profile_version` | `created_by_type`、`created_by_id`、`created_by_ref`、`updated_by_type`、`updated_by_id`、`updated_by_ref`、`published_by_type`、`published_by_id`、`published_by_ref` |
| `file_parse_request` | `requested_by_type`、`requested_by_id`、`async_job_id` |
| `file_parse_resource_lease` | `request_id`、`async_job_id`、`execution_ref` |
| `file_parse_resource_pool_state` | `execution_ref` |
| `file_parse_result` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `file_parse_review` | `reviewer_id` |
| `file_parse_stage_receipt` | `async_job_id`、`job_attempt` |
| `file_parse_submission_batch` | `requested_by_type`、`requested_by_id` |
| `file_parse_submission_item` | `async_job_id` |
| `file_parse_tool_debug_artifact` | `requested_by`、`session_id`、`run_id`、`execution_reference` |
| `file_parse_tool_debug_file_staging` | `requested_by`、`session_id`、`run_id`、`async_job_id`、`job_attempt`、`execution_reference`、`cleanup_job_id` |
| `file_parse_tool_debug_native_call` | `requested_by`、`run_id`、`execution_reference` |
| `file_parse_tool_debug_run` | `requested_by`、`session_id`、`async_job_id`、`job_attempt`、`cleanup_job_id` |
| `file_parse_tool_debug_session` | `requested_by` |
| `file_storage_legacy_completion` | `completed_by_type`、`completed_by_id` |
| `file_storage_legacy_pin` | 技术来源或关联字段为 `credential_binding_id`、`file_id`、`target_revision_id`。 |
| `file_storage_target_revision` | `registered_by_type`、`registered_by_id`、`registered_session_id`、`registered_execution_reference` |
| `file_storage_target_selection` | `selected_by_type`、`selected_by_id`、`selected_session_id` |
| `file_storage_write_obligation` | `requested_by_type`、`requested_by_id`、`requested_session_id`、`requested_execution_reference`、`drain_by_type`、`drain_by_id`、`drain_session_id`、`drain_execution_reference`、`observed_by_type`、`observed_by_id`、`observed_session_id`、`observed_execution_reference`、`adopted_by_type`、`adopted_by_id`、`adopted_session_id`、`adopted_execution_reference`、`cleanup_job_id`、`cleaned_job_id` |
| `http_endpoint_profile` | `created_by`、`updated_by`；仅可信 SYS_USER，历史未知主体保留 NULL，见 AUDIT-ACTOR-001。 |
| `http_provider_credential_binding` | 技术来源或关联字段为 `provider_id`、`provider_revision`、`binding_id`。 |
| `http_provider_dispatch` | `execution_ref`、`job_id` |
| `http_provider_registration` | `created_by_type`、`created_by_id`、`creation_execution_ref` |
| `iam_user_directory_sync_item` | `actor_type` 为 SYSTEM，`actor_id` 为空。`execution_reference` 与 `occurred_at` 为不可变实际逐项动作事实。 |
| `iam_user_directory_sync_run` | `requested_by_type`、`requested_by_id`、`requested_execution_reference`、`requested_at` 分别保存发起人或 SYSTEM 触发来源。`execution_reference` 和 `job_id` 用于定位实际任务和执行尝试。 |
| `im_action` | `created_by`、`claimed_by` |
| `im_action_card` | `published_by` |
| `im_attachment_draft` | `requested_by` |
| `im_attachment_message` | `linked_by` |
| `im_binding_history` | `actor_id` |
| `im_channel` | `created_by`、`updated_by` |
| `im_channel_credential_binding` | 技术来源或关联字段为 `channel_id`、`binding_id`。 |
| `im_conversation` | `created_by`、`updated_by_type`、`updated_by` |
| `im_delivery` | `released_by` |
| `im_dispatch` | `requested_by`、`cancel_requested_by`、`session_id`、`identity_reference`、`cancel_session_id`、`cancel_identity_reference` |
| `im_event` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `im_event_cursor` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `im_external_binding` | `bound_by`、`revoked_by`、`identity_reference`、`activated_by` |
| `im_feedback_revision` | `submitted_by`、`session_id` |
| `im_history` | `actor_id` |
| `im_identity_snapshot` | `session_id`、`captured_by` |
| `im_inbox` | `received_by` |
| `im_message` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `im_participant` | `bound_by`、`unbound_by`、`read_by` |
| `im_provider_attachment_inbox` | 外部事件 `message_key`、`external_binding_id`、`external_session_id`，以及租约 `lease_token` |
| `im_provider_channel` | `created_by`、`updated_by` |
| `im_provider_dingtalk_card` | 原派发 `dispatch_id`、`run_id`，以及当前供应商操作尝试 |
| `im_provider_enrollment` | `requested_by`、`requested_session_id` |
| `im_provider_reply_address` | 原入站消息 `input_message_id` |
| `im_provider_route` | 推进会话代次的回执 `advanced_by_message_id` |
| `im_provider_runtime` | 实际运行租约 `lease_token` |
| `im_stream_attempt` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `im_thread_binding` | `bound_by` |
| `im_work_job` | `requested_by`、`current_job_id` |
| `inbox_message` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `ledger_snapshot` | `requested_by`、`request_session_id` |
| `ledger_view` | `requested_by` |
| `managed_function_credential_slot` | `probe_actor_id`、`probe_session_id` |
| `managed_function_invocation` | `job_id`、`job_attempt`、`requested_by_type`、`requested_by_id`、`execution_reference` |
| `managed_function_route` | `created_by`、`updated_by` |
| `managed_function_route_target` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `mcp_server` | `created_by`、`updated_by` |
| `mcp_server_action` | `actor_id`、`occurred_at` |
| `mcp_server_tool` | 技术来源或关联字段为 `server_id`、`tool_name`。 |
| `message_channel_account` | `created_by`、`updated_by` |
| `message_delivery` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `message_event_rule` | `created_by`、`updated_by` |
| `message_request` | `created_by_type`、`created_by_id`、`execution_reference` |
| `message_rule_installation_status` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `message_template` | `published_by`、`created_by`、`updated_by` |
| `message_template_installation_publication` | `published_by_type`、`published_by_id` |
| `messaging_async_job_target` | 技术来源或关联字段为 `job_id`、`execution_scope`、`trace_id`、`accepted_at`。 |
| `messaging_binding` | `created_by`、`updated_by` |
| `messaging_binding_revision` | `changed_by` |
| `messaging_broker_credential_revision` | 技术来源或关联字段为 `connection_revision_id`、`binding_id`。 |
| `messaging_configuration_action` | `actor_id`、`operation_app_id`、`operation_tenant_id`、`occurred_at` |
| `messaging_connection` | `created_by`、`updated_by` |
| `messaging_connection_revision` | `changed_by` |
| `messaging_consume_log` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `messaging_outbox_message` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `messaging_subscription` | `created_by`、`updated_by` |
| `messaging_subscription_observation` | 技术来源或关联字段为 `subscription_revision_id`、`execution_scope`、`node_ref`、`boot_ref`、`worker_group`、`observed_at`。 |
| `messaging_subscription_revision` | `changed_by` |
| `metadata_environment_binding` | `created_by_type`、`created_by_id`、`created_execution_reference`、`updated_by_type`、`updated_by_id`、`updated_execution_reference` |
| `metadata_environment_binding_revision` | `created_by_type`、`created_by_id`、`execution_reference` |
| `metadata_installation_gate_evidence` | `actor_type`、`actor_id`、`execution_reference` |
| `metadata_installation_material` | `requested_by_type`、`requested_by_id`、`requested_execution_reference`、`execution_reference`、`executor_type`、`executor_id` |
| `metadata_installation_material_dependency` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `metadata_installation_material_file` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `metadata_installation_native_candidate` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `metadata_installation_preparation` | `execution_reference`、`executor_type`、`executor_id` |
| `metadata_installation_selection_action` | `acted_by` |
| `metadata_native_installation_action` | `actor_type`、`actor_id` |
| `metadata_publication_action` | `published_by` |
| `metadata_publication_head` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `metadata_release_application` | `applied_by_type`、`applied_by_id` |
| `metadata_release_application_item` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `metadata_release_application_preview` | `requested_by_type`、`requested_by_id` |
| `metadata_release_artifact` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `metadata_release_attachment` | `requested_by_type`、`requested_by_id`、`execution_reference`、`executor_type`、`executor_id` |
| `metadata_release_bundle` | `source_actor_type`、`source_actor_id`、`source_execution_reference` |
| `metadata_release_credential_dispatch` | `requested_by` |
| `metadata_release_dependency` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `metadata_release_installation` | `requested_by_type`、`requested_by_id`、`request_execution_reference`、`executor_execution_reference`、`executor_type`、`executor_id` |
| `metadata_release_origin` | `created_by_type`、`created_by_id`、`created_execution_reference`、`updated_by_type`、`updated_by_id`、`updated_execution_reference` |
| `metadata_release_preflight_snapshot` | `created_by_type`、`created_by_id`、`execution_reference` |
| `metadata_release_promotion` | `requested_by_type`、`requested_by_id`、`request_execution_reference`、`executor_execution_reference`、`executor_type`、`executor_id` |
| `metadata_release_resource_mapping` | `execution_reference` |
| `metadata_release_set` | `created_by_type`、`created_by_id`、`execution_reference` |
| `metadata_release_set_member` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `metadata_release_step` | `job_id` |
| `metadata_release_target` | `created_by_type`、`created_by_id`、`created_execution_reference`、`updated_by_type`、`updated_by_id`、`updated_execution_reference` |
| `metadata_release_target_credential` | `actor_id`、`session_id`、`migration_execution_reference` |
| `metadata_resource_head` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `metadata_resource_revision` | `changed_by`、`changed_by_type`、`execution_reference` |
| `metadata_version_route_binding` | `requested_by_type`、`requested_by` |
| `metadata_version_route_policy` | `created_by_type`、`created_by_id`、`updated_by_type`、`updated_by_id`、`updated_execution_reference` |
| `metadata_version_route_revision` | `changed_by_type`、`changed_by_id`、`execution_reference` |
| `notification_dingtalk_robot_credential` | 技术来源或关联字段为 `account_id`、`token_binding_id`、`signing_binding_id`。 |
| `notification_http_attempt` | 技术来源或关联字段为 `binding_id`、`job_id`、`physical_attempt`。 |
| `notification_http_delivery` | 技术来源或关联字段为 `request_id`、`delivery_id`、`active_job_id`。 |
| `notification_http_reconciliation` | `attempt_id`、`actor_id`、`occurred_at`、`old_job_id`、`new_job_id` |
| `notification_smtp_credential_binding` | 技术来源或关联字段为 `connection_revision`、`binding_id`。 |
| `notification_tencent_sms_action` | `actor_type`、`actor_id`、`session_id`、`execution_reference`、`occurred_at` |
| `notification_tencent_sms_activation` | `actor_type`、`actor_id`、`session_id`、`execution_reference` |
| `notification_tencent_sms_app_grant` | `created_by_type`、`created_by_id`、`created_execution_reference`、`updated_by_type`、`updated_by_id`、`updated_execution_reference` |
| `notification_tencent_sms_app_selection` | `created_by_type`、`created_by_id`、`created_execution_reference`、`updated_by_type`、`updated_by_id`、`updated_execution_reference` |
| `notification_tencent_sms_delivery_pin` | 技术来源或关联字段为 `delivery_id`、`binding_id`。 |
| `notification_tencent_sms_effect` | `delivery_id`、`execution_reference`、`job_id`、`job_attempt`、`session_id`、`actor_type`、`actor_id` |
| `notification_tencent_sms_provider` | `created_by_type`、`created_by_id`、`created_execution_reference`、`updated_by_type`、`updated_by_id`、`updated_execution_reference` |
| `notification_tencent_sms_registration` | `actor_type`、`actor_id`、`execution_reference` |
| `notification_wrapped_sms_credential_binding` | 技术来源或关联字段为 `provider_id`、`binding_id`。 |
| `oauth_authorization_attempt` | `crypto_execution_reference`、`requested_by`、`session_id`、`expires_at`、`exchange_deadline`、`operation_id`、`execution_reference`。保留请求、原生操作或授权尝试的来源与期限。技术更新不冒充用户维护。 |
| `oauth_client_registration` | `created_by_type`、`created_by_id`、`created_execution_reference`、`created_at`、`updated_by_type`、`updated_by_id`、`updated_execution_reference`、`updated_at`。普通维护为可信 SYS_USER，受控导入或执行为 SYSTEM、空主体 ID 和明确引用。 |
| `oauth_connection` | `created_by_type`、`created_by_id`、`created_execution_reference`、`created_at`、`updated_by_type`、`updated_by_id`、`updated_execution_reference`、`updated_at`。普通维护为可信 SYS_USER，受控导入或执行为 SYSTEM、空主体 ID 和明确引用。 |
| `oauth_refresh_grant` | `crypto_execution_reference`、`operation_id`、`deadline`、`expires_at`、`execution_reference`。保留请求、原生操作或授权尝试的来源与期限。技术更新不冒充用户维护。 |
| `oauth_token_operation` | `crypto_execution_reference`、`authorization_attempt_id`、`requested_by`、`requested_execution_reference`、`execution_reference`、`deadline`、`revocation_session_id`、`execution_deadline`、`execution_job_id`、`execution_job_attempt`。保留请求、原生操作或授权尝试的来源与期限。技术更新不冒充用户维护。 |
| `oauth_token_set` | `crypto_execution_reference`、`expires_at`、`operation_id`、`execution_reference`。保留请求、原生操作或授权尝试的来源与期限。技术更新不冒充用户维护。 |
| `ocr_huawei_historical_target_alias` | `cutover_execution_ref` |
| `ocr_native_provider_app_grant` | `granted_by_id`、`granted_execution_ref`、`revoked_by_id` |
| `ocr_native_provider_dispatch` | `job_id`、`job_attempt`、`execution_ref` |
| `ocr_native_provider_effect_pin` | 技术来源或关联字段为 `job_id`、`provider_id`、`binding_id`。 |
| `ocr_native_provider_management_action` | `actor_id`、`occurred_at` |
| `ocr_native_provider_registration` | `prepared_execution_ref`、`registered_by_id` |
| `ocr_native_provider_result` | 技术来源或关联字段为 `dispatch_id`。 |
| `ocr_recognition` | `async_job_id`、`native_requested_by_type`、`native_requested_by_id` |
| `payment` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `payment_attempt` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `payment_callback_record` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `payment_wechat_app_grant` | `granted_by_type`、`granted_by_id`、`grant_execution_reference` |
| `payment_wechat_attempt_pin` | 技术来源或关联字段为 `payment_id`、`attempt_id`、`signing_binding_id`。 |
| `payment_wechat_merchant_revision` | `created_by_type`、`created_by_id`、`created_execution_reference` |
| `payment_wechat_merchant_selection` | `created_by_type`、`created_by_id`、`created_execution_reference`、`updated_by_type`、`updated_by_id`、`updated_execution_reference` |
| `payment_wechat_merchant_selection_event` | `actor_type`、`actor_id`、`execution_reference`、`occurred_at` |
| `payment_wechat_provider_effect` | `adoption_execution_reference` |
| `report_definition` | `created_by`、`updated_by` |
| `report_execution` | `requested_by`、`execution_principal_id`、`async_job_id` |
| `report_export` | `requested_by`、`async_job_id` |
| `report_native_dependency_selection` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `report_native_publication` | `published_by` |
| `report_native_publication_withdrawal` | `withdrawn_by` |
| `report_result_snapshot` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `report_runtime_reference` | `bound_by_type`、`bound_by_id`、`execution_ref` |
| `report_schedule` | `created_by`、`updated_by`、`execution_principal_id` |
| `report_version` | `created_by`、`updated_by`、`published_by`、`archived_by`、`sealed_by` |
| `report_version_dependency` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `report_version_seal` | `sealed_by` |
| `resource_share_link` | `created_by`、`revoked_by` |
| `sandbox_cloud_function_publication` | `published_by_type`、`published_by_id`、`published_at`、`recording_reference` |
| `sandbox_creation_request` | `requested_by_type`、`requested_by_id`、`execution_reference` |
| `sandbox_event` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `sandbox_execution` | `job_id`、`job_attempt`、`requested_by_type`、`requested_by_id`、`execution_reference`、`operation_id` |
| `sandbox_instance` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `sandbox_operation` | `requested_by_type`、`requested_by_id`、`request_execution_reference` |
| `sandbox_operation_result` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `sandbox_port_lease` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `sandbox_process` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `sandbox_profile` | `created_by_type`、`created_by_id`、`updated_by_type`、`updated_by_id` |
| `sandbox_provider_credential` | `candidate_actor_id`、`candidate_session_id` |
| `sandbox_provider_inbox` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `sandbox_provider_route` | `created_by_type`、`created_by_id`、`updated_by_type`、`updated_by_id` |
| `sandbox_snapshot` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `sandbox_template` | `created_by_type`、`created_by_id`、`updated_by_type`、`updated_by_id` |
| `sandbox_workspace_artifact` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `scheduled_task_definition` | `created_by_type`、`created_by_id`、`created_by_reference`、`updated_by_type`、`updated_by_id`、`updated_by_reference` |
| `scheduled_task_schedule` | `external_scheduler_job_id` |
| `scheduled_task_trigger_record` | `async_job_id` |
| `sys_api_key` | `created_by`、`revoked_by` |
| `sys_api_key_permission` | `created_by` |
| `sys_app` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `sys_app_client` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `sys_data_scope` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `sys_menu` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `sys_org_member` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `sys_org_unit` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `sys_permission` | `created_by_type`、`created_by_id`、`created_execution_reference`、`updated_by_type`、`updated_by_id`、`updated_execution_reference` |
| `sys_position` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `sys_role` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `sys_role_data_scope` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `sys_role_data_scope_action` | `actor_type`、`actor_id`、`initialization_execution_id`、`source_app_id`、`trace_id`、`acted_at` |
| `sys_role_permission` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `sys_tenant` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `sys_tenant_app` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `sys_tenant_app_initialization_execution` | `triggered_by_type`、`triggered_by_id`、`async_job_id` |
| `sys_tenant_app_initialization_publication` | `actor_type`、`actor_id` |
| `sys_tenant_app_initialization_template` | `created_by_type`、`created_by_id`、`updated_by_type`、`updated_by_id` |
| `sys_tenant_app_initialization_template_version` | `created_by_type`、`created_by_id` |
| `sys_user` | `created_by_type` + `created_by_id` + `created_execution_reference` + `created_at`；`updated_by_type` + `updated_by_id` + `updated_execution_reference` + `updated_at`。仅可信 SYS_USER 或 SYSTEM；SYSTEM ID 为空，version_no 精确推进。 |
| `sys_user_external_identity` | `created_by_type`、`created_by_id`、`created_execution_reference`、`updated_by_type`、`updated_by_id`、`updated_execution_reference`。同 sys_user 的创建/维护主体；另有 `bound_by_type`、`bound_by_id`、`bound_execution_reference`、`bound_at`；SYS_USER 专属 `unbound_by` 与 `unbound_at`，保存绑定/解绑动作。 |
| `sys_user_login_identifier` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `sys_user_role` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `sys_user_tenant` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `todo_item` | `closed_execution_reference`、`closed_by_type`、`closed_by_id` |
| `usage_measurement` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `usage_record` | `execution_reference_type`、`execution_reference_id`、`requested_by_type`、`requested_by_id`、`request_session_id` |
| `verification_challenge` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `verification_grant` | `issued_by_type`、`issued_by_id` |
| `workflow_approval_decision` | `decider_type`、`decider_id`、`decided_at` |
| `workflow_approval_task` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `workflow_branch_snapshot` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `workflow_http_job` | 技术来源或关联字段为 `job_id`、`workflow_instance_id`、`node_run_id`、`node_attempt_id`。 |
| `workflow_instance` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `workflow_join_arrival` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `workflow_join_snapshot` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `workflow_node_attempt` | `executor_type`、`executor_ref`、`async_job_id` |
| `workflow_node_run` | `draft_saved_by_type`、`draft_saved_by_id` |
| `workflow_run_event` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `workflow_run_execution_authority` | `principal_type`、`principal_id`、`session_id` |
| `workflow_signal_inbox` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `workflow_signal_subscription` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |
| `workflow_template` | `published_by`、`created_by_type`、`created_by_id`、`created_execution_reference`、`updated_by_type`、`updated_by_id`、`updated_execution_reference` |
| `workflow_token` | 未声明本索引所列字段；主体/来源见所属记录与代码契约。 |

## 目录边界

平台表清单是 [platform-owned-tables.txt](../../backend/saasforge-app/src/main/resources/db/platform-owned-tables.txt)，由 PostgreSQL 测试核对实际结构，Flyway 历史表不计入。历史数据和运行验证参见验证记录索引（历史资料已从开源副本移除）。

进一步阅读：[系统架构](../architecture/system-architecture.md)、[App 与租户数据作用域](../architecture/app-tenant-data-scope.md)、[元数据统一契约](../foundation/metadata-change/contract.md)、[文件解析流程](../foundation/file-parsing/implementation-contract.md)、[质量与审计门禁](./quality-gates-scope.md)。

## Golden 调试持久化

以下结构与当前[Golden 调试执行、API 和留存契约](../foundation/file-parsing/golden-debug.md)配套。下列六表均使用非空 `tenant_id + source_app_id`，逻辑引用，不使用物理外键。

| 表 | 用途 | 审计类型与允许主体 |
| --- | --- | --- |
| `file_parse_debug_case` | 私有用例目录、当前修订指针、归档和 CAS | 可维护配置；真实 SYS_USER 创建和最后维护人 |
| `file_parse_debug_case_revision` | 来源选择、闭包摘要、Golden 文件与显式断言快照 | 不可变动作；真实 SYS_USER 动作人/时间，数据库禁止改写和删除 |
| `file_parse_debug_run` | 模式、冻结定义、新运行续跑引用、固定截止和汇总预算 | 技术过程；SYS_USER 请求者、独立 async job 执行引用和取消动作 |
| `file_parse_debug_run_case` | 顺序、attempt/租约、PASS/FAIL/ERROR/取消、输出与复用引用 | 技术过程；继承真实 run/job 来源，不伪造 Worker 主体 |
| `file_parse_debug_run_source` | 原请求/组/根/页和结构化依赖身份 | 技术关联事实；真实 run 来源与依赖摘要 |
| `file_parse_debug_source_pin` | revision/run 固定依赖闭包保留 | 关联动作；SYS_USER 或空 ID 的 SYSTEM + execution_ref，独立 bound/unbound 事实 |

资源租约区分 REQUEST、DEBUG_RUN 与 TOOL_DEBUG_RUN owner，并分别验证所需请求和独立运行引用。Debug 依赖仅绑定真实 File、OCR、AI 与相应结果事实。

### Golden Case 独立生命周期动作

| 表 | 用途 | 审计与作用域 |
| --- | --- | --- |
| `file_parse_debug_case_action` | ARCHIVE 保留当前指针和历史，RETIRE 只废弃指定旧 revision；与 pin 解除同事务 | 不可变动作；tenant_id/source_app_id、真实 SYS_USER action_by、动作时间与 Case CAS 前版本。UPDATE/DELETE 被拒绝；无物理外键 |

归档不删除文件、不解除 Hold、不修改活动 Run；ordinary Run admission 独立建立包含真实 expected File 的闭包 pin。output/reuse/crash staging 使用下述已实现的技术过程。

### 调试文件暂存

| 表 | 用途与边界 | 审计和作用域 |
| --- | --- | --- |
| `file_parse_debug_staging` | Case expected / Run OUTPUT/DIFF 的真实 native File reservation、上传意图、发布 fence、重复 orphan reconciliation。角色涵盖实际 OCR/AI/PDF 派生产物 | 技术过程；非空 tenant_id/source_app_id，真实 requested_by 与 SYSTEM 空 ID/execution_reference 分开，cleanup_job_id 记录真实清理来源。source_request_ids 为实际 bigint 逻辑引用数组，无物理外键或 JSON lifecycle |

固定15分钟 hard deadline，Run 同时校验当前租约，清理宽限60秒；已发表文件不作为 orphan。RECONCILING 每次claim后至少间隔1小时重新具备候选资格，随既有retention扫描重复删除并保留 tombstone 以覆盖远端任意晚到写入；不得声称这个周期是远端写入终止上界。Run reuse/terminal retention 与 technical artifact 共用下述完整预算与保留闭包。

### 调试技术文件

| 表 | 用途与边界 | 审计分类 |
| --- | --- | --- |
| `file_parse_debug_technical_file` | 真实 debug Run/Case/side/root/call/frozen-plan/source/input 对应的 OCR_RAW 或 INPUT_PNG File；parent_technical_file_id 为实际调试技术行，file_id 为原生 File；线性仿射系数和尺寸显式列，recipe 由 immutable frozen call 定义。与 staging/FILE pins/预算同事务发表；既有成功可跨外层 attempt 读取 | 不可变技术过程事实；可信 Run requester 单独保存在 Run，实际 async job/case execution_reference 和完成时间，不伪造创建/修改主体或生产 artifact ID |

SOURCE/Case/Run/Job/File/staging 锁序与既有保留锁协议继续适用；技术事实长期保留，实际 File 由既有 terminal retention 释放并进入 OWNED_RECONCILING。

`file_parse_debug_technical_file` 的 role 扩展 INPUT_JPEG、INPUT_TEXT、AI_RAW；新增 page_index（真实 PDF 页，0-based）和 ai_invocation_id（仅 AI_RAW 的原生调用逻辑引用）。图像保留实际 MIME/geometry，文本区间由 exact-call gateway 从实际 owned 文件计算，原生 AI 调用单独绑定 AI_INVOCATION pin；不得以 File ID 或 attempt ID 代替调用身份。审计类型仍为不可变技术过程，主体/来源语义不变，无新增表或物理外键。


### OCR 持久调用

| 表 | 用途与边界 | 审计分类 |
| --- | --- | --- |
| `file_parse_debug_ocr_call` | 在真实 provider 派发前保存稳定 logical_key、Run/Case/native Job 及实际 generation/attempt；UNKNOWN 阻断自动重发与 Run 引用释放。明确返回/拒绝记录 RETURNED/FAILED，只有真实 RAW File 与技术行原子提交才转 SUCCEEDED。晚回执只能细化原 dispatch 事实，不能绕过现行执行/发表围栏。 | 技术过程；非空 tenant_id/source_app_id，真实执行来源单独保存 execution_reference，发起者仍由所属 Run 的可信 requested_by 溯源，无伪造 SYSTEM actor。逻辑唯一/CHECK/索引；IAM 运行时归属删除守卫纳入平台表清单。 |

技术调用记录不替代原生 AsyncJob，也不新增调度器。不可再发表的 orphan RECONCILING 墓碑独立保留并检查 Hold/迟到写入，不永久绑住终态 Run/Golden；retention只闭合所选owner及真实依赖，不扩张共享Source/Case的历史连通分量。

### 失败诊断关联

| 表 | 事实与逻辑关系 | 审计和生命周期 |
| --- | --- | --- |
| `file_parse_failed_diagnostic_evidence` | 关联实际 request/unit/generation/attempt/plan/receipt/source/RAW/EVIDENCE 及各内容摘要；独立保存 failed_at/error_code/retryable/failure_kind/execution_reference。不是新的任务或可回放/采纳证明。 | 不可变技术关联，tenant_id/source_app_id 非空，SYSTEM 无伪造主体 ID；ASSIGN_ID bigint，scope/request/EVIDENCE 唯一、scope/root/id 历史索引。原失败事务检查原生引用和围栏；原 request 技术保留清理显式解除关联及诊断边/元数据，File 删除守卫/Hold/debug pin 不变。平台表清单与 IAM 租户归属守卫同步。 |

JSONB 仍仅作为 EVIDENCE 展示 payload，结构化归属与失败事实不放入 JSONB。

G6 RAW 复用补充：同一真实调用的已存 RAW 可以来自较早 EXTRACT receipt；`raw_stage_receipt_id` 单独保留原归属，`stage_receipt_id` 仍为本次 EVIDENCE/失败接受 receipt。两者同 App/租户/request，各自验证真实来源；新诊断 File 幂等身份包含当前 unit/generation/attempt/receipt，不能把旧诊断 owner 改写为新尝试。原生 RAW 复用校验和 G5 replay closure 不放宽，关联仍随原 request 保留清理。

文件解析的恢复、保留、预算和原生执行边界见[文件解析实现契约](../foundation/file-parsing/implementation-contract.md)。

## 单工具调试持久化

五张表的主要代码依据为 [JdbcToolDebugRepository](../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/persistence/mybatis/tooldebug/JdbcToolDebugRepository.java)；均为非空 tenant_id/source_app_id/requested_by、ASSIGN_ID/bigint 和零物理外键。

| 表 | 事实与逻辑关系 | 审计和生命周期 |
| --- | --- | --- |
| `file_parse_tool_debug_session` | 精确工具/摘要、真实请求者、输入会话及期限 | 技术过程；仅可信 SYS_USER 请求者，不能用会话替代登录 |
| `file_parse_tool_debug_run` | 不可变命令与摘要、真实 AsyncJob、所选输入、独立状态和固定 deadline | 技术过程；请求者与实际 SYSTEM Job 来源分开，版本围栏推进状态；UNKNOWN 保护原始调用 |
| `file_parse_tool_debug_artifact` | 实际 File、来源父节点、角色、MIME、长度与 SHA-256 | 不可变技术事实；独立 owner 和真实执行引用；已接受行不可改写，File 由持久清理协议解除绑定 |
| `file_parse_tool_debug_file_staging` | 原生预留、上传意图、返回、发表和清理重试 | 技术过程；原始 SYSTEM/NULL 执行引用、可信请求者、原始 App/Tenant 描述与 cleanup Job 分开；Hold 和未确认写入继续保护 |
| `file_parse_tool_debug_native_call` | 原生 OCR/AI 等单次派发与精确引用、返回/UNKNOWN 状态 | 技术过程；实际 run/job 执行引用，不伪造生产或 Golden ID，不覆盖原始 native owner |

`file_binding` 的 OWNER_API 是传输限制；绑定与解绑仍保存真实动作主体。TOOL_DEBUG_RUN 租约的 `request_id` 为空，实际 Job 与独立 owner 精确对应。两项 APP API 权限只登记，不自动授予角色。

## 通知 HTTP 回调技术事实

| 表 | 职责与审计类型 | 作用域 |
| --- | --- | --- |
| `notification_http_delivery` | 技术受理绑定；冻结目标/正文摘要和每代不可延长的截止时间，当前 Job 是唯一执行依据。原发起主体来自父通知请求。 | 非空 `source_app_id`、`tenant_id` |
| `notification_http_attempt` | 技术物理调用事实；SYSTEM/空主体，以真实 Job、attempt、generation、调用 token 溯源；不保存正文或认证信息。 | 非空 `source_app_id`、`tenant_id` |
| `notification_http_reconciliation` | 不可变核对动作；可信 SYS_USER、依据、原调用与旧/新代执行事实，不能以最后修改人替代。 | 非空 `source_app_id`、`tenant_id` |

`message_channel_account` 保存 HTTP Profile 和路径，创建与维护来自真实 SYS_USER。逻辑关系由通知所属事务与锁协议维护。
