import { imAgUiNamespace } from './imAgUi';

export function agUiFact({ text, ...fact }: Record<string, unknown>, threadId = '21') {
  delete fact.cursor;
  const metadata = { [imAgUiNamespace]: fact };
  const messageId = `im-preview:${fact.runId}:${fact.invocationId}:${fact.attemptNo}`;
  if (fact.kind === 'STREAM_DELTA' && typeof text === 'string' && text) {
    return { type: 'TEXT_MESSAGE_CONTENT', messageId, delta: text, metadata };
  }
  if (fact.kind === 'STREAM_STARTED') return { type: 'TEXT_MESSAGE_START', role: 'assistant', messageId, metadata };
  if (fact.kind === 'STREAM_VALIDATED') return { type: 'TEXT_MESSAGE_END', messageId, metadata };
  if (fact.kind === 'RUN_TERMINAL') {
    if (fact.state === 'SUCCEEDED' || fact.state === 'CANCELLED') return {
      type: 'RUN_FINISHED', threadId, runId: fact.runId,
      outcome: { type: fact.state === 'SUCCEEDED' ? 'success' : 'cancelled' }, metadata
    };
    return { type: 'RUN_ERROR', message: String(fact.state), metadata };
  }
  return { type: 'CUSTOM', name: 'saasforge.im.' + String(fact.kind).toLowerCase(), value: {}, metadata };
}

export function agUiFrame(cursor: string, event: unknown) {
  return `id: ${cursor}\r\ndata: ${JSON.stringify(event)}\r\n\r\n`;
}

export const agUiHeartbeat = (cursor: string) => agUiFrame(cursor, { type: 'CUSTOM', name: 'saasforge.im.heartbeat', value: {} });

export function agUiReplay(items: Array<Record<string, unknown>>, nextCursor: string, hasMore = false) {
  return { items: items.map(item => ({ id: item.cursor, event: agUiFact(item) })), nextCursor, hasMore };
}

export function agUiSnapshot(messages: readonly unknown[]) {
  return { type: 'MESSAGES_SNAPSHOT', messages: messages.map(item => {
    const message = item as Record<string, unknown>;
    return {
      id: message.id,
      role: message.role === 'USER' ? 'user' : 'assistant',
      content: '',
      metadata: { [imAgUiNamespace]: message }
    };
  }) };
}

export function agUiAccepted(body: BodyInit | null | undefined, receipt: unknown) {
  const input = JSON.parse(String(body));
  return new Response(`data: ${JSON.stringify({
    type: 'RUN_STARTED', threadId: input.threadId, runId: input.runId,
    metadata: { [imAgUiNamespace]: { accepted: receipt } }
  })}\n\n`, { headers: { 'Content-Type': 'text/event-stream' } });
}
