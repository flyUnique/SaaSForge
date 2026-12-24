import { eventStream } from './events';
import type { DemoRequest, Fields } from './runtime';

export function conversationEvents() {
  const log: { id: string; event: Fields }[] = [];
  const listeners = new Set<(id: string, event: Fields) => void>();
  function emit(kind: string, data: Fields) {
    const id = String(log.length + 1);
    const event = {
      type: 'CUSTOM',
      name: 'saasforge.im.event',
      value: {},
      metadata: {
        'saasforge.im': {
          kind,
          referenceId: null,
          runId: null,
          state: null,
          invocationId: null,
          attemptNo: null,
          sequence: null,
          lifecycle: null,
          occurredAt: new Date().toISOString(),
          bodyExpiresAt: null,
          ttftMillis: null,
          authority: null,
          ...data
        }
      }
    };
    log.push({ id, event });
    listeners.forEach((send) => send(id, event));
  }
  function stream({ headers, signal }: DemoRequest) {
    return eventStream(signal, (send) => {
      for (const { id, event } of log.slice(Number(headers.get('Last-Event-ID') || 0))) send(id, event);
      const ping = () => send(String(log.length), { type: 'CUSTOM', name: 'saasforge.im.heartbeat', value: {} });
      ping();
      listeners.add(send);
      const timer = window.setInterval(ping, 12000);
      return () => {
        window.clearInterval(timer);
        listeners.delete(send);
      };
    });
  }
  function page(params: URLSearchParams) {
    const after = Number(params.get('after') || 0),
      limit = Number(params.get('limit') || 20);
    const items = log.slice(after, after + limit);
    return { items, nextCursor: String(after + items.length), hasMore: after + items.length < log.length };
  }
  function facts(params: URLSearchParams) {
    const result = page(params);
    return {
      ...result,
      items: result.items.map(({ id, event }) => ({
        cursor: id,
        text: null,
        ...(event.metadata as Record<string, Fields>)['saasforge.im']
      }))
    };
  }
  return { emit, stream, page, facts };
}
