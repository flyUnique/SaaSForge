import type {
  AgentApprovalMode,
  AgentCapabilityRiskLevel,
  AgentDataClassification,
  AgentMetadataScope,
  CreateAgentReleaseRequest
} from '../../entities/agent/types';
import type { CapabilityRefValue } from './CapabilityRefList';
import { createIdempotencyKey } from './createIdempotencyKey';
import type { SkillRefValue } from './SkillRefList';

export type ReleaseRequestInput = {
  metadataScope: AgentMetadataScope;
  systemInstruction: string;
  modelProfileCode: string;
  inputMessageClassification: AgentDataClassification;
  outputMessageClassification: AgentDataClassification;
  outputSchema: Record<string, unknown>;
  capabilityRefs: CapabilityRefValue[];
  skillRefs: SkillRefValue[];
  audiences: string[];
  maxModelTurns: number;
  maxToolCalls: number;
  maxWriteActions: number;
  maxWallClockMillis: string;
  maxInputTokens: string;
  maxOutputTokens: string;
  maxOutputBytes: string;
  minimumRiskLevel: AgentCapabilityRiskLevel;
  minimumApprovalMode: AgentApprovalMode;
};

export function buildCreateReleaseRequest(input: ReleaseRequestInput): CreateAgentReleaseRequest {
  return {
    metadataScope: input.metadataScope,
    systemInstruction: input.systemInstruction,
    modelProfileCode: input.modelProfileCode,
    inputMessageClassification: input.inputMessageClassification,
    outputMessageClassification: input.outputMessageClassification,
    outputSchema: input.outputSchema,
    retentionPolicy: {
      messageContent: 'P7D',
      toolArguments: 'P7D',
      toolResult: 'P7D',
      approvalFrozenArguments: 'P7D'
    },
    timingPolicy: { approvalTtl: 'PT5M' },
    capabilityRefs: input.capabilityRefs.filter((item) => item.capabilityCode),
    skillRefs: input.skillRefs.filter((item) => item.skillCode),
    audiences: input.audiences,
    allowedPrincipalTypes: ['SYS_USER'],
    allowedAuthenticationMethods: ['BEARER'],
    maxModelTurns: input.maxModelTurns,
    maxToolCalls: input.maxToolCalls,
    maxWriteActions: input.maxWriteActions,
    maxWallClockMillis: input.maxWallClockMillis,
    maxInputTokens: input.maxInputTokens,
    maxOutputTokens: input.maxOutputTokens,
    maxOutputBytes: input.maxOutputBytes,
    minimumRiskLevel: input.minimumRiskLevel,
    minimumApprovalMode: input.minimumApprovalMode,
    idempotencyKey: createIdempotencyKey('agent-release')
  };
}
