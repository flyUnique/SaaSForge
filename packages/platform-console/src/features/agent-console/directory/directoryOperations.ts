import { getDirectoryReceipt, parseDirectoryIntent, submitDirectoryAction } from '../../../shared/api/agentDirectoryApi';
import { ApiError } from '../../../shared/api/httpClient';
import { agentOperations } from '../agentOperations';

export const operations = agentOperations('agent-directory-operations', parseDirectoryIntent,
  intent => getDirectoryReceipt(intent), command => submitDirectoryAction(command));

export function missingReceipt(error: unknown) {
  return error instanceof ApiError && error.status === 404 && error.code === 'AGENT_DIRECTORY_OPERATION_NOT_FOUND';
}

export function directoryError(error: unknown) {
  if (error instanceof ApiError) {
    switch (error.code) {
      case 'AGENT_DIRECTORY_OPERATION_KEY_CONFLICT': return '操作与原请求不一致，请核对原操作结果。';
      case 'AGENT_DIRECTORY_DEPENDENCY_UNAVAILABLE': return '依赖不可用，请处理后重新检查。';
      case 'AGENT_DIRECTORY_VERSION_CONFLICT':
      case 'AGENT_DIRECTORY_STATE_CONFLICT': return '资源状态或修订已变化。请核对最新信息，重新检查影响。';
      case 'AGENT_DIRECTORY_NOT_FOUND': return '资源不存在或已不可见，请刷新列表。';
    }
    if (error.status === 403) return '当前账号无法执行此操作，请核对授权和数据范围。';
  }
  return error instanceof Error ? error.message : '无法读取资源，请重试。';
}
