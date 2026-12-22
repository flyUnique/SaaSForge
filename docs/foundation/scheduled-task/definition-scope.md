# 定时任务定义作用域

2026-09-20

任务定义默认全局共享，允许管理员在任务模板页面切换为当前 App。定义的可见性与运行计划的执行作用域、租户和来源 App 分开管理。

公开 DTO 仅使用 `defaultExecutionMode` 与 `triggerType`，不保留旧响应字段别名。计划创建及内部调用必须显式传递 `executionScope`；不存在推断执行作用域的旧重载。

## 定义与运行计划

| 对象 | 作用域规则 |
|---|---|
| GLOBAL 定义 | `metadata_scope = GLOBAL`，`app_id is null`，各 App 可读取并引用 |
| APP 定义 | `metadata_scope = APP`，`app_id` 为可信当前 App，仅该 App 可读取、维护和引用 |
| APP 运行计划 | `execution_scope = APP`，非空 `tenant_id`、`source_app_id`；来源 App 必须可信 |
| PLATFORM 运行计划 | `execution_scope = PLATFORM`，平台租户、`source_app_id is null`，用于明确的平台机制 |
| 触发记录、异步任务 | 从计划逐级保存执行作用域和来源 App；不能根据 GLOBAL 定义或空 App 推断执行作用域 |

`allow_tenant_schedule` 仅控制是否允许租户创建计划，与 GLOBAL / APP 定义可见性无关。系统任务仍使用平台租户的既有计划。

Repository 提供独立 GLOBAL 查询、严格 APP 查询及显式 `findVisibleById / findVisibleByCode / pageVisible` 查询。按编码引用时，当前 App 的定义优先于同编码 GLOBAL 定义。不同 App 的同编码 APP 定义互相隔离。

## 管理操作

后台“任务模板 → 修改作用域”可选择“全局”或“当前 App”。接口为 `PUT /api/v1/scheduled-tasks/definitions/{definitionId}/scope`，请求字段为 `metadataScope` 和字符串形式的 `versionNo`。

接口沿用 `SYS_USER`、Bearer 和 `scheduled-task:definition:write` 权限。目标 APP 和维护主体从可信 `SecurityContext` 解析，不接受请求中的 App 或操作主体覆盖字段。版本冲突返回 `SCHEDULED_TASK_DEFINITION_CONFLICT`。

GLOBAL 收回到 APP 前，会检查该定义的所有现存 APP 执行计划，包括停用计划；若存在其他 App 的引用，返回 `SCHEDULED_TASK_DEFINITION_USED_BY_OTHER_APPS`。数据库约束也会阻止不兼容的作用域修改和新增计划，防止并发校验绕过。PLATFORM 执行计划不归属业务 App，不阻止此切换；它通过独立的平台执行查询继续访问定义，管理页面仍按定义可见性过滤。历史触发记录不改写。

## 注册与启动

首次注册代码任务时创建 GLOBAL 定义。以后注册只刷新代码描述，保留管理员选择的作用域和定义 ID；描述未变化时不更新版本、修改人和修改时间。

Handler 通过 `executionScope()` 声明执行语义，默认 APP：

- 异步到期任务扫描、数据保留清理声明 PLATFORM，默认计划使用平台租户和空来源 App。
- 汇率同步、Agent、报表等业务执行保持 APP。默认业务计划由 Handler 的 `defaultScheduleAppIds()` 声明真实 App；页面创建则使用可信登录上下文。
- 平台机制必须声明 PLATFORM 执行，不通过某个默认业务 App 启动。

定义 GLOBAL / APP 仅控制可见性。修改定义作用域不会将业务任务变成平台执行，后台请求也不能自行覆盖 executionScope 或 sourceAppId。

Spring、XXL、手工触发、触发记录、异步入队和 Worker 都传递已持久化的执行上下文。Handler 必须显式支持 PLATFORM；MQ 信封完整传递 APP 或 PLATFORM，外部回写使用契约声明的可信来源上下文。

## 初始化与审计

数据库从当前初始化基线创建。GLOBAL 与 APP 定义具有独立唯一索引；归档定义不能启用、改绑或参与代码注册。执行计划、触发记录和任务不得用数据库默认值补执行作用域或来源 App。

任务定义和运行计划属于可独立维护的配置，保存可信创建人与修改主体。触发记录与异步任务属于技术过程，记录发起人、执行来源和任务引用。无注册身份的 SYSTEM 主体 ID 为空，并保存明确执行引用；不得使用 0、默认用户或任务 ID 冒充主体。
