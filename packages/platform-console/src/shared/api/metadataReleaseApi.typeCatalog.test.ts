import { afterEach, expect, it, vi } from 'vitest';
import { listReleaseResourceTypes } from './metadataReleaseApi';

const descriptor = {
  resourceType: 'WORKFLOW_TEMPLATE', localResourceType: 'WORKFLOW_TEMPLATE', scopes: ['APP', 'TENANT'],
  portableSchemaVersion: 2, contractVersion: 'workflow-v2', preparationMode: 'NATIVE_CANDIDATE', rollbackMode: 'NATIVE_GUARDED'
};
const reply = (value: unknown) => new Response(JSON.stringify({ success: true, data: value }), { status: 200 });
afterEach(() => { vi.unstubAllGlobals(); });

it('reads the actual server catalog without assuming four types', async () => {
  const fetcher = vi.fn().mockResolvedValue(reply([descriptor]));
  vi.stubGlobal('fetch', fetcher);
  expect(await listReleaseResourceTypes()).toEqual([descriptor]);
  expect(String(fetcher.mock.calls[0]?.[0])).toContain('/api/v1/metadata-releases/resource-types');
});

it.each([
  [{ ...descriptor, scopes: ['PLATFORM'] }], [{ ...descriptor, preparationMode: 'LEGACY' }],
  [{ ...descriptor, rollbackMode: 'AUTOMATIC' }], [{ ...descriptor, portableSchemaVersion: 0 }],
  [descriptor, descriptor], [{ ...descriptor, contractVersion: '' }],
  [{ ...descriptor, scopes: [] }], [{ ...descriptor, portableSchemaVersion: '2' }]
].map((value) => [value]))('rejects invalid or duplicate native declarations %j', async (value) => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply(value)));
  await expect(listReleaseResourceTypes()).rejects.toThrow();
});
