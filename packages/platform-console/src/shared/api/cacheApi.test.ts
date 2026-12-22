import { afterEach, expect, it, vi } from 'vitest';
import { listCachePolicies, listCachePolicyPublications, listCacheScenes, restoreCachePolicy, saveCachePolicy } from './cacheApi';
const reply = (data: unknown) => new Response(JSON.stringify({ success: true, data }), { status: 200 });
const result = { metadataScope: 'APP', sceneCode: 'content', policyId: '9007199254740993', policyVersion: '2', savedRevision: '4',
  appliedRevision: '3', metadataRevisionId: '9007199254740994', configurationStatus: 'PENDING', failureCode: 'REFRESH_FAILED' };
afterEach(() => { vi.unstubAllGlobals(); });
it('reads the declared default policy without inventing an OFF configuration', async () => {
  const defaultPolicy = { mode: 'LOCAL', localTtlSeconds: 60, redisTtlSeconds: 300, negativeTtlSeconds: 0,
    maximumEntries: 10000, maximumWeightBytes: '16777216', maximumEntryBytes: 524288, allowSourceFallback: true };
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply([{ code: 'metadata-content', displayName: '元数据正文', resourceType: 'TEST_CONTENT', exactReadOnlyContent: true, allowedModes: ['OFF', 'LOCAL'],
    maximumTtlSeconds: 300, maximumEntries: 10000, maximumWeightBytes: '16777216', maximumEntryBytes: 524288,
    allowNegative: false, redisAvailable: false, defaultPolicy }])));
  expect((await listCacheScenes())[0]).toMatchObject({ defaultPolicy, displayName: '元数据正文', resourceType: 'TEST_CONTENT', exactReadOnlyContent: true });
});
it('restores through the resource API and preserves saved versus applied', async () => {
  const fetcher = vi.fn().mockResolvedValue(reply(result)); vi.stubGlobal('fetch', fetcher);
  const response = await restoreCachePolicy('APP', 'content', '9007199254740994', '1');
  expect(response.configurationStatus).toBe('PENDING'); expect(response.savedRevision).toBe('4');
  expect(fetcher).toHaveBeenCalledWith('/api/v1/cache/policies/content/restore?metadataScope=APP', expect.objectContaining({
    body: JSON.stringify({ metadataRevisionId: '9007199254740994', expectedVersion: '1' }) }));
});
it('rejects numeric policy IDs and forged numeric versions', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply([{ id: 42 }])));
  await expect(listCachePolicies('APP')).rejects.toThrow();
});
it('sends complete policies with a string expectedVersion', async () => {
  const fetcher = vi.fn().mockResolvedValue(reply(result)); vi.stubGlobal('fetch', fetcher);
  const policy = { mode: 'LOCAL' as const, localTtlSeconds: 10, redisTtlSeconds: 30, negativeTtlSeconds: 0,
    maximumEntries: 100, maximumWeightBytes: '1048576', maximumEntryBytes: 1024, allowSourceFallback: true };
  await saveCachePolicy('APP', 'content', policy, '1');
  expect(fetcher).toHaveBeenCalledWith('/api/v1/cache/policies/content?metadataScope=APP', expect.objectContaining({ body: JSON.stringify({ policy, expectedVersion: '1' }) }));
});

it('reads retained publication heads for deleted configurations and accepts draft save results', async () => {
  const fetcher = vi.fn().mockResolvedValueOnce(reply([{ sceneCode: 'content', versionNo: '8', draftRevisionId: null, publishedRevisionId: '9007199254740994' }]))
    .mockResolvedValueOnce(reply({ ...result, configurationStatus: 'DRAFT', savedRevision: '0', appliedRevision: '0' }));
  vi.stubGlobal('fetch', fetcher);
  expect(await listCachePolicyPublications('APP')).toEqual([{ sceneCode: 'content', versionNo: '8', draftRevisionId: undefined, publishedRevisionId: '9007199254740994' }]);
  expect((await restoreCachePolicy('APP', 'content', '9007199254740994', '8')).configurationStatus).toBe('DRAFT');
  expect(fetcher.mock.calls[0][0]).toBe('/api/v1/cache/policy-publications?metadataScope=APP');
});
