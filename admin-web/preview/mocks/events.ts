import type { Fields } from './runtime';

export type Emit = (id: string, event: Fields) => void;
// The real console's SSE reader owns cancellation, reconnection and Last-Event-ID handling.
export function eventStream(
  signal: AbortSignal,
  open: (send: Emit, finish: () => void) => () => void,
  eventName = 'message'
) {
  const encoder = new TextEncoder();
  const prefix = eventName === 'message' ? '' : 'event: ' + eventName + '\n';
  let cleanup: () => void;
  let release: () => void;
  const stream = new ReadableStream<Uint8Array>({
    start(controller) {
      let ended = false;
      function finish() {
        if (ended) return;
        ended = true;
        signal.removeEventListener('abort', finish);
        controller.close();
        cleanup?.();
      }
      release = () => {
        ended = true;
        signal.removeEventListener('abort', finish);
        cleanup?.();
      };
      signal.addEventListener('abort', finish, { once: true });
      cleanup = open((id, data) => {
        if (!ended)
          controller.enqueue(encoder.encode(prefix + 'id: ' + id + '\ndata: ' + JSON.stringify(data) + '\n\n'));
      }, finish);
    },
    cancel() {
      release();
    }
  });
  return new Response(stream, { headers: { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-store' } });
}

export function oneEvent(data: Fields) {
  return new Response('id: 1\ndata: ' + JSON.stringify(data) + '\n\n', {
    headers: { 'Content-Type': 'text/event-stream' }
  });
}
