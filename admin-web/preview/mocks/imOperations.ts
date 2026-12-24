import type { ImDelivery, ImDispatch, ImMessage } from '../../../packages/platform-console/src/entities/im/messages';
import type { ImFeedback } from '../../../packages/platform-console/src/entities/im/operations';
import { imPage } from './imChannels';
import { MockFailure, type DemoRequest, type Fields } from './runtime';

function counts(values: string[]) {
  const result = new Map<string, number>();
  for (const value of values) result.set(value, 1 + (result.get(value) ?? 0));
  return [...result].map(([state, total]) => ({ state, count: String(total) }));
}
function latency(total: number, ms: number) {
  const value = total ? String(ms) : null;
  return { observedCount: String(total), averageMillis: value, minimumMillis: value, maximumMillis: value };
}

export function imOperations(next: () => string, dispatches: ImDispatch[], deliveries: ImDelivery[]) {
  const revisions: ImFeedback[] = [];
  const submissions = new Map<unknown, ImFeedback>();
  function feedback(message: ImMessage, { method, body, params }: DemoRequest) {
    const rows = revisions.filter((r) => r.messageId === message.id);
    if (method === 'GET') return imPage(rows, params);
    const last = submissions.get(body.operationKey);
    if (last) return { ...last, replayed: true };
    if (!['BOT', 'HUMAN'].includes(message.role) || message.draft) throw new MockFailure('仅已发布的回答可以反馈');
    const item: ImFeedback = {
      id: next(),
      messageId: message.id,
      revision: String(rows.length + 1),
      submittedBy: '1001',
      createdAt: new Date().toISOString(),
      rating: body.rating as ImFeedback['rating'],
      reason: body.reason as ImFeedback['reason'],
      replayed: false
    };
    submissions.set(body.operationKey, item);
    revisions.push(item);
    return item;
  }

  function overview(conversationId: string, history: Fields[]) {
    const current = new Map(revisions.map((r) => [r.messageId, r.rating]));
    const runs = dispatches.filter((d) => d.agentState);
    const count = (state: string) => runs.filter((d) => d.agentState === state).length;
    const complete = count('SUCCEEDED'),
      failed = count('FAILED'),
      cancelled = count('CANCELLED'),
      expired = count('EXPIRED');
    return {
      conversationId,
      dispatches: counts(dispatches.map((d) => d.state)),
      deliveries: counts(deliveries.map((d) => d.state)),
      runs: {
        total: String(runs.length),
        succeeded: String(complete),
        failed: String(failed),
        cancelled: String(cancelled),
        expired: String(expired),
        unfinished: String(runs.length - complete - failed - cancelled - expired)
      },
      currentFeedback: counts([...current.values()]),
      feedbackRevisionCount: String(revisions.length),
      handoffs: String(history.filter((h) => h.action === 'HUMAN_TRANSFERRED').length),
      dispatchAdmissionFailures: '0',
      deliveryRejections: String(deliveries.filter((d) => d.state === 'REJECTED').length),
      deliveryUnknownAcceptances: String(deliveries.filter((d) => d.unresolvedAcceptance).length),
      failures: String(failed),
      queueLatency: latency(runs.length, 45),
      deliveryLatency: latency(deliveries.filter((d) => d.state === 'ACCEPTED').length, 68),
      ttft: latency(complete, 360)
    };
  }
  function diagnostics(message: ImMessage) {
    const delivery = deliveries.find((d) => d.messageId === message.id);
    const dispatch = dispatches.find((d) => d.messageId === message.id || d.id === delivery?.dispatchId);
    const associated = !!dispatch?.runId && message.role !== 'HUMAN';
    const complete = associated && dispatch.agentState === 'SUCCEEDED';
    const pending = associated && ['RUNNING', 'WAITING_APPROVAL', 'QUEUED'].includes(dispatch.agentState!);
    return {
      messageId: message.id,
      conversationId: message.conversationId,
      role: message.role,
      executionStatus: associated ? 'ASSOCIATED' : dispatch ? 'DISPATCH_ONLY' : 'NOT_APPLICABLE',
      dispatch: dispatch
        ? {
            id: dispatch.id,
            state: dispatch.state,
            attempts: 1,
            failureCode: dispatch.failureCode,
            queuedAt: dispatch.createdAt
          }
        : null,
      run: associated
        ? {
            id: dispatch.runId,
            status: dispatch.agentState,
            traceId: 'im-demo-' + dispatch.runId,
            queuedAt: dispatch.createdAt,
            startedAt: dispatch.createdAt,
            terminalAt: pending ? null : message.createdAt
          }
        : null,
      delivery: delivery
        ? {
            ...delivery,
            createdAt: message.createdAt,
            terminalAt: delivery.state === 'ACCEPTED' ? message.createdAt : null
          }
        : null,
      tools: { items: [], nextCursor: null },
      invocations: {
        total: associated ? 1 : 0,
        pending: pending ? 1 : 0,
        failed: associated && !pending && !complete ? 1 : 0,
        measured: complete ? 1 : 0,
        unknown: 0,
        knownZero: 0
      },
      settledUsage: complete
        ? [
            { unit: 'INPUT_TOKEN', amount: 136, entryCount: '1' },
            { unit: 'OUTPUT_TOKEN', amount: 38, entryCount: '1' }
          ]
        : [],
      reservations: [],
      embedding: {
        associationStatus: associated ? 'NO_EXACT_USAGE_ASSOCIATION' : 'NOT_APPLICABLE',
        measured: null,
        pending: null,
        failed: null,
        unknown: null,
        promptTokens: null
      },
      ttftMillis: complete ? '360' : null,
      monetaryCostStatus: 'NOT_RECORDED'
    };
  }
  return { feedback, overview, diagnostics };
}
