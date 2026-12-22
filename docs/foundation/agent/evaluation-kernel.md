# 外部 Agent 评测边界

日期：2026-10-22

内置数据集、断言评分器、执行内核及其本地 API 已移除。评测服务负责数据集、执行编排、评分与结果，SaaSForge 仅保留 `AgentEvaluationPort` 的提交、查询和取消契约。

精确 Release、可信 App/租户/主体、外部字符串引用、幂等键以及 `UNKNOWN` 查询恢复的约束见[外部服务契约](./external-services-contract.md#外部评测)。没有供应商默认实现，普通 Agent 预览、发布与审批继续独立运行。
