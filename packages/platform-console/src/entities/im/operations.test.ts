import { expect, it } from 'vitest';
import negativeOperations from './negative-operations-fixture.json';
import { parseOperations, parseDiagnostics } from './operations';
import { fixtures } from './fixtures.test-support';

it.each(['-9223372036854775808', '-1', '0', '9223372036854775807', null])('accepts exact signed Long duration %s without changing counts or IDs', value => {
  const result = parseOperations({ ...negativeOperations, queueLatency: { ...negativeOperations.queueLatency, averageMillis: value, minimumMillis: value, maximumMillis: value } });
  expect(result.queueLatency.minimumMillis).toBe(value);
  expect(parseDiagnostics({ ...fixtures.diagnostics, ttftMillis: value }).ttftMillis).toBe(value);
});
it.each(['-9223372036854775809', '9223372036854775808', '-0', '+1', '01', '-01', '-1.1', -1, undefined])('rejects malformed/out-of-range duration %s', value => {
  expect(() => parseOperations({ ...negativeOperations, queueLatency: { ...negativeOperations.queueLatency, minimumMillis: value } })).toThrow();
});
it('keeps all identity and count validators nonnegative', () => {
  expect(() => parseOperations({ ...negativeOperations, conversationId: '-1' })).toThrow();
  expect(() => parseOperations({ ...negativeOperations, handoffs: '-1' })).toThrow();
  expect(() => parseOperations({ ...negativeOperations, queueLatency: { ...negativeOperations.queueLatency, observedCount: '-1' } })).toThrow();
});
