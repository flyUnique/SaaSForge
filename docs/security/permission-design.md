# SaaS 平台权限设计

版本：scaffold-v2
日期：2026-10-01
范围：通用身份、App、租户、RBAC、组织、数据范围、资源授权与审计

## 授权模型

授权同时校验认证方式、主体、App、租户、权限点、数据范围和资源归属。任何单一条件都不能替代其他条件，前端展示和事件通知也不能承担授权决策。

```mermaid
flowchart LR
    Auth[认证 / Session / API Key] --> Context[可信 SecurityContext]
    Context --> App[App 与租户启用关系]
    Context --> RBAC[角色与权限]
    Context --> Scope[数据范围]
    Context --> Resource[资源归属与状态]
    App --> Decision[服务端决策]
    RBAC --> Decision
    Scope --> Decision
    Resource --> Decision
    Decision --> Result[允许或拒绝]
```

公共契约位于 common/security；IAM 保存 App、Client、Tenant、User、成员关系、组织、角色、权限、菜单与数据范围事实。app/web/security 解析端点声明、恢复上下文和映射错误。业务接入模块保存自身归属和状态规则，基础模块只公开最小端口。

## App、租户与会话

App 划分共享元数据命名空间；Tenant 隔离运行事实。初始化基线显式注册 `platform` 管理 App 及其 `platform-admin-web` 客户端，管理菜单与 APP 权限属于该宿主；可跨 App 复用的稳定 API 权限目录使用显式 GLOBAL 作用域；App 私有能力的 API 使用 APP 归属。新 App 按自身目录和需要授权。不补齐缺失 App。详见 [作用域设计](../architecture/app-tenant-data-scope.md)。

| IamTenantType | 平台语义 |
|---|---|
| ADMIN | 管理租户 |
| PLATFORM | 平台机制执行租户 |
| ORGANIZATION | 通用组织租户，业务含义由接入模块定义 |

租户类型不是自动授予角色或数据权限的依据；角色和数据范围必须显式授权。

`sys_user` 是全局用户，`sys_user_tenant` 是有效成员关系。用户类型为 INTERNAL / EXTERNAL；组织类型为 PLATFORM / DEPARTMENT。外部用户的行业身份或关联关系由业务模块拥有，IAM 不内置行业身份枚举和归属字段。

登录使用已注册 clientCode；单个可用租户直接建立会话，多租户先发短期选择令牌。普通用户同样支持多个租户、候选选择与双向切换；这不授予同时管理其他租户资源的权限。选择或切换租户都实时验证成员、App 启用关系和租户状态。Access Token 和 Refresh Session 保存 App，Session 绑定 clientCode。缺少 app/sessionId 的旧 Token、未知客户端和绑定不一致拒绝。

登录、选择与刷新响应使用明确的 `accessTokenExpiresAt`、`selectionTokenExpiresAt`、`refreshTokenExpiresAt`，不提供模糊到期字段或别名。已认证响应必须完整返回 sessionId；刷新不能从旧会话补缺失字段。`/auth/me` 唯一契约为 tenant/app/principal、权限与数据范围，不解析另一种 user/tenantContext 形态。

普通业务请求不能传入 App/Tenant 覆盖值；Client 标识也不能代替用户认证。浏览器 Origin 白名单只校验入口来源，不用于推断 App。

已登录请求每次读取当前会话和权威授权。成员／租户／App 开通关系及全局 App 状态使用一次关联查询，角色及授权关系使用有作用域的集合查询，并在同一次构建中复用刚读取的用户；没有跨请求权限缓存。有效本地 Access Token 不再先查询 Grant。具体边界与 SQL 预算见 [HTTP 认证授权查询设计](./http-authentication-query-design.md)。

## 主体与认证方式

| 主体 | 契约 |
|---|---|
| SYS_USER | IAM 用户，认证后继续校验角色、权限和数据范围 |
| CUSTOMER | 通用客户主体；接入模块负责实际认证和业务归属 |
| GRANT | 受验证用途、scope、期限和消费策略限制的授权主体 |
| ANONYMOUS | 显式公开接口，不能自动访问受保护资源 |
| SYSTEM | 系统执行来源，不伪造人类用户或稳定注册 ID |

Bearer、API_KEY、SHARE_LINK、SYSTEM_EXECUTION、ANONYMOUS 是不同认证方式。端点显式声明允许方式。CUSTOMER/GRANT 是保留的框架契约，不表示已包含客户业务或对外行业入口。

SYS_USER 端点使用 `@RequirePrincipal`、`@RequirePermission`，需要时增加 `@RequireTenantType`。公开入口使用 `@PublicApi` 并纳入白名单；受保护资源没有安全声明不能默认开放。

同一请求只接受一种应用凭据。仅允许 Bearer 的端点在认证前拒绝非空 API Key（403），包括只允许专用异步回写的入口。其余同时提交 `Authorization` 和 `X-Api-Key`、重复提交任一凭据头的请求返回 401，不查询凭据或写入使用记录。公开入口无凭据时不建立身份上下文。若提供应用凭据，仍校验认证方式和端点已声明的主体类型。OpenAPI 用独立的 `asyncJobWritebackAuth` 表示专用回写凭据，只有已声明的回写动作接受它。

SYSTEM 无稳定注册身份时不能伪造要求非空 ID 的 `SecurityPrincipal`。使用独立审计主体 `SYSTEM + null`，并保存 job、consumer、event、migration 或专门 executionRef。

## 权限目录与角色

权限编码固定为三段 `<module>:<resource>:<action>`，每段使用小写字母、数字和连字符；资源字段是前两段，动作字段是最后一段。多层动作使用连字符，例如 `workflow:run:form-submit`；元数据路由使用 `metadata:version-route:*` 命名空间。Java 创建/加载边界与 PostgreSQL CHECK 共用该契约，不接受两段或四段旧编码。动态权限目录读取使用 `iam:permission:read` 和 `iam:permission` 的 ALL 数据范围；角色配置和账号安全只精确关联此读点，不隐式授予权限维护。API 表示服务端动作；MENU 表示入口或资源级 `*` 聚合；BUTTON 仅表示没有后端接口的纯前端动作。角色授权树通过菜单配置组织，不另造互相漂移的权限树。

文件上传、预览和下载保留登录与可信 App/租户隔离，不再登记文件专属 API 权限或数据范围；文件绑定表达业务关系，敏感等级仅作为描述性元数据。其他受权限控制的服务端动作仍须登记为明确的 API 动作；普通主体不能以通配授权访问未登记、停用或非 API 的动作，也不能把服务端维护动作登记为纯前端 BUTTON。

已被后端用于服务端读取的动作须登记为 API；不能因同一权限同时控制导航入口而将其登记为 MENU。导航通过菜单配置关联权限，资源级 `*` 聚合仍可登记为 MENU。

`sys_permission` 支持 GLOBAL / APP / TENANT：GLOBAL API 目录可跨 App 复用，APP 菜单和能力目录隔离，TENANT 只用于明确覆盖。目录共享不自动授予角色，也不使全局权限绕过租户过滤。

同一权限编码先按当前 TENANT、当前 APP、GLOBAL 的顺序确定生效定义，再校验状态、权限类型与 API Key 准入。角色关联仍须在当前 App 和租户可见且关联定义有效。更具体的定义停用时，角色权限加载和按码查询都不能沿用较低层的有效定义。更具体的定义仅关闭 API Key 时，普通用户的 Key 授权交集删除该动作，Bearer 仍按当前角色校验。App 目录查询只在当前 APP 与 GLOBAL 之间选择，不借用其他 App 或租户的定义。

[单工具在线调试](../foundation/file-parsing/single-tool-debug.md)的 execute/read 是明确 APP API：仅登记到已注册 `platform-admin-web` 所属 App，不自动授予角色或复制到其他 App；既有 GLOBAL API 目录保持原归属。运行和产物仍校验可信 App、租户及原请求者，API Key 不准入。

超级管理员在通用 IAM 的功能权限与数据范围层直接放行，不要求逐点授予；该规则保留于 Bearer 和 API Key 上下文。认证方式准入、可信 App/租户、资源归属及所属模块的发布、执行协议仍独立校验。

角色和授权在当前 App/租户范围内生效。多个角色可按契约合并有效权限，普通用户的 API Key 只能在用户当前有效权限与 Key 允许权限交集内执行。用户或成员禁用、权限撤回、组织调整后，应用服务应重新解析当前权威授权，不能永久依赖 Token 里的旧快照。

新增能力可注册权限目录，权限目录不自动授予角色。GLOBAL `verification:grant:create` 需要显式授权；使用前还须注册用途策略与主体/消费契约。授权的授予和撤销记录可信操作主体与动作事实。

### Skill 危险操作

Agent 控制台的「资源启停」仅供 ADMIN 租户的 SYS_USER 使用 Bearer 访问。列表要求相应资源的 read 权限与 ALL 数据范围。影响检查、启停及回执查询还要求具体动作，APP 共享资源的这些操作限 SUPER_ADMIN。回执限定原 App、资源范围、操作租户、操作者、资源类型和幂等标识。隐藏的影响只返回提示，不向无权查看者披露数量或对象。

| 资源 | 权限前缀 | 可选归属 |
| --- | --- | --- |
| Agent 定义与别名 | `agent:definition` | TENANT、APP |
| 能力目录 | `agent:capability` | TENANT、APP |
| Skill 目录 | `agent:skill` | TENANT、APP |
| MCP 连接 | `agent:mcp` | TENANT |

每个前缀追加 `:enable` 与 `:disable`，均禁止 API Key。既有同资源通配权限会覆盖新动作，单独的 manage、publish 不会。上线前应按 App、租户核对通配角色、具体权限及成员多角色组合。目录停用保留版本和引用。

MCP 连接配置由 `agent:mcp:manage` 维护。真实发现后，`stage-tool` 同时要求 `agent:mcp:publish`、`agent:capability:manage`，只创建当前租户的 STAGED 版本。发布要求 `agent:capability:publish` 与 `agent:mcp:publish`，两个资源均须有 ALL 数据范围。连接修订、凭据或发现变化时需重新发现、暂存并发布。发布不自动绑定 Agent。

`/api/v1/agent-lifecycle` 的版本列表要求资源 read 和 ALL。影响查询、写入和本人回执另要求对应动作，APP 写操作限 SUPER_ADMIN。普通退役使用资源 `publish`，废弃未发布版本使用 `manage`。下面六项新增权限均为 GLOBAL API 动作，不允许 API Key，迁移没有自动授权。已有资源通配角色和 SUPER_ADMIN 会覆盖新动作。

| 对象 | 安全退役 | 删除空资源 | 解绑已停用的别名 |
| --- | --- | --- | --- |
| Agent 定义与别名 | `agent:definition:security-retire` | `agent:definition:delete` | `agent:definition:unbind` |
| 能力 | `agent:capability:security-retire` | `agent:capability:delete` | 不适用 |
| MCP 连接 | 不适用 | `agent:mcp:delete` | 不适用 |

删除未提交草稿同样使用 `agent:definition:delete`，同时要求 `agent:definition:read` 和 ALL 数据范围。仅删除当前精确草稿及其关联，保留定义、冻结版本与独立删除历史。审核该权限时同时考虑删除空定义和草稿。

普通退役受阻塞引用保护，安全退役可在仍有引用时执行，需独立审查授予范围。预检仅返回当前可见的引用详情和计数，跨作用域或无读取权限的影响只提示其存在。提交时重新校验引用和修订。

[Skill 生命周期](../foundation/agent/runtime-integration.md#skill-普通退役)的预检、写入、幂等重放及回执查询均要求 ADMIN 租户的 SYS_USER 通过 Bearer 认证，具备 `agent:skill:read`、相应动作和 `agent:skill` 的 ALL 数据范围。APP 共享目录另要求 SUPER_ADMIN。废弃待发布版本使用 `agent:skill:manage`，普通停用使用 `agent:skill:publish`，安全退役使用 `agent:skill:security-retire`，删除空目录使用 `agent:skill:delete`。两项新增权限禁止 API Key。迁移未插入角色关联，单独的 manage 或 publish 不包含新动作。资源通配 `agent:skill:*` 按既有契约包含新动作，部署前应复核该授权。仅需发布治理时可精确授予 read 和 publish。

## 数据范围

角色范围核对独立于功能权限目录。读取需 `iam:role:read`，维护需 `iam:role:grant-permission`，均校验 `iam:role` 的 ALL 范围。保存提交完整的 `expectedDataScopeIds` 和 `dataScopeIds`，版本不符时返回 HTTP 409。每个角色在同一资源只能保留一项范围。已有重复项须完整展示，由授权人逐项确认保留项。无法解析的范围 ID 阻断提交。

租户 App 初始化按角色 ID 排序锁定已存在的角色，与手工维护共用角色锁。执行前核对固定模板及版本的 App 归属、租户内同码角色的用户类型、已授权范围和模板范围。类型或资源范围冲突时整批失败并保留失败原因。新增绑定、权限、动作记录和初始化成功状态同事务提交。

范围变更以差集维护 `sys_role_data_scope`，未变项保留原绑定与时间。`sys_role_data_scope_action` 逐项记录 GRANTED、REVOKED 事实与原绑定 ID。手工操作保存可信 SYS_USER 和来源 App，初始化保存 SYSTEM、空主体 ID 和真实初始化执行 ID，发起人从执行记录追溯。删除角色时记录撤销。迁移不回填未知历史。

| DataScopeType | 通用含义 | 默认求值器 |
|---|---|---|
| ALL | 当前可信租户和 App 资源范围内全部 | 支持 |
| DEPARTMENT | 当前组织/部门范围 | 支持 |
| SELF | 当前主体范围 | 支持 |
| ASSIGNED | 由资源负责模块声明分派关联 | 默认不支持；必须注入专门求值器 |

ALL 永远不代表跨租户或跨 App。未知或未支持 scope 必须拒绝，不能降级到 ALL。ASSIGNED 只是通用协议，不提供默认行业绑定判断；业务模块通过端口校验所属资源、分派关系与当前授权。

`AuthorizationRequest.resourceTenantId` 一旦指定，必须与当前可信租户相同，此检查先于超级管理员的功能权限和范围豁免。可切换租户列表不改变本次请求的资源归属。跨目标管理须走明确的目标授权契约。普通主体要求 ASSIGNED 时，通用 IAM 授权服务不能用 ALL 代替资源分派判断。

行业授权由独立业务模块注册；基础平台不预置行业 scope、分派规则或权限授予。

数据范围与具体资源校验同时执行。查询使用可信 scope 生成受控过滤，不接受客户端表名、字段名或身份覆盖；写入在应用事务重新校验资源状态。敏感字段另按资源能力控制，获得列表读权限不等于获得原文或凭据。

元数据历史每次读取重新执行所属资源权限、数据范围及管理租户准入，不能因为统一 API 要求 SYS_USER 就跳过这些条件。APP 共享与 TENANT 私有历史按精确身份查询，GLOBAL 资源按自身独立授权，不借用租户覆盖回退。

IAM 初始化模板存在明确的跨目标 App 管理职责：普通管理者仅管理当前 App；跨目标 App 仅允许 BEARER/SYS_USER、ADMIN 租户的 SUPER_ADMIN，并继续校验初始化读写权限。目录与创建中的 App 参数表示被管理目标，不改写认证上下文；已有模板操作及历史从模板真实归属解析目标，不能伪造 SecurityContext。独立 IAM history 包装与原管理入口使用相同目标授权；通用元数据 API 始终查询当前可信 App。ALL 数据范围不提供跨目标 App 授权。

## 菜单与前端

员工、组织、角色和角色成员关系在当前租户内共用，业务 `/rbac` 与配置 `/platform/rbac` 复用宿主 IAM 页面。业务可维护 BUSINESS 范围（业务后台及当前租户可访问的运行中心），配置可维护 PLATFORM_CONFIG 范围并继续要求 ADMIN。两边都有的菜单与 API 使用同一份授权，一边修改会同步影响另一边；这不授予跨租户管理能力。

导航与后端授权范围共用 `packages/platform-console/src/iam/console-menus.json`；图标由前端渲染，具体区域/租户准入由 app 的 `ConsoleRolePermissionCatalog` 适配器提供。角色树从 `GET /api/v1/iam/roles/{roleId}/menu-permissions?area=BUSINESS|PLATFORM_CONFIG` 返回的菜单、权限和选中 ID 构建。目录范围不是客户端可覆盖的 App/租户上下文。

「凭据与外部账号」侧栏入口由各区域的实际读取权限决定。角色树分别保留租户凭据、App 凭据、平台全局凭据和外部站点账号四组权限。业务区可授予当前租户凭据和外部站点账号的权限，平台配置区也可授予 App 和平台全局凭据的对应动作。平台全局凭据仍要求 ADMIN 租户的 `SUPER_ADMIN` 会话。授予站点读取或验证不附带凭据读取、绑定或材料取用权限。参见[凭据与外部账号](credential-console.md)。

`POST /api/v1/iam/roles/{roleId}/permissions` 必须同时提交 `area`、`permissionIds` 和读取该区域时返回的 `revision`（写入字段为 `expectedRevision`）。缺少版本、区域无效或带有客户端指定的操作主体、App、租户时拒绝请求。应用服务重新校验权限及 ALL 数据范围，在当前租户角色行锁内按当前区域差量增删，保留其他区域、其他 App 的私有授权、未绑定菜单和停用授权。对同 code 的 GLOBAL/APP/TENANT 定义，界面展示当前有效目录身份、按可见存量 ACTIVE 授权计算选中；取消时撤销该 code 在当前 App 可见的 ACTIVE 授权，防止旧 GLOBAL 授权漏撤。保持选中时保留原关联行和时间。更具体定义已停用时继续保护已有授权，不借用低优先级定义重新授予。

范围外权限输入必须整次拒绝，空选择只撤销当前区域授权；保持选中时不重写未变化行。同角色的并发保存使用角色行锁。锁内重新计算当前 App、租户、角色、区域对应的菜单、权限目录与可见授权版本。共用授权或目录发生变化时返回 HTTP 409 和 `IAM_ROLE_PERMISSIONS_CHANGED`，前端保留选择并核对变化，其他区域的独立变更可继续保存。前端目录加载失败时禁止保存功能权限，切换角色或区域后忽略迟到响应。验证用例见菜单分区授权记录（历史资料已从开源副本移除）。

当前 admin-web 是平台控制台宿主。共享平台路由、菜单、权限表与页面位于 packages/platform-console，宿主注入会话、品牌、登录路径和首页；共享包不引用宿主源码。

父菜单可见性由自身/子菜单权限决定；可独立授权的一级功能成为子菜单或独立路由，详情内局部 Tab 不默认独立授权。后端动作按钮绑定 API 权限，资源 `*` 表示当前及未来动作，授权界面必须明确此语义。多资源菜单必须具备每个所属资源的 APP `MENU` 聚合；缺少或停用聚合时关闭“全部权限”勾选，具体 API 仍可独立选择。关联的跨资源动作只授予明确的 API 点，不扩展为关联资源的 `*`。停用关联动作不参与新增授权或全部选中计算，菜单勾选不得隐式删除原有停用授权。选择单项 API 呈部分选中；通配覆盖的动作显示继承状态。导航目录容器不另行重复登记或显示子资源动作，其全部授权来自下级菜单；入口可见性使用实际读取动作，不能强制只读用户持有资源通配。员工和角色入口沿用现行 `iam:role:read` 目录读契约，组织菜单将它作为精确关联动作。

前端从 bootstrap/auth/me 获取 App、Tenant、权限和数据范围，不维护可覆盖上下文。切换租户换发 Token、清理旧缓存、丢弃旧会话响应；跨标签页同步不能给其他设备换会话。密码登录结果仅适用于发起时的会话代次和最近一次有效尝试。跨页广播仅通知变更，监听方重读当前存储，不从消息恢复旧会话。

平台包拥有唯一认证传输与会话运行时，宿主登录和平台 API 共用刷新及请求暂停。文件、文档 multipart 和 SSE 同样绑定请求发起时的会话，不能让迟到响应写入已切换的上下文。

## 文件、工作流与外部执行

文件 API 保留登录认证与可信 App/租户隔离，读取和变更仍校验实际资产状态、精确业务绑定及内容类型；不再检查 `file:file-asset:*` 权限或领域文件访问策略。`FileBinding` 继续表达业务归属、角色、顺序及绑定/解绑事实，业务查询和角色替换保持。普通 visibility 与 sensitivityLevel 仍是描述性元数据。内部保留的 `OWNER_API` visibility 是专用传输模式：通用 File 列表、元数据、正文和签名 URL 入口拒绝暴露，仅所属能力 API 在校验其 owner 和当前权限后读取。外部上传不能指定此模式；它不恢复 FileBusinessAccessPolicy 或文件权限码。

内部上传直接预留 `PENDING_UPLOAD` 资产及普通绑定，以 fileCode 签发短期对象存储上传 URL，并在完成时核验对象大小、摘要、期限和状态；不再持久化上传 grant 或执行文件授权。`InternalArtifactBindingPolicy` 只约束可创建/删除角色，`FileMutationGuard` 只保护已发布或材料引用等不可变事实，均不判断主体权限。Hold、共享引用与各业务自身的操作权限继续生效。

外部文件 actor 使用 EXTERNAL_SUBJECT，验证领域的外部主体也使用 EXTERNAL_SUBJECT。通知收件人类型为 SYS_USER、CUSTOMER、EXTERNAL_SUBJECT、EMAIL_ADDRESS、PHONE_NUMBER、DINGTALK_GROUP。EXTERNAL_SUBJECT 必须由注册 resolver 解析，旧外部 ID 不得伪装成 SYS_USER。

工作流责任 code 符合 `[A-Z][A-Z0-9_]{0,29}`，保留 CUSTOMER/PLATFORM/EXTERNAL 常量并允许所属 App 注入其他 code 的策略；责任标记不决定对象可见性或认证身份。旧 code 的可读性不自动恢复其业务策略。实例固定模板版本，表单 Handler 从可信上下文校验归属并调用所属应用服务；业务写入和流程推进加入同一事务。Agent 工具、审批、知识来源和沙箱执行各自校验当前授权和固定版本，不因为流程已启动就永久允许。

## 审计与恢复

业务归属、认证身份、审计主体和执行来源分别建模。可变配置保留创建/最后修改主体；审核/发布/撤销等保留不可变动作；技术过程保留 requestedBy/triggeredBy 和实际执行引用。不能把请求人默认当 Worker 执行者，也不能把客户、资源或任务 ID 当操作主体。

事件安全上下文只来自 `EventEnvelope.context` 的受控 App/Tenant 契约；payload 同名字段不能覆盖。任务和 Listener 从持久事实恢复 App 与来源，缺少必需字段拒绝。

当前业务流程不向中央 `audit_log` 追加动作或访问摘要；独立审计能力、既有历史查询与留存继续保留，后续按[明确用例](../foundation/audit/integration-design.md)接入。行级主体、原生发布/审批/恢复事实和权限校验继续由所属模块维护；中央摘要不能替代它们。存量缺口按 [AUDIT-ACTOR-001](../scope/quality-gates-scope.md#审计主体基线-audit-actor-001) 管理。

## 验证要求

[端点授权契约测试](../../backend/saasforge-app/src/test/java/io/saasforge/app/web/security/ApiEndpointSecurityContractTest.java)读取生产类中的 Spring MVC 映射，包含条件装配的控制器。逐条核对公开入口、主体、API Key、专用回写、权限、范围与 OpenAPI 认证声明。自助操作和由所属服务校验动态资源的端点须单独登记。新增此类入口还须用所属模块的测试证明资源归属和动作授权。[权限目录数据库测试](../../backend/saasforge-app/src/test/java/io/saasforge/app/iam/persistence/PermissionCatalogContractPostgresTest.java)对照空库迁移后的有效 API 权限与作用域。

至少覆盖：双 App/双租户隔离、未知/缺失 client 拒绝、失效 Session、权限撤销后拒绝、默认不支持 ASSIGNED、客户端主体/App/Tenant 覆盖失败、API Key 显式允许、文件登录及 App/租户隔离、绑定与生命周期保护、系统空主体与来源合法组合、关键动作历史不被覆盖。

MVC 测试验证 HTTP 契约，应用服务测试验证授权决策，数据库测试验证查询过滤和约束，应用 smoke 验证装配。历史验收文档不提供当前测试通过的证据。

权限维护仅允许 API 类型开启 API Key 授权。默认目录没有纯前端动作时不制造 BUTTON 占位。菜单读取动作也是 API，不能通过 MENU 类型规避服务端动作登记；菜单关联与权限分类分别建模。


## 通用凭据 OAuth 公开协议白名单

仅 GET/POST `/api/v1/credential-oauth/callback/{registrationId}`、GET `/api/v1/credential-oauth/authorizations/{attemptId}/complete`、GET `/api/v1/credential-oauth/result` 声明 `@PublicApi`，认证方式仅 ANONYMOUS。发起、状态和撤销不公开；状态查询还校验实际发起人。具体证明、会话与日志边界见[OAuth 部署约束](credential-oauth-deployment.md)。
