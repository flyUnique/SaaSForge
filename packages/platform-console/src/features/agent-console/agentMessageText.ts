import type { AgentMessageDetail } from '../../entities/agent/types';

export function agentMessageText(message: AgentMessageDetail) {
  return agentContentText(message.content, message.safeSummary || '正文已不可用');
}

export function agentContentText(content: unknown, unavailable = '正文已不可用') {
  if (typeof content === 'string') return content;
  if (content && typeof content === 'object' && !Array.isArray(content)) {
    if ('text' in content && typeof content.text === 'string') return content.text;
    const values = Object.values(content);
    if (values.length === 1 && typeof values[0] === 'string') return values[0];
  }
  return content == null ? unavailable : JSON.stringify(content, null, 2);
}
