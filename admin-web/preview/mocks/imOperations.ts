import type { ImDelivery, ImDispatch, ImMessage } from '../../../packages/platform-console/src/entities/im/messages';
import type { ImDiagnostics, ImFeedback } from '../../../packages/platform-console/src/entities/im/operations';
import { imPage } from './imChannels';
import { MockFailure, rowsAfterId, type DemoRequest, type Fields } from './runtime';
import type { pendingApproval } from './agentApproval';

type Tool = ImDiagnostics['tools']['items'][number];
type Approval = ReturnType<typeof pendingApproval>;

function toolPage(tools: Tool[], params: URLSearchParams) {
  const cursor = params.get('afterTool') || '0';
  const size = params.get('limit') || '20';
  const limit = Number(size);
  if (!/^\d{1,19}$/.test(cursor) || BigInt(cursor) > 9223372036854775807n) throw new MockFailure('工具调用游标无效');
  if (!/^\d+$/.test(size) || limit < 1 || limit > 100) throw new MockFailure('每页工具调用数应为 1 至 100');
  const rows = rowsAfterId(tools, 'id', cursor);
  return { items: rows.slice(0, limit), nextCursor: rows.length > limit ? rows[limit - 1].id : null };
}

// The demo executes the registered task immediately after a positive decision.
const approvalToolStates: Record<string, Tool['status'] | undefined> = {
  PENDING: 'WAITING_APPROVAL',
  APPROVED: 'SUCCEEDED',
  REJECTED: 'REJECTED',
  CANCELLED: 'CANCELLED',
  EXPIRED: 'EXPIRED'
};
function approvalTool(value: Approval): Tool {
  const {
    detail: { approval },
    capabilityCode,
    capabilityVersion
  } = value.preview();
  const status = approvalToolStates[approval.status] ?? 'UNKNOWN';
  return {
    id: approval.toolCallId,
    capabilityCode,
    capabilityVersion,
    status,
    startedAt: status === 'SUCCEEDED' ? approval.terminalAt : null,
    finishedAt: approval.terminalAt
  };
}

function counts(values: string[]) {
  const result = new Map<string, number>();
  for (const value of values) result.set(value, 1 + (result.get(value) ?? 0));
  return [...result].map(([state, total]) => ({ state, count: String(total) }));
}
function latency(total: number, ms: number) {
  const value = total ? String(ms) : null;
  return { observedCount: String(total), averageMillis: value, minimumMillis: value, maximumMillis: value };
}

export function imOperations(
  next: () => string,
  dispatches: ImDispatch[],
  deliveries: ImDelivery[],
  cards: readonly { approval: Approval }[]
) {
  // Agent tool calls have their own ID space. Keep the conversation and delivery references stable.
  let toolSequence = BigInt(Number.MAX_SAFE_INTEGER);
  const reviewTools = new Map<string, Tool[]>();
  function recordReview(answer: ImMessage) {
    if (!answer.runId) return;
    reviewTools.set(
      answer.runId,
      Array.from({ length: 22 }, () => ({
        id: String(++toolSequence),
        capabilityCode: 'document.lookup',
        capabilityVersion: 1,
        status: 'SUCCEEDED',
        startedAt: answer.createdAt,
        finishedAt: answer.createdAt
      }))
    );
  }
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
  function diagnostics(message: ImMessage, params: URLSearchParams) {
    const delivery = deliveries.find((d) => d.messageId === message.id);
    // An approval card has a run but no delivery. Human replies may use a delivery without owning its run.
    const dispatch = dispatches.find((d) =>
      message.runId ? d.runId === message.runId : message.role === 'USER' && d.messageId === message.id
    );
    const runId = dispatch?.runId ?? message.runId;
    const associated = !!dispatch?.runId && !!dispatch.agentState;
    const tools = runId
      ? (reviewTools.get(runId) ??
        cards.filter((c) => c.approval.detail.approval.runId === runId).map((c) => approvalTool(c.approval)))
      : [];
    const complete = associated && dispatch.agentState === 'SUCCEEDED';
    const pending =
      associated && ['RUNNING', 'WAITING_APPROVAL', 'QUEUED', 'CANCEL_REQUESTED'].includes(dispatch.agentState!);
    return {
      messageId: message.id,
      conversationId: message.conversationId,
      role: message.role,
      executionStatus: associated
        ? 'ASSOCIATED'
        : runId
          ? 'ASSOCIATION_UNAVAILABLE'
          : message.role === 'HUMAN' || message.role === 'SYSTEM'
            ? 'NOT_APPLICABLE'
            : 'DISPATCH_ONLY',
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
      tools: toolPage(tools, params),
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
  return { feedback, overview, diagnostics, recordReview };
}
