import type { AgentPolicy } from '../../entities/agent/types';
import type { PolicyFormValues } from './PolicyEditorDrawer';
export function policyFormValues(policy: AgentPolicy): PolicyFormValues {
  if (!policy.targetScope) {
    throw new Error('platform policy cannot be edited');
  }
  return {
    targetScope: policy.targetScope,
    scopeRefId: policy.scopeRefId ?? '',
    executionEnabled: policy.content.executionEnabled,
    maxModelTurns: Number(policy.content.maxModelTurns),
    maxToolCalls: Number(policy.content.maxToolCalls),
    maxWriteActions: Number(policy.content.maxWriteActions),
    maxWallClockMillis: policy.content.maxWallClockMillis,
    maxInputTokens: policy.content.maxInputTokens,
    maxOutputTokens: policy.content.maxOutputTokens,
    maxOutputBytes: policy.content.maxOutputBytes,
    minimumRiskLevel: policy.content.minimumRiskLevel,
    minimumApprovalMode: policy.content.minimumApprovalMode,
    expectedVersion: policy.versionNo
  };
}

export function defaultPolicyForm(platformPolicy: AgentPolicy | undefined): PolicyFormValues {
  const content = platformPolicy?.content;
  return {
    targetScope: 'TENANT',
    scopeRefId: '',
    executionEnabled: content?.executionEnabled ?? false,
    maxModelTurns: Number(content?.maxModelTurns ?? 4),
    maxToolCalls: Number(content?.maxToolCalls ?? 8),
    maxWriteActions: Number(content?.maxWriteActions ?? 1),
    maxWallClockMillis: content?.maxWallClockMillis ?? '300000',
    maxInputTokens: content?.maxInputTokens ?? '16000',
    maxOutputTokens: content?.maxOutputTokens ?? '2000',
    maxOutputBytes: content?.maxOutputBytes ?? '65536',
    minimumRiskLevel: content?.minimumRiskLevel ?? 'READ_ONLY',
    minimumApprovalMode: content?.minimumApprovalMode ?? 'NONE',
    expectedVersion: '0'
  };
}
