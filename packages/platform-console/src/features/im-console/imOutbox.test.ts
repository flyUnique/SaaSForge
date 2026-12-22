import { agUiAccepted } from '../../shared/api/im/imAgUi.test-support';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { fixtures } from '../../entities/im/fixtures.test-support';
import { replaceAuthSession } from '../../shared/api/authSessionStorage';
import { imTextContent } from './imHelpers';
import { createImPending, loadImPending, retryImPending, saveImPending } from './imOutbox';

beforeEach(() => { sessionStorage.clear(); replaceAuthSession({ accessToken: 'token-a', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); });
afterEach(() => { vi.unstubAllGlobals(); });
describe('durable IM pending requests', () => {
  it('retains two independent rapid inputs and exact unknown payload/key across reload', async () => {
    const bodies: string[] = [];
    vi.stubGlobal('fetch', vi.fn(async (_url, init) => {
      bodies.push(init.body);
      if (bodies.length === 1) throw new TypeError('connection lost after submit');
      return agUiAccepted(init.body, fixtures.acceptance);
    }));
    const first = createImPending('21', { messageKey: 'first', content: imTextContent('one'), visibility: 'RECIPIENT', replyToId: null });
    const second = createImPending('21', { messageKey: 'second', content: imTextContent('two'), visibility: 'PUBLIC', replyToId: null });
    saveImPending('21', [first, second]);
    await expect(retryImPending(first)).rejects.toThrow();
    const recovered = loadImPending('21');
    expect(recovered.map((item) => item.request.messageKey)).toEqual(['first', 'second']);
    expect(recovered[0].request.content.parts[0].text).toBe('one');
    await retryImPending(recovered[0]);
    expect(bodies).toHaveLength(2);
    expect(bodies[1]).toBe(bodies[0]);
    expect(JSON.parse(bodies[0])).toMatchObject({
      protocolVersion: '1.0', threadId: '21', runId: 'first',
      messages: [{ id: 'first', role: 'user', content: [{ type: 'text', text: 'one' }] }]
    });
    expect(loadImPending('21')).toHaveLength(2); // Only the caller's confirmed acceptance removes one.
  });
  it('never replays or shows an old session pending payload in a replaced session', async () => {
    const pending = createImPending('21', { messageKey: 'first', content: imTextContent('private A'), visibility: 'RECIPIENT', replyToId: null });
    saveImPending('21', [pending]);
    replaceAuthSession({ accessToken: 'token-b', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const fetch = vi.fn(); vi.stubGlobal('fetch', fetch);
    expect(loadImPending('21')).toEqual([]);
    await expect(retryImPending(pending)).rejects.toThrow();
    expect(fetch).not.toHaveBeenCalled();
  });
  it('freezes the original request and refuses malformed retained bodies', () => {
    const request = { messageKey: 'first', content: imTextContent('original'), visibility: 'RECIPIENT' as const, replyToId: null };
    const pending = createImPending('21', request);
    request.content.parts[0].text = 'edited';
    expect(pending.request.content.parts[0].text).toBe('original');
    expect(() => saveImPending('22', [pending])).toThrow();
  });
});

it('clears only old-scope IM sensitive records on actual session replacement without a network write', async () => {
  const { clearImLocalDrafts } = await import('./imOutbox');
  const pending = createImPending('21', { messageKey: 'old', content: imTextContent('old secret'), visibility: 'RECIPIENT', replyToId: null });
  saveImPending('21', [pending]);
  sessionStorage.setItem(`saasforge.im.attachments:${pending.sessionVersion}:21`, 'old draft');
  sessionStorage.setItem('unrelated', 'keep');
  replaceAuthSession({ accessToken: 'new', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  const next = createImPending('21', { messageKey: 'new', content: imTextContent('new secret'), visibility: 'RECIPIENT', replyToId: null });
  saveImPending('21', [next]);
  clearImLocalDrafts(pending.sessionVersion);
  expect(sessionStorage.getItem(`saasforge.im.pending:${pending.sessionVersion}:21`)).toBeNull();
  expect(sessionStorage.getItem(`saasforge.im.attachments:${pending.sessionVersion}:21`)).toBeNull();
  expect(loadImPending('21')[0].request.messageKey).toBe('new');
  expect(sessionStorage.getItem('unrelated')).toBe('keep');
});
