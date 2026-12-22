import type { AgentApprovalMode, AgentAuthenticationMethod, AgentCapabilityExecutionTarget, AgentCapabilityIdempotencyMode,
  AgentCapabilityRiskLevel, AgentDataClassification, AgentMetadataScope, AgentPrincipalType } from '../../entities/agent/types';
import { requestJson } from './httpClient';
import * as wire from './wire';
import { requireCurrentMetadataFields } from './metadataScopeContract';

export type StageAgentCapabilityRequest = {
  metadataScope: AgentMetadataScope; code: string; name: string; version: number;
  specification: {
    executionTarget: AgentCapabilityExecutionTarget; inputSchema: Record<string, unknown>; outputSchema: Record<string, unknown>;
    dataClassification: AgentDataClassification; requiredPermissions: string[]; allowedPrincipalTypes: AgentPrincipalType[];
    allowedAuthenticationMethods: AgentAuthenticationMethod[]; audiences: string[]; riskLevel: AgentCapabilityRiskLevel;
    minimumApprovalMode: AgentApprovalMode; idempotencyMode: AgentCapabilityIdempotencyMode;
    timeoutMillis: string; maxInputBytes: string; maxOutputBytes: string; compensationCapabilityVersionId?: string;
    retryPolicyPayload: Record<string, unknown>; costModelPayload: Record<string, unknown>;
  };
};
const parseResultFields = wire.record({ metadataScope: wire.oneOf(['APP', 'TENANT'] as const), capabilityCode: wire.text,
  versionId: wire.id, capabilityVersion: wire.positiveInteger, versionNo: wire.long,
  lifecycle: wire.oneOf(['STAGED', 'ACTIVE', 'RETIRED'] as const), contentHash: wire.text });
function parseResult(value: unknown) {
  const raw = wire.object(value);
  requireCurrentMetadataFields(raw);
  return parseResultFields(raw);
}
export type AgentCapabilityPublicationResult = ReturnType<typeof parseResult>;

export async function listAgentCapabilityPublicationTargets(): Promise<AgentCapabilityExecutionTarget[]> {
  return wire.list(wire.oneOf(['LOCAL_TRUSTED', 'MCP', 'MANAGED_FUNCTION', 'SANDBOX', 'WORKFLOW'] as const))(
    await requestJson<unknown>('/agent-capabilities/publication-targets'));
}
export async function stageAgentCapability(payload: StageAgentCapabilityRequest): Promise<AgentCapabilityPublicationResult> {
  requireCurrentMetadataFields(payload);
  return parseResult(await requestJson<unknown>('/agent-capabilities/versions/stage', { method: 'POST', body: JSON.stringify(payload) }));
}
