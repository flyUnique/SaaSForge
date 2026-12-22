const reasons: Record<string, string> = {
  WORKFLOW_TOOL_EXECUTOR_AMBIGUOUS: '此工具匹配了多个执行器，请先修正服务端能力注册。',
  WORKFLOW_HTTP_CONFIG_INVALID: '请检查 HTTP 请求配置。',
  WORKFLOW_HTTP_PROFILE_UNAVAILABLE: '当前作用域中的 HTTP Profile 不可用或缺少使用权限。',
  WORKFLOW_SANDBOX_POLICY_UNAVAILABLE: '当前工作流的沙箱执行策略未开放这些资源或等待时长。',
  WORKFLOW_END_CONFIG_INVALID: '请检查结束输出引用的字段、类型和空值设置是否与输入契约一致。',
  WORKFLOW_WAIT_CONFIG_INVALID: '请检查等待时间、信号对象结构和完成分支配置。',
  WORKFLOW_TOOL_APPROVAL_UNAVAILABLE: '此能力需要额外审批，工作流暂不支持调用。',
  WORKFLOW_TOOL_CAPABILITY_UNAVAILABLE: '此工具版本不可用，请重新选择已发布能力。',
  WORKFLOW_EXECUTOR_UNAVAILABLE: '当前运行环境未配置此组件的执行器。',
  WORKFLOW_SUB_WORKFLOW_UNAVAILABLE: '所选子流程发布版本不可用。',
  WORKFLOW_SANDBOX_RESOURCE_UNAVAILABLE: '所选作用域中的沙箱资源不可用，请重新选择。',
  WORKFLOW_SANDBOX_CONFIG_INVALID: '请补齐沙箱资源、进程和输出配置。',
  WORKFLOW_NODE_CONFIG_INVALID: '组件配置不符合运行要求，请检查配置字段。',
  WORKFLOW_DATA_SCHEMA_UNAVAILABLE:
    '当前节点尚未提供可用字段契约，请检查来源声明、连接及能力版本。',
  WORKFLOW_NATIVE_CONDITION_UNAVAILABLE:
    '原生条件尚未接入流程运行。当前配置可以保留，但暂不能发布或执行。',
  WORKFLOW_INPUT_MAPPING_RUNTIME_UNAVAILABLE:
    '字段映射目前仅支持样例检查，尚未接入流程运行；请移除映射后再发布。',
  WORKFLOW_TOOL_TEST_EXECUTION_UNAVAILABLE: '该工具尚未开放只读样例执行，可先检查参数解析结果。',
  WORKFLOW_TENANT_TOOL_OUTPUT_CONTRACT_UNAVAILABLE:
    '当前使用租户工具版本，App 共享模板暂不能声明其输出契约；可检查参数，输出暂不能作为下游引用。',
  WORKFLOW_TOOL_SAMPLE_EXECUTION_FAILED:
    '工具样例未完成。请检查当前权限、能力版本或任务记录后重试。'
};
export function workflowDesignerReason(reason: string | null | undefined): string | undefined {
  return reason ? reasons[reason] || reason : undefined;
}
