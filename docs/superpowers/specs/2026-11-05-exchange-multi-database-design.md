# Exchange MySQL 与 ClickHouse 数据源支持设计

版本：v1，用户已于 2026-11-05 批准
日期：2026-11-05
范围：data-exchange、saasforge-app 装配与迁移、platform-console 的 Exchange 配置及验证

## 目标与已确认决策

用户要求为 Exchange 数据源增加 MySQL 和 ClickHouse 支持，并已选择“共用 JDBC 流程＋数据库策略”。三类数据库使用同一套资源归属、版本、审批、凭据、查询与导出流程，由数据库策略处理真实差异。

交付应覆盖创建/编辑、两种凭据模式、连接测试、Query 安全校验、输出字段推断、预览、流式导出，以及固定版本和跨环境安装使用的配置修订。BI、报表等调用方通过现有 Exchange 查询端口使用新增数据库。

本次扩展的是 Exchange 连接的外部数据库。SaaSForge 自身的持久化、MyBatis 和 Flyway 继续使用 PostgreSQL。导入继续由已注册的业务 Handler 接受数据，本次不增加任意外部数据库写入能力。

设计中的建议由实现者提出，已随本文获得用户确认。实施按对应计划执行。

## 现状与必须处理的耦合

- `PostgresConnectionPropertiesResolver` 限定数据库类型和 JDBC URL，且承担当前配置及不可变配置修订的解析、快照、凭据重新加密。
- `PostgresDataSourceConnectionFactory` 同时实现普通与固定配置连接，负责真实资源/版本/授权校验、有界连接池和租约。
- `PostgresSqlSafetyValidator`、关系遍历和 Guard 校验处理 SQL 安全、白名单与租户/数据范围；当前部门范围使用 `= ANY(:__orgIds)`。
- 执行和 Schema 推断固定调用 PostgreSQL 的事务、`SET LOCAL`、数组参数与会话上下文，不能直接应用于 ClickHouse。
- 自动配置注册 PostgreSQL 实现；前端请求类型、创建默认值、端口与数据库显示也限定 PostgreSQL。
- 已交付基线的 `exchange_data_source_database_type_check` 仅接受 `POSTGRESQL`，需要追加 migration。
- 跨环境发布已保存数据库类型并检查目标绑定类型；新增实现必须进入同一配置捕获、准备连接、校验、发布与恢复链路。

## 方案比较

| 方案 | 优点 | 代价与边界 |
| --- | --- | --- |
| 共用 JDBC 流程＋数据库策略（用户已选） | 凭据、授权、连接池、参数、结果预算和版本绑定只有一个权威实现；新增数据库复用完整生命周期 | 需要先剥离 PostgreSQL 差异，并用现有回归证明行为保持 |
| 保留 PostgreSQL 实现，新增两套独立适配器 | 原实现改动集中，数据库代码容易单独定位 | 重复实现凭据、固定连接、执行与 Schema 推断，后续安全修复容易遗漏 |

不采用只更换驱动和 JDBC URL 的方式：它无法处理数据库隔离、事务、SQL 安全、参数和发布绑定的现有耦合。

## 支持范围与能力矩阵

实现者建议 MySQL 从 8.0 起支持，以 8.4 为主要集成测试版本；ClickHouse 使用官方 JDBC V2 的 HTTP(S) 接口，以实施时可获得的稳定 LTS 镜像固定版本验证。确切驱动、镜像和 Java 21 兼容性在实施计划/验收记录中固定，不使用 `latest`。本次不声明 MariaDB、MySQL 5.7 或 ClickHouse 原生 TCP 接口的兼容性。

| 能力 | PostgreSQL | MySQL | ClickHouse |
| --- | --- | --- | --- |
| CONFIG_REF / ENCRYPTED_DB | 保持 | 支持 | 支持 |
| 平台查询、租户查询、固定配置与安装准备 | 保持 | 支持 | 支持 |
| SQL_GUARD：ALL / SELF / DEPARTMENT | 保持 | 支持 | 支持 |
| DATABASE_POLICY | 保留当前 PostgreSQL 契约 | 明确拒绝 | 明确拒绝 |
| TENANT_DEDICATED | 保留现有存储契约，现有已发布 TENANT 查询不接受 | 本次配置明确拒绝 | 本次配置明确拒绝 |
| 只读执行、预算与结果校验 | 保持 | 数据库策略实现 | 数据库策略实现 |

`DATABASE_POLICY` 在本仓库代表固定的 PostgreSQL 会话协议；MySQL 或 ClickHouse 原生具备其他策略机制，不代表已实现该协议。新数据库在配置/发布前返回明确的能力不支持错误，不静默改为 SQL_GUARD。TENANT_DEDICATED 虽存在于当前存储枚举，但 `PublishedExchangeQueryReadService.requireApprovedIsolation` 要求 SQL_GUARD 或 DATABASE_POLICY；本次不扩展该模式，新数据库明确使用 SQL_GUARD。

SQL 支持范围是解析器和安全规则可证明安全的单条 SELECT，包括已支持的普通投影、聚合、连接和子查询。新增数据库常用安全函数按策略白名单支持；无法正确解析或证明安全的数据库专用语法明确拒绝，不能跳过校验。

## 共用结构与职责

```mermaid
flowchart TD
    A[Exchange 应用服务 / 查询与发布端口] --> B[JDBC 共用适配器]
    B --> C[资源授权 / 精确版本 / 配置修订 / 凭据]
    B --> D[参数编译 / Schema / 流式结果 / 预算]
    B --> E[按数据库类型查找策略]
    E --> P[PostgreSQL]
    E --> M[MySQL]
    E --> K[ClickHouse HTTP JDBC]
```

领域层使用有限数据库类型契约，对外保持 `POSTGRESQL`、`MYSQL`、`CLICKHOUSE` 字符串。未知类型在命令/领域构造阶段拒绝，不能保存后才在连接时失败。

模块内共用实现放在 `adapter/datasource/jdbc` 和 `adapter/sql/jdbc` 等职责明确的包中；各数据库策略分别组织，不把所有逻辑平铺在一个类中。现有 application port 继续拥有用例契约，不暴露厂商驱动类型给上层。

数据库策略至少明确以下能力，但接口粒度由实现者按真实调用点决定：

- 数据库类型、驱动类、URL 生成与校验、TLS 模式、默认端口；
- 连接/语句的只读和超时配置、是否使用事务、正常与异常清理；
- 标识符、关系名、函数及危险语法规则；
- 部门/岗位集合参数绑定、数据库会话隔离支持与 Guard AST；
- 输出字段推断、JDBC/原生结果类型读取和超时错误分类。

策略注册表显式查找，拒绝重复或缺失类型；不得按 JDBC 驱动自动发现结果猜测数据库或回退 PostgreSQL。外部驱动依赖仅加入 data-exchange，版本由后端父 POM 管理。

## 连接、凭据与固定配置

共用连接解析器继续承担 CONFIG_REF、ENCRYPTED_DB、SecretContext AAD、快照和凭据重新加密。普通连接、配置捕获、连接测试、固定配置执行、安装准备和恢复全部调用同一策略注册表。

当前应用数据库来源明确属于 PostgreSQL；选择该来源时 UI 绑定 PostgreSQL。MySQL/ClickHouse 使用显式命名配置引用或加密保存的自定义连接。现有命名配置的 PostgreSQL 默认语义保持；新增类型必须由配置或版本明确选择且相互匹配。

保留结构化 host、port、database、username、TLS 等配置，不向浏览器开放任意驱动属性或任意 JDBC URL。MySQL 默认端口 3306；ClickHouse 明确使用 HTTP 8123 或 HTTPS 8443，端口可显式配置。TLS 按策略转换并校验合法模式，安全默认值、证书验证与显式禁用的行为写入配置文档和测试。

配置修订继续以不可变原生版本的 databaseType 与快照 URL 协议共同校验类型。数据库类型不从活跃配置或当前版本重新推断；固定修订拒绝错误协议、凭据载体和类型。保留现有 PostgreSQL 快照规范、内容摘要和加密上下文，不重算或改写已发布历史。新快照的相同字段按数据库策略校验。

共用连接池继续保留有界缓存、配置身份/版本隔离、租约释放、忙池保留与淘汰。获取连接前始终重新验证完整 appId/tenantId、版本资格、共享 grant、配置撤销和固定依赖。连接归还时清理有状态配置；无法证明清理成功的连接丢弃，不能进入下一请求。

## SQL、参数与数据隔离

共用 AST 安全流程保留单条只读查询、关系/函数白名单、所有物理关系逐出现位置校验、输出契约和可信安全参数。JSQLParser 继续作为已使用的解析器；方言策略只扩展可验证的节点，不做字符串替换来伪装方言。

必须拒绝 DML/DDL、多语句、锁定读取、SELECT INTO/OUTFILE、过程调用、MySQL 可执行注释、会话变量赋值和用户注入的设置。ClickHouse 的外部表函数（例如 url、remote、s3、mysql）与用户 SETTINGS/FORMAT 等可绕过连接或结果边界的语法默认拒绝。函数白名单按数据库区分，普通 SELECT 也不得隐式调用危险网络/文件或副作用能力。

SQL_GUARD 继续从可信上下文生成 `__appId`、`__tenantId`、`__principalId`、`__allScope`、`__orgIds`、`__positionIds`，拒绝用户提供或覆盖这些参数。每个受保护关系均要求租户条件和契约声明的范围分支，JOIN、子查询、UNION、重复别名和 OR 旁路不能绕过保护。

部门集合在 PostgreSQL 保留 `relation.org_id = ANY(:__orgIds)`。MySQL/ClickHouse 使用 `relation.org_id IN (:__orgIds)`；仅经过可信参数校验的集合在编译阶段展开为 JDBC 占位符，各值仍参数绑定。空集合应恒不匹配，并由 AST、编译与真实数据库测试共同证明；不得拼入调用方值或移除部门谓词。安全契约中的 scope 类型及 guardProfileCode 语义保持一致。

关系名继续显式使用双段名称：PostgreSQL 为 schema.table/view，MySQL/ClickHouse 为 database.table/view。标识符和大小写匹配必须与真实驱动/数据库语义一致，避免因错误规范化让白名单匹配另一个对象。初始配置维持当前有界简单标识符规则，不随意放宽到任意引用字符串。

SQL 不做 PostgreSQL 与其他数据库的自动翻译。Query 在自身绑定的数据源方言中编写；更换数据库类型要创建并校验对应的新版本，旧 SQL 和旧版本绑定保持可追溯。

## 执行、Schema 推断与输出

参数 Schema 校验、精确数据源身份与摘要校验、当前授权、结果行数/读取 Guard、批量交付、溢出检测和错误脱敏留在共用流程。

PostgreSQL 策略保留当前事务只读、SET LOCAL、会话上下文和数组行为。MySQL 使用只读连接/事务、服务端及驱动预算与游标读取，禁止多语句和本地文件导入等不需要的驱动能力。资源预算取查询、数据源和模块允许值中的有效较严边界。

ClickHouse 策略不调用其驱动不支持的事务操作，不以捕获并忽略异常模拟事务成功。只读和查询时限通过真实服务端/驱动能力执行，并阻止用户 SQL 覆盖；语句取消、读取 Guard 和结果行数检测仍由共用流程承担。连接测试同时验证必须的安全/预算配置，不能只 SELECT 1 后把缺失的执行能力报告为可用。

Schema 推断优先使用真实 JDBC metadata；驱动不能在未执行语句时提供 metadata 的数据库，使用策略生成的有界零行只读查询，绑定推断所需参数且保留 SQL 安全与预算。该路径不能扫描整表、写临时对象或要求忽略 JDBC 不支持异常。

输出使用现有 Schema 类型，覆盖空值、布尔、整数、精确小数、字符串、日期与时间。大整数按既有输出契约保留精度，不能经 double 截断；ClickHouse UInt64、Decimal、Nullable、LowCardinality 等必须有真实驱动用例。Array/Map/Tuple 等复杂原生值仅在现有输出契约可明确表达时支持，否则推断/执行返回稳定的不支持错误，建议作者在 SQL 中显式转换，不静默输出驱动对象的 toString。

## 持久化、审计与兼容边界

新增一份按 Asia/Shanghai 当前时间命名的 migration，将已有数据库类型 CHECK 扩展为三种类型，并按现有数据源隔离能力增加必要的组合约束。不得修改两份历史基线或其他已交付 migration；保留所有原主键、唯一性、NOT NULL、生命周期和不可变保护。完整迁移后物理外键仍为零。

AUDIT-ACTOR-001：本次涉及的 `exchange_data_source` / `exchange_data_source_version` 沿用现有可维护配置与原生版本动作分类，配置修订仍是不可变配置捕获事实。仅扩展已存在的数据库类型约束及使用范围，无新增伪造创建/修改人；原 SYS_USER、CODE SYSTEM 来源、真实发布/审核/撤销动作与执行引用保持。若实施发现必须新增持久字段，先在计划中逐表补充分类与真实主体来源，不临时增加无语义字段。

对外 API 仍使用现有 `/api/v1/data-exchange/**`，内部 ID 保持十进制字符串。新增数据库类型不放宽 App/租户、权限、文件、审批和版本规则，也不引入默认 App、历史凭据解密回退或旧数据库 repair。

## 前端交互

在现有数据源编辑器中增加数据库类型选择；按类型展示默认端口、TLS 选项、数据库说明及可用隔离方式。当前应用来源绑定 PostgreSQL，自定义连接和命名引用支持另外两种类型。切换数据库时刷新受类型约束的默认项并使旧连接测试结果失效；不得无提示丢失用户已填凭据或沿用旧版本已通过的测试结论。

Query 编辑器从实际选择的数据源显示数据库类型、对应的 SQL_GUARD 部门谓词示例和双段关系名说明。受保护表、范围选择、字段推断、预览和保存保留现有权限及请求过期保护；类型不支持的 DATABASE_POLICY 显示明确原因。

新增交互与转换逻辑放入 `features/bi/data-exchange`，API 类型和严格解析由 `shared/api/dataExchangeApi.ts` 维护，页面只组合。保持直接编辑方式，不新增步骤向导。无需整体重设计页面。

## 验证与交付标准

1. 共用单测覆盖三类类型/配置/URL/TLS、凭据隔离、错误类型、未知类型和超时分类；安全测试覆盖数据库专用绕过、参数覆盖、空集合、重复关系及部门/本人/全部范围。
2. 三类真实数据库测试覆盖两种凭据模式的解析与连接、Schema 推断、预览、参数化过滤、流式导出、行数超限、超时、失败释放及后续请求无会话污染。至少两个 App、两个租户、同 code/同资源测试拒绝串读与错误绑定。
3. 固定配置与跨环境用例覆盖相同数据库类型的捕获/重新加密/安装校验/执行，错误类型绑定、撤销、旧版固定执行和恢复；PostgreSQL 原生行为完整回归。
4. `ApplicationContextRunner` 验证三策略、共用端口、准备/固定连接及自定义 Bean 替换；saasforge-app 的实际 context smoke 验证自动配置链，避免同配置 Bean 条件注册丢失。
5. 新 migration 在完整 Flyway 链上验证，历史基线 hash 不变，执行 `python3 scripts/check_no_physical_foreign_keys.py`，实际 schema 外键数为零。
6. 后端执行聚焦回归后运行 Java 21 的完整 `mvn -f backend/pom.xml clean test`。前端运行 admin-web lint/typecheck/test/build、平台包相关测试与设计门禁，浏览器验证三类型创建、类型切换、错误保留、推断/预览及小屏/键盘操作。
7. 记录真实命令、驱动/镜像版本、测试统计、跳过和失败。没有可用真实 MySQL/ClickHouse 环境时保留明确验收限制，不能把 mock 或容器未运行声称为已完成数据库联调。

交付包含实现、追加 migration、配置说明、能力矩阵与实际验证报告。推送、合并、服务重启或部署根据用户另外的明确指示执行。

## 实现者可自行决定的细节

共用类的精确名称、策略接口拆分、驱动依赖的稳定版本、固定测试镜像、TLS 参数到驱动属性的具体映射、metadata 零行探测的语法和测试夹具组织由实现者按官方契约验证后确定。不能改变上面的支持范围、只读与隔离保证，也不能通过关闭校验来解决驱动差异。

## 设计检查

2026-11-05 独立 builder check 已完成，结论为“nothing important left”。该检查只说明文档可以进入实施规划，不代表功能、数据库联调或测试已经完成。

## 依据

- [Exchange 现行契约](../../foundation/data-exchange/implementation-contract.md)
- [应用与租户作用域](../../architecture/app-tenant-data-scope.md)
- [编码规范](../../scope/coding-standards.md)
- [质量门禁](../../scope/quality-gates-scope.md)
- [MySQL Connector/J：游标读取、只读传播和语句超时](https://dev.mysql.com/doc/connector-j/en/connector-j-connp-props-performance-extensions.html)
- [MySQL 8.4 事务访问模式](https://dev.mysql.com/doc/refman/8.4/en/set-transaction.html)
- [ClickHouse JDBC V2 官方项目](https://github.com/ClickHouse/clickhouse-java/tree/main/jdbc-v2)
- [ClickHouse 查询权限与 readonly 语义](https://clickhouse.com/docs/concepts/features/configuration/settings/permissions-for-queries)
