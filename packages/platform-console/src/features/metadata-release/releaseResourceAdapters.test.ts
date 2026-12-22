import { afterEach, describe, expect, it, vi } from 'vitest';
import * as api from '../../shared/api/metadataReleaseApi';
import { releaseResourceAdapter } from './releaseResourceAdapters';

const page = <T,>(items: T[]) => ({ items, total: items.length, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
describe('release native source adapters', () => {
  afterEach(() => { vi.restoreAllMocks(); });
  it.each(['APP', 'TENANT', 'GLOBAL'] as const)('loads authorized %s resources and exact historical versions without rounding IDs', async (scope) => {
    const resource = { id: '910000000000000001', code: 'tool', label: '工具', metadataScope: scope,
      ...(scope === 'TENANT' ? { tenantCode: 'tenant-a' } : {}) };
    const resources = vi.spyOn(api, 'listReleaseResources').mockResolvedValue({ ...page([resource]), hasNext: true });
    const versions = vi.spyOn(api, 'listReleaseSourceVersions').mockResolvedValue({ ...page([
      { id: '910000000000000002', label: '修订 2', lifecycle: 'ACTIVE', exportable: true },
      { id: '910000000000000003', label: '修订 3', lifecycle: 'DRAFT', exportable: false }
    ]), pageNo: 2 });
    const adapter = releaseResourceAdapter('AGENT_CAPABILITY', scope);
    const { signal } = new AbortController();
    expect((await adapter.loadResources(1, 'tool', signal)).items[0]).toEqual(resource);
    expect(resources).toHaveBeenCalledWith('AGENT_CAPABILITY', scope, 1, 'tool', signal);
    expect((await adapter.loadVersions(resource, 2, signal)).items).toEqual([{ id: '910000000000000002', label: '修订 2' }]);
    expect(versions).toHaveBeenCalledWith('AGENT_CAPABILITY', resource, 2, signal);
  });
  it('resolves an exact preselected history version outside the first page', async () => {
    const get = vi.spyOn(api, 'getReleaseSourceVersion').mockResolvedValue({ id: '501', label: '修订 21', lifecycle: 'PUBLISHED', exportable: true });
    const resource = { id: '401', code: 'monthly-sales', label: '销售', metadataScope: 'APP' as const };
    const { signal } = new AbortController();
    expect(await releaseResourceAdapter('REPORT_VERSION', 'APP').loadExactVersion(resource, '501', signal)).toEqual({ id: '501', label: '修订 21' });
    expect(get).toHaveBeenCalledWith('REPORT_VERSION', resource, '501', signal);
  });
});
