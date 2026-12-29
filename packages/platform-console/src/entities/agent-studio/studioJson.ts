import { jsonSubmissionError, parseJsonForSubmission } from '../../shared/utils/jsonSource';

// AgentStudioWebMapper applies these rules to every level of draft and schedule input.
const reserved = new Set([
  'appId', 'app_id', 'tenantId', 'tenant_id', 'sourceAppId', 'source_app_id',
  'userId', 'user_id', 'createdBy', 'updatedBy', 'providerCode', 'modelName',
  'avatarUrl', 'avatarFileId', 'releaseId', 'agentReleaseId', 'systemPrompt',
  'systemInstructionOverride', 'provider', 'toolUrl', 'credential', 'secret'
]);

export function studioFieldError(value: unknown): string | undefined {
  if (!value || typeof value !== 'object') return;
  for (const [key, child] of Object.entries(value)) {
    if (reserved.has(key) && !(key === 'avatarFileId' && child === null)) {
      return `工作室不允许提交字段 ${key}，请移除后重试。`;
    }
    const error = studioFieldError(child);
    if (error) return error;
  }
}

export function parseStudioInput(json: string, fallback: string): { value: unknown } | { error: string } {
  try {
    const value = parseJsonForSubmission(json);
    const error = studioFieldError(value);
    return error ? { error } : { value };
  } catch (error) {
    return { error: jsonSubmissionError(error, fallback) };
  }
}
