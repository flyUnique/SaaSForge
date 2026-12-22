import { afterEach, expect, it, vi } from 'vitest';
import { getMetadataRevision, listMetadataVersions } from './metadataChangeApi';
const identity = { scope: 'APP' as const, resourceType: 'CACHE_POLICY', resourceKey: 'content' };
const version = { id: '9007199254740993', identity: { ...identity, appId: '2' }, versionNo: '1', predecessorId: null,
  operation: 'CREATE', snapshot: { schemaVersion: 1, canonicalJson: '{"mode":"LOCAL"}', digest: 'a'.repeat(64) },
  restoredFromRevisionId: null, changedBy: '42', entryAppId: '2', entryTenantId: '9', changedAt: '2026-09-26', current: false, canRestore: true };
const reply = (data: unknown) => new Response(JSON.stringify({ success: true, data }), { status: 200 });
afterEach(() => { vi.unstubAllGlobals(); });
it('uses metadata versions with lossless IDs, never audit payload', async () => {
  const fetcher = vi.fn().mockResolvedValue(reply({ items: [version], total: '1', pageNo: 1, pageSize: 20, totalPages: '1', hasNext: false }));
  vi.stubGlobal('fetch', fetcher);
  expect((await listMetadataVersions(identity, { pageNo: 1, pageSize: 20 })).items[0].id).toBe('9007199254740993');
  expect(fetcher.mock.calls[0][0]).toContain('/api/v1/metadata-changes/CACHE_POLICY/content/versions?');
});
it('rejects numeric IDs rather than rounding them', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ ...version, id: Number('9007199254740993') })));
  await expect(getMetadataRevision(identity, '9007199254740993')).rejects.toThrow();
});

it('reads native lifecycle and nullable provenance without inventing a mutation action', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ ...version, operation: null, entryAppId: null, entryTenantId: null,
    lifecycle: 'DRAFT', effective: false, contentRevision: '7', restoreUnavailableReason: '请通过资源编辑器创建版本', canRestore: false })));
  const result = await getMetadataRevision(identity, '9007199254740993');
  expect(result.operation).toBeUndefined();
  expect(result.entryAppId).toBeUndefined();
  expect(result.entryTenantId).toBeUndefined();
  expect(result.lifecycle).toBe('DRAFT');
  expect(result.effective).toBe(false);
  expect(result.contentRevision).toBe('7');
  expect(result.restoreUnavailableReason).toBe('请通过资源编辑器创建版本');
});

it('reads exact TENANT history with nullable native audit and sends only scope', async () => {
  const tenantIdentity = { scope: 'TENANT' as const, resourceType: 'AI_PROMPT', resourceKey: 'shared-code' };
  const fetcher = vi.fn().mockResolvedValue(reply({ ...version, identity: { ...tenantIdentity, appId: '2', tenantId: '9007199254740995' }, changedAt: null, changedBy: null }));
  vi.stubGlobal('fetch', fetcher);
  const result = await getMetadataRevision(tenantIdentity, version.id);
  expect(result.identity.tenantId).toBe('9007199254740995');
  expect(result.changedAt).toBeUndefined();
  expect(result.changedBy).toBeUndefined();
  expect(fetcher.mock.calls[0][0]).toMatch(/versions\/9007199254740993\?metadataScope=TENANT$/);
});

it.each([
  { scope: 'GLOBAL', appId: '2' }, { scope: 'APP', appId: undefined },
  { scope: 'APP', appId: '2', tenantId: '9' }, { scope: 'TENANT', appId: '2' },
  { scope: 'APP', appId: 2 }, { scope: 'APP', appId: '2', resourceKey: 'other' },
  { scope: 'APP', appId: '2', resourceType: 'OTHER' }, { scope: 'UNKNOWN', appId: '2' }
])('rejects an inconsistent response identity %j', async (patch) => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ ...version, identity: { ...identity, ...patch } })));
  await expect(getMetadataRevision(identity, version.id)).rejects.toThrow();
});
it('rejects different tenant and App facts without sending overrides', async () => {
  const target = { scope: 'TENANT' as const, resourceType: 'AI_PROMPT', resourceKey: 'code', appId: '2', tenantId: '9' };
  const fetcher = vi.fn().mockResolvedValue(reply({ ...version, identity: { ...target, tenantId: '10' } }));
  vi.stubGlobal('fetch', fetcher);
  await expect(getMetadataRevision(target, version.id)).rejects.toThrow('身份');
  fetcher.mockResolvedValue(reply({ ...version, identity: { ...target, appId: '3' } }));
  await expect(getMetadataRevision(target, version.id)).rejects.toThrow('身份');
  expect(fetcher.mock.calls.every(call => !/[?&](appId|tenantId)=/.test(String(call[0])))).toBe(true);
});
it('rejects a different detail revision ID', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply(version)));
  await expect(getMetadataRevision(identity, '22')).rejects.toThrow('身份');
});
it('rejects invalid request scope before making a request', async () => {
  const fetcher = vi.fn(); vi.stubGlobal('fetch', fetcher);
  await expect(getMetadataRevision({ ...identity, scope: 'OTHER' as 'APP' }, version.id)).rejects.toThrow();
  expect(fetcher).not.toHaveBeenCalled();
});

it('retains a technical baseline without fabricating a user or entry tenant', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ ...version, operation: 'BASELINE', changedBy: null,
    entryAppId: null, entryTenantId: null })));
  const result = await getMetadataRevision(identity, version.id);
  expect(result.operation).toBe('BASELINE');
  expect(result.changedBy).toBeUndefined();
  expect(result.entryAppId).toBeUndefined();
  expect(result.entryTenantId).toBeUndefined();
});
