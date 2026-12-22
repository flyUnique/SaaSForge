import * as w from '../../shared/api/wire';
// Persisted watermark can exceed latestVisibleSequence after handler/recipient visibility changes.
export const parseReadState = w.record({ conversationId: w.id, readSequence: w.long, latestVisibleSequence: w.long, unreadCount: w.long });
export const parseHistory = w.record({ id: w.id, tenantId: w.id, sourceAppId: w.id, conversationId: w.id,
  action: w.oneOf(['CREATED', 'MEMBER_BOUND', 'MEMBER_REMOVED', 'MODE_BOT', 'MODE_WAIT_HUMAN', 'MODE_HUMAN', 'HUMAN_TRANSFERRED', 'CANCEL_REQUESTED', 'DRAFT_PUBLISHED', 'HUMAN_REPLIED', 'ACTION_CLAIMED'] as const),
  actorId: w.id, targetId: w.nullable(w.id), occurredAt: w.webTime });
export type ImReadState = ReturnType<typeof parseReadState>;
export type ImHistory = ReturnType<typeof parseHistory>;
