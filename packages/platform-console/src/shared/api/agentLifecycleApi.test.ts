import { afterEach, expect, it, vi } from 'vitest';
import { getLifecycleImpact, getLifecycleReceipt, listLifecycleVersions, submitLifecycleAction } from './agentLifecycleApi';

const item = {
  resourceType: 'CAPABILITY', metadataScope: 'TENANT', resourceId: '9007199254740993',
  name: '查询', code: 'registry.search', status: 'ACTIVE', versionNo: '3'
} as const;
const version = {
  versionId: '9007199254740995', version: 5, status: 'ACTIVE', versionNo: '9007199254740996',
  executionTarget: 'MCP', contentHash: 'a'.repeat(64)
} as const;
const target = { ...item, action: 'SECURITY_RETIRE', versionId: version.versionId,
  expectedVersionNo: version.versionNo, idempotencyKey: 'op-1' } as const;
const receipt = { ...target, operationId: '8', status: 'RETIRED', occurredAt: '2026-12-12', versionNo: '9007199254740997' };
const impact = { ...item, ...version, action: target.action, allowed: true, reasonCode: null, hasOtherImpact: true,
  pageNo: 1, pageSize: 20, total: '1', totalPages: '1', hasNext: false, blockingTotal: '1', inFlightTotal: '0',
  items: [{ type: 'AGENT_RELEASE', id: '82', status: 'ACTIVE', blocking: true, inFlight: false, direct: true }] };
function respond(data: unknown) {
  const fetch = vi.fn().mockResolvedValue({ ok: true, json: async () => ({ success: true, data }) });
  vi.stubGlobal('fetch', fetch);
  return fetch;
}
afterEach(() => { vi.unstubAllGlobals(); });

it('keeps exact ids, refuses non-advancing cursors and mismatched or incomplete impact pages', async () => {
  respond({ items: [version] });
  expect((await listLifecycleVersions(item)).items).toEqual([version]);
  await expect(listLifecycleVersions(item, version.versionId)).rejects.toThrow();
  for (const patch of [{ resourceId: '7' }, { versionNo: '8' }, { versionId: '72' }, { pageNo: 3 }, { action: 'RETIRE' },
    { metadataScope: 'APP' }, { total: '2' }, { hasNext: true }, { items: [] }]) {
    respond({ ...impact, ...patch });
    await expect(getLifecycleImpact(item, target.action, version, 1)).rejects.toThrow();
  }
  respond(impact);
  expect(await getLifecycleImpact(item, target.action, version, 1)).toMatchObject({ items: impact.items, hasOtherImpact: true });
});

it('rejects vanished pages, repeated references and summaries inconsistent with the visible dependencies', async () => {
  const check = (page = 1) => getLifecycleImpact(item, target.action, version, page);
  respond({ ...impact, pageNo: 2, total: '20', items: [] });
  await expect(check(2)).rejects.toThrow(/重新检查/);
  for (const patch of [
    { blockingTotal: '0' },
    { inFlightTotal: '1' },
    { total: '2', blockingTotal: '2', items: [...impact.items, ...impact.items] }
  ]) {
    respond({ ...impact, ...patch });
    await expect(check()).rejects.toThrow();
  }
  const fetch = respond(impact);
  await expect(check(2147483648)).rejects.toThrow();
  expect(fetch).not.toHaveBeenCalled();
});

it('binds a receipt to the exact version and sends only the operator input and CAS coordinates', async () => {
  const fetch = respond(receipt);
  expect((await submitLifecycleAction({ ...target, reason: ' 管理复核 ', actorId: '2' } as typeof target & { reason: string })).operationId).toBe('8');
  expect(fetch.mock.calls[0][0]).toBe('/api/v1/agent-lifecycle/capabilities/9007199254740993/security-retire');
  expect(JSON.parse(fetch.mock.calls[0][1].body)).toEqual({ metadataScope: 'TENANT', versionId: version.versionId,
    expectedVersionNo: version.versionNo, reason: '管理复核', idempotencyKey: 'op-1' });
  for (const patch of [{ versionId: '2' }, { metadataScope: 'APP' }, { idempotencyKey: 'other' }, { status: 'ACTIVE' }, { versionNo: '3' }]) {
    respond({ ...receipt, ...patch });
    await expect(getLifecycleReceipt(target)).rejects.toThrow();
  }
  const noSend = respond(receipt);
  await expect(submitLifecycleAction({ ...target, reason: ' ', action: 'DELETE' })).rejects.toThrow();
  await expect(submitLifecycleAction({ ...target, reason: '测试', action: 'UNBIND' })).rejects.toThrow();
  expect(noSend).not.toHaveBeenCalled();
});
