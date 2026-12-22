import type { ImEvent } from '../../entities/im/events';
import type { ImMessage } from '../../entities/im/messages';

export type ImVerification = 'ACTIVE' | 'VALIDATED' | 'ABORTED' | 'EXPIRED' | 'SOURCE_UNAVAILABLE' | 'CANONICAL' | 'RECHECK' | 'ERROR';
export type ImProvisional = { verified: boolean; verificationError?: string; invocationId: string; attemptNo: number; text: string; status: 'STREAMING' | 'WAITING_MESSAGE' | 'ABORTED' | 'EXPIRED' | 'SOURCE_UNAVAILABLE'; expiresAt: string | null };
type ReplyState = 'DRAFT' | 'PUBLISHED';
export type ImTimeline = {
  messages: ImMessage[];
  byId: ReadonlyMap<string, ImMessage>;
  replyByRun: ReadonlyMap<string, ReplyState>;
  provisional: Record<string, ImProvisional>;
};
export const emptyImTimeline = (): ImTimeline => ({ messages: [], byId: new Map(), replyByRun: new Map(), provisional: {} });

function compareSequence({ sequenceNo: a }: ImMessage, { sequenceNo: b }: ImMessage) {
  // The wire parser accepts only canonical, nonnegative Long strings.
  return a.length - b.length || (a === b ? 0 : a < b ? -1 : 1);
}

export function mergeImMessages(state: ImTimeline, rows: ImMessage[]): ImTimeline {
  let byId: Map<string, ImMessage> | undefined;
  for (const row of rows) {
    // Parsed wire records have stable field ordering; identical refetches need no repaint.
    const previous = (byId ?? state.byId).get(row.id);
    if (previous === row || (previous && JSON.stringify(previous) === JSON.stringify(row))) continue;
    byId ??= new Map(state.byId);
    byId.set(row.id, row);
  }
  if (!byId) return state;
  const messages = [...byId.values()].sort(compareSequence);
  // Rebuild only on a history change. A held reply suppresses replay, but cannot clear the user's pending status.
  const replyByRun = new Map<string, ReplyState>();
  for (const row of messages) {
    if (row.role === 'USER' || !row.runId || replyByRun.get(row.runId) === 'PUBLISHED') continue;
    replyByRun.set(row.runId, row.draft ? 'DRAFT' : 'PUBLISHED');
  }
  let provisional = state.provisional;
  for (const run of Object.keys(provisional)) {
    if (!replyByRun.has(run)) continue;
    if (provisional === state.provisional) provisional = { ...provisional };
    delete provisional[run];
  }
  return { messages, byId, replyByRun, provisional };
}
export function applyImEvent(state: ImTimeline, event: ImEvent): ImTimeline {
  const run = event.runId;
  if (!run || state.replyByRun.has(run)) return state;
  const previous = state.provisional[run];
  // Historical replay must not recreate a preview for already published/withdrawn content.
  if (event.lifecycle === 'CANONICAL' || (!previous && ['ABORTED', 'EXPIRED', 'SOURCE_UNAVAILABLE'].includes(event.lifecycle ?? ''))) return state;
  if (event.kind === 'RUN_TERMINAL') {
    if (!previous || ['ABORTED', 'EXPIRED', 'SOURCE_UNAVAILABLE'].includes(previous.status)) return state;
    return { ...state, provisional: { ...state.provisional, [run]: { ...previous,
      text: event.state === 'SUCCEEDED' ? previous.text : '',
      status: event.state === 'SUCCEEDED' ? 'WAITING_MESSAGE' : 'ABORTED' } } };
  }
  if (!event.kind.startsWith('STREAM_') || !event.invocationId) return state;
  if (previous && previous.invocationId !== event.invocationId && event.kind !== 'STREAM_STARTED') return state;
  if (previous?.invocationId === event.invocationId && (event.attemptNo ?? 0) < previous.attemptNo) return state;
  const current: ImProvisional = previous?.invocationId === event.invocationId ? { ...previous } : {
    verified: true, invocationId: event.invocationId, attemptNo: event.attemptNo ?? 1, text: '', status: 'STREAMING', expiresAt: event.bodyExpiresAt
  };
  if (['ABORTED', 'EXPIRED', 'SOURCE_UNAVAILABLE'].includes(event.lifecycle ?? '') || event.kind === 'STREAM_ABORTED') {
    current.text = '';
    current.status = event.lifecycle === 'EXPIRED' || event.lifecycle === 'SOURCE_UNAVAILABLE' ? event.lifecycle : 'ABORTED';
  } else if (event.kind === 'STREAM_DELTA' && ['STREAMING', 'WAITING_MESSAGE'].includes(current.status)) {
    current.text += event.text ?? ''; current.verified = true; current.verificationError = undefined;
  } else if (event.kind === 'STREAM_VALIDATED' && current.status === 'STREAMING') current.status = 'WAITING_MESSAGE';
  return { ...state, provisional: Object.fromEntries(Object.entries({ ...state.provisional, [run]: current }).slice(-16)) };
}

/** A probe changes visibility/lifecycle only, never appends its replayed chunk or synthesizes a message. */
export function verifyImProvisional(state: ImTimeline, anchor: ImEvent, verdict: ImVerification, error?: string): ImTimeline {
  const run = anchor.runId; const item = run ? state.provisional[run] : undefined;
  if (!run || !item || item.invocationId !== anchor.invocationId || item.attemptNo !== anchor.attemptNo) return state;
  if (verdict === 'CANONICAL') { const provisional = { ...state.provisional }; delete provisional[run]; return { ...state, provisional }; }
  if (verdict === 'RECHECK' || verdict === 'ERROR') return { ...state, provisional: { ...state.provisional, [run]: { ...item, verified: false, verificationError: error } } };
  if (verdict === 'ACTIVE' || verdict === 'VALIDATED') {
    if (['ABORTED', 'EXPIRED', 'SOURCE_UNAVAILABLE'].includes(item.status)) return state;
    return { ...state, provisional: { ...state.provisional, [run]: { ...item, verified: true, verificationError: undefined, status: verdict === 'VALIDATED' ? 'WAITING_MESSAGE' : item.status } } };
  }
  return { ...state, provisional: { ...state.provisional, [run]: { ...item, text: '', status: verdict, verified: true, verificationError: undefined } } };
}
