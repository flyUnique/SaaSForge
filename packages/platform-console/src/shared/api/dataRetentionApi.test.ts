import { afterEach, describe, expect, it, vi } from 'vitest';
import { clearAuthSession, setAuthSession } from './authSessionStorage';
import { createRetentionHold, listRetentionHolds, listRetentionTargetCatalog, listRetentionTargets, releaseRetentionHold, startRetentionRun } from './dataRetentionApi';

const hold = { id: '9007199254740993', appId: '2', tenantId: '1', targetCode: 'registered-target', resourceId: '9007199254740995', reason: 'Legal review', status: 'ACTIVE', holdUntil: null, createdBy: '10', createdAt: '2026-10-02T00:00:00Z', releasedBy: null, releasedAt: null, versionNo: '0' };
const page = (items: unknown[]) => ({ items, total: '1', pageNo: 2, pageSize: 20, totalPages: '2', hasNext: false });
const stage = (changes = {}) => ({ targetCode: 'delete-terminal', order: 10, action: 'DELETE', defaultAge: 'P90D', minimumAge: 'P30D', recordDeadline: false, ...changes });
const resource = (targetCode = 'registered-target', stages = [stage()]) => ({ targetCode, resourceScope: 'APP', holdsSupported:true, stages });
function respond(data: unknown) {
  setAuthSession({ accessToken: 'test-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  const fetch = vi.fn().mockResolvedValue({ ok: true, json: async () => ({ success: true, data }) });
  vi.stubGlobal('fetch', fetch);
  return fetch;
}
describe('retention current contracts', () => {
  afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });
  it('uses bounded pagination and preserves string IDs and optional hold facts', async () => {
    const fetch = respond(page([hold]));
    const result = await listRetentionHolds({ tenantId: '1', targetCode: 'registered-target', status: 'ACTIVE', pageNo: 2, pageSize: 20 });
    expect(result.items[0]).toMatchObject({ id: hold.id, resourceId: hold.resourceId, versionNo: '0', holdUntil: undefined });
    const url = new URL(fetch.mock.calls[0][0] as string, 'https://example.test');
    expect(Object.fromEntries(url.searchParams)).toEqual({ tenantId: '1', targetCode: 'registered-target', status: 'ACTIVE', pageNo: '2', pageSize: '20' });
  });
  it('submits explicit selected targets and returns acceptance only', async () => {
    const fetch = respond({ jobId: '9007199254740993' });
    expect(await startRetentionRun({ dryRun: false, targetCodes: ['registered-target'] })).toEqual({ jobId: '9007199254740993' });
    expect(JSON.parse((fetch.mock.calls[0][1] as RequestInit).body as string)).toEqual({ dryRun: false, targetCodes: ['registered-target'] });
    await expect(startRetentionRun({ dryRun: true, targetCodes: [] })).rejects.toThrow();
    expect(fetch).toHaveBeenCalledTimes(1);
  });
  it('sends a hold without actor or app overrides and releases the exact string ID', async () => {
    const fetch = respond(hold);
    await createRetentionHold({ tenantId: '1', targetCode: 'registered-target', resourceId: hold.resourceId, reason: 'Legal review' });
    expect(JSON.parse((fetch.mock.calls[0][1] as RequestInit).body as string)).toEqual({ tenantId: '1', targetCode: 'registered-target', resourceId: hold.resourceId, reason: 'Legal review' });
    await releaseRetentionHold(hold.id);
    expect(fetch.mock.calls[1][0]).toContain(`/data-retention/holds/${hold.id}/release`);
  });
  it.each([['numeric ID', { ...hold, id: 9007199254740992 }], ['unknown status', { ...hold, status: 'EXPIRED' }], ['invalid date', { ...hold, createdAt: 'invalid' }]])('rejects %s', async (_label, value) => {
    respond(page([value]));
    await expect(listRetentionHolds({ tenantId: '1', pageNo: 1, pageSize: 20 })).rejects.toThrow();
  });
  it('strictly parses registered deletion targets', async () => {
    respond(page([resource()]));
    expect((await listRetentionTargets({ pageNo: 2, pageSize: 20 })).items[0].stages[0].action).toBe('DELETE');
  });
  it('accepts a platform cleanup target and preserves its unsupported Hold capability', async () => {
    const target = { ...resource('credential-app-secret-material'), resourceScope: 'PLATFORM', holdsSupported: false };
    respond(page([target]));
    expect((await listRetentionTargets({ pageNo: 2, pageSize: 20 })).items).toEqual([target]);
  });
  it.each(['REDACT', 'PURGE'])('rejects the unsupported retention action %s', async (action) => {
    respond(page([resource('registered-target', [stage({ action })])]));
    await expect(listRetentionTargets({ pageNo: 1, pageSize: 20 })).rejects.toThrow();
  });
  it('loads all reference options across bounded pages rather than truncating the table page', async () => {
    const targets = Array.from({ length: 251 }, (_, index) => resource(`target-${index + 1}`));
    const fetch = respond(null);
    for (const pageNo of [1, 2, 3]) fetch.mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: { items: targets.slice((pageNo - 1) * 100, pageNo * 100), pageNo, pageSize: 100, total: "251", totalPages: "3", hasNext: pageNo < 3 } }) });
    expect(await listRetentionTargetCatalog()).toHaveLength(251);
    expect(fetch).toHaveBeenCalledTimes(3);
    expect(fetch.mock.calls[2][0]).toContain('pageNo=3&pageSize=100');
  });
  it('rejects an empty time component but accepts combined Java day/time durations', async () => {
    const target = resource('target', [stage({ defaultAge: 'P1DT2H3M4.123S', minimumAge: 'PT0S' })]);
    respond(page([target]));
    expect((await listRetentionTargets({ pageNo: 2, pageSize: 20 })).items[0].stages[0].defaultAge).toBe(target.stages[0].defaultAge);
    respond(page([resource('target', [stage({ defaultAge: 'PT' })])]));
    await expect(listRetentionTargets({ pageNo: 2, pageSize: 20 })).rejects.toThrow();
  });
  it('keeps phases within a single resource and rejects empty, duplicate, or unscoped stages', async () => {
    const target = resource('async-job', [stage({ targetCode: 'async-job' }), stage({ targetCode: 'async-job-failed', defaultAge: 'P180D' })]);
    respond(page([target]));
    expect((await listRetentionTargets({ pageNo: 2, pageSize: 20 })).items).toEqual([target]);
    for (const invalid of [resource('empty', []), resource('duplicate', [stage(), stage()]), { ...target, resourceScope: 'GLOBAL' }]) {
      respond(page([invalid]));
      await expect(listRetentionTargets({ pageNo: 2, pageSize: 20 })).rejects.toThrow();
    }
  });
  it('rejects partial or repeating catalog pages rather than offering a truncated reference list', async () => {
    respond({ items: [], pageNo: 1, pageSize: 100, total: "51", totalPages: "1", hasNext: false });
    await expect(listRetentionTargetCatalog()).rejects.toThrow('Incomplete retention catalog');
    respond({ items: [], pageNo: 1, pageSize: 100, total: "101", totalPages: "2", hasNext: true });
    await expect(listRetentionTargetCatalog()).rejects.toThrow('Invalid retention catalog page');
  });
});
