# 通用台账框架

日期：2026-09-20。当前交付为通用框架，业务定义、数据源与菜单由接入模块显式注册。

## 启用与边界

应用包含 ledger 模块及所需基础设施依赖后默认装配，没有 `saasforge.ledger.enabled` 开关。容量配置为：

```yaml
saasforge:
  ledger:
    maximum-rows: 10000
    maximum-bytes: 8388608
    retention-hours: 24
```

配置绑定使用 Spring Boot 标准配置优先级；修改启动配置后重启。默认提供 JDBC 持久化。BI 与 reporting 的公开读取端口可用时自动注册 `bi` 数据源；内置适配器复用 published BI 和 reporting 的受治理查询与值转换，无需自行执行 SQL。空定义目录可启动，默认不提供业务数据。GLOBAL 权限 `ledger:query:run/read`、`ledger:lineage:read` 仅登记目录，不自动授权角色。

本期是同步、有界的查询框架：最大行数 10,000、快照正文 8 MiB、分页 100 行。超限整体失败，不能截断成功。过滤通过注册参数和受治理数据集执行；框架提供白名单维度顺序、SUM/COUNT 聚合和同一快照内钻取。排序沿用数据源稳定顺序。任意跨数据集联表、时点余额算法、核销分配、异步大查询、分享和新导出功能均不在此切片。

查询快照是临时读取上下文，默认 24 小时过期、最多配置 168 小时；它不承担永久业务归档。过期后拒绝读取，当前没有物理清理任务，数据库容量须纳入部署容量计划。长期归档继续使用 reporting 的业务快照与引用保护。后续清理必须先删除过期快照下的派生视图，再删除快照，不得忽略新增的持久引用。

## 注册契约

`LedgerDefinitionProvider` 返回代码注册的定义，身份为 `appCode + code + version`。App 来自可信 SecurityContext，不接受请求覆盖。每个版本不可变，同版本重复注册启动失败，同版本内容变化后旧快照拒绝读取；升级时保留仍需读取的旧版本定义。

`LedgerDefinition` 声明：

- sourceKey、可选固定 datasetVersionId；
- columns：复用 ReportColumn；标量支持 TEXT、NUMBER、BOOLEAN、DATE、DATETIME，数据允许 NULL；
- rowKeyField：非空且唯一的 TEXT 粒度标识，内部 bigint 应由数据源转换为十进制字符串；
- dimensions：最多 8 个允许的分组字段；
- metrics：SUM 或 COUNT；SUM 字段必须 NUMBER，并显式声明 unitDimensions；
- parameters：参数名和标量类型白名单；必填、业务约束由数据源再次验证；
- 可选 SourceMapping：resolverKey、objectType、idField、versionField。

SUM 的 unitDimensions 表达币种/计量单位等不可混加边界。非空 groupBy 必须包含它们；分组层级尚未拆开单位时，该行指标返回 NULL。多币种总计同样返回 NULL；COUNT 不受此限制。数量等无单位度量应显式传空集合。框架不推断科目、核销金额、汇率、借贷方向或比率。

生产模块只需声明 provider Bean；具体资料关联和口径仍由所属业务模块维护。测试中的 fixture 数据源不进入自动配置。

## 数据源接入

`LedgerSource` 包含：

```java
String key();
void authorize(SecurityContext context, LedgerDefinition definition,
               Map<String, ReportScalar> parameters);
Loaded load(SecurityContext context, LedgerDefinition definition,
            Map<String, ReportScalar> parameters, int maximumRows);
void authorizeSnapshot(SecurityContext context, LedgerDefinition definition,
                       Map<String, ReportScalar> parameters, String sourceStamp);
```

`load` 必须返回一个一致读取边界内的完整结果、稳定行序、来源版本戳和更新时间。不能逐页读取变化中的业务表再声称是同一快照，不能静默截断；适配器要在数据库/外部服务边界限制资源。结果列必须精确匹配声明、行键唯一，金额用 BigDecimal。

`authorize` 在新查询前执行，`authorizeSnapshot` 在每次读取、钻取、溯源前执行。默认后者调用前者；若源权限会在同一用户/数据范围下按具体对象变动，适配器必须校验固定参数/版本对应的当前授权。禁止空实现。BI 适配器重新解析当前 Query execution stamp，权限撤回或策略版本改变后拒绝旧快照；数据集被禁用或版本不可执行同样拒绝。

框架额外校验可信 SYS_USER/Bearer/非空 session、App、tenant、原请求人、当前权限及数据范围摘要。同一人重新登录可以继续读取范围仍一致的未过期快照；原请求 session 作为技术审计事实保留。框架不接受 SecurityContext 的客户端序列化副本。

## 固定查询与钻取

查询保存定义副本、参数、groupBy、原始行、来源戳、当前安全摘要、真实 requester/session、时间和幂等键。快照与视图数据库 UPDATE 均被触发器拒绝。

幂等范围是 source_app_id + tenant_id + requested_by + idempotency_key。同请求重试读取原快照；同键不同参数、定义或分组冲突。并发读查询可能执行多次取数，但数据库只保留一份赢家快照；读取型 provider 不得在 load 中推进业务状态。

每个 view 保存固定 snapshot 和分组路径。客户端只提交服务器生成的 viewId/rowKey；服务端重新定位该行并派生下一层条件。页码与 rowKey 不等价，rowKey 在整个当前视图稳定。回退重新读取旧 viewId。全部指标、分页和下钻从原始快照计算，源数据变化不会改写旧查询。

## 溯源接入

定义 SourceMapping 后注册 `LedgerEvidenceResolver`：

```java
String key();
boolean canRead(SecurityContext context, EvidenceRef reference);
Lineage resolve(SecurityContext context, EvidenceRef reference, int maximumNodes);
```

EvidenceRef 是 type/id/version。只能从已授权叶子行的固定字段生成；请求不能提交任意对象引用。解析器必须返回精确历史版本，不能以当前内容替代历史内容。无法还原时返回明确错误。已归档业务证据的保存与引用保护由证据所属模块负责。

响应最多 50 个节点和 100 条边，必须包含根节点，节点身份唯一、边两端存在。框架逐节点调用当前 canRead，移除不可见节点及其关联边。节点仅包含安全标签、类型、发生时间与操作者展示；不返回存储 URL、文件正文或 AI 原始响应。文件操作必须另走文件模块，校验登录、App/租户、绑定及生命周期。

## HTTP

全部位于 /api/v1，只允许 SYS_USER/Bearer。查询正文上限 64 KiB，拒绝未知字段、重复 JSON 属性和尾随 JSON；无客户端主体、租户或 App 覆盖字段。

| 方法 | 路径 | 用途 |
|---|---|---|
| GET | /ledgers | 当前 App 已注册目录 |
| POST | /ledgers/{code}/queries | version、parameters、groupBy、idempotencyKey |
| GET | /ledger-views/{id}?pageNo=1&pageSize=20 | 原快照分页 |
| POST | /ledger-views/{id}/drill | 正文只允许 rowKey |
| GET | /ledger-views/{id}/rows/{rowKey}/lineage | 叶子对象证据 |

值格式为 `{"type":"NUMBER","value":"9007199254740993.25"}`；金额、ID、total 都以字符串返回，NULL 为 `{"type":"NULL","value":null}`。定义目录隐藏 providerKey、datasetVersionId 和来源字段映射。

## 共享前端

`packages/platform-console` 导出 `LedgerExplorer`、`LedgerGateway` 相关类型和 `defaultLedgerGateway`。组件接收 gateway，加载目录但不自动取数；由用户发起查询，提供参数、分组、分页、钻取面包屑、来源面板和错误重试。金额保留十进制字符串，不转 JavaScript Number。请求乱序隔离，结果不确定的查询重试复用原幂等键。

组件不注册业务路由或菜单。业务接入时在业务页面组合并传入 gateway；复杂业务动作使用原应用服务，不从台账直接修改业务事实。

现有宿主配置好平台 API 客户端与登录上下文后，可以直接组合：

```tsx
import { LedgerExplorer, defaultLedgerGateway } from '@saasforge/platform-console';

<LedgerExplorer gateway={defaultLedgerGateway} />
```

也可传入实现 `LedgerGateway` 的独立 gateway；`initialLedgerCode` / `initialLedgerVersion` 仅用于预选已授权目录中的定义，不会触发自动查询。字段标题当前使用注册列键，指标标题使用定义中的 label。

## 数据审计与验证

ledger_snapshot 是技术查询捕获，ledger_view 是不可变派生导航记录；都保存真实 requested_by。snapshot 同时保存原 request_session_id，view 继承该来源并保存派生创建时间；快照与派生视图使用完整 App/tenant/actor 的逻辑引用，所属服务和查询条件校验同作用域与请求主体，不依赖物理外键。没有默认 App、SYSTEM/0 或 updated_by 伪造；跨模块访问仍通过公开端口。

验证覆盖分组/NULL/多单位/高精度金额、固定快照、双 App/双租户、来源撤权、幂等竞争、数据库重读与 UPDATE 拒绝、来源节点/边过滤、严格 HTTP 输入、string ID，以及应用完整迁移装配。实际命令与最终结果记录在本文的验证与接入要求的验证记录中。
