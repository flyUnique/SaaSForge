import * as w from '../../shared/api/wire';
export const mode = w.oneOf(['BOT', 'WAIT_HUMAN', 'HUMAN'] as const);
export const role = w.oneOf(['USER', 'BOT', 'HUMAN', 'SYSTEM'] as const);
export const visibility = w.oneOf(['RECIPIENT', 'PUBLIC'] as const);
export const dispatchState = w.oneOf(['QUEUED', 'CLAIMED', 'ACTIVE', 'COMPLETE', 'CANCELLED', 'FAILED'] as const);
export const deliveryState = w.oneOf(['PENDING', 'CLAIMED', 'ACCEPTED', 'RETRYABLE', 'REJECTED', 'UNKNOWN', 'HELD'] as const);
export const runState = w.oneOf(['QUEUED', 'RUNNING', 'WAITING_APPROVAL', 'CANCEL_REQUESTED', 'CANCELLED', 'SUCCEEDED', 'FAILED', 'EXPIRED'] as const);
export const parseConversation = w.record({ id: w.id, tenantId: w.id, sourceAppId: w.id, channelId: w.id, externalKey: w.nullable(w.text), mode, handlerId: w.nullable(w.id), sequenceNo: w.long, activeDispatchId: w.nullable(w.id), createdBy: w.id, updatedByType: w.oneOf(['SYS_USER', 'SYSTEM'] as const), updatedBy: w.nullable(w.id), createdAt: w.webTime, updatedAt: w.webTime, version: w.long });
export const parseMember = w.record({ displayName: w.nullable(w.text), id: w.id, tenantId: w.id, sourceAppId: w.id, conversationId: w.id, principalId: w.id, handler: w.boolean, active: w.boolean, readSequence: w.long, boundBy: w.id, unboundBy: w.nullable(w.id), readBy: w.nullable(w.id), boundAt: w.webTime, unboundAt: w.nullable(w.webTime), readAt: w.nullable(w.webTime) });
const part = w.record({ kind: w.oneOf(['TEXT', 'ATTACHMENT', 'CITATION', 'ACTION'] as const), text: w.nullable(w.text), fileCode: w.nullable(w.text), fileId: w.nullable(w.id), bizType: w.nullable(w.text), bizId: w.nullable(w.text), referenceId: w.nullable(w.id), filename: w.nullable(w.text) });
export function parsePart(value: unknown) {
  const p = part(value);
  if ((p.kind === 'TEXT') !== (p.text !== null) || ((p.kind === 'CITATION' || p.kind === 'ACTION') !== (p.referenceId !== null))) throw new w.WireContractError('content part');
  if (p.kind === 'ATTACHMENT') {
    if (!p.fileCode || !p.bizType || !p.bizId || !p.filename) throw new w.WireContractError('attachment');
  } else if ([p.fileCode, p.fileId, p.bizType, p.bizId, p.filename].some((v) => v !== null)) throw new w.WireContractError('content attachment fields');
  return p;
}
export function parseContent(value: unknown) {
  const content = w.record({ parts: w.list(parsePart) })(value);
  if (!content.parts.length || content.parts.length > 32) throw new w.WireContractError('content size');
  return content;
}
const message = w.record({ id: w.id, conversationId: w.id, sequenceNo: w.long, role, senderId: w.nullable(w.id), recipientId: w.nullable(w.id), visibility, draft: w.boolean, replyToId: w.nullable(w.id), runId: w.nullable(w.id), content: w.nullable(parseContent), createdAt: w.webTime, contentStatus: w.oneOf(['AVAILABLE', 'UNAVAILABLE'] as const) });
export function parseMessage(value: unknown) {
  const result = message(value);
  if ((result.contentStatus === 'AVAILABLE') !== (result.content !== null)) throw new w.WireContractError('message availability');
  return result;
}
export const parseAcceptance = w.record({ messageId: w.id, dispatchId: w.id, sequenceNo: w.long, state: dispatchState, mode, automaticExecutionPaused: w.boolean, replayed: w.boolean });
export const parseHumanAcceptance = w.record({ messageId: w.id, deliveryId: w.id, sequenceNo: w.long, state: deliveryState, replayed: w.boolean });
export const parseDispatch = w.record({ id: w.id, messageId: w.id, requestedBy: w.id, state: dispatchState, threadId: w.nullable(w.id), runId: w.nullable(w.id), cancelRequested: w.boolean, failureCode: w.nullable(w.text), createdAt: w.webTime, agentState: w.nullable(runState) });
export const parseDelivery = w.record({ id: w.id, messageId: w.nullable(w.id), dispatchId: w.id, state: deliveryState, attempts: w.integer, unresolvedAcceptance: w.boolean, failureCode: w.nullable(w.text), nextAttemptAt: w.nullable(w.webTime), receipt: w.nullable(w.text) });
const draft = w.record({ id: w.id, conversationId: w.id, bizType: w.oneOf(['IM_ATTACHMENT_DRAFT'] as const), bizId: w.id, bizRole: w.oneOf(['IM_ATTACHMENT'] as const), visibility: w.oneOf(['INTERNAL'] as const), sensitivityLevel: w.oneOf(['INTERNAL'] as const), expiresAt: w.webTime });
export function parseDraft(value: unknown) {
  const result = draft(value);
  if (result.id !== result.bizId) throw new w.WireContractError('draft binding');
  return result;
}
export const parseDiscard = w.record({ draftId: w.id, fileCode: w.nullable(w.text), state: w.oneOf(['DELETED'] as const), cleanupComplete: w.boolean });
export const parseCitation = w.record({ id: w.id, runId: w.id, messageId: w.id, sourceReference: w.text, kind: w.text, title: w.text, text: w.text });
export type ImConversation = ReturnType<typeof parseConversation>;
export type ImMember = ReturnType<typeof parseMember>;
export type ImContent = ReturnType<typeof parseContent>;
export type ImMessage = ReturnType<typeof parseMessage>;
export type ImAcceptance = ReturnType<typeof parseAcceptance>;
export type ImHumanAcceptance = ReturnType<typeof parseHumanAcceptance>;
export type ImDispatch = ReturnType<typeof parseDispatch>;
export type ImDelivery = ReturnType<typeof parseDelivery>;
export type ImAttachmentDraft = ReturnType<typeof parseDraft>;
export type ImAttachmentDiscard = ReturnType<typeof parseDiscard>;
export type ImCitation = ReturnType<typeof parseCitation>;
