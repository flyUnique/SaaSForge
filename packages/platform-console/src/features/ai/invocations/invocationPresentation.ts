import type { AiInvocation, AiInvocationStatus, AiInvocationType } from '../../../entities/ai/types';

export const invocationLabels: Record<AiInvocationType, string> = {
  AGENT_MODEL_TURN: 'Agent 模型轮次',
  STRUCTURED_USE_CASE: '结构化用例'
};

export const statusLabels: Record<AiInvocationStatus, string> = {
  PENDING: '待执行',
  RUNNING: '运行中',
  SUCCEEDED: '成功',
  FAILED: '失败'
};

export function formatBizRef(invocation: AiInvocation) {
  if (invocation.bizType && invocation.bizId) {
    return `${invocation.bizType} / ${invocation.bizId}`;
  }
  return invocation.useCaseCode ?? '-';
}

export function statusTone(status: AiInvocationStatus) {
  if (status === 'SUCCEEDED') {
    return 'success';
  }
  if (status === 'FAILED') {
    return 'error';
  }
  if (status === 'RUNNING') {
    return 'processing';
  }
  return 'warning';
}

export function formatPayload(payload?: string, foldImages = false) {
  if (!payload) {
    return undefined;
  }
  try {
    return JSON.stringify(JSON.parse(payload), (_key, value: unknown) => {
      if (foldImages && typeof value === 'string' && /^data:image\/[^;,]+;base64,/i.test(value)) {
        return `${value.slice(0, value.indexOf(',') + 1)}[图片数据已折叠，共 ${value.length - value.indexOf(',') - 1} 字符]`;
      }
      return value;
    }, 2);
  } catch {
    return payload;
  }
}

export function requestEmptyText(status?: AiInvocation['requestStatus']) {
  switch (status) {
    case 'REDACTED': return '请求正文已清除，无法恢复。新调用将按正文保留策略处理。';
    case 'EXPIRED': return '请求正文已超过保留期限，无法查看。';
    case 'AVAILABLE': return '请求正文已保留，查看需要敏感信息权限。';
    default: return '该调用未保留可查看的请求正文。';
  }
}
