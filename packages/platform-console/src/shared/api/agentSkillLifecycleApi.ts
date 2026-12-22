import { skillImpactTypes } from '../../entities/agent/types';
import type {
  AgentSkillRetirementImpact, SkillLifecycleTarget, SkillOperationIntent, SkillOperationReceipt, SkillOperationRequest
} from '../../entities/agent/types';
import { checkedImpactPage, readImpactPage } from './agentImpactPage';
import { requestJson } from './httpClient';
import { metadataScopeField } from './metadataScopeContract';
import { DEFAULT_PAGE_SIZE as pageSize } from './pageTypes';
import * as wire from './wire';

const scopes = ['APP', 'TENANT'] as const;
const actions = {
  ABANDON: 'abandon',
  RETIRE: 'retire',
  SECURITY_RETIRE: 'security-retire',
  DELETE_EMPTY: 'delete-empty'
} as const;

export function skillReleasePath(definitionId: string, releaseId: string) {
  return `/agent-skills/${wire.id(definitionId)}/releases/${wire.id(releaseId)}`;
}

function reference(value: unknown): AgentSkillRetirementImpact['references'][number] {
  const raw = wire.object(value);
  return {
    resourceType: wire.oneOf(skillImpactTypes)(raw.resourceType),
    metadataScope: metadataScopeField(raw, scopes),
    resourceCode: wire.text(raw.resourceCode),
    versionId: wire.id(raw.versionId),
    status: wire.text(raw.status),
    depth: wire.positiveInteger(raw.depth),
    blocking: wire.boolean(raw.blocking),
    inFlight: wire.boolean(raw.inFlight)
  };
}

export async function getAgentSkillRetirementImpact(
  target: SkillLifecycleTarget,
  pageNo: number
): Promise<AgentSkillRetirementImpact> {
  const { definitionId, metadataScope, action } = target;
  if (action !== 'ABANDON' && action !== 'RETIRE' && action !== 'SECURITY_RETIRE') throw new Error('请选择版本操作');
  const releaseId = wire.id(target.releaseId);
  const path = skillReleasePath(definitionId, releaseId);
  const params = new URLSearchParams({
    metadataScope: wire.oneOf(scopes)(metadataScope),
    pageNo: String(checkedImpactPage(pageNo)),
    pageSize: String(pageSize)
  });
  const operation = { ABANDON: 'abandonment-impact', RETIRE: 'retirement-impact', SECURITY_RETIRE: 'security-retirement-impact' }[action];
  const raw = wire.object(await requestJson<unknown>(`${path}/${operation}?${params}`, { cache: 'no-store' }));
  if (raw.definitionId !== definitionId || raw.releaseId !== releaseId || metadataScopeField(raw, scopes) !== metadataScope) {
    throw new Error('检查结果与当前 Skill 版本或页码不一致，请重新检查');
  }
  const status = wire.oneOf(['STAGED', 'ACTIVE', 'RETIRED', 'ABANDONED'] as const)(raw.status);
  const canAbandon = wire.boolean(raw.canAbandon);
  const canRetire = wire.boolean(raw.canRetire);
  const hasOtherBlockers = wire.boolean(raw.hasOtherBlockers);
  const references = wire.list(reference)(raw.references);
  const page = readImpactPage(raw, pageNo, references);
  const blocked = hasOtherBlockers || page.blockingTotal !== '0' || page.inFlightTotal !== '0';
  if ((canAbandon && (action !== 'ABANDON' || status !== 'STAGED' || blocked))
    || (canRetire && (action === 'ABANDON' || status !== 'ACTIVE' || (action === 'RETIRE' && blocked)))) {
    throw new Error('版本检查结果不一致，请重新检查');
  }
  return {
    definitionId, releaseId, metadataScope, status, canRetire, canAbandon, hasOtherBlockers, references,
    versionNo: wire.long(raw.versionNo), ...page
  };
}

function validateIntent(target: SkillOperationIntent) {
  wire.id(target.definitionId);
  wire.long(target.expectedVersionNo);
  wire.oneOf(scopes)(target.metadataScope);
  if (!Object.prototype.hasOwnProperty.call(actions, target.action)
    || !/^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$/.test(wire.text(target.idempotencyKey))
    || (target.action === 'DELETE_EMPTY' ? target.releaseId != null : !wire.id(target.releaseId))) {
    throw new Error('Skill 操作标识无效');
  }
}

function receipt(value: unknown, target: SkillOperationIntent): SkillOperationReceipt {
  const raw = wire.object(value);
  const { definitionId, releaseId, metadataScope, action, idempotencyKey } = target;
  const status = action === 'DELETE_EMPTY' ? 'DELETED' : action === 'ABANDON' ? 'ABANDONED' : 'RETIRED';
  if (BigInt(wire.long(raw.versionNo)) !== BigInt(target.expectedVersionNo) + 1n
    || raw.idempotencyKey !== idempotencyKey || raw.definitionId !== definitionId || (raw.releaseId ?? undefined) !== releaseId
    || metadataScopeField(raw, scopes) !== metadataScope || raw.action !== action || raw.status !== status) {
    throw new Error('操作回执与原请求不一致，请核对操作结果');
  }
  return {
    idempotencyKey, definitionId, releaseId, metadataScope, action, status,
    operationId: wire.id(raw.operationId), versionNo: wire.long(raw.versionNo), occurredAt: wire.webTime(raw.occurredAt)
  };
}

export async function submitAgentSkillOperation(request: SkillOperationRequest) {
  validateIntent(request);
  const { definitionId, action, metadataScope, expectedVersionNo, idempotencyKey } = request;
  const reason = request.reason.trim();
  if (!reason || reason.includes('\0') || reason.length > 1000) throw new Error('请填写 1 到 1000 字的操作原因');
  const target = action === 'DELETE_EMPTY'
    ? `/agent-skills/${definitionId}` : skillReleasePath(definitionId, wire.id(request.releaseId));
  const result = await requestJson<unknown>(`${target}/${actions[action]}`, {
    method: 'POST',
    body: JSON.stringify({ metadataScope, expectedVersionNo, reason, idempotencyKey })
  });
  return receipt(result, request);
}

export async function getAgentSkillOperation(intent: SkillOperationIntent) {
  validateIntent(intent);
  const params = new URLSearchParams({ metadataScope: intent.metadataScope });
  const path = `/agent-skills/operations/${encodeURIComponent(intent.idempotencyKey)}?${params}`;
  return receipt(await requestJson<unknown>(path, { cache: 'no-store' }), intent);
}
