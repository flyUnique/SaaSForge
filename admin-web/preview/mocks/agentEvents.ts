import { eventStream, type Emit } from './events';
import { now } from './agentCatalog';
import type { DemoRequest, Fields } from './runtime';

export function agentRunEvents(run: Fields, next: () => string) {
  const items: Fields[] = [];
  const listeners = new Set<Emit>();
  function add(eventType: string, safePayload: Fields = {}) {
    const sequence = String(items.length + 1);
    const row = { eventId: next(), runId: run.runId, sequence, eventType, safePayload, createdAt: now() };
    run.lastEventSequence = sequence;
    items.push(row);
    listeners.forEach((send) => send(sequence, row));
  }
  function page({ params }: DemoRequest) {
    const cursor = Number(params.get('afterSequence') ?? 0),
      limit = Number(params.get('limit') ?? 50);
    const rows = items.slice(cursor, cursor + limit);
    return { items: rows, nextAfterSequence: cursor + rows.length < items.length ? rows.at(-1)?.sequence : null };
  }
  function stream({ signal, headers }: DemoRequest) {
    return eventStream(signal, (send) => {
      for (const event of items.slice(Number(headers.get('Last-Event-ID') ?? 0))) send(String(event.sequence), event);
      listeners.add(send);
      return () => listeners.delete(send);
    });
  }
  return { add, page, stream };
}

export function threadEvents(threadId: string, snapshot: () => Fields) {
  let revision = 1;
  const listeners = new Set<Emit>();
  function head() {
    const cursor = BigInt(threadId).toString(16).padStart(48, '0') + revision.toString(16).padStart(16, '0');
    return { threadId, cursor, assistantSourceUnavailable: false, approvalReadAllowed: true, ...snapshot() };
  }
  function refresh() {
    revision++;
    const latest = head();
    listeners.forEach((send) => send(latest.cursor, latest));
  }
  function stream({ signal, headers }: DemoRequest) {
    return eventStream(
      signal,
      (send) => {
        const current = head();
        if (headers.get('Last-Event-ID') !== current.cursor) send(current.cursor, current);
        listeners.add(send);
        return () => listeners.delete(send);
      },
      'conversation'
    );
  }
  return { head, refresh, stream };
}
