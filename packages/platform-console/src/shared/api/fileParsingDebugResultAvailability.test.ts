import { expect, it } from 'vitest';
import { parseFileParseDebugRunCase } from './fileParsingDebugContract';

const item = { runCaseId: '9007199254740993', revisionId: '51', caseOrder: 0, state: 'ERROR', attempt: 1,
  nextRunAt: null, reusedFromRunCaseId: null, outputBytes: '1282', errorCode: 'DEBUG_FLOW_EXECUTION_FAILED' };

it.each([true, false])('reads explicit result availability %s independently of staged bytes', resultAvailable => {
  expect(parseFileParseDebugRunCase({ ...item, resultAvailable })).toEqual({ ...item, resultAvailable });
});

it.each([undefined, null, 'true', 1])('rejects a missing or malformed availability flag %s', resultAvailable => {
  expect(() => parseFileParseDebugRunCase({ ...item, resultAvailable })).toThrow();
});
