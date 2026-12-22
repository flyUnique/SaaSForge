import * as reads from '../../../entities/im/readProjections';
import * as catalog from '../../../entities/im/catalog';
import * as messages from '../../../entities/im/messages';
import * as actions from '../../../entities/im/actions';
import * as operations from '../../../entities/im/operations';
import * as providers from '../../../entities/im/providerChannels';
import { parseEventPage } from '../../../entities/im/events';
import type * as R from '../../../entities/im/requests';
import { apiBasePath } from '../../config/runtime';
import { getAuthSessionVersion } from '../authSessionStorage';
import { requestJson, StaleAuthSessionError } from '../httpClient';
import * as w from '../wire';

const pathId = (id: string) => encodeURIComponent(w.id(id));
const conversation = (id: string) => `/im/conversations/${pathId(id)}`;
function query(values: Record<string, string | number | boolean | undefined>) {
  const params = new URLSearchParams();
  for (const [key, value] of Object.entries(values)) {
    if (value !== undefined) {
      if (key === 'after' || key === 'before' || key === 'afterTool') w.long(value);
      if (key === 'channelId') w.id(value);
      if (key === 'limit' && (w.positiveInteger(value) > 100)) throw new Error('IM limit must be 1–100');
      params.set(key, String(value));
    }
  }
  const encoded = params.toString();
  return encoded ? `?${encoded}` : '';
}
function get<T>(path: string, parse: w.Parser<T>, signal?: AbortSignal) {
  return requestJson<unknown>(path, { cache: 'no-store', signal }).then(parse);
}
function post<T>(path: string, body: unknown, parse: w.Parser<T>, signal?: AbortSignal) {
  return requestJson<unknown>(path, { method: 'POST', body: body === undefined ? undefined : JSON.stringify(body), signal }).then(parse);
}
const pageQuery = (q: R.ImCursorQuery = {}) => query({ after: q.after, limit: q.limit });

/** IM-specific facades only: these never fetch raw ADMIN Agent APIs. All lists remain real arrays. */
export const imApi = {
  availability: (signal?: AbortSignal) => get('/im/availability', catalog.parseAvailability, signal),
  bindingChannels: (q: R.ImCursorQuery = {}, signal?: AbortSignal) => get('/im/binding-channels' + pageQuery(q), w.list(catalog.parseBindingChannel), signal),
  nativeChannels: (q: R.ImCursorQuery = {}, signal?: AbortSignal) => get('/im/channels/native' + pageQuery(q), w.list(catalog.parseNativeChannel), signal),
  routes: (q: R.ImCursorQuery = {}, signal?: AbortSignal) => get('/im/routes' + pageQuery(q), w.list(catalog.parseRoute), signal),
  users: (q: R.ImCursorQuery = {}, signal?: AbortSignal) => get('/im/users' + pageQuery(q), w.list(catalog.parseUser), signal),
  memberCandidates: (q: R.ImCursorQuery = {}, signal?: AbortSignal) => get('/im/member-candidates' + pageQuery(q), w.list(catalog.parseUser), signal),
  channels: (q: R.ImCursorQuery = {}, signal?: AbortSignal) => get('/im/channels' + pageQuery(q), w.list(catalog.parseChannel), signal),
  providers: (signal?: AbortSignal) => get('/im/providers', w.list(providers.parseImProvider), signal),
  providerChannels: (q: R.ImCursorQuery = {}, signal?: AbortSignal) => get('/im/provider-channels' + pageQuery(q), w.list(providers.parseImProviderChannel), signal),
  createProviderChannel: (body: providers.ImCreateProviderChannel, signal?: AbortSignal) =>
    post('/im/provider-channels', body, providers.parseImProviderChannel, signal),
  configureProviderChannel: (id: string, body: providers.ImChangeProviderChannel, signal?: AbortSignal) =>
    post(`/im/provider-channels/${pathId(id)}/configuration`, body, providers.parseImProviderChannel, signal),
  providerCallbackPath: (publicKey: string) => `${apiBasePath}/im/provider-callbacks/${encodeURIComponent(w.text(publicKey))}`,
  currentProviderEnrollment: (provider: string, signal?: AbortSignal) =>
    get('/im/provider-enrollments' + query({ provider }), w.nullable(providers.parseImProviderEnrollment), signal),
  startProviderEnrollment: (body: providers.ImStartProviderEnrollment, signal?: AbortSignal) =>
    post('/im/provider-enrollments', body, providers.parseImProviderEnrollment, signal),
  pollProviderEnrollment: (id: string, pin?: string, signal?: AbortSignal) =>
    post(`/im/provider-enrollments/${pathId(id)}/poll`, pin === undefined ? {} : { pin }, providers.parseImProviderEnrollment, signal),
  cancelProviderEnrollment: (id: string, signal?: AbortSignal) =>
    post(`/im/provider-enrollments/${pathId(id)}/cancel`, undefined, providers.parseImProviderEnrollment, signal),
  createChannel: (body: R.ImCreateChannel, signal?: AbortSignal) => post('/im/channels', body, catalog.parseChannel, signal),
  channelCredentials: (id: string, body: R.ImChannelCredentialChange, signal?: AbortSignal) =>
    post(`/im/channels/${pathId(id)}/credentials`, body, catalog.parseChannel, signal),
  channelStatus: (id: string, body: R.ImChannelStatusChange, signal?: AbortSignal) => post(`/im/channels/${pathId(id)}/status`, body, catalog.parseChannel, signal),
  channelBindings: (id: string, q: Omit<R.ImBindingQuery, 'channelId'> = {}, signal?: AbortSignal) => get(`/im/channels/${pathId(id)}/bindings` + query({ after: q.after, limit: q.limit, own: q.own }), w.list(catalog.parseBinding), signal),
  bindings: (q: R.ImBindingQuery = {}, signal?: AbortSignal) => get('/im/bindings' + query({ after: q.after, limit: q.limit, channelId: q.channelId, own: q.own }), w.list(catalog.parseBinding), signal),
  proposeBinding: (id: string, body: R.ImProposeBinding, signal?: AbortSignal) => post(`/im/channels/${pathId(id)}/bindings/propose`, body, catalog.parseBinding, signal),
  bindSelf: (id: string, body: R.ImBindSelf, signal?: AbortSignal) => post(`/im/channels/${pathId(id)}/bindings/self`, body, catalog.parseBinding, signal),
  activateBinding: (id: string, signal?: AbortSignal) => post(`/im/bindings/${pathId(id)}/activate`, undefined, catalog.parseBinding, signal),
  revokeBinding: (id: string, signal?: AbortSignal) => post(`/im/bindings/${pathId(id)}/revoke`, undefined, w.nil, signal),
  conversations: (q: R.ImCursorQuery = {}, signal?: AbortSignal) => get('/im/conversations' + pageQuery(q), w.list(messages.parseConversation), signal),
  createConversation: (body: R.ImCreateConversation, signal?: AbortSignal) => post('/im/conversations', body, messages.parseConversation, signal),
  conversation: (id: string, signal?: AbortSignal) => get(conversation(id), messages.parseConversation, signal),
  members: (id: string, q: R.ImCursorQuery = {}, signal?: AbortSignal) => get(conversation(id) + '/members' + pageQuery(q), w.list(messages.parseMember), signal),
  setMember: (id: string, body: R.ImSetMember, signal?: AbortSignal) => post(conversation(id) + '/members', body, w.nil, signal),
  // Sequence cursors: before=0 opens the latest window; after retains forward recovery.
  messages: (id: string, q: R.ImMessageQuery = {}, signal?: AbortSignal) => get(conversation(id) + '/messages' + query({ after: q.after, before: q.before, limit: q.limit }), w.list(messages.parseMessage), signal),
  message: (id: string, signal?: AbortSignal) => get(`/im/messages/${pathId(id)}`, messages.parseMessage, signal),
  send: (id: string, body: R.ImSend, signal?: AbortSignal) => post(conversation(id) + '/messages', body, messages.parseAcceptance, signal),
  humanReply: (id: string, body: R.ImHumanReply, signal?: AbortSignal) => post(conversation(id) + '/human-replies', body, messages.parseHumanAcceptance, signal),
  feedback: (id: string, q: R.ImCursorQuery = {}, signal?: AbortSignal) => get(`/im/messages/${pathId(id)}/feedback` + pageQuery(q), w.list(operations.parseFeedback), signal),
  submitFeedback: (id: string, body: R.ImSubmitFeedback, signal?: AbortSignal) => post(`/im/messages/${pathId(id)}/feedback`, body, operations.parseFeedback, signal),
  messageDiagnostics: (id: string, q: { afterTool?: string; limit?: number } = {}, signal?: AbortSignal) => get(`/im/messages/${pathId(id)}/diagnostics` + query({ afterTool: q.afterTool, limit: q.limit }), operations.parseDiagnostics, signal),
  operations: (id: string, signal?: AbortSignal) => get(conversation(id) + '/operations', operations.parseOperations, signal),
  dispatches: (id: string, q: R.ImCursorQuery = {}, signal?: AbortSignal) => get(conversation(id) + '/dispatches' + pageQuery(q), w.list(messages.parseDispatch), signal),
  readState: (id: string, signal?: AbortSignal) => get(conversation(id) + '/read-state', reads.parseReadState, signal),
  history: (id: string, q: R.ImCursorQuery = {}, signal?: AbortSignal) => get(conversation(id) + '/history' + pageQuery(q), w.list(reads.parseHistory), signal),
  markRead: (id: string, body: R.ImRead, signal?: AbortSignal) => post(conversation(id) + '/read', body, w.long, signal),
  cancel: (id: string, dispatchId: string, signal?: AbortSignal) => post(conversation(id) + `/dispatches/${pathId(dispatchId)}/cancel`, undefined, w.nil, signal),
  setMode: (id: string, body: R.ImModeChange, signal?: AbortSignal) => post(conversation(id) + '/mode', body, messages.parseConversation, signal),
  transfer: (id: string, body: R.ImTransfer, signal?: AbortSignal) => post(conversation(id) + '/transfer', body, messages.parseConversation, signal),
  publishHeld: (id: string, messageId: string, signal?: AbortSignal) => post(conversation(id) + `/messages/${pathId(messageId)}/publish`, undefined, w.nil, signal),
  deliveries: (id: string, q: R.ImCursorQuery = {}, signal?: AbortSignal) => get(conversation(id) + '/deliveries' + pageQuery(q), w.list(messages.parseDelivery), signal),
  deliveryDiagnostics: (id: string, q: R.ImCursorQuery = {}, signal?: AbortSignal) => get(conversation(id) + '/delivery-diagnostics' + pageQuery(q), w.list(messages.parseDelivery), signal),
  retryDelivery: (id: string, signal?: AbortSignal) => post(`/im/deliveries/${pathId(id)}/retry`, undefined, w.nil, signal),
  discoverActions: (id: string, signal?: AbortSignal) => post(conversation(id) + '/actions/discover', undefined, w.list(actions.parseActionCard), signal),
  actions: (id: string, q: R.ImCursorQuery = {}, signal?: AbortSignal) => get(conversation(id) + '/actions' + pageQuery(q), w.list(actions.parseActionCard), signal),
  actionPreview: (id: string, signal?: AbortSignal) => get(`/im/actions/${pathId(id)}/preview`, actions.parseActionPreview, signal),
  decideAction: (id: string, body: R.ImDecide, signal?: AbortSignal) => post(`/im/actions/${pathId(id)}/decision`, body, actions.parseActionDecision, signal),
  attachmentDraft: (id: string, signal?: AbortSignal) => post(conversation(id) + '/attachment-drafts', undefined, messages.parseDraft, signal),
  replyAttachmentDraft: (id: string, signal?: AbortSignal) => post(conversation(id) + '/reply-attachment-drafts', undefined, messages.parseDraft, signal),
  discardReplyAttachment: (id: string, body: R.ImDiscardAttachment, signal?: AbortSignal) => post(`/im/attachment-drafts/${pathId(id)}/reply-discard`, body, messages.parseDiscard, signal),
  discardAttachment: (id: string, body: R.ImDiscardAttachment, signal?: AbortSignal) => post(`/im/attachment-drafts/${pathId(id)}/discard`, body, messages.parseDiscard, signal),
  citation: (id: string, referenceId: string, signal?: AbortSignal) => get(conversation(id) + `/citations/${pathId(referenceId)}`, messages.parseCitation, signal),
  events: (id: string, q: R.ImCursorQuery = {}, signal?: AbortSignal) => get(conversation(id) + '/events' + pageQuery(q), parseEventPage, signal)
};

export type PreparedImMutation<T> = Readonly<{ body: string; execute: (signal?: AbortSignal) => Promise<T> }>;
function prepare<T>(path: string, body: unknown, parser: w.Parser<T>): PreparedImMutation<T> {
  const version = getAuthSessionVersion();
  const exactBody = JSON.stringify(body);
  return Object.freeze({ body: exactBody, execute: async (signal?: AbortSignal) => {
    if (version !== getAuthSessionVersion()) throw new StaleAuthSessionError();
    return parser(await requestJson<unknown>(path, { method: 'POST', body: exactBody, signal }));
  } });
}
/** Keep this object for an unknown outcome; retrying never rebuilds the body from an editable draft. */
export const prepareImSend = (id: string, body: R.ImSend) => prepare(conversation(id) + '/messages', body, messages.parseAcceptance);
export const prepareImHumanReply = (id: string, body: R.ImHumanReply) => prepare(conversation(id) + '/human-replies', body, messages.parseHumanAcceptance);
export const prepareImFeedback = (id: string, body: R.ImSubmitFeedback) => prepare(`/im/messages/${pathId(id)}/feedback`, body, operations.parseFeedback);
// IM uses server decision key `im-action:{id}`. Unknown decisions require preview/action revalidation;
// a used card can be unavailable on replay. Never invent a client event-key header or new action.
export const prepareImDecision = (id: string, body: R.ImDecide) => prepare(`/im/actions/${pathId(id)}/decision`, body, actions.parseActionDecision);
