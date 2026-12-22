# 文件解析工具统一版本与在线调试

用户已授权：同一工具版本支持正式流程和在线调试，移除调试专用版本，保留独立运行记录与权限隔离，完成验证。

## 约束与结果

- 工具目录只注册现有 17 个内置 v1 工具；在线调试绑定 `FileParseToolRegistry` 的真实对象及其精确 descriptor/digest，并调用其 `execute`，不复制另一套工具或改写版本标签。
- 正式 Flow、Golden 与 TOOL_DEBUG 共用当前工具执行契约及算法。独立调试输入适配负责可信文件、页面与测试 JSON 的准备，原子工具使用现有 typed port。纯工具调用真实工具实现。避免重复 crop、candidate、page projection、expression 业务算法。
- 当前共享 schema 增加封闭的 TOOL_DEBUG 归属变体：明确 session/run、`toolDebugArtifactId` 和 checksum、独立 source reference。不得伪装正式 artifact/group 或 Golden run/case 身份。引用只能由已校验持久记录生成。collection 必须有完整有序输入清单，不能伪造生产 sourceArtifactIds。
- catalogue 与 capability 的 code/version/implementationDigest 完全一致；实现闭包包括独立调试适配与共享 kernel。旧冻结定义、plan、Run 的版本/digest/command 均不重写；已有漂移校验继续生效。
- Session、Run、Artifact、Job、原生调用、保留和资源租约继续独立。当前权限重新校验，App/tenant/requester 三重隔离，正式执行权限不隐含调试执行权限。
- 移除 v2 可执行注册。历史成功 v2 仍可按原权限读取和作为新 v1 输入引用，标签真实。旧 Session 不接受新的 v2 命令；同幂等键返回原 Run。
- 原生事实核对独立于当前可执行 operation，删除版本后仍可核对已经发起的调用；不得因此供应商重派发。活跃旧版本在创建技术输入前拒绝执行：已知结果收敛失败，未决调用维持 UNKNOWN 与保留；终态 UNKNOWN 不重放、不改写、不清理。
- 无数据迁移，无历史删除，无修改已交付 migration，无扩大权限。

## 验证范围

覆盖全部 17 个真实注册工具与精确实例调用、共享纯算法结果、正式/Golden Flow 编译与发布、封闭 schema 与伪造引用拒绝、历史 v2 阅读/复用/停止执行、原生已知事实与 UNKNOWN、三维 owner 隔离和当前权限撤销。前端验证精确版本绑定、历史标签、晚响应隔离、原型及真实本地执行。未配置外部 OCR/AI 不能声称供应商调用验收通过。
