import { beforeEach, describe, expect, it, vi } from 'vitest';
import { listReleaseResources, listReleaseSourceVersions } from './metadataReleaseApi';

const http = vi.hoisted(() => ({ requestJson: vi.fn() }));
vi.mock('./httpClient', () => http);
const page = (items: unknown[]) => ({ items, total: '1', pageNo: 1, pageSize: 20, totalPages: '1', hasNext: false });

describe('release native source catalog', () => {
  beforeEach(() => { vi.resetAllMocks(); });
  it('keeps native long IDs and tenant ownership while escaping source codes and filters', async () => {
    http.requestJson.mockResolvedValue(page([{ id: '910000000000000001', code: 'runtime:CAPABILITY:APP:tool:2',
      label: '策略', metadataScope: 'TENANT', tenantCode: 'tenant-a' }]));
    const { signal } = new AbortController();
    const resources = await listReleaseResources('AGENT_POLICY', 'TENANT', 1, 'a&b', signal);
    expect(resources.items[0]).toEqual({ id: '910000000000000001', code: 'runtime:CAPABILITY:APP:tool:2',
      label: '策略', metadataScope: 'TENANT', tenantCode: 'tenant-a' });
    expect(http.requestJson).toHaveBeenCalledWith('/metadata-releases/resources?pageNo=1&pageSize=20&resourceType=AGENT_POLICY&metadataScope=TENANT&keyword=a%26b', { signal });
    http.requestJson.mockResolvedValue(page([{ id: '910000000000000002', label: '修订 2', lifecycle: 'ACTIVE', exportable: true }]));
    const versions = await listReleaseSourceVersions('AGENT_POLICY', resources.items[0], 1, signal);
    expect(versions.items[0].id).toBe('910000000000000002');
    expect(http.requestJson).toHaveBeenLastCalledWith('/metadata-releases/resources/AGENT_POLICY/runtime%3ACAPABILITY%3AAPP%3Atool%3A2/versions?pageNo=1&pageSize=20&metadataScope=TENANT', { signal });
  });
  it.each([
    { id: Number.MAX_SAFE_INTEGER + 1, code: 'tool', label: '工具', metadataScope: 'APP', tenantCode: null },
    { id: '1', code: 'tool', label: '工具', metadataScope: 'TENANT', tenantCode: null },
    { id: '1', code: 'tool', label: '工具', metadataScope: 'APP', tenantCode: 'tenant-a' }
  ])('rejects ambiguous IDs or inconsistent owner facts %#', async (resource) => {
    http.requestJson.mockResolvedValue(page([resource]));
    await expect(listReleaseResources('AGENT_CAPABILITY', 'APP', 1)).rejects.toThrow();
  });
});
