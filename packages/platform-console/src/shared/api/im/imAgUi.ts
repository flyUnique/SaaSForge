import { EventType, PROTOCOL_VERSION, type RunAgentInput } from '@ag-ui/core';
import { EventSchema, MessagesSnapshotEventSchema } from '@ag-ui/core/schemas';
import { parseEvent, parseEventPage } from '../../../entities/im/events';
import { parseAcceptance, parseHumanAcceptance, parseMessage } from '../../../entities/im/messages';
import type { ImContent } from '../../../entities/im/messages';
import type { ImCursorQuery, ImHumanReply, ImMessageQuery, ImSend } from '../../../entities/im/requests';
import { getAuthSessionVersion } from '../authSessionStorage';
import { ApiError, requestEventStream, requestJson, StaleAuthSessionError, type ServerSentEvent } from '../httpClient';
import * as w from '../wire';

export const imAgUiNamespace = 'saasforge.im';
export const imAgUiPath = (id: string) => `/im/conversations/${encodeURIComponent(w.id(id))}/ag-ui`;

function query({ before, after, limit }: ImMessageQuery) {
  const params = new URLSearchParams();
  if (before !== undefined) params.set('before', w.long(before));
  if (after !== undefined) params.set('after', w.long(after));
  if (limit !== undefined) {
    if (w.positiveInteger(limit) > 100) throw new w.WireContractError('AG-UI page limit');
    params.set('limit', String(limit));
  }
  const encoded = params.toString();
  return encoded ? '?' + encoded : '';
}

function snapshot(value: unknown, id: string) {
  return MessagesSnapshotEventSchema.parse(value).messages.map(entry => {
    const message = parseMessage(entry.metadata?.[imAgUiNamespace]);
    if (message.id !== entry.id || message.conversationId !== id ||
      entry.role !== (message.role === 'USER' ? 'user' : 'assistant')) {
      throw new w.WireContractError('AG-UI message identity');
    }
    return message;
  });
}

export function decodeImAgUiEvent(value: unknown, cursor: string) {
  const event = EventSchema.parse(value);
  if (event.type === EventType.CUSTOM && event.name === 'saasforge.im.heartbeat') {
    return { kind: 'heartbeat' as const, cursor: w.long(cursor) };
  }
  const fields = w.object(event.metadata?.[imAgUiNamespace]);
  const delta = event.type === EventType.TEXT_MESSAGE_CONTENT ? event.delta : null;
  const fact = parseEvent({ ...fields, cursor, text: delta });
  if (event.type === EventType.TEXT_MESSAGE_START || event.type === EventType.TEXT_MESSAGE_CONTENT ||
      event.type === EventType.TEXT_MESSAGE_END) {
    const kind = event.type === EventType.TEXT_MESSAGE_START ? 'STREAM_STARTED'
      : event.type === EventType.TEXT_MESSAGE_CONTENT ? 'STREAM_DELTA' : 'STREAM_VALIDATED';
    const expectedId = `im-preview:${fact.runId}:${fact.invocationId}:${fact.attemptNo}`;
    if (fact.kind !== kind || event.messageId !== expectedId) throw new w.WireContractError('AG-UI text identity');
  }
  return { kind: 'event' as const, cursor: fact.cursor, event: fact };
}

export function parseImAgUiStreamFrame(frame: ServerSentEvent) {
  try {
    if (frame.event !== 'message') throw new w.WireContractError('AG-UI SSE frame');
    return decodeImAgUiEvent(JSON.parse(frame.data), frame.id);
  } catch (error) {
    throw new ApiError('server', error instanceof Error ? error.message : 'Invalid AG-UI event', undefined, 'IM_STREAM_INVALID_EVENT');
  }
}

function replay(value: unknown) {
  const page = w.record({ items: w.list(w.object), nextCursor: w.long, hasMore: w.boolean })(value);
  const items = page.items.map(item => {
    const frame = decodeImAgUiEvent(item.event, w.id(item.id));
    if (frame.kind === 'heartbeat') throw new w.WireContractError('AG-UI replay contains heartbeat');
    return frame.event;
  });
  return parseEventPage({ ...page, items });
}

export const imAgUi = {
  messages: (id: string, q: ImMessageQuery, signal?: AbortSignal) =>
    requestJson<unknown>(imAgUiPath(id) + '/messages' + query(q), { cache: 'no-store', signal }).then(value => snapshot(value, id)),
  message: (id: string, messageId: string, signal?: AbortSignal) =>
    requestJson<unknown>(imAgUiPath(id) + '/messages/' + encodeURIComponent(w.id(messageId)), { cache: 'no-store', signal }).then(value => {
      const messages = snapshot(value, id);
      if (messages.length !== 1 || messages[0].id !== messageId) throw new w.WireContractError('AG-UI message lookup');
      return messages[0];
    }),
  events: (id: string, q: ImCursorQuery, signal?: AbortSignal) =>
    requestJson<unknown>(imAgUiPath(id) + '/events' + query(q), { cache: 'no-store', signal }).then(replay)
};

function runInput(id: string, messageKey: string, content: ImContent, options: Record<string, unknown>): RunAgentInput {
  const attachments = content.parts.filter(part => part.kind === 'ATTACHMENT');
  const parts = content.parts.flatMap(part => part.kind === 'TEXT' && part.text !== null
    ? [{ type: 'text' as const, text: part.text }] : []);
  if (parts.length + attachments.length !== content.parts.length) throw new w.WireContractError('AG-UI user content');
  return {
    threadId: w.id(id), runId: messageKey, protocolVersion: PROTOCOL_VERSION, tools: [], context: [],
    messages: [{ id: messageKey, role: 'user', content: parts.length ? parts : '' }],
    forwardedProps: { saasforge: { ...options, ...(attachments.length ? { attachments } : {}) } }
  };
}

function prepareRun<T>(suffix: string, input: RunAgentInput, parse: w.Parser<T>) {
  const session = getAuthSessionVersion();
  const postBody = JSON.stringify(input);
  return {
    body: postBody,
    async execute(signal?: AbortSignal): Promise<T> {
      if (session !== getAuthSessionVersion()) throw new StaleAuthSessionError();
      const accepted: { result?: T } = {};
      const connection = new AbortController();
      const stop = () => connection.abort();
      signal?.addEventListener('abort', stop, { once: true });
      if (signal?.aborted) stop();
      const timeout = setTimeout(stop, 30_000);
      try {
        await requestEventStream(imAgUiPath(input.threadId) + suffix, frame => {
          const event = EventSchema.parse(JSON.parse(frame.data));
          if (frame.event !== 'message' || event.type !== EventType.RUN_STARTED ||
              event.threadId !== input.threadId || event.runId !== input.runId) {
            throw new ApiError('server', 'AG-UI 未确认本次请求', undefined, 'IM_RUN_ADMISSION_INVALID');
          }
          accepted.result = parse(w.object(event.metadata?.[imAgUiNamespace]).accepted);
          // The separately authorized thread subscription owns ongoing runs and reconnects.
          return false;
        }, { postBody, signal: connection.signal });
        if (accepted.result === undefined) throw new ApiError('network', 'AG-UI 发送受理结果未知', undefined, 'IM_RUN_ADMISSION_UNKNOWN');
        return accepted.result;
      } catch (error) {
        if (connection.signal.aborted && !signal?.aborted && session === getAuthSessionVersion()) {
          throw new ApiError('network', 'AG-UI 发送受理超时', undefined, 'IM_RUN_ADMISSION_UNKNOWN');
        }
        throw error;
      } finally {
        clearTimeout(timeout);
        signal?.removeEventListener('abort', stop);
      }
    }
  };
}

export function prepareImAgUiSend(id: string, request: ImSend) {
  return prepareRun('/runs?follow=false', runInput(id, request.messageKey, request.content, {
    visibility: request.visibility, replyToId: request.replyToId
  }), parseAcceptance);
}

export function prepareImAgUiHumanReply(id: string, request: ImHumanReply) {
  const run = prepareRun('/human-replies', runInput(id, request.messageKey, request.content, {
    recipientDispatchId: request.recipientDispatchId
  }), parseHumanAcceptance);
  return { body: JSON.stringify(request), execute: run.execute };
}
