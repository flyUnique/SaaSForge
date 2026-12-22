import type { SkillOperationIntent } from '../../entities/agent/types';
import { getAgentSkillOperation, submitAgentSkillOperation } from '../../shared/api/agentApi';
import { ApiError } from '../../shared/api/httpClient';
import * as wire from '../../shared/api/wire';
import { agentOperations } from './agentOperations';

export const skillActionNames = { ABANDON: '废弃', RETIRE: '停用', SECURITY_RETIRE: '安全退役', DELETE_EMPTY: '删除' };
const prefix = 'agent-skill-operations';
const parseIntent = (value: unknown): SkillOperationIntent => {
  const raw = wire.object(value);
  const action = wire.oneOf(['ABANDON', 'RETIRE', 'SECURITY_RETIRE', 'DELETE_EMPTY'] as const)(raw.action);
  return {
    action, metadataScope: wire.oneOf(['APP', 'TENANT'] as const)(raw.metadataScope),
    definitionId: wire.id(raw.definitionId), expectedVersionNo: wire.long(raw.expectedVersionNo),
    releaseId: action === 'DELETE_EMPTY' ? undefined : wire.id(raw.releaseId),
    idempotencyKey: wire.text(raw.idempotencyKey)
  };
};

export function missingSkillOperation(error: unknown) {
  return error instanceof ApiError && error.status === 404 && error.code === 'AGENT_SKILL_OPERATION_NOT_FOUND';
}

const operations = agentOperations(prefix, parseIntent,
  intent => getAgentSkillOperation(intent), command => submitAgentSkillOperation(command));
export const pendingSkillOperations = operations.pending;
export const reconcileSkillOperation = operations.reconcile;
export const executeSkillOperation = operations.execute;
export { UnconfirmedAgentOperation as UnconfirmedSkillOperation } from './agentOperations';
