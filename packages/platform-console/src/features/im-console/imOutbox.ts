import { clearSessionRecovery, loadSessionRecoveryList, removeSessionRecovery, saveSessionRecovery, watchSessionRecovery } from '../../shared/api/sessionRecoveryStorage';
import { visibility } from '../../entities/im/messages';
import { parseImOutgoingContent } from './imHelpers';
import type { ImSend } from '../../entities/im/requests';
import { getAuthSessionVersion } from '../../shared/api/authSessionStorage';
import { prepareImAgUiSend } from '../../shared/api/im/imAgUi';
import { StaleAuthSessionError } from '../../shared/api/httpClient';
import * as w from '../../shared/api/wire';

export type ImPending = Readonly<{ conversationId: string; sessionVersion: string; body: string; request: ImSend }>;
const requestParser = w.record({ messageKey: w.text, content: parseImOutgoingContent, visibility, replyToId: w.nullable(w.id) });
const pendingPrefix = 'saasforge.im.pending';
export function createImPending(conversationId: string, request: ImSend): ImPending {
  const sessionVersion = getAuthSessionVersion();
  if (!sessionVersion) throw new StaleAuthSessionError();
  const exact = requestParser(JSON.parse(JSON.stringify(request)));
  if (exact.messageKey.length > 256) throw new w.WireContractError('IM message key');
  const body = JSON.stringify(exact);
  return Object.freeze({ conversationId: w.id(conversationId), sessionVersion, body, request: exact });
}
export function saveImPending(conversationId: string, pending: readonly ImPending[]) {
  const version = getAuthSessionVersion();
  for (const item of pending) {
    if (item.conversationId !== conversationId || item.sessionVersion !== version) throw new StaleAuthSessionError();
  }
  // Persist before submission. Failure must leave the editable draft intact and prevent the write.
  if (pending.length) saveSessionRecovery(pendingPrefix, conversationId, pending.map(({ body }) => body));
  else removeSessionRecovery(pendingPrefix, conversationId);
}
export function loadImPending(conversationId: string): ImPending[] {
  const pending = new Map<string, ImPending>();
  // List repair must preserve the exact serialized request, including its original operation key.
  loadSessionRecoveryList(pendingPrefix, conversationId, value => {
    const body = w.text(value);
    const item = createImPending(conversationId, JSON.parse(body));
    if (item.body !== body || pending.has(item.request.messageKey)) throw new w.WireContractError('pending message');
    pending.set(item.request.messageKey, item);
    return body;
  });
  return Array.from(pending.values());
}
export function retryImPending(pending: ImPending, signal?: AbortSignal) {
  if (pending.sessionVersion !== getAuthSessionVersion()) return Promise.reject(new StaleAuthSessionError());
  // Use the serialized snapshot, never an editable composer/request object.
  const request = requestParser(JSON.parse(pending.body));
  if (JSON.stringify(request) !== pending.body) return Promise.reject(new Error('发送快照不一致'));
  return prepareImAgUiSend(pending.conversationId, request).execute(signal);
}

const prefixes = [pendingPrefix, 'saasforge.im.attachments', 'saasforge.im.controls'];
/** Auth replacement/logout discards local sensitive recovery data, never server associations or Runs. */
export function clearImLocalDrafts(version: string | null) { clearSessionRecovery(prefixes, version); }
export function watchImLocalDrafts() { watchSessionRecovery(prefixes); }
