import * as w from '../../shared/api/wire';
export const eventKind = w.oneOf(['MESSAGE', 'QUEUE', 'MODE', 'DELIVERY', 'ACTION', 'RUN_TERMINAL', 'STREAM_STARTED', 'STREAM_DELTA', 'STREAM_VALIDATED', 'STREAM_ABORTED'] as const);
const event = w.record({ authority: w.nullable(w.text), cursor: w.id, kind: eventKind, referenceId: w.nullable(w.id), runId: w.nullable(w.id), state: w.nullable(w.text), invocationId: w.nullable(w.id), attemptNo: w.nullable(w.positiveInteger), sequence: w.nullable(w.long), text: w.nullable(w.string), lifecycle: w.nullable(w.oneOf(['ACTIVE', 'VALIDATED', 'ABORTED', 'CANONICAL', 'EXPIRED', 'SOURCE_UNAVAILABLE'] as const)), occurredAt: w.webTime, bodyExpiresAt: w.nullable(w.webTime), ttftMillis: w.nullable(w.long) });
export function parseEvent(value: unknown) {
  const result = event(w.object(value));
  if (result.text !== null && (result.kind !== 'STREAM_DELTA' || !['ACTIVE', 'VALIDATED'].includes(result.lifecycle ?? ''))) {
    throw new w.WireContractError('stream text lifecycle');
  }
  return result;
}
const eventPage = w.record({ items: w.list(parseEvent), nextCursor: w.long, hasMore: w.boolean });
export function parseEventPage(value: unknown) {
  const page = eventPage(value);
  let previous = BigInt('0');
  for (const item of page.items) {
    const cursor = BigInt(item.cursor);
    if (cursor <= previous || cursor > BigInt(page.nextCursor)) throw new w.WireContractError('event page cursor');
    previous = cursor;
  }
  return page;
}
export type ImEvent = ReturnType<typeof parseEvent>;
export type ImEventPage = ReturnType<typeof parseEventPage>;
