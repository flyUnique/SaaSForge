# HTTP 回调独立 AsyncJob 设计

用户于 2026-11-07 明确要求按已讨论方向实施：HTTP 回调脱离定时任务，提交统一 AsyncJob 后立即触发，统一 30 秒扫描只兜底；清理多余验收定时配置并重新验证 OAuth2。

## 机制与边界

在 http-client 内增加独立异步提交服务和 Handler，复用 AsyncJob 的持久化、事务提交后 THREAD 触发、幂等、锁、期限、结果和统一扫描。http-client 只依赖 async-task，不反向依赖 scheduled-task；不新增调用表或独立定时器。async_job 是唯一异步执行事实源，沿用技术过程分类，真实 requested_by 与 SYSTEM 执行引用分离，不新增审计缺口或迁移。

独立调用通过可信 SecurityContext 提交；应用端口复核当前 SYS_USER/Bearer 会话和 http-client:profile:write、credential:material:use。任务固定保存来源 App、租户、真实发起人、会话 ID、Profile 和有界请求快照，凭据只引用绑定，秘密不进入 payload。执行时复核持久化 RUNNING job/attempt/请求和当前会话权限。禁止从公共通用 AsyncJob 接口伪造、修改、人工重试或远程回写此专用类型。独立调用单次 attempt，UNKNOWN 永久失败；重新提交同幂等键只能返回原 Job，内容或发起人不一致拒绝。

现有 scheduled-http-callback 保留定时触发与记录校验，HTTP 发送与响应摘要抽到 http-client 共享执行器；定时 HTTP 任务也使用 THREAD 提交，事务提交后才执行。定时任务继续拥有自己的计划、触发事实和既有非 2xx 重试策略。统一 scanner 保持 ENABLED / 30 秒，不承担首次立即执行。

API 使用 POST /api/v1/http-endpoint-profiles/{profileId}/async-invocations，当前 Bearer/RBAC 约束沿用 Profile 维护与材料使用权限；只返回 jobId，不返回凭据或响应原文。管理页增加“异步调用”，输入路径、方法、普通 Header 和正文，展示 Job 受理结果并可进入统一任务页查看。失败保留输入，防同步重复提交，提交结果不确定时复用同幂等键。

## 取舍

只改 SCHEDULED 为 THREAD 能改善首次触发，但无法解除 Handler/凭据对定时触发记录的要求；不采用。新增独立调用表会重复 AsyncJob 事实，本次无此需要。选择独立提交/执行契约加应用授权端口，以最小依赖复用已有机制。

## 验证与清理

测试证明独立回调无需计划、立即触发、跨 App/租户拒绝、会话撤权拒绝、伪造/旧 attempt 拒绝、幂等冲突和 UNKNOWN 不重发；原定时 HTTP 回调保持有效。补 ApplicationContextRunner 和应用 context smoke、Web/RBAC、前端交互。后端全量/前端门禁按实际结果登记。

仅清理本线程创建的验收任务定义与计划；有触发历史的配置使用所属服务停用/归档，不删除历史或 UNKNOWN，不改其他业务任务。浏览器以新的受控 HTTPS 合成凭据验证授权回调、四类客户端认证、自动获取/刷新、UNKNOWN 保护与显式重新授权、远端撤销及撤销后拒绝；直接提交 HTTP AsyncJob，不再创建验收定时任务。全程核对统一扫描为 30 秒。
