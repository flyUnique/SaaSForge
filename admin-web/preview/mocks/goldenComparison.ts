import type { FileParseGoldenAssertions } from '../../../packages/platform-console/src/entities/file-parsing/debugTypes';
import Decimal from 'decimal.js';
import { isRawNumber, MockFailure, type Fields } from './runtime';

// Match FileParseGoldenAssertions.exact() when comparing two captured results.
export const exactAssertions: FileParseGoldenAssertions = {
  ignoredPaths: [],
  decimalTolerances: {},
  arrayKeys: {},
  requiredPaths: [],
  absentPaths: [],
  canonicalDatePaths: [],
  expectedErrorCode: null,
  maximumDifferences: 100,
  expectedPageCount: null,
  expectedCandidateCount: null
};

export function numberText(value: unknown) {
  return isRawNumber(value) ? value.rawJSON : String(value);
}

function exceedsTolerance(left: unknown, right: unknown, limit: string) {
  const tolerance = new Decimal(numberText(limit));
  if (tolerance.isZero()) return !new Decimal(numberText(left)).eq(numberText(right));
  // Round the magnitude away from zero at least as precisely as the limit.
  // A small excess over an exact threshold must not round back to equality.
  const Exact = Decimal.clone({ precision: Math.max(20, tolerance.sd()), rounding: Decimal.ROUND_UP });
  return new Exact(numberText(left)).minus(numberText(right)).abs().gt(tolerance);
}

function kind(value: unknown) {
  if (isRawNumber(value)) return 'NUMBER';
  if (value === undefined) return 'MISSING';
  if (value === null) return 'NULL';
  return Array.isArray(value)
    ? 'ARRAY'
    : typeof value === 'object'
      ? 'OBJECT'
      : typeof value === 'string'
        ? 'STRING'
        : typeof value === 'number'
          ? 'NUMBER'
          : 'BOOLEAN';
}
function snapshot(value: unknown) {
  if (value == null || (typeof value === 'object' && !isRawNumber(value))) return null;
  return JSON.stringify(value).length > 4096 ? null : value;
}

export function at(value: unknown, pointer: string): unknown {
  for (const part of pointer.split('/').slice(1)) {
    const key = part.replace(/~1/g, '/').replace(/~0/g, '~');
    if (!value || typeof value !== 'object' || isRawNumber(value) || !Object.prototype.hasOwnProperty.call(value, key))
      return;
    if (Array.isArray(value) && !/^(0|[1-9]\d*)$/.test(key)) return;
    value = (value as Fields)[key];
  }
  return value;
}

function date(value: unknown) {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(value)) return false;
  const parsed = new Date(value);
  return Number.isFinite(parsed.getTime()) && parsed.toISOString().slice(0, 10) === value;
}

function index(values: unknown[], key: string) {
  const entries = new Map<string, number>();
  let invalid = false;
  for (const [position, row] of values.entries()) {
    const value = at(row, key);
    if (value == null || (typeof value === 'object' && !isRawNumber(value))) {
      invalid = true;
      continue;
    }
    const identity = kind(value) === 'NUMBER' ? new Decimal(numberText(value)).toString() : JSON.stringify(value);
    if (entries.has(identity)) return { entries, invalid, duplicate: true };
    entries.set(identity, position);
  }
  return { entries, invalid, duplicate: false };
}

export function validateGolden(expected: unknown, rules: FileParseGoldenAssertions) {
  for (const path of rules.requiredPaths)
    if (at(expected, path) == null) throw new MockFailure('期望结果缺少必需字段 ' + path);
  for (const path of rules.absentPaths)
    if (at(expected, path) !== undefined) throw new MockFailure('期望结果包含禁止字段 ' + path);
  for (const path of rules.canonicalDatePaths)
    if (!date(at(expected, path))) throw new MockFailure('日期必须是有效的 YYYY-MM-DD 格式 ' + path);
  for (const path of Object.keys(rules.decimalTolerances))
    if (kind(at(expected, path)) !== 'NUMBER') throw new MockFailure('数值容差必须指向期望结果中的数字 ' + path);
  for (const [path, key] of Object.entries(rules.arrayKeys)) {
    const list = at(expected, path);
    if (!Array.isArray(list)) throw new MockFailure('配对路径必须指向数组 ' + path);
    const { duplicate, invalid } = index(list, key);
    if (invalid || duplicate) throw new MockFailure('数组配对键必须存在、非空且唯一 ' + path);
  }
}

// The mock executor supplies the counts independently of any JSON field called "pages".
export function compareGolden(
  expected: unknown,
  actual: unknown,
  rules: FileParseGoldenAssertions,
  counts: { pageCount: number; candidateCount: number }
) {
  const differences: Fields[] = [];
  let truncated = false;
  const { maximumDifferences, ignoredPaths, arrayKeys, decimalTolerances, expectedCandidateCount, expectedPageCount } =
    rules;
  function add(path: string, reason: string, left: unknown, right: unknown) {
    if (differences.length >= maximumDifferences) {
      truncated = true;
      return;
    }
    differences.push({
      path,
      reason,
      expectedKind: kind(left),
      actualKind: kind(right),
      expected: snapshot(left),
      actual: snapshot(right)
    });
  }
  function visit(path: string, left: unknown, right: unknown) {
    if (truncated || ignoredPaths.includes(path) || left === right) return;
    if (kind(left) === 'NUMBER' && kind(right) === 'NUMBER') {
      if (exceedsTolerance(left, right, decimalTolerances[path] ?? '0')) add(path, 'DECIMAL', left, right);
    } else if (Array.isArray(left) && Array.isArray(right)) {
      const key = arrayKeys[path];
      if (key === undefined) {
        for (let i = 0; i < Math.max(left.length, right.length) && !truncated; i++)
          visit(path + '/' + i, left[i], right[i]);
        return;
      }
      const indexed = index(right, key);
      if (indexed.invalid) return add(path, 'ARRAY_KEY_INVALID', left, right);
      const a = index(left, key).entries,
        b = indexed.entries;
      for (const id of [...new Set([...a.keys(), ...b.keys()])].sort()) {
        const i = a.get(id),
          j = b.get(id);
        if (i === undefined || j === undefined)
          add(path, 'ARRAY_KEY_MISSING', i === undefined ? undefined : left[i], j === undefined ? undefined : right[j]);
        else visit(path + '/' + i, left[i], right[j]);
      }
    } else if (kind(left) === 'OBJECT' && kind(right) === 'OBJECT') {
      const keys = new Set([...Object.keys(left as Fields), ...Object.keys(right as Fields)]);
      for (const key of [...keys].sort()) {
        const pointer = '/' + key.replace(/~/g, '~0').replace(/\//g, '~1');
        visit(path + pointer, at(left, pointer), at(right, pointer));
      }
    } else add(path, 'VALUE', left, right);
  }
  if (rules.expectedErrorCode) add('', 'EXPECTED_FAILURE_MISSING', expected, actual);
  else {
    if (expectedPageCount !== null && expectedPageCount !== counts.pageCount)
      add('/@pageCount', 'PAGE_COUNT', expectedPageCount, counts.pageCount);
    if (expectedCandidateCount !== null && expectedCandidateCount !== counts.candidateCount)
      add('/@candidateCount', 'CANDIDATE_COUNT', expectedCandidateCount, counts.candidateCount);
    for (const [path, key] of Object.entries(arrayKeys)) {
      const rows = at(actual, path);
      if (Array.isArray(rows) && index(rows, key).duplicate)
        return { status: 'ERROR', differences: [], truncated: false, errorCode: 'DEBUG_DUPLICATE_ARRAY_KEY' };
    }
    visit('', expected, actual);
    for (const path of rules.requiredPaths)
      if (at(actual, path) == null) add(path, 'REQUIRED', at(expected, path), at(actual, path));
    for (const path of rules.absentPaths)
      if (at(actual, path) !== undefined) add(path, 'MUST_BE_ABSENT', at(expected, path), at(actual, path));
    for (const path of rules.canonicalDatePaths)
      if (!date(at(actual, path))) add(path, 'CANONICAL_DATE', at(expected, path), at(actual, path));
  }
  return { status: differences.length ? 'FAIL' : 'PASS', differences, truncated, errorCode: null };
}
