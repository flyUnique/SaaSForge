import { afterEach, expect, it, vi } from 'vitest';
import { listEnvironmentBindings, saveEnvironmentBinding } from './metadataReleaseApi';
const id = '9007199254740993';
const value = { kind: 'SANDBOX_ROUTE' as const, owner: { scope: 'APP' as const, appId: id, tenantId: null }, code: 'target-route', version: 'a'.repeat(64) };
const binding = { installationId: id, newVariant: false, bindingId: id, revision: '9223372036854775807', logicalKey: 'target-route', value,
  targetConfigRevision: 'b'.repeat(64), targetEvidenceDigest: 'c'.repeat(64), bindingDigest: 'd'.repeat(64) };
const reply = (data: unknown) => new Response(JSON.stringify({ success: true, data }), { status: 200 });
afterEach(() => { vi.unstubAllGlobals(); });
it('reads typed target values and exact Long revisions', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply([binding])));
  expect((await listEnvironmentBindings(id))[0]).toEqual(binding);
});
it('sends only the typed target, logical key and lossless expected revision', async () => {
  const fetcher = vi.fn().mockResolvedValue(reply(binding)); vi.stubGlobal('fetch', fetcher);
  const input = { logicalKey: 'target-route', value, expectedRevision: '0' };
  await saveEnvironmentBinding(id, { ...input, actorId: id } as typeof input);
  expect(JSON.parse(fetcher.mock.calls[0][1].body)).toEqual(input);
});
it('rejects numeric revision coercion before sending a request', async () => {
  const fetcher = vi.fn(); vi.stubGlobal('fetch', fetcher);
  await expect(saveEnvironmentBinding(id, { logicalKey: 'target-route', value, expectedRevision: 0 } as never)).rejects.toThrow();
  expect(fetcher).not.toHaveBeenCalled();
});
it.each([
  { ...binding, logicalKey: 'other-route' },
  { ...binding, value: { kind: 'CODE_EXECUTOR', owner: { scope: 'GLOBAL', appId: null, tenantId: null }, code: 'other-executor', version: 'a'.repeat(64) } },
  { ...binding, value: { ...value, code: 'other-route' } },
  { ...binding, installationId: '123', newVariant: false }
])('rejects a binding response for another submitted subject %j', async (response) => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply(response)));
  await expect(saveEnvironmentBinding(id, { logicalKey: 'target-route', value, expectedRevision: '0' })).rejects.toThrow();
});
