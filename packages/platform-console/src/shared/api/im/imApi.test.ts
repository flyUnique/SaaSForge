import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { clearAuthSession, replaceAuthSession, setAuthSession } from '../authSessionStorage';
import { ApiError, StaleAuthSessionError } from '../httpClient';
import { approvalDetail, decisionResult, fixtures as f, id, preview, textContent } from '../../../entities/im/fixtures.test-support';
import { imApi, prepareImSend, prepareImFeedback, prepareImHumanReply, prepareImDecision } from './imApi';

function response(data: unknown) { return new Response(JSON.stringify({ success: true, data }), { headers: { 'Content-Type': 'application/json' } }); }
const send = { messageKey: 'fixture-send', content: textContent, visibility: 'RECIPIENT' as const, replyToId: null };
beforeEach(() => { setAuthSession({ accessToken: 'fixture', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); });
afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });

describe('IM actual HTTP API', () => {
  const query = { after: id, limit: 1 };
  const cases: Array<[string, string, () => Promise<unknown>, unknown]> = [
    ['GET', '/im/availability', () => imApi.availability(), f.availability],
    ['GET', `/im/channels/native?after=${id}&limit=1`, () => imApi.nativeChannels(query), [f.nativeChannel]],
    ['GET', `/im/routes?after=${id}&limit=1`, () => imApi.routes(query), [f.route]],
    ['GET', `/im/users?after=${id}&limit=1`, () => imApi.users(query), [f.user]],
    ['GET', `/im/member-candidates?after=${id}&limit=1`, () => imApi.memberCandidates(query), [f.user]],
    ['GET', `/im/channels?after=${id}&limit=1`, () => imApi.channels(query), [f.channel]],
    ['POST', '/im/channels', () => imApi.createChannel({ type: 'NATIVE', definitionId: '42', alias: 'main', destination: null, receiverDedupe: true, ingressCredentialId: null, outboundCredentialId: null }), f.channel],
    ['POST', `/im/channels/${id}/credentials`, () => imApi.channelCredentials(id, { version: '0', ingressCredentialId: '51', outboundCredentialId: '52' }), f.channel],
    ['POST', `/im/channels/${id}/status`, () => imApi.channelStatus(id, { status: 'DISABLED', version: '0' }), f.channel],
    ['GET', `/im/channels/${id}/bindings?after=${id}&limit=1&own=false`, () => imApi.channelBindings(id, { ...query, own: false }), [f.binding]],
    ['GET', `/im/bindings?after=${id}&limit=1&channelId=41&own=true`, () => imApi.bindings({ ...query, channelId: '41', own: true }), [f.binding]],
    ['POST', `/im/channels/${id}/bindings/propose`, () => imApi.proposeBinding(id, { externalSubject: 'subject', targetId: '51' }), f.binding],
    ['POST', `/im/channels/${id}/bindings/self`, () => imApi.bindSelf(id, { externalSubject: 'subject', proof: 'fixture-proof' }), f.binding],
    ['POST', `/im/bindings/${id}/activate`, () => imApi.activateBinding(id), f.binding],
    ['POST', `/im/bindings/${id}/revoke`, () => imApi.revokeBinding(id), null],
    ['GET', `/im/conversations?after=${id}&limit=1`, () => imApi.conversations(query), [f.conversation]],
    ['POST', '/im/conversations', () => imApi.createConversation({ channelId: '41' }), f.conversation],
    ['GET', `/im/conversations/${id}`, () => imApi.conversation(id), f.conversation],
    ['GET', `/im/conversations/${id}/members?after=${id}&limit=1`, () => imApi.members(id, query), [f.member]],
    ['POST', `/im/conversations/${id}/members`, () => imApi.setMember(id, { principalId: '51', active: true, handler: false }), null],
    ['GET', `/im/conversations/${id}/messages?after=${id}&limit=1`, () => imApi.messages(id, query), [f.message]],
    ['GET', `/im/conversations/${id}/messages?before=0&limit=20`, () => imApi.messages(id, { before: '0', limit: 20 }), [f.message]],
    ['GET', `/im/conversations/${id}/messages?before=${id}&limit=1`, () => imApi.messages(id, { before: id, limit: 1 }), [f.message]],
    ['POST', `/im/conversations/${id}/messages`, () => imApi.send(id, send), f.acceptance],
    ['GET', `/im/messages/${id}`, () => imApi.message(id), f.message],
    ['POST', `/im/messages/${id}/feedback`, () => imApi.submitFeedback(id, { operationKey: 'fixture-feedback', rating: 'NEGATIVE', reason: 'INACCURATE' }), f.feedback],
    ['GET', `/im/messages/${id}/feedback?after=${id}&limit=1`, () => imApi.feedback(id, query), [f.feedback]],
    ['GET', `/im/messages/${id}/diagnostics?afterTool=${id}&limit=1`, () => imApi.messageDiagnostics(id, { afterTool: id, limit: 1 }), f.diagnostics],
    ['GET', `/im/conversations/${id}/operations`, () => imApi.operations(id), f.operations],
    ['GET', `/im/conversations/${id}/dispatches?after=${id}&limit=1`, () => imApi.dispatches(id, query), [f.dispatch]],
    ['POST', `/im/conversations/${id}/read`, () => imApi.markRead(id, { sequence: '2' }), '2'],
    ['POST', `/im/conversations/${id}/dispatches/63/cancel`, () => imApi.cancel(id, '63'), null],
    ['POST', `/im/conversations/${id}/mode`, () => imApi.setMode(id, { mode: 'WAIT_HUMAN', version: '0' }), f.conversation],
    ['POST', `/im/conversations/${id}/transfer`, () => imApi.transfer(id, { handlerId: '51', version: '0' }), f.conversation],
    ['POST', `/im/conversations/${id}/human-replies`, () => imApi.humanReply(id, { recipientDispatchId: '63', messageKey: 'human', content: textContent }), f.humanAcceptance],
    ['POST', `/im/conversations/${id}/messages/62/publish`, () => imApi.publishHeld(id, '62'), null],
    ['GET', `/im/conversations/${id}/deliveries?after=${id}&limit=1`, () => imApi.deliveries(id, query), [f.delivery]],
    ['GET', `/im/conversations/${id}/delivery-diagnostics?after=${id}&limit=1`, () => imApi.deliveryDiagnostics(id, query), [f.delivery]],
    ['POST', `/im/deliveries/${id}/retry`, () => imApi.retryDelivery(id), null],
    ['POST', `/im/conversations/${id}/actions/discover`, () => imApi.discoverActions(id), [f.card]],
    ['GET', `/im/conversations/${id}/actions?after=${id}&limit=1`, () => imApi.actions(id, query), [f.card]],
    ['GET', `/im/actions/${id}/preview`, () => imApi.actionPreview(id), preview],
    ['POST', `/im/actions/${id}/decision`, () => imApi.decideAction(id, { decision: 'REJECT', reason: 'Not approved' }), decisionResult],
    ['POST', `/im/conversations/${id}/attachment-drafts`, () => imApi.attachmentDraft(id), f.draft],
    ['POST', `/im/attachment-drafts/${id}/discard`, () => imApi.discardAttachment(id, { fileCode: 'fixture-file' }), f.discard],
    ['GET', `/im/conversations/${id}/citations/71`, () => imApi.citation(id, '71'), f.citation],
    ['GET', `/im/conversations/${id}/events?after=${id}&limit=1`, () => imApi.events(id, query), { items: [f.event], nextCursor: id, hasMore: false }]
  ];
  it.each(cases)('%s %s parses its actual response and sends Bearer only to the API origin', async (method, path, call, payload) => {
    let seen: { url: string; method: string; headers: Headers } | undefined;
    vi.stubGlobal('fetch', (url: string, init: RequestInit) => { seen = { url, method: init.method ?? 'GET', headers: new Headers(init.headers) }; return Promise.resolve(response(payload)); });
    expect(await call()).toEqual(payload);
    expect(seen?.url).toBe('/api/v1' + path);
    expect(seen?.method).toBe(method);
    expect(seen?.headers.get('Authorization')).toBe('Bearer fixture');
  });
  it('retains immutable message key/body after uncertain acceptance and blocks session replacement', async () => {
    const request = structuredClone(send);
    const pending = prepareImSend('61', request);
    request.messageKey = 'edited'; request.content.parts[0].text = 'edited';
    const bodies: unknown[] = [];
    vi.stubGlobal('fetch', (_url: string, init: RequestInit) => { bodies.push(init.body); return bodies.length === 1 ? Promise.reject(new TypeError('lost response')) : Promise.resolve(response(f.acceptance)); });
    await expect(pending.execute()).rejects.toBeInstanceOf(ApiError);
    expect(await pending.execute()).toEqual(f.acceptance);
    expect(bodies).toEqual([JSON.stringify(send), JSON.stringify(send)]);
    replaceAuthSession({ accessToken: 'new-tenant', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    await expect(pending.execute()).rejects.toBeInstanceOf(StaleAuthSessionError);
    expect(bodies).toHaveLength(2);
  });
  it('rejects malformed HTTP200 and preserves current denial codes instead of declaring deleted data', async () => {
    vi.stubGlobal('fetch', () => Promise.resolve(response({ ...preview, canDecide: 'true', detail: approvalDetail })));
    await expect(imApi.actionPreview(id)).rejects.toThrow();
    vi.stubGlobal('fetch', () => Promise.resolve(new Response(JSON.stringify({ success: false, code: 'IM_CITATION_UNAVAILABLE', message: 'unavailable' }), { status: 404 })));
    await expect(imApi.citation('61', '71')).rejects.toMatchObject({ status: 404, code: 'IM_CITATION_UNAVAILABLE' });
  });
  it('keeps feedback, human reply and decision payloads exact after an unknown response', async () => {
    const bodies: string[] = [];
    const human = { recipientDispatchId: '63', messageKey: 'human-key', content: structuredClone(textContent) };
    const feedback = { operationKey: 'feedback-key', rating: 'NEGATIVE' as const, reason: 'INACCURATE' as const };
    const decision = { decision: 'REJECT' as const, reason: 'original decision' };
    const pending = [prepareImHumanReply('61', human), prepareImFeedback('62', feedback), prepareImDecision('67', decision)];
    const expected = [JSON.stringify(human), JSON.stringify(feedback), JSON.stringify(decision)];
    human.messageKey = 'changed'; feedback.operationKey = 'changed'; decision.reason = 'changed';
    const results = [f.humanAcceptance, f.feedback, decisionResult];
    for (let i = 0; i < pending.length; i++) {
      let attempt = 0;
      vi.stubGlobal('fetch', (_url: string, init: RequestInit) => {
        bodies.push(init.body as string);
        return ++attempt === 1 ? Promise.reject(new TypeError('response lost')) : Promise.resolve(response(results[i]));
      });
      await expect(pending[i].execute()).rejects.toBeInstanceOf(ApiError);
      expect(await pending[i].execute()).toEqual(results[i]);
    }
    expect(bodies).toEqual(expected.flatMap((body) => [body, body]));
  });
  it('rejects a late conversation result after auth replacement and passes abort signals to read APIs', async () => {
    let resolveResponse!: (value: Response) => void;
    const controller = new AbortController();
    vi.stubGlobal('fetch', (_url: string, init: RequestInit) => {
      expect(init.signal).toBe(controller.signal);
      return new Promise<Response>((resolve) => { resolveResponse = resolve; });
    });
    const pending = imApi.conversation('61', controller.signal);
    await vi.waitFor(() => expect(resolveResponse).toBeDefined());
    replaceAuthSession({ accessToken: 'replacement', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    resolveResponse(response(f.conversation));
    await expect(pending).rejects.toBeInstanceOf(StaleAuthSessionError);
  });

});

it('parses the binding-only safe channel selector and preserves its channel id cursor', async () => {
  const requested: string[] = [];
  const fetcher = vi.fn(async (input: string) => { requested.push(input); return new Response(JSON.stringify({ success: true, data: [{ id: '9007199254740993', name: 'Signed route' }] }), { status: 200 }); });
  vi.stubGlobal('fetch', fetcher);
  expect(await imApi.bindingChannels({ after: '9007199254740992', limit: 20 })).toEqual([{ id: '9007199254740993', name: 'Signed route' }]);
  expect(requested[0]).toContain('/im/binding-channels?after=9007199254740992&limit=20');
});
