import { afterEach, expect, it, vi } from 'vitest';
import { getMetadataPublication, parseMetadataPublication, publishMetadata } from './metadataPublicationApi';

const identity = { scope: 'TENANT' as const, appId: '12', tenantId: '9', resourceType: 'AI_PROMPT', resourceKey: 'review' };
const state = { revisionId: '2102946655291572226', contentRevision: 'draft:23:digest', actions: [
  { action: 'PUBLISH', label: '发布', available: true, reason: null }
] };
const reply = (data: unknown) => new Response(JSON.stringify({ success: true, data }), { status: 200 });
afterEach(() => { vi.unstubAllGlobals(); });

it('keeps exact version IDs as strings and sends only scope and publication command', async () => {
  const fetcher = vi.fn().mockImplementation(() => Promise.resolve(reply(state)));
  vi.stubGlobal('fetch', fetcher);
  expect((await getMetadataPublication(identity, state.revisionId)).revisionId).toBe(state.revisionId);
  await publishMetadata(identity, state.revisionId, { action: 'PUBLISH', expectedContentRevision: state.contentRevision, reason: '审核完成' });
  expect(fetcher.mock.calls[0][1].cache).toBe('no-store');
  expect(fetcher.mock.calls[0][0]).toMatch(/versions\/2102946655291572226\/publication\?metadataScope=TENANT$/);
  expect(fetcher.mock.calls[1][1].body).toBe(JSON.stringify({ action: 'PUBLISH', expectedContentRevision: state.contentRevision, reason: '审核完成' }));
  expect(fetcher.mock.calls.every(call => !/[?&](appId|tenantId)=/.test(String(call[0])))).toBe(true);
});

it.each([
  { revisionId: 42 }, { contentRevision: '' },
  { actions: [{ action: 'FORCE', label: '发布', available: true }] },
  { actions: [{ action: 'PUBLISH', label: '发布', available: false }] },
  { actions: [...state.actions, ...state.actions] }
])('rejects malformed publication contracts %j', patch => {
  expect(() => parseMetadataPublication({ ...state, ...patch }, state.revisionId)).toThrow();
});

it('rejects a response for a different selected revision and invalid commands before transport', async () => {
  expect(() => parseMetadataPublication(state, '82')).toThrow('身份');
  const fetcher = vi.fn(); vi.stubGlobal('fetch', fetcher);
  await expect(publishMetadata(identity, state.revisionId, { action: 'PUBLISH', expectedContentRevision: 'r', reason: ' ' })).rejects.toThrow('原因');
  expect(fetcher).not.toHaveBeenCalled();
});
