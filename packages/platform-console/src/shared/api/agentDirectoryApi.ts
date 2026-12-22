import { directoryKinds, nextDirectoryAction } from '../../entities/agent/directoryTypes';
import type {
  DirectoryImpact, DirectoryIntent, DirectoryItem, DirectoryReceipt, DirectoryTarget
} from '../../entities/agent/directoryTypes';
import { requestJson } from './httpClient';
import { metadataScopeField } from './metadataScopeContract';
import * as wire from './wire';

const scopes = ['APP', 'TENANT'] as const;
export const directorySegments = {
  DEFINITION: 'definitions', ALIAS: 'aliases', SKILL: 'skills', CAPABILITY: 'capabilities', MCP: 'mcp'
};
const pageSize = 20;
type Collection = Omit<DirectoryTarget, 'resourceId'>;

function path({ resourceType, metadataScope }: Collection) {
  wire.oneOf(scopes)(metadataScope);
  if (resourceType === 'MCP' && metadataScope !== 'TENANT') throw new Error('MCP 连接仅支持租户范围');
  return `/agent-directories/${directorySegments[wire.oneOf(directoryKinds)(resourceType)]}`;
}

function parseItem(value: unknown, { resourceType, metadataScope }: Collection): DirectoryItem {
  const raw = wire.object(value);
  if (raw.resourceType !== resourceType || metadataScopeField(raw, scopes) !== metadataScope
    || (resourceType !== 'ALIAS' && (raw.definitionId != null || raw.releaseId != null))) {
    throw new Error('资源类型或归属不符，请刷新列表');
  }
  return {
    resourceType, metadataScope, resourceId: wire.id(raw.resourceId), code: wire.text(raw.code), name: wire.text(raw.name),
    status: wire.oneOf(['ACTIVE', 'DISABLED'] as const)(raw.status), versionNo: wire.long(raw.versionNo),
    ...(resourceType === 'ALIAS' ? { definitionId: wire.id(raw.definitionId), releaseId: wire.id(raw.releaseId) } : {})
  };
}

export async function listAgentDirectory(query: Collection & { afterId?: string; keyword?: string }) {
  const params = new URLSearchParams({ metadataScope: query.metadataScope, pageSize: String(pageSize) });
  if (query.afterId !== undefined) params.set('afterId', wire.id(query.afterId));
  const keyword = query.keyword?.trim();
  if (keyword && (keyword.length > 100 || keyword.includes('\0'))) throw new Error('请输入有效的名称或编码，最多 100 字');
  if (keyword) params.set('keyword', keyword);
  const raw = wire.object(await requestJson<unknown>(`${path(query)}?${params}`, { cache: 'no-store' }));
  const items = wire.list(value => parseItem(value, query))(raw.items);
  const nextId = raw.nextId == null ? undefined : wire.id(raw.nextId);
  if (items.length > pageSize || (nextId && (items.length !== pageSize || nextId !== items[pageSize - 1].resourceId))
    || items.some((item, i) => BigInt(item.resourceId) <= BigInt(i ? items[i - 1].resourceId : query.afterId ?? '0'))) {
    throw new Error('资源分页结果不一致，请刷新列表');
  }
  return { items, nextId };
}

export async function getDirectoryImpact(target: DirectoryItem): Promise<DirectoryImpact> {
  const url = `${path(target)}/${wire.id(target.resourceId)}/impact?metadataScope=${target.metadataScope}`;
  const raw = wire.object(await requestJson<unknown>(url, { cache: 'no-store' }));
  const item = parseItem(raw, target);
  const action = nextDirectoryAction(target);
  const allowed = wire.boolean(raw.allowed);
  if (item.resourceId !== target.resourceId || item.definitionId !== target.definitionId || item.releaseId !== target.releaseId
    || item.versionNo !== target.versionNo || item.code !== target.code || item.name !== target.name
    || item.status !== target.status || raw.action !== action
    || (allowed ? raw.reasonCode != null : action !== 'ENABLE' || raw.reasonCode !== 'AGENT_DIRECTORY_DEPENDENCY_UNAVAILABLE')) {
    throw new Error('操作目标或修订已变化，请刷新列表后重新检查');
  }
  return {
    ...item, action, allowed, activeVersions: wire.long(raw.activeVersions), activeAliases: wire.long(raw.activeAliases),
    inFlightRuns: wire.long(raw.inFlightRuns), hasOtherImpact: wire.boolean(raw.hasOtherImpact)
  };
}

export function operationKey(value: unknown) {
  const key = wire.text(value);
  if (!/^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$/.test(key)) throw new Error('操作标识无效');
  return key;
}

export function parseDirectoryIntent(value: unknown): DirectoryIntent {
  const raw = wire.object(value);
  const resourceType = wire.oneOf(directoryKinds)(raw.resourceType);
  const metadataScope = metadataScopeField(raw, scopes);
  const idempotencyKey = operationKey(raw.idempotencyKey);
  return {
    resourceType, metadataScope, resourceId: wire.id(raw.resourceId), idempotencyKey,
    action: wire.oneOf(['ENABLE', 'DISABLE'] as const)(raw.action), expectedVersionNo: wire.long(raw.expectedVersionNo)
  };
}

function receipt(value: unknown, intent: DirectoryIntent): DirectoryReceipt {
  const raw = wire.object(value);
  const { resourceType, resourceId, metadataScope, action, idempotencyKey } = intent;
  const status = action === 'ENABLE' ? 'ACTIVE' : 'DISABLED';
  const versionNo = wire.long(raw.versionNo);
  if (raw.resourceType !== resourceType || raw.resourceId !== resourceId || metadataScopeField(raw, scopes) !== metadataScope
    || raw.action !== action || raw.idempotencyKey !== idempotencyKey || raw.status !== status
    || BigInt(versionNo) !== BigInt(intent.expectedVersionNo) + 1n) {
    throw new Error('回执与操作目标不一致，请核对操作结果');
  }
  return {
    resourceType, resourceId, metadataScope, action, idempotencyKey, status, versionNo,
    operationId: wire.id(raw.operationId), occurredAt: wire.webTime(raw.occurredAt)
  };
}

export async function submitDirectoryAction(request: DirectoryIntent & { reason: string }) {
  const intent = parseDirectoryIntent(request);
  const { action, metadataScope, expectedVersionNo, idempotencyKey } = intent;
  const reason = request.reason.trim();
  if (!reason || reason.includes('\0') || reason.length > 1000) throw new Error('请填写 1 到 1000 字的操作原因');
  const url = `${path(intent)}/${intent.resourceId}/${action.toLowerCase()}`;
  return receipt(await requestJson<unknown>(url, {
    method: 'POST', body: JSON.stringify({ metadataScope, expectedVersionNo, reason, idempotencyKey })
  }), intent);
}

export async function getDirectoryReceipt(target: DirectoryIntent) {
  const intent = parseDirectoryIntent(target);
  const url = `${path(intent)}/operations/${encodeURIComponent(intent.idempotencyKey)}?metadataScope=${intent.metadataScope}`;
  return receipt(await requestJson<unknown>(url, { cache: 'no-store' }), intent);
}
