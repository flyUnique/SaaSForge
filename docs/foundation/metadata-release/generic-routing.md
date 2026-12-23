# 通用元数据版本路由接入

日期：2026-10-10

`saasforge-metadata` 提供唯一的策略、选版、不可变修订和执行绑定机制。生产 `REPORT_VERSION` 已通过 `ReportRouteResource` 接入；Report 普通提交、预览、固定计划、跟随计划、异步 Worker、重试及数据集读取都使用 `RouteService`。原生别名、渠道和明确修订引用继续由所属模块的真实入口选择并固定精确引用，不能用内容目录的最大已发布版本推测执行意图。

## 能力与资源授权

内容历史的 `MetadataVersionProvider` / `MetadataResourceSchema` 必须声明 `MetadataRuntimeSupport`：原生权威、实际 scope、selector，以及通用 FOLLOW/FIXED 支持或精确的拒绝原因。历史读权限不等于执行权限。只有 `selector=ROUTE` 且有真实 `RouteResource` 注册的资源提供策略配置；非执行目录、原生 alias/channel、显式 revision 消费者不显示通用放量面板。完整类型矩阵见[元数据契约](../metadata-change/contract.md)。

`RouteRegistry` 对每个类型只接受一个权威提供方，重复注册阻止启动，未知资源明确拒绝。通用机制支持 APP / TENANT / GLOBAL：APP 身份包含 App；TENANT 身份同时包含 App 和所有者租户；GLOBAL 的 App/租户字段为空。执行绑定另存可信来源 App 和运行租户，GLOBAL 所有权不授予跨 App 执行权限。Controller 从当前可信 `SecurityContext` 构造身份，客户端只选择已登记 scope。REPORT 的原生定义实际为 APP，因此其提供方只声明 APP；不能因为通用机制支持其他 scope 就伪造 Report 全局或租户所有权。

提供方负责以下契约，通用核心不固化 Report 权限或租户策略：

| 方法 | 职责 |
|---|---|
| `descriptor()` | 声明实际所有权 scope、类型、FIXED 能力、有类型的条件与稳定分桶维度 |
| `requireAccess(context, identity, action)` | 校验当前模块管理权限与数据范围，叠加通用路由动作权限 |
| `requireExecute` / `requireFixed` | 独立校验执行资格和指定版本资格；重试仍检查当前权限 |
| `currentVersion(...)` | 从真实原生发布入口取得精确 current；没有 current 返回空，不能猜最新历史 |
| `exactVersion(..., reference, purpose)` | 校验归属、不可变内容修订、摘要、依赖闭包、当前可用性与撤销；不得返回可编辑草稿 |
| `trustedDimensions(...)` | 从当前可信身份和服务端登记资料取得条件维度，拒绝客户端属性覆盖 |
| `trustedAudience(..., dimension)` | 读取所属资源当前可用受众，供一次冻结的全量草稿使用 |
| `validatePolicy(..., trustedAudienceSnapshots)` | 校验模块维度/成员资格；使用已冻结名单时不再次读取不同名单 |

REPORT 的管理动作要求当前 SYS_USER/Bearer、ADMIN 管理范围或 SUPER_ADMIN，并执行 Report 读权限；执行另外要求 `report:execution:run`。租户条件只接受当前 App 的活跃租户及活跃 App 关联。HTTP 管理需要实际会话；后台健康任务从持久化来源 App/运行租户/注册发起人恢复当前 IAM，再执行相同模块授权，不伪造浏览器会话。

## 精确引用与选择

版本引用为 `{origin, version, preparation}`。NATIVE 的 preparation 必须显式为空，版本由原生权威核验；PREPARED 必须携带真实安装材料、计划修订、源 artifact、目标原生 owner 和 candidate，且 `version` 与 candidate 的真实版本 ID 一致。不得用空 installationId、空 releaseSetId 或最大 PUBLISHED 判断 origin。

`ExactVersion` 保存完整 reference、真实 contentRevision、SHA-256、精确依赖及准入修订。REPORT 原生版本使用定义内容摘要；SEALED 安装候选使用 installedDigest，两种事实不可混同。PREPARED 准入要求安装 READY、同一计划的完整闭包、原生 SEALED 归属及当前环境配置绑定。NATIVE 则固定实际 Report → BI → Exchange 依赖和环境配置。原生当前变化不改写已受理任务，但安全撤销、权限撤回和依赖漂移即时拒绝。

原生 Query 闭包必须显式区分 `configurationOrigin=NATIVE_VERSION` 与 `CONFIGURATION_BINDING`。前者使用 ExchangeDataSourceVersion 自身的不可变连接配置，保存精确 `dataSourceVersionId` 和 `dataSourceDigest`；后者额外固定当前原生权威返回的 `configRevisionId` 与 `bindingDigest`。普通作者版本合法没有安装配置绑定，不能因此拒绝或猜补一份安装。每次执行继续读取当前租户 grant、数据范围和安全校验；这些授权事实不混入跨租户共享 policy 的内容摘要，也不能从冻结的内容引用中继承旧权限。配置 origin、精确版本和内容摘要任一变化都不能复用已有绑定。

维度类型为 STRING / NUMBER / BOOLEAN / INSTANT / STRING_SET，运算符必须已登记。条件仅为 PREDICATE / ALL / ANY 树，不执行脚本。深度最多4，全策略节点最多64；规则最多32，每规则最多16候选，比例为0..10000整数基点。排除项先于有序规则，首条匹配规则独占选择；候选占连续互斥桶，剩余桶使用明确稳定版本。无稳定基线只允许明确、完整分配的受众；未命中者不可执行。候选不可用明确失败，不静默重新选版。salt 和 bucketDimension 在同一路由身份中不可更改。

## 策略、原生应用与绑定事务

保存追加 SAVE 草稿，激活重新核验所有版本后追加 ACTIVATE；暂停追加 PAUSE 并让新请求使用稳定版本。回滚验证指定历史策略，追加 ROLLBACK 并激活，保留旧事实。全量操作只保存草稿：服务器一次读取当前完整受众，将名单固化为普通有类型的条件；未来新增成员不会自动加入，随后必须显式激活。健康异常可暂停，或追加 WITHDRAW_CANDIDATES 清除候选；有更新草稿时优先暂停并保留草稿。

正式应用在同一事务锁定受影响的完整路由身份及原生资源、核对预览中的 `RootVersion(identity, versionNo)`，应用原生发布动作，再追加 NATIVE_CURRENT 事实，结束候选策略，让后续 FOLLOW 使用真实原生 current。撤回同样验证原生安装一致性与影响事实。没有路由行时也使用同一身份事务锁，不能用无记录跳过锁。正式应用预览和回执只支持当前 schema 2；旧 schema 明确拒绝。

`metadata_version_route_policy` 是可独立维护配置；创建主体、创建时间、完整身份不可改，配置更新必须 exact-next CAS、动作主体与时间完整。`metadata_version_route_revision` 为不可变动作事实；`metadata_version_route_binding` 为不可变受理绑定。绑定与业务任务创建必须在同一可写事务：

```java
var binding = routes.bind(context, identity, mode, explicitReference,
        persistedIdempotencyKey, canonicalBusinessRequestSha256);
// 同一事务创建业务任务，保存 binding.id() 与任务自己的可信来源上下文。
```

同一来源 App/运行租户/环境/完整 owner/幂等键只受理一次；绑定存在时先核对主体、请求摘要、模式和指定引用，再复核当前权限与精确内容。Worker 从持久化任务和绑定恢复，不能重新解析 FOLLOW。FIXED 计划在创建时保存真实绑定，FOLLOW 计划在每次受理新执行时创建绑定。任务发起人事实与实际 SYSTEM 执行来源分别保存。

## API 与观测

唯一前缀为 `/api/v1/metadata-version-routes/{resourceType}/{resourceKey}?metadataScope=APP|TENANT|GLOBAL`。管理仅 SYS_USER/Bearer，校验 `metadata:version-route:read/write/activate/pause/rollback` 和 `metadata:version-route` 的 ALL 数据范围，再执行模块授权；API Key 不允许管理、解释或观测。没有公开绑定写接口。

| 请求 | 当前契约 |
|---|---|
| GET / PUT 基础路径 | 描述及独立编辑/激活状态；保存 `expectedVersion, policy, reason` |
| POST `/activate` / `/pause` | `expectedVersion, reason` |
| POST `/rollback` | `expectedVersion, targetRevision, reason` |
| POST `/full-audience` | `expectedVersion, stableVersion, candidate, dimension, salt, health, reason`；不接受客户端名单或未来成员开关 |
| GET `/revisions` | `pageNo/pageSize`，最大100；标准 PageResult 倒序动作事实 |
| POST `/explain` | `mode=FOLLOW|FIXED, reference`；只解释当前可信上下文，不创建执行或绑定 |
| POST `/observe` | `revision`；观察当前激活修订，不重开窗口 |

所有 Long ID、CAS、修订和计数为规范十进制字符串；允许0的计数/CAS独立校验。分页编号、分页大小、比例与秒数为有界 JSON 整数。拒绝数字 ID、非规范字符串、溢出、数字枚举及未声明的 appId/tenantId/actorId/attributes 字段。

`METADATA_ROUTE_OBSERVATION` 任务保存精确 policyId、revision、typed owner 与资源身份，并核对任务 business/source scope。样本由 REPORT 观测端口按实际候选版本、策略修订及激活窗口统计。WAIT 到期重调度；到期样本不足为 INSUFFICIENT_SAMPLES 正常结束；HEALTHY 不自动扩量。异常按配置暂停或撤回候选，并记录 SYSTEM 空主体 ID 与 `async-job:<id>` 来源；任务成功不能解释为业务验证成功。

[结构初始化基线](../../../backend/saasforge-app/src/main/resources/db/migration/V20261222223000__complete_platform_schema.sql) 直接声明统一路由结构与完整约束，不创建并行的旧路由表；后续演进只新增 migration。原生安装/发布闭包事实仍由安装存储管理，路由只引用真实准备结果，不再复制一套 Report release binding 或策略历史。

## 报表当前依赖与计划执行

编译、原生受理和 Worker 均按 ReportRendererCatalog 的精确 key、contractVersion 和统一内容摘要验证 CUSTOM 渲染器，不能无条件拒绝已注册合同或跳过依赖校验。数据集/指标的持久化依赖身份统一使用 ReportDependencySnapshotIdentity.persistedIdentities；多个绑定别名可以引用同一版本，去重后比较和计算依赖摘要，编译计划保留各别名与参数。

固定计划的冻结锚记录接受该版本的维护人，计划独立保存 executionPrincipalId。后续维护不得隐式换成修改人。请求指纹由通用 RouteRequestFingerprint 统一生成和校验，封装完整资源身份、来源 App/租户、受理主体、环境、模式、精确引用与业务请求摘要；计划校验必须使用锚保存的受理主体重算该指纹，不能把业务摘要直接与封装指纹比较。执行入口必须接受由持久化 Repository 读取的完整计划，校验执行 App、租户、报表、主体，以及锚的计划 ID、接受修订、精确版本和请求摘要；通用路由按恢复后的执行主体重新校验当前权限。FOLLOW 则在每次触发时选择。触发记录用于独立幂等键，不表示认证会话；普通 API 会话校验与可信调度受理使用明确独立契约。
