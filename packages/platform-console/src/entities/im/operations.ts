import * as w from '../../shared/api/wire';
import { deliveryState, dispatchState, role, runState } from './messages';
const resourceUnit = w.oneOf(['MODEL_TURN', 'INPUT_TOKEN', 'OUTPUT_TOKEN', 'TOOL_CALL', 'WRITE_ACTION', 'WALL_CLOCK_MILLISECOND', 'OUTPUT_BYTE'] as const);
const reservationStatus = w.oneOf(['RESERVED', 'UNCERTAIN', 'SETTLED', 'RELEASED'] as const);
export const rating = w.oneOf(['POSITIVE', 'NEGATIVE'] as const);
export const feedbackReason = w.oneOf(['ACCURATE', 'HELPFUL', 'INACCURATE', 'UNHELPFUL', 'OTHER'] as const);
export const parseFeedback = w.record({ id: w.id, messageId: w.id, revision: w.long, rating, reason: feedbackReason, submittedBy: w.id, createdAt: w.webTime, replayed: w.boolean });
const latency = w.record({ observedCount: w.long, averageMillis: w.nullable(w.signedLong), minimumMillis: w.nullable(w.signedLong), maximumMillis: w.nullable(w.signedLong) });
const outcomes = w.record({ total: w.long, succeeded: w.long, failed: w.long, cancelled: w.long, expired: w.long, unfinished: w.long });
const overview = w.record({ conversationId: w.id, dispatches: w.list(w.record({ state: dispatchState, count: w.long })), deliveries: w.list(w.record({ state: deliveryState, count: w.long })), runs: outcomes, currentFeedback: w.list(w.record({ state: rating, count: w.long })), feedbackRevisionCount: w.long, handoffs: w.long, dispatchAdmissionFailures: w.long, deliveryRejections: w.long, deliveryUnknownAcceptances: w.long, failures: w.long, queueLatency: latency, deliveryLatency: latency, ttft: latency });
export function parseOperations(value: unknown) {
  const result = overview(value);
  const r = result.runs;
  if (BigInt(r.total) !== BigInt(r.succeeded) + BigInt(r.failed) + BigInt(r.cancelled) + BigInt(r.expired) + BigInt(r.unfinished)) throw new w.WireContractError('Run denominator');
  return result;
}
const tool = w.record({ id: w.id, capabilityCode: w.text, capabilityVersion: w.positiveInteger, status: w.oneOf(['PROPOSED', 'WAITING_APPROVAL', 'APPROVED', 'EXECUTING', 'SUCCEEDED', 'FAILED', 'UNKNOWN', 'REJECTED', 'EXPIRED', 'CANCELLED'] as const), startedAt: w.nullable(w.webTime), finishedAt: w.nullable(w.webTime) });
export const parseDiagnostics = w.record({
  messageId: w.id, conversationId: w.id, role,
  executionStatus: w.oneOf(['DISPATCH_ONLY', 'ASSOCIATED', 'ASSOCIATION_UNAVAILABLE', 'NOT_APPLICABLE'] as const),
  dispatch: w.nullable(w.record({ id: w.id, state: dispatchState, attempts: w.integer, failureCode: w.nullable(w.text), queuedAt: w.webTime })),
  run: w.nullable(w.record({ id: w.id, status: runState, traceId: w.text, queuedAt: w.webTime, startedAt: w.nullable(w.webTime), terminalAt: w.nullable(w.webTime) })),
  delivery: w.nullable(w.record({ id: w.id, state: deliveryState, attempts: w.integer, unresolvedAcceptance: w.boolean, failureCode: w.nullable(w.text), createdAt: w.webTime, terminalAt: w.nullable(w.webTime) })),
  tools: w.record({ items: w.list(tool), nextCursor: w.nullable(w.id) }),
  invocations: w.record({ total: w.integer, pending: w.integer, failed: w.integer, measured: w.integer, unknown: w.integer, knownZero: w.integer }),
  settledUsage: w.list(w.record({ unit: resourceUnit, amount: w.decimal, entryCount: w.long })),
  reservations: w.list(w.record({ status: reservationStatus, unit: resourceUnit, reserved: w.decimal, consumed: w.decimal, entryCount: w.long })),
  embedding: w.record({ associationStatus: w.oneOf(['NO_EXACT_USAGE_ASSOCIATION', 'NOT_APPLICABLE'] as const), measured: w.nullable(w.integer), pending: w.nullable(w.integer), failed: w.nullable(w.integer), unknown: w.nullable(w.integer), promptTokens: w.nullable(w.long) }),
  ttftMillis: w.nullable(w.signedLong), monetaryCostStatus: w.oneOf(['NOT_RECORDED'] as const)
});
export type ImFeedback = ReturnType<typeof parseFeedback>;
export type ImOperations = ReturnType<typeof parseOperations>;
export type ImDiagnostics = ReturnType<typeof parseDiagnostics>;
