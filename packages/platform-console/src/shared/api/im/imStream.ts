import type { ImEvent } from '../../../entities/im/events';
import { getAuthSessionVersion } from '../authSessionStorage';
import { ApiError, requestEventStream, StaleAuthSessionError } from '../httpClient';
import * as w from '../wire';
import { imAgUiPath, parseImAgUiStreamFrame } from './imAgUi';

export type ImStreamConsumer = {
  signal: AbortSignal;
  isCurrent: () => boolean;
  onEvent: (event: ImEvent) => void;
  onHeartbeat?: (cursor: string) => void;
};
/** One conversation + auth generation. The page aborts on selection/unmount and reconnects explicitly.
 * Callback application must be synchronous; cursor advances only after it succeeds. */
export function createImStreamSession(conversationId: string, after = '0') {
  const path = imAgUiPath(conversationId) + '/stream';
  let cursor = w.long(after);
  let connected = false;
  const version = getAuthSessionVersion();
  return {
    cursor: () => cursor,
    async connect(consumer: ImStreamConsumer): Promise<void> {
      const current = () => {
        if (version !== getAuthSessionVersion()) throw new StaleAuthSessionError();
        if (consumer.signal.aborted || !consumer.isCurrent()) throw new DOMException('Conversation selection ended', 'AbortError');
      };
      current();
      if (connected) throw new Error('IM stream already connected');
      connected = true;
      const connection = new AbortController();
      const stop = () => connection.abort();
      consumer.signal.addEventListener('abort', stop, { once: true });
      let timedOut = false;
      let heartbeatTimer: ReturnType<typeof setTimeout>;
      const armHeartbeat = () => {
        clearTimeout(heartbeatTimer);
        // The server sends a heartbeat every 10 seconds. A half-open proxy stream
        // can otherwise wait forever without reaching the reconnect loop.
        heartbeatTimer = setTimeout(() => { timedOut = true; connection.abort(); }, 30_000);
      };
      armHeartbeat();
      try {
        await requestEventStream(path, (frame) => {
          current();
          const parsed = parseImAgUiStreamFrame(frame);
          armHeartbeat();
          if (BigInt(parsed.cursor) < BigInt(cursor) || (parsed.kind === 'event' && parsed.cursor === cursor)) return;
          const applied: unknown = parsed.kind === 'event' ? consumer.onEvent(parsed.event) : consumer.onHeartbeat?.(parsed.cursor);
          if (applied && typeof (applied as { then?: unknown }).then === 'function') throw new Error('IM event application must be synchronous');
          current();
          cursor = parsed.cursor;
        }, { signal: connection.signal, lastEventId: cursor });
      } catch (error) {
        current();
        if (timedOut) throw new ApiError('network', '实时连接心跳超时', undefined, 'IM_STREAM_HEARTBEAT_TIMEOUT');
        throw error;
      } finally {
        clearTimeout(heartbeatTimer!);
        consumer.signal.removeEventListener('abort', stop);
        connected = false;
      }
    }
  };
}
