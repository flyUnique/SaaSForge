import { afterEach, expect, it, vi } from 'vitest';
import { createReleaseBundle, type ReleaseRootInput } from './metadataReleaseApi';
const id = '9007199254740993';
const sha = 'a'.repeat(64);
const reply = new Response(JSON.stringify({ success: true, data: { bundleId: id, bundle: { schemaVersion: 1,
  originBundleKey: 'source-bundle', roots: [], artifacts: [], bundleDigest: sha } } }), { status: 200 });
afterEach(() => { vi.unstubAllGlobals(); });
it.each([
  { resourceType: 'WORKFLOW_TEMPLATE', metadataScope: 'TENANT', appCode: 'source-app', tenantCode: 'source-tenant', resourceCode: 'approval' },
  { resourceType: 'SANDBOX_TEMPLATE', metadataScope: 'GLOBAL', resourceCode: 'sandbox' }
])('exports registered owned roots through the current contract %j', async (key) => {
  const fetcher = vi.fn().mockResolvedValue(reply.clone()); vi.stubGlobal('fetch', fetcher);
  const root = { ...key, localVersionId: id, originDomain: 'source' } as ReleaseRootInput;
  await createReleaseBundle([root]);
  expect(JSON.parse(fetcher.mock.calls[0][1].body).roots[0]).toMatchObject(root);
});
it('does not silently change an invalid tenant root into an App root', async () => {
  const fetcher = vi.fn(); vi.stubGlobal('fetch', fetcher);
  await expect(createReleaseBundle([{ resourceType: 'WORKFLOW_TEMPLATE', metadataScope: 'TENANT', appCode: 'source', resourceCode: 'approval', localVersionId: id, originDomain: 'source' } as never])).rejects.toThrow();
  expect(fetcher).not.toHaveBeenCalled();
});
