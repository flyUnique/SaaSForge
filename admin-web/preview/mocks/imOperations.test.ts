import { expect, it } from 'vitest';
import type { ImMessage, ImDispatch, ImDelivery } from '../../../packages/platform-console/src/entities/im/messages';
import { parseDiagnostics } from '../../../packages/platform-console/src/entities/im/operations';
import { imOperations } from './imOperations';

const createdAt = '2026-12-30T01:20:00Z';
const dispatch: ImDispatch = {
  id: '8',
  messageId: '11',
  requestedBy: '1001',
  state: 'COMPLETE',
  threadId: '5',
  runId: '17',
  cancelRequested: false,
  failureCode: null,
  createdAt,
  agentState: 'SUCCEEDED'
};
const answer: ImMessage = {
  id: '12',
  conversationId: '5',
  sequenceNo: '2',
  role: 'BOT',
  senderId: null,
  recipientId: '1001',
  visibility: 'RECIPIENT',
  draft: false,
  replyToId: dispatch.messageId,
  runId: dispatch.runId,
  content: { parts: [] },
  createdAt,
  contentStatus: 'AVAILABLE'
};
function history(deliveries: ImDelivery[] = []) {
  const ops = imOperations(
    () => {
      throw new Error('Diagnostic reads must not consume message IDs');
    },
    [dispatch],
    deliveries,
    []
  );
  ops.recordReview(answer);
  return (params = '', message = answer) => parseDiagnostics(ops.diagnostics(message, new URLSearchParams(params)));
}

it('uses the same ordered calls for both messages of a run and resumes strictly past a 64-bit cursor', () => {
  const read = history();
  const first = read().tools;
  expect(first.items).toHaveLength(20);
  expect(first.nextCursor).toBe('9007199254741011');
  const source: ImMessage = { ...answer, id: '11', role: 'USER', runId: null };
  expect(read('', source).tools).toEqual(first);
  const after = 'afterTool=' + first.nextCursor;
  const last = read(after + '&limit=2', source).tools;
  expect(last.items.map((tool) => tool.id)).toEqual(['9007199254741012', '9007199254741013']);
  expect(last.nextCursor).toBeNull();
  expect(read(after + '&limit=1').tools.nextCursor).toBe('9007199254741012');
  expect(read('afterTool=9223372036854775807').tools).toEqual({ items: [], nextCursor: null });
  expect(read('limit=100').tools.items).toEqual([...first.items, ...last.items]);
  expect(read().tools).toEqual(first);
});
it('never infers a run from a shared delivery and distinguishes a missing run from an unstarted dispatch', () => {
  const human: ImMessage = { ...answer, id: '13', role: 'HUMAN', runId: null };
  const read = history([
    {
      id: '9',
      messageId: human.id,
      dispatchId: dispatch.id,
      state: 'ACCEPTED',
      attempts: 1,
      unresolvedAcceptance: false,
      failureCode: null,
      nextAttemptAt: null,
      receipt: null
    }
  ]);
  expect(read('', human)).toMatchObject({
    executionStatus: 'NOT_APPLICABLE',
    dispatch: null,
    run: null,
    delivery: { id: '9' },
    tools: { items: [] }
  });
  expect(read('', { ...answer, runId: '18' })).toMatchObject({
    executionStatus: 'ASSOCIATION_UNAVAILABLE',
    run: null,
    tools: { items: [] }
  });
  expect(read('', { ...answer, runId: null })).toMatchObject({
    executionStatus: 'DISPATCH_ONLY',
    run: null,
    tools: { items: [] }
  });
});
it('rejects malformed tool cursors and limits before returning a partial snapshot', () => {
  const read = history();
  for (const cursor of ['-1', 'abc', '0xff', '1.25', '9223372036854775808', '00000000000000000000'])
    expect(() => read('afterTool=' + cursor)).toThrow('游标');
  for (const limit of ['-1', '0', '101', '5.5', 'NaN', '2e1']) expect(() => read('limit=' + limit)).toThrow('每页');
});
