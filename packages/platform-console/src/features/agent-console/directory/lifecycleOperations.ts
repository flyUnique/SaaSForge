import type { LifecycleAction } from '../../../entities/agent/lifecycleTypes';
import { getLifecycleReceipt, parseLifecycleIntent, submitLifecycleAction } from '../../../shared/api/agentLifecycleApi';
import { ApiError } from '../../../shared/api/httpClient';
import { agentOperations } from '../agentOperations';
import { directoryError } from './directoryOperations';

export const lifecycle = agentOperations('agent-lifecycle-operations', parseLifecycleIntent, getLifecycleReceipt, submitLifecycleAction);
export const verbs = {
  RETIRE: '退役', SECURITY_RETIRE: '安全退役', DELETE: '删除', ABANDON: '废弃', UNBIND: '解绑'
};
export const consequences: Record<LifecycleAction, string> = {
  RETIRE: '退役后此版本无法再使用。系统保留历史，不会自动切换到其他版本。',
  SECURITY_RETIRE: '即使存在引用也会退役。依赖此版本的新运行、恢复和后续调用可能失败。已发出的外部请求可能继续完成，原绑定和历史将保留。',
  ABANDON: '废弃后此暂存版本不可发布，原版本号不能复用。',
  DELETE: '仅可删除没有版本、绑定或历史记录的空资源。删除后无法恢复。',
  UNBIND: '解除此别名与目标版本的绑定，保留原定义和版本。请先停用别名并解除计划绑定。'
};
export const dependencyLabels: Record<string, string> = {
  AGENT_CAPABILITY: '能力版本', AGENT_SKILL_RELEASE: 'Skill 版本', AGENT_RELEASE: 'Agent 版本',
  AGENT_ALIAS: 'Agent 别名', AGENT_DRAFT: 'Agent 草稿', AGENT_POLICY: '执行策略', AGENT_RUN: '运行记录',
  AGENT_APPROVAL: '审批记录', AGENT_TOOL_CALL: '工具调用', AGENT_SESSION: '会话', AGENT_THREAD: '对话',
  AGENT_HISTORY: '历史记录', AGENT_SCHEDULE: '计划绑定', METADATA_SELECTION: '发布记录',
  METADATA_INSTALLATION: '安装记录', MCP_DISCOVERY: 'MCP 发现快照', MCP_BINDING: 'MCP 绑定',
  MCP_CREDENTIAL_HISTORY: 'MCP 凭据历史'
};
export function missingLifecycleReceipt(error: unknown) {
  return error instanceof ApiError && error.status === 404 && error.code === 'AGENT_LIFECYCLE_OPERATION_NOT_FOUND';
}

export function lifecycleError(error: unknown) {
  if (error instanceof ApiError) {
    switch (error.code) {
      case 'AGENT_LIFECYCLE_OPERATION_NOT_FOUND': return '暂未查到回执，请稍后再查。';
      case 'AGENT_LIFECYCLE_OPERATION_KEY_CONFLICT': return '操作标识已使用，请核对原操作结果。';
      case 'AGENT_LIFECYCLE_NOT_FOUND': return '资源或版本已不可见，请刷新列表。';
      case 'AGENT_LIFECYCLE_STATE_CONFLICT':
      case 'AGENT_LIFECYCLE_VERSION_CONFLICT': return '资源状态或修订已变化，请刷新列表后重新检查。';
      case 'AGENT_LIFECYCLE_IN_USE': return '发现新的阻塞引用，请重新检查影响。';
    }
  }
  return directoryError(error);
}
