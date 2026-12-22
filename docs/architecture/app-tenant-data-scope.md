# 应用与租户数据作用域设计

版本：scaffold-v3
日期：2026-10-11
范围：App、租户、注册客户端、共享元数据、任务和审计上下文

## 核心模型

| 概念 | 职责 | 数据契约 |
|---|---|---|
| App | 能力与共享元数据命名空间 | `sys_app.id`、`app_id` |
| App Client | 注册入口与来源校验 | `sys_app_client.client_code`、`app_id`、`client_type` |
| Tenant | 运行时数据、成员关系与授权隔离 | `sys_tenant.id`、`tenant_id` |
| Tenant App | 租户启用某 App 的关系 | `sys_tenant_app` |
| 来源 App | 运行事实的入口溯源 | `source_app_id` |

初始化基线显式注册 `platform`（Platform Console）管理 App 和 `platform-admin-web` 客户端，并授予内置 ADMIN 租户使用。它们是当前注册记录，不承担缺失 App 的补齐功能。新 App 应注册自己的 App Client、启用关系和权限。`app-a` / `app-b` 可用于隔离测试示例，不代表仓库已提供两个业务产品。

多个前端可以属于同一 App，一个前端也可按明确注册入口接入不同 App。入口形态和第三方平台应用 ID 都不能决定业务 App。

## 共享元数据

默认使用 APP scope：非空 `app_id`，查询、写入、唯一性判断、历史和版本选择均显式携带 App。典型资源包括菜单、流程模板、消息模板、AI 配置、文档模板、数据交换、BI 和报表资源。

确需跨 App 共享时显式使用 GLOBAL scope，`app_id is null`，提供独立 Repository 查询、唯一索引和授权契约。空 App 表示明确全局资源，不能表示默认 App 或缺失值。

`sys_permission` 支持 GLOBAL / APP / TENANT：稳定 API 权限可以是 GLOBAL 目录，菜单和 App 私有能力为 APP，显式租户覆盖才为 TENANT。全局目录可复用不等于用户跨 App 或跨租户获得授权；角色仍在当前 App/租户关系内生效。

共享表保留 `tenant_id` 时，空值只表示同 App 的共享行，非空值表示显式租户覆盖或私有配置。先限定 App，再按资源契约选择共享行或覆盖行；不为每个租户默认复制整套配置。

元数据内容历史使用独立的 `APP / TENANT / GLOBAL` 身份：APP 的 tenantId 为空，TENANT 同时限定 App 和私有租户，GLOBAL 的 App/租户均为空。历史查询按精确所有者读取，不套用运行时的租户覆盖优先级，不把共享版本与私有版本混成一条链。客户端只选择 metadataScope，不能提交 appId/tenantId 改写历史归属；具体资源是否支持该 scope 由注册契约声明。见[元数据版本管理](../foundation/metadata-change/contract.md)。

定时任务定义使用独立 GLOBAL / APP 元数据契约，运行计划和触发另行声明 APP / PLATFORM 执行。详细规则见 [定时任务作用域](../foundation/scheduled-task/definition-scope.md)。

## 统一字段与归属值对象

根元数据持久化字段统一为 `metadata_scope`，HTTP/JSON 根属性与查询选择器统一为 `metadataScope`。共用 `MetadataScope` 与 `MetadataOwner(scope, appId, tenantId)`：GLOBAL 两个 ID 均为空；APP 使用正数 App 且租户为空；TENANT 使用正数 App 和租户。各资源限制自身支持的子集，缺少 App 不推断 GLOBAL 或默认应用。

| 能力 | 支持的元数据归属 |
|---|---|
| 缓存策略、Managed Function Route、定时任务定义、Sandbox 配置 | GLOBAL / APP |
| Exchange、工作流作者、AI 作者、Agent、通知 | APP / TENANT |
| IAM 权限、统一元数据身份 | GLOBAL / APP / TENANT，仍受所属资源约束 |

嵌套 `owner.scope` / `identity.scope`、`ownerScope`、`templateScope` 等角色属性保留。执行 `ExecutionScope.APP/PLATFORM`、查询 `QueryDataScope.TENANT/PLATFORM` 与文件 StorageScope 各有独立语义。Exchange 的共享资源使用 APP，资源 PLATFORM 已移除；其查询数据范围仍可声明 PLATFORM。

应用服务从可信入口确定 App/租户/主体。HTTP 不接受旧根 `scope` / `resourceScope`：即使同时给出新属性也拒绝；Exchange 创建省略 `metadataScope` 时仍默认 TENANT。APP 精确查询与可见覆盖查询使用独立契约；Agent 可见读取携带 `AgentMetadataLookup`，历史和作者写入携带精确 owner。

审计的内部运行来源字段统一为 `sourceAppId` / `source_app_id`，事件 schemaVersion 为 2；公开审计视图不增加 App 归属属性。外部站点账号属于 `(appId, tenantId)`，挑战和任务属于 `(sourceAppId, tenantId)`；APP 任务控制、行锁、保留候选与删除都携带完整坐标。挑战、函数请求与回执必须精确匹配受理身份三元组 credentialId/materialVersion/accountBindingGeneration 及真实 Job/attempt；A/v1 换绑 B/v1 后旧挑战和回执不能推进当前验证状态。历史挑战清密和留存不依赖账号/任务继续存在。

通用凭据记录、版本、密文封装与动作通过显式 `owner_scope` 区分 TENANT、APP、GLOBAL，精确查询只使用对应归属。App 材料由当前 App 的 ADMIN 会话管理，平台材料由 ADMIN 的 SUPER_ADMIN 会话管理，两者使用各自的记录权限。绑定单独保存材料与消费者归属。用量另保存实际执行作用域、来源 App 和执行租户。已注册的共享资源可验证 PLATFORM 执行，此时记录平台租户且来源 App 为空。租户 HTTP、外部站点和 OAuth 注册、连接、刷新族、Token 缓存与原生操作沿用租户域。维护与使用从可信会话或受验证执行来源恢复坐标。`credential_key_retirement` 是独立 PLATFORM 技术协调过程，记录密钥版本、排空期限和执行引用。

具体切换、密文边界与验证证据见作用域契约统一报告（历史资料已从开源副本移除）。

## 运行时与执行作用域

租户运行时记录必须有可信非空 `tenant_id`，查询和更新都重复限定租户。需要来源溯源的任务、流程、消息、签署、模型执行等记录显式保存 `source_app_id`。

APP 执行必须有真实 App；PLATFORM 执行仅按明确平台契约和 Handler 白名单使用平台租户，来源 App 为空。全局扫描与跨 App 操作不得伪造某业务 App，也不能把缺失上下文自动提升为 PLATFORM。

契约声明 `app_id` / `source_app_id` 时，Command/Query、Domain、Repository、Entity、INSERT/UPDATE、事件、任务和审计必须完整传递。Repository 不得在实现中固定默认 App；来源字段不能替代 Tenant 隔离。

## 租户删除与平台引用

管理删除先执行 `IamTenantDeletionGuard` 集合，再清理初始化关系。IAM 只持有端口；app 的 `PlatformTenantDeletionGuard` 在同一应用事务锁定目标租户，检查[平台表归属清单](../../backend/saasforge-app/src/main/resources/db/platform-owned-tables.txt)内的真实表。清单只服务租户删除，独立业务表不因命名相似而进入扫描，业务模块必须提供自己的守卫。

平台守卫只识别明确租户语义的 bigint 字段：`tenant_id`、`owner_tenant_id`、`operation_tenant_id`、`entry_tenant_id`、`file_tenant_id`、`storage_tenant_id`、`parent_tenant_id`、`dependency_tenant_id`、`agent_release_tenant_id`、`release_tenant_id`、`skill_release_tenant_id`、`capability_tenant_id`、`consumer_tenant_id`、`execution_tenant_id`。不按任意字段后缀推断，也不读取或重建物理外键图。已有任务、会话、配置及历史来源引用都阻止删除；只豁免该删除流程显式清理的 `sys_org_member`、`sys_org_unit`、`sys_user_role`、`sys_role`、`sys_role_permission`、`sys_role_data_scope`、`sys_user_tenant`、`sys_tenant_app`，以及 Server 已移除后保留的 `mcp_server_action`。MCP Server 配置及其工具明细仍阻止删除。原 IAM 成员/组织/岗位/角色准入继续生效。

检查仅发生在管理员的租户删除用例，不向普通认证或业务请求增加查询。租户行锁串行化删除及遵循同锁的操作；未将所有资源写入口改为租户行锁，因此不能宣称此检查具有原外键的完整并发保证。直接 SQL 不属于受支持的业务写入口。测试核对完整 schema 与平台表清单一致，并覆盖双租户、运行引用、初始化关系清理和守卫装配。

## 登录与会话

公开 `clientCode` 不是凭证。bootstrap、登录、租户选择、刷新和登出使用已注册 clientCode，由服务端解析 App、客户端类型、允许来源和公开品牌字段。缺少或未知 clientCode 拒绝，Origin 不用于猜测 App。

账号认证后实时校验有效成员关系、租户状态和 App 启用关系；多个可用租户时先返回短期选择令牌，完成选择后才建立会话。Access Token、Refresh Session 和选择令牌绑定 App，Refresh Session 同时绑定 clientCode。

已登录请求只从 Token/Session 恢复 `SecurityContext(AppContext, TenantContext, principal, permissions, dataScopes)`；请求体、Header、路径和查询参数不能覆盖 App 或 Tenant。租户切换通过专用认证接口换发 Token，并重新校验权限。

缺少 App 或 sessionId 的旧 Bearer Token 不提供兼容补齐。系统任务与 Listener 从可信持久记录或事件上下文恢复 App，缺少契约必需值时拒绝。

## 事件上下文

租户/App 事件使用 `EventContext -> EventEnvelope.context`：`tenantId`、`sourceAppId`、`sourceAppCode`、`sourceAppName`、`sourceAppVersion`。payload 的同名字段只可作为业务快照，不能用于恢复安全上下文。

SYSTEM 无稳定注册主体时使用独立审计主体和执行来源，主体 ID 为空、来源引用明确。请求发起人与实际 Worker 执行者分开保存，不从业务归属字段推断操作主体。

## 存储和测试规则

- 所有表禁止物理外键。逻辑引用必须由所属应用服务在可信 App/租户范围内校验存在性、状态与授权；Repository 的关联读取、更新、删除重复限定完整作用域，不因引用 ID 存在就视为可访问。
- 创建、引用变更与删除需要原子一致性时，使用所属事务和锁协议；子记录清理、置空或历史保留必须显式声明，不能依赖级联删除或外键兜底。
- APP 唯一索引包含 `app_id`；GLOBAL 使用独立全局索引；支持租户覆盖时独立约束共享行与覆盖行。
- 内部 ID 使用 Long/bigint；对外传字符串。第三方应用 ID 使用平台语义字段，不能占用 `app_id`。
- 双 App 使用相同资源 code 测试写入、读取、版本选择、更新和唯一性；支持覆盖时增加同 Tenant 双 App 场景。逻辑引用同时验证不存在、跨 App、跨租户、已失效及删除竞争的拒绝或显式保留契约。
- 支持 TENANT 元数据历史时，同 App 两个租户和 APP 共享行分别测试分页、详情、比较与缓存，精确私有查询不能返回共享版本。
- 验证 GLOBAL 查询独立、APP 查询不把空 App 当默认值；验证缺少来源 App 的事件、任务拒绝。
- 历史 migration 不回改。一次性 seed 可显式使用bootstrap App，但它不得承担正常请求、Listener、Worker 或调度执行的默认上下文。
