import { expect, test } from '@playwright/test';
import { parseExactCommand } from '../mocks/runtime';
import { exactAssertions, at, compareGolden, validateGolden } from '../mocks/goldenComparison';

const counts = { pageCount: 2, candidateCount: 1 };

test('Golden 比较区分技术计数和字段值，限制差异数，检查预期错误', () => {
  const result = compareGolden(
    { pages: 2 },
    { pages: 2 },
    { ...exactAssertions, expectedPageCount: 3, expectedCandidateCount: 2, maximumDifferences: 1 },
    counts
  );
  expect(result.status).toBe('FAIL');
  expect(result.truncated).toBe(true);
  expect(result.differences).toEqual([
    { path: '/@pageCount', reason: 'PAGE_COUNT', expected: 3, actual: 2, expectedKind: 'NUMBER', actualKind: 'NUMBER' }
  ]);
  expect(
    compareGolden({}, {}, { ...exactAssertions, expectedErrorCode: 'PARSE_FAILED' }, counts).differences[0].reason
  ).toBe('EXPECTED_FAILURE_MISSING');
});

test('Golden 校验 JSON 指针、必需、禁止、日期、键唯一和容差目标，忽略值不能绕开断言', () => {
  const rules = {
    ...exactAssertions,
    requiredPaths: ['/a~1b'],
    absentPaths: ['/secret'],
    canonicalDatePaths: ['/date'],
    ignoredPaths: ['/a~1b', '/secret', '/date']
  };
  const expected = { 'a/b': 0, date: '2024-02-29' };
  expect(() => validateGolden({ ...expected, date: '2023-02-29' }, rules)).toThrow(/日期/);
  expect(() => validateGolden({ ...expected, secret: null }, rules)).toThrow(/禁止/);
  expect(() => validateGolden({ date: expected.date }, rules)).toThrow(/必需/);
  expect(() => validateGolden(expected, { ...rules, decimalTolerances: { '/date': '1' } })).toThrow(/容差/);
  expect(() => validateGolden([{ id: 1 }, { id: 1 }], { ...exactAssertions, arrayKeys: { '': '/id' } })).toThrow(
    /唯一/
  );
  const result = compareGolden(expected, { secret: null, date: '2023-02-29' }, rules, counts);
  expect(result.differences.map((d) => d.reason)).toEqual(['REQUIRED', 'MUST_BE_ABSENT', 'CANONICAL_DATE']);
});

test('Golden 数组按指定键配对，容差按预期位置生效，区分缺失键与重复键', () => {
  const rules = { ...exactAssertions, arrayKeys: { '': '/id' }, decimalTolerances: { '/0/pages': '1' } };
  const expected = [
    { id: 'a', pages: 3 },
    { id: 'b', pages: 4 }
  ];
  const actual = [expected[1], { id: 'a', pages: 2 }];
  expect(compareGolden(expected, actual, rules, counts).status).toBe('PASS');
  expect(compareGolden(expected, actual.slice(1), rules, counts).differences[0].reason).toBe('ARRAY_KEY_MISSING');
  expect(compareGolden(expected, [{}], rules, counts).differences[0].reason).toBe('ARRAY_KEY_INVALID');
  expect(compareGolden(expected, [expected[0], expected[0]], rules, counts).errorCode).toBe(
    'DEBUG_DUPLICATE_ARRAY_KEY'
  );
});

test('Golden 按十进制比较容差边界，保留超过浮点精度的容差值', () => {
  const compare = (a: number, b: number, tolerance: string) =>
    compareGolden(a, b, { ...exactAssertions, decimalTolerances: { '': tolerance } }, counts);
  expect(compare(0.4, 0.1, '0.3').status).toBe('PASS');
  expect(compare(0.4, 0.1, '0.29999999999999999999999999').status).toBe('FAIL');
  expect(compare(-0.2, 0.1, '3e-1').status).toBe('PASS');
});

test('Golden 差异保留精确数值，等值的数组编号使用同一键', () => {
  const expected = parseExactCommand('{"id":9007199254740993,"amount":0.400000000000000000001}');
  const actual = parseExactCommand('{"id":9007199254740992,"amount":0.1}');
  const result = compareGolden(
    expected,
    actual,
    { ...exactAssertions, decimalTolerances: { '/amount': '0.3' } },
    counts
  );
  expect(result.differences.map((row) => [row.reason, row.expectedKind, JSON.stringify(row.expected)])).toEqual([
    ['DECIMAL', 'NUMBER', '0.400000000000000000001'],
    ['DECIMAL', 'NUMBER', '9007199254740993']
  ]);
  expect(at(expected, '/id/rawJSON')).toBeUndefined();
  const rules = { ...exactAssertions, arrayKeys: { '': '/id' } };
  expect(() => validateGolden([expected, actual], rules)).not.toThrow();
  expect(() => validateGolden([expected, parseExactCommand('{"id":9007199254740993.00}')], rules)).toThrow('唯一');
});
