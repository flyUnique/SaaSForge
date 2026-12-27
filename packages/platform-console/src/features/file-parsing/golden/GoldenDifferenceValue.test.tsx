import { cleanup, fireEvent, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { parseFileParseDebugDiff } from '../../../shared/api/fileParsingDebugContract';
import { parseJsonSource } from '../../../shared/utils/jsonSource';
import { GoldenComparisonPanel } from './GoldenResultPanels';
import { GoldenRunCaseResult } from './GoldenRunCaseResult';

const diff = (difference: string, versioned = true) => `{${versioned ? '"schemaVersion":"file-parse-debug-diff/v2",' : ''}"candidateGolden":{"status":"FAIL","truncated":false,"errorCode":null,"differences":[{"path":"/pages","reason":"VALUE",${difference}}]}}`;
const typed = (kind: string, snapshot: string) => `"expectedKind":"${kind}","actualKind":"NULL","expected":${snapshot},"actual":null`;
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

it('distinguishes an absent field from a JSON null in the comparison table', () => {
  renderWithDesign(<GoldenComparisonPanel value={parseFileParseDebugDiff(parseJsonSource(diff(typed('MISSING', 'null'))))} />);
  expect(screen.getByText('字段不存在')).toBeVisible();
  expect(screen.getByText('null（JSON空值）')).toBeVisible();
  expect(screen.queryByText('null', { exact: true })).not.toBeInTheDocument();
});

it.each([
  ['OBJECT', '对象 · 摘要已省略'],
  ['ARRAY', '数组 · 摘要已省略'],
  ['STRING', '字符串 · 摘要已省略'],
  ['NUMBER', '数字 · 摘要已省略'],
  ['BOOLEAN', '布尔值 · 摘要已省略']
])('shows %s omitted summaries as omission rather than a null value', (kind, label) => {
  renderWithDesign(<GoldenComparisonPanel value={parseFileParseDebugDiff(parseJsonSource(diff(typed(kind, 'null'))))} />);
  expect(screen.getByText(label)).toBeVisible();
  expect(screen.getByText('null（JSON空值）')).toBeVisible();
});

it.each([
  ['STRING', '"value"'], ['NUMBER', '9007199254740993.0100'], ['NUMBER', '1.234567890123456789e+80'], ['BOOLEAN', 'false']
])('displays %s literal snapshots without changing their source tokens', (kind, snapshot) => {
  renderWithDesign(<GoldenComparisonPanel value={parseFileParseDebugDiff(parseJsonSource(diff(typed(kind, snapshot))))} />);
  expect(screen.getByText(snapshot, { exact: true })).toBeVisible();
  expect(screen.queryByText(/摘要已省略|类型未记录/)).not.toBeInTheDocument();
});

it('keeps historical null and exact literal snapshots explicitly unrecorded', () => {
  renderWithDesign(<GoldenComparisonPanel value={parseFileParseDebugDiff(parseJsonSource(diff('"expected":null,"actual":9007199254740993.0100', false)))} />);
  expect(screen.getByText('未提供可区分摘要（类型未记录）')).toBeVisible();
  expect(screen.getByText('9007199254740993.0100')).toBeVisible();
  expect(screen.getByText('类型未记录', { exact: true })).toBeVisible();
  expect(screen.queryByText('字段不存在')).not.toBeInTheDocument();
  expect(screen.queryByText('null（JSON空值）')).not.toBeInTheDocument();
});

it('uses the same missing and omitted summary semantics in run-case results', async () => {
  const output = '{"candidate":{"completeness":"PARTIAL_DEBUG","candidates":[],"issues":[],"transformations":[],"diagnostics":[],"decisions":[],"counts":{"pageCount":0,"candidateCount":0}},"candidateValue":null}';
  const body = diff('"expectedKind":"ARRAY","actualKind":"MISSING","expected":null,"actual":null');
  vi.stubGlobal('fetch', vi.fn((url: string) => Promise.resolve(new Response(`{"success":true,"data":${url.endsWith('/output') ? output : body}}`))));
  renderWithDesign(<GoldenRunCaseResult runId="7" runCaseId="8" hasBaseline={false} state="ERROR" resultAvailable errorCode="QUALITY_REJECTED" />);
  expect(await screen.findByText('数组 · 摘要已省略')).toBeVisible();
  expect(screen.getByText('字段不存在')).toBeVisible();
});

it('starts on the selected side and resets the differences page when changing comparisons', async () => {
  const change = vi.fn();
  const comparison = (label: string) => ({
    status: 'FAIL', truncated: false, errorCode: null,
    differences: Array.from({ length: 21 }, (_, index) => ({
      path: '/' + label + '/' + index, reason: 'VALUE', expectedKind: 'NUMBER', actualKind: 'NUMBER', expected: 2, actual: 3
    }))
  });
  const value = parseFileParseDebugDiff(parseJsonSource(JSON.stringify({
    schemaVersion: 'file-parse-debug-diff/v2',
    candidateGolden: comparison('candidate'), baselineGolden: comparison('baseline')
  })));
  renderWithDesign(<GoldenComparisonPanel value={value} side="BASELINE" onDirectionChange={change} />);
  expect(screen.getByText('/baseline/0')).toBeVisible();
  expect(screen.queryByText('/baseline/20')).not.toBeInTheDocument();
  fireEvent.click(screen.getByTitle('2'));
  expect(await screen.findByText('/baseline/20')).toBeVisible();
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '比较方向' }));
  fireEvent.click(await screen.findByText('候选与 Golden 预期'));
  expect(change).toHaveBeenCalledTimes(1);
  expect(await screen.findByText('/candidate/0')).toBeVisible();
  expect(screen.queryByText('/candidate/20')).not.toBeInTheDocument();
});
