import { afterEach, expect, it, vi } from 'vitest';
import { createExchangeDataSource, getExchangeDataSource, getExchangeQueryVersion } from './dataExchangeApi';
import { getExchangeTemplate } from './exchangeTemplateApi';
import { listCachePolicies } from './cacheApi';
import { parseMetadataOwner } from './metadataOwnerContract';
import { stageAgentCapability } from './agentCapabilityPublicationApi';
const reply = (data: unknown) => new Response(JSON.stringify({ success: true, data }), { status: 200 });
const source = { id: '9007199254740993', dataSourceCode: 'current', metadataScope: 'APP', tenantId: null, enabled: true };
afterEach(() => { vi.unstubAllGlobals(); });
it('reads current APP resources without losing large IDs', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply(source)));
  expect(await getExchangeDataSource(source.id)).toMatchObject({ id: source.id, metadataScope: 'APP' });
});
it.each([{ ...source, metadataScope: 'PLATFORM' }, { ...source, scope: 'APP' },
  { ...source, metadataScope: undefined, scope: 'TENANT', tenantId: '1' }, { ...source, id: Number(source.id) }])
('rejects old resource fields, PLATFORM and numeric IDs', async value => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply(value)));
  await expect(getExchangeDataSource(source.id)).rejects.toThrow();
});
it('sends current ownership and rejects explicit old fields before fetch', async () => {
  const fetcher = vi.fn().mockResolvedValue(reply(source)); vi.stubGlobal('fetch', fetcher);
  await createExchangeDataSource({ dataSourceCode: 'current', metadataScope: 'APP' } as never);
  expect(fetcher).toHaveBeenCalledWith('/api/v1/data-exchange/data-sources', expect.objectContaining({
    body: JSON.stringify({ dataSourceCode: 'current', metadataScope: 'APP' })
  }));
  fetcher.mockClear();
  await expect(createExchangeDataSource({ dataSourceCode: 'current', scope: 'APP' } as never)).rejects.toThrow();
  expect(fetcher).not.toHaveBeenCalled();
});
it('reads APP templates with the same resource contract', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ id: source.id, templateCode: 'current', direction: 'EXPORT', metadataScope: 'APP', enabled: true })));
  expect(await getExchangeTemplate(source.id)).toMatchObject({ metadataScope: 'APP' });
});
it('rejects mixed current and old fields in capability publication responses', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ metadataScope: 'APP', scope: 'TENANT',
    capabilityCode: 'test', versionId: '1', capabilityVersion: 1, versionNo: '0', lifecycle: 'STAGED', contentHash: 'digest' })));
  await expect(stageAgentCapability({ metadataScope: 'APP' } as never)).rejects.toThrow();
});
it('allows GLOBAL only for a capability that supports it', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply([{ id: source.id, metadataScope: 'GLOBAL', appId: null,
    sceneCode: 'content', versionNo: '1', createdBy: '1', updatedBy: '1', createdAt: '2026-10-11T00:00:00Z', updatedAt: '2026-10-11T00:00:00Z', draftRevisionId: null, publishedRevisionId: null,
    policy: { mode: 'LOCAL', localTtlSeconds: 60, redisTtlSeconds: 300, negativeTtlSeconds: 0,
      maximumEntries: 10000, maximumWeightBytes: '16777216', maximumEntryBytes: 524288, allowSourceFallback: true } }])));
  expect((await listCachePolicies('GLOBAL'))[0]).toMatchObject({ metadataScope: 'GLOBAL' });
});
it('keeps owner.scope and query PLATFORM as separate role contracts', async () => {
  expect(parseMetadataOwner({ scope: 'APP', appId: source.id, tenantId: null }).scope).toBe('APP');
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ resourceType: 'QUERY', resourceId: '1', versionId: '2', versionNo: 1,
    source: 'ONLINE', status: 'DRAFT', contentDigest: 'digest', sql: 'select 1', dataScope: 'PLATFORM',
    dataSourceId: '3', dataSourceVersionId: '4', parameterSchema: {}, outputSchema: [], maxRows: 10, queryTimeoutSeconds: 5,
    securityScopeContract: null })));
  expect((await getExchangeQueryVersion('2')).dataScope).toBe('PLATFORM');
});
