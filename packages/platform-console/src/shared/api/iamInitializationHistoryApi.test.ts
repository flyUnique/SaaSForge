import { afterEach, expect, it, vi } from 'vitest';
import { iamInitializationHistorySource } from './iamInitializationHistoryApi';
import { compareMetadataVersions } from './metadataChangeApi';
const identity = { scope: 'APP' as const, resourceType: 'IAM_INITIALIZATION_TEMPLATE', resourceKey: '9007199254740993', appId: '3' };
const revision = { id: '21', versionNo: '1', identity, current: true, canRestore: false, changedAt: null, changedBy: null, effective: true, lifecycle: 'PUBLISHED', snapshot: { schemaVersion: 1, canonicalJson: '{"roles":[]}', digest: 'a'.repeat(64) } };
const page = { items: [revision], pageNo: 1, pageSize: 20, total: '1', totalPages: '1', hasNext: false };
const reply = (data: unknown) => new Response(JSON.stringify({ success: true, data }), { status: 200 });
afterEach(() => { vi.unstubAllGlobals(); });
it('reads list/detail/compare through the IAM target-authorized wrapper and preserves target App', async () => {
  const fetcher = vi.fn().mockResolvedValueOnce(reply(page)).mockResolvedValueOnce(reply(revision)).mockResolvedValueOnce(reply({ leftId: '21', rightId: '22', compatible: true, differences: [] }));
  vi.stubGlobal('fetch', fetcher);
  const source = iamInitializationHistorySource(identity.resourceKey);
  expect((await source.list(identity, { pageNo: 1, pageSize: 20 })).items[0].identity.appId).toBe('3');
  expect((await source.get(identity, '21')).changedAt).toBeUndefined();
  expect((await source.compare(identity, '21', '22')).rightId).toBe('22');
  expect(fetcher.mock.calls.map(call => call[0])).toEqual([
    '/api/v1/iam/tenant-app-initialization/templates/9007199254740993/history?pageNo=1&pageSize=20',
    '/api/v1/iam/tenant-app-initialization/templates/9007199254740993/history/21',
    '/api/v1/iam/tenant-app-initialization/templates/9007199254740993/history/compare?leftId=21&rightId=22'
  ]);
});
it('rejects a response from the source App and never falls back to generic history', async () => {
  const fetcher = vi.fn().mockResolvedValue(reply({ ...revision, identity: { ...identity, appId: '2' } }));
  vi.stubGlobal('fetch', fetcher);
  await expect(iamInitializationHistorySource(identity.resourceKey).get(identity, '21')).rejects.toThrow('身份');
  expect(fetcher).toHaveBeenCalledTimes(1);
});
it('validates compare IDs and sends exact TENANT scope without override', async () => {
  const target = { scope: 'TENANT' as const, resourceType: 'AI_PROMPT', resourceKey: 'a/b', appId: '2', tenantId: '9' };
  const fetcher = vi.fn().mockResolvedValue(reply({ leftId: '22', rightId: '21', compatible: true, differences: [] }));
  vi.stubGlobal('fetch', fetcher);
  await expect(compareMetadataVersions(target, '21', '22')).rejects.toThrow('身份');
  expect(fetcher.mock.calls[0][0]).toBe('/api/v1/metadata-changes/AI_PROMPT/a%2Fb/versions/compare?metadataScope=TENANT&leftId=21&rightId=22');
});
