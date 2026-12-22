import type { DirectoryItem, DirectoryTarget } from '../../entities/agent/directoryTypes';
import { hasVersions, lifecycleActions, lifecycleKinds, supportsAction } from '../../entities/agent/lifecycleTypes';
import type { LifecycleAction, LifecycleIntent, LifecycleVersion } from '../../entities/agent/lifecycleTypes';
import { directorySegments, operationKey } from './agentDirectoryApi';
import { checkedImpactPage, impactPageCount, readImpactPage } from './agentImpactPage';
import { requestJson } from './httpClient';
import { metadataScopeField } from './metadataScopeContract';
import { DEFAULT_PAGE_SIZE as pageSize } from './pageTypes';
import * as wire from './wire';

const scopes = ['APP', 'TENANT'] as const;
const execution = wire.oneOf(['LOCAL_TRUSTED', 'MCP', 'MANAGED_FUNCTION', 'SANDBOX', 'WORKFLOW'] as const);
const states = ['ACTIVE', 'RETIRED', 'ABANDONED', 'STAGED'] as const;
const results = { RETIRE: 'RETIRED', SECURITY_RETIRE: 'RETIRED', ABANDON: 'ABANDONED', DELETE: 'DELETED', UNBIND: 'UNBOUND' };

function path(target: DirectoryTarget) {
  const kind = wire.oneOf(lifecycleKinds)(target.resourceType);
  if (kind === 'MCP' && target.metadataScope !== 'TENANT') throw new Error('MCP 连接仅支持当前租户');
  wire.oneOf(scopes)(target.metadataScope);
  return `/agent-lifecycle/${directorySegments[kind]}`;
}

function checkedAction(target: DirectoryTarget, action: LifecycleAction, versionId?: string) {
  if (!supportsAction(target.resourceType, wire.oneOf(lifecycleActions)(action))
    || (action !== 'UNBIND' && action !== 'DELETE') !== (versionId !== undefined)) {
    throw new Error('操作与目标资源不一致');
  }
  if (versionId !== undefined) wire.id(versionId);
}

export async function listLifecycleVersions(target: DirectoryTarget, afterId?: string) {
  if (!hasVersions(target.resourceType)) throw new Error('该资源没有版本');
  const params = new URLSearchParams({ metadataScope: target.metadataScope, pageSize: String(pageSize) });
  if (afterId !== undefined) params.set('afterId', wire.id(afterId));
  const url = `${path(target)}/${wire.id(target.resourceId)}/versions?${params}`;
  const raw = wire.object(await requestJson<unknown>(url, { cache: 'no-store' }));
  const items = wire.list<LifecycleVersion>(value => {
    const row = wire.object(value);
    const contentHash = wire.text(row.contentHash);
    if (!/^[0-9a-f]{64}$/.test(contentHash) || (target.resourceType === 'CAPABILITY') !== (row.executionTarget != null)) {
      throw new Error('版本信息不完整，请重新查询');
    }
    return {
      versionId: wire.id(row.versionId), versionNo: wire.long(row.versionNo), version: wire.positiveInteger(row.version),
      status: wire.oneOf(states)(row.status), executionTarget: row.executionTarget == null ? undefined : execution(row.executionTarget), contentHash
    };
  })(raw.items);
  const nextId = raw.nextId == null ? undefined : wire.id(raw.nextId);
  if (items.length > pageSize || (nextId && (items.length !== pageSize || nextId !== items.at(-1)?.versionId))
    || items.some((item, i) => BigInt(item.versionId) <= BigInt(i ? items[i - 1].versionId : afterId ?? '0'))) {
    throw new Error('版本分页结果不一致，请重新查询');
  }
  return { items, nextId };
}

const dependencies = wire.list(wire.record({
  type: wire.text, id: wire.id, status: wire.text, direct: wire.boolean, blocking: wire.boolean, inFlight: wire.boolean
}));
function sameSubject(raw: Record<string, unknown>, target: DirectoryTarget, action: LifecycleAction, versionId?: string) {
  return raw.resourceType === target.resourceType && raw.resourceId === target.resourceId && raw.action === action
    && (raw.versionId ?? undefined) === versionId && metadataScopeField(raw, scopes) === target.metadataScope;
}

export async function getLifecycleImpact(target: DirectoryItem, action: LifecycleAction, version: LifecycleVersion | undefined,
  pageNo: number) {
  checkedAction(target, action, version?.versionId);
  const params = new URLSearchParams({ metadataScope: target.metadataScope, action,
    pageNo: String(checkedImpactPage(pageNo)), pageSize: String(pageSize) });
  if (version) params.set('versionId', version.versionId);
  const url = `${path(target)}/${wire.id(target.resourceId)}/impact?${params}`;
  const raw = wire.object(await requestJson<unknown>(url, { cache: 'no-store' }));
  const allowed = wire.boolean(raw.allowed);
  const subject = version ?? target;
  if (!sameSubject(raw, target, action, version?.versionId) || raw.code !== target.code
    || (raw.version ?? undefined) !== version?.version || raw.versionNo !== subject.versionNo || raw.status !== subject.status
    || (allowed ? raw.reasonCode != null : !['AGENT_LIFECYCLE_IN_USE', 'AGENT_LIFECYCLE_STATE_CONFLICT'].includes(wire.text(raw.reasonCode)))) {
    throw new Error('操作目标、状态或修订已变化，请刷新后重新检查');
  }
  const items = dependencies(raw.items);
  const page = readImpactPage(raw, pageNo, items);
  const totalPages = wire.long(raw.totalPages);
  if (totalPages !== impactPageCount(page.total, pageSize)
    || new Set(items.map(item => item.type + ':' + item.id)).size !== items.length
    || (allowed && action !== 'SECURITY_RETIRE' && page.blockingTotal !== '0')) {
    throw new Error('引用信息已变化，请重新检查影响');
  }
  return { ...page, allowed, reasonCode: raw.reasonCode, items, totalPages, hasOtherImpact: wire.boolean(raw.hasOtherImpact) };
}
export type LifecycleImpact = Awaited<ReturnType<typeof getLifecycleImpact>>;

export function parseLifecycleIntent(value: unknown): LifecycleIntent {
  const raw = wire.object(value);
  const intent = {
    resourceType: wire.oneOf(lifecycleKinds)(raw.resourceType), metadataScope: metadataScopeField(raw, scopes),
    resourceId: wire.id(raw.resourceId), versionId: raw.versionId == null ? undefined : wire.id(raw.versionId),
    expectedVersionNo: wire.long(raw.expectedVersionNo), action: wire.oneOf(lifecycleActions)(raw.action),
    idempotencyKey: operationKey(raw.idempotencyKey)
  };
  path(intent);
  checkedAction(intent, intent.action, intent.versionId);
  return intent;
}

function receipt(value: unknown, intent: LifecycleIntent) {
  const raw = wire.object(value);
  if (!sameSubject(raw, intent, intent.action, intent.versionId) || raw.idempotencyKey !== intent.idempotencyKey
    || raw.status !== results[intent.action] || BigInt(wire.long(raw.versionNo)) !== BigInt(intent.expectedVersionNo) + 1n) {
    throw new Error('回执与操作目标不一致，请核对操作结果');
  }
  return { ...intent, operationId: wire.id(raw.operationId), occurredAt: wire.webTime(raw.occurredAt) };
}
export type LifecycleReceipt = ReturnType<typeof receipt>;

export async function getLifecycleReceipt(request: LifecycleIntent) {
  const intent = parseLifecycleIntent(request);
  const url = `${path(intent)}/operations/${encodeURIComponent(intent.idempotencyKey)}?metadataScope=${intent.metadataScope}`;
  return receipt(await requestJson<unknown>(url, { cache: 'no-store' }), intent);
}

export async function submitLifecycleAction(request: LifecycleIntent & { reason: string }) {
  const intent = parseLifecycleIntent(request);
  const { metadataScope, action, versionId, expectedVersionNo, idempotencyKey } = intent;
  const reason = request.reason.trim();
  if (!reason || reason.length > 1000 || reason.includes('\0')) throw new Error('请填写 1 到 1000 字的操作原因');
  const url = `${path(intent)}/${intent.resourceId}/${action.toLowerCase().replace('_', '-')}`;
  return receipt(await requestJson<unknown>(url, {
    method: 'POST', body: JSON.stringify({ metadataScope, versionId, expectedVersionNo, reason, idempotencyKey })
  }), intent);
}
