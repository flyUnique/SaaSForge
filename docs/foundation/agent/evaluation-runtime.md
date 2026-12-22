# 外部 Agent 评测运行契约

日期：2026-10-22

SaaSForge 不再持久化本地评测数据集、版本、case、run、execution 或 operation，不注册评测 Worker、调度恢复器、评测 HTTP 与草稿评测入口。外部服务通过 `AgentEvaluationPort` 接入，详情见[外部服务契约](./external-services-contract.md#外部评测)。

提交与取消采用各自幂等键，查询使用原 submission key 和可选 job reference。未知远端效果不能自动重放，成功必须有实际结果引用。所有操作都携带当前可信上下文和精确 Release，外部任务 ID 保持字符串。

内置评测工作台与专用审核页已退出；普通 Agent/IM 审批保留原权限与独立动作事实。端口没有默认实现，也没有额外 HTTP 包装；本地契约测试不代表任何供应商已经接入。
