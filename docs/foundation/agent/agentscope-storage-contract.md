# AgentScope 状态存储契约

当前 Agent 运行时使用 AgentScope Java 2.0.5，所有产品入口通过统一宿主执行。

## 身份与执行租约

`AgentSessionKey` 固定 App、tenant、主体类型/ID、Thread 和 Release。SDK user/session 字符串只由此值对象生成，外部传入其他字符串会被拒绝；没有默认 App 或匿名回退。租约申请还必须匹配持久化 Run 的完整身份与 async job。

`AgentSessionLease` 包含数据库 session ID、Run、job、递增 fence 和数据库时钟计算的期限。claim/renew 使用数据库时钟；TTL 必须在 1 毫秒至 15 分钟。独立 `requireActive` 只用于入口检查，状态读写使用 `withActiveLease` 在短事务内锁定 session 行，并在返回前再次检查当前数据库期限。此回调内禁止模型、工具和网络调用。

MyBatis 的租约、状态查询禁用缓存复用并刷新事务本地缓存，避免后续检查读到过期前的结果。版本冲突抛出 `AGENT_SESSION_CONFLICT`，不返回可能触发 SDK 覆盖重试的失败标记。

## 载荷与版本

State 使用 SDK JSON codec 编码；列表显式记录 list 类型，workspace 只接受 JSON 数据对象。存储信封包含 SDK/codec 版本和内容种类，解码类型由 Java 调用方提供，不从数据库类名加载。

Codec 1 支持读取 2.0.3 写入的状态、workspace 和轮次凭据。正常写入用当前 SDK 版本同步更新正文和行版本字段，无需批量重写。部署时先停止并替换旧 Worker，2.0.3 Worker 无法读取 2.0.5 写入的数据。

正文以 canonical JSON 明文保存，摘要是内容的 SHA-256。摘要不匹配、版本不支持或内容已抹除时均报错，不当作空会话。抹除后正文为空，摘要保留。

原生聚合 State/workspace 单项采用独立 1 MiB 编码上限；普通消息等载荷仍受既有 64 KiB 默认上限约束。原生存储另校验载荷大小、会话总量和条目数，不把历史累计大小误用为单条消息限制。真实 Harness 两轮各 35,000 字符的保存/恢复回归覆盖超过 64 KiB 的状态，并验证超出 1 MiB 拒绝。

删除保留版本墓碑；普通 save 仍校验 fence，CAS 按版本推进。SDK expectedVersion=0 允许创建当前不存在的内容；重建墓碑时版本继续递增，旧正数版本不会重新命中。

## 虚拟 workspace 与来源

BaseStore 只接受固定 `workspace` namespace。数据库保存相对路径；SDK 要求的 `/workspace/...` 虚拟路径显式映射为相对键。拒绝其他绝对路径、Windows drive prefix、反斜杠、空路径段、`.`、`..` 和控制字符。没有本机文件回退。

每次装配显式提供 Clock、ASSIGN_ID 供应者、到期时间、单项载荷大小、会话载荷总量与最大条目数。墓碑计入条目数量，更新不延长已有内容的期限。SDK bus、async registry 和大工具结果都固定在此虚拟根下。

来源关联表已建立，存储 session/State/workspace 的来源版本与最早期限。来源注入和当前授权守卫覆盖 Skill、输入消息与发布版本；外部知识/记忆通过通用来源端口接入，详见[外部服务契约](./external-services-contract.md)。

## 到期与来源失效

State/workspace 正文到期后继续保存，读取与执行仍校验期限、来源授权、有效会话和租约。原 `agent-scope-payload` 擦除目标已退出目录，不注册替代擦除或隐式删除目标。

来源到期或撤权时只失效整个 session 并递增 fence、释放当前租约；不清空 State/workspace 或历史输出正文，不删除来源依赖。旧 Worker 无法继续读写，其他 App/tenant 不受影响。来源不再有效的历史仍不可被读取或恢复，不能靠重新授权或重写依赖集合复活失效 session。SDK 明确的 delete/evict 与用户主动删除仍按原生业务语义处理，墓碑和版本继续生效。

审计类型登记见 [质量范围](../../scope/quality-gates-scope.md)。结构见[当前初始化基线](../../../backend/saasforge-app/src/main/resources/db/migration/V20261222223000__complete_platform_schema.sql)。验证使用一次性 PostgreSQL 容器，不清理任何已运行的开发数据库。

## 原生轮次提交与中断隔离

完成时显式调用 SDK `saveAgentState(RuntimeContext)`，并在同一短事务内保存全部状态 revision 集合与 `turn:<runId>` manifest。至少 `agent_state` 必须在本批次发生实际 revision 推进；回调空跑、部分写入或后续覆盖都不能被接受。提交前在锁内封存该 store；已经排队等待同一根锁的写入也必须再次检查封存状态。最终结果事务失败时可以重新读取完整 manifest 接受结果，无需再次调用模型。

审批暂停对应独立 `suspension:<runId>` manifest，记录原始 SDK 工具调用 ID 集合、最后 PRIMARY 模型观察和完整状态 revision。只有保存完整暂停状态后才推进为 `WAITING_APPROVAL`。宿主核对原生待处理调用与 manifest，随后以空输入启动 SDK 恢复。工具继续使用原调用身份和冻结参数，已知成功回执可重用。出现新的模型观察、部分状态写入或未知执行回执时拒绝重跑。

开始执行后失败、取消或到期会单独阻止该会话再次执行。来源校验仍可授权读取此前已接受的历史；后续新执行需要新建 Thread。执行前取消不阻止原会话继续使用。宿主每五秒续租，每 200 毫秒检查持久 Run 状态，并将取消和超时传递给 AgentScope `AgentRun`。浏览器/SSE 连接不持有 SDK subscription。
