import { cleanup, fireEvent, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { serializeFileParseGoldenAssertions } from '../../../shared/api/fileParsingDebugContract';
import { GoldenAssertionsEditor, emptyGoldenAssertions } from './GoldenAssertionsEditor';
afterEach(cleanup);
it('keeps explicit decimal tokens and invalid drafts; no implicit tolerance or array sorting', () => {
  const change = vi.fn(), validity = vi.fn();
  renderWithDesign(<GoldenAssertionsEditor initial={emptyGoldenAssertions()} onChange={change} onValidityChange={validity} />);
  fireEvent.click(screen.getByRole('button', { name: '添加数值容差' }));
  fireEvent.change(screen.getByLabelText('容差路径 1'), { target: { value: '/amount' } });
  fireEvent.change(screen.getByLabelText('容差数值 1'), { target: { value: '0.00000000000000000123' } });
  expect(change).toHaveBeenLastCalledWith(expect.objectContaining({ decimalTolerances: { '/amount': '0.00000000000000000123' }, arrayKeys: {} }));
  fireEvent.change(screen.getByLabelText('容差数值 1'), { target: { value: '1e-' } });
  expect(validity).toHaveBeenLastCalledWith(false); expect(screen.getByLabelText('容差数值 1')).toHaveValue('1e-');
  expect(screen.getByRole('alert')).toHaveTextContent('数值容差');
});
it('supports root pointers, required/absent/date paths, explicit keys and expected failure/counts', () => {
  const change = vi.fn();
  renderWithDesign(<GoldenAssertionsEditor initial={emptyGoldenAssertions()} onChange={change} onValidityChange={() => undefined} />);
  fireEvent.click(screen.getByRole('button', { name: '添加必需路径' }));
  fireEvent.change(screen.getByLabelText('预期错误码'), { target: { value: 'CONTENT_INVALID' } });
  fireEvent.change(screen.getByLabelText('预期页数'), { target: { value: '0' } });
  expect(change).toHaveBeenLastCalledWith(expect.objectContaining({ requiredPaths: [''], expectedErrorCode: 'CONTENT_INVALID', expectedPageCount: 0, expectedCandidateCount: null }));
});

it.each([
  ['数值容差', '容差路径', '容差数值', '0.25'],
  ['数组配对键', '数组路径', '唯一键路径', '/id']
])('identifies duplicate %s paths and recovers when a row is removed', (label, path, field, value) => {
  const validity = vi.fn();
  renderWithDesign(<GoldenAssertionsEditor initial={emptyGoldenAssertions()} onChange={vi.fn()} onValidityChange={validity} />);
  for (const index of [1, 2]) {
    fireEvent.click(screen.getByRole('button', { name: '添加' + label }));
    fireEvent.change(screen.getByLabelText(path + ' ' + index), { target: { value: '/items' } });
    fireEvent.change(screen.getByLabelText(field + ' ' + index), { target: { value } });
  }
  expect(screen.getByRole('alert')).toHaveTextContent(label + '路径不能重复');
  expect(validity).toHaveBeenLastCalledWith(false);
  fireEvent.click(screen.getByRole('button', { name: '删除' + path + ' 2' }));
  expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  expect(validity).toHaveBeenLastCalledWith(true);
  expect(screen.getByLabelText(field + ' 1')).toHaveValue(value);
});

it.each(['expectedPageCount', 'expectedCandidateCount'] as const)('checks the Java Integer range for %s before submitting', field => {
  const save = (value: number | null) => serializeFileParseGoldenAssertions({ ...emptyGoldenAssertions(), [field]: value });
  for (const valid of [null, 0, 2_147_483_647]) expect(() => save(valid)).not.toThrow();
  for (const invalid of [-1, 0.8, 2_147_483_648]) expect(() => save(invalid)).toThrow();
});

it('retains invalid count and expected error code drafts and reports all fields until they are corrected', () => {
  const validity = vi.fn(), change = vi.fn();
  renderWithDesign(<GoldenAssertionsEditor initial={emptyGoldenAssertions()} onChange={change} onValidityChange={validity} />);
  const edit = (name: string, value: string) => fireEvent.change(screen.getByLabelText(name), { target: { value } });
  for (const [name, draft] of [['预期错误码', 'bad'], ['预期页数', '2.5'], ['预期候选数', '-1'], ['最多展示差异', '1001']]) {
    edit(name, draft);
    fireEvent.blur(screen.getByLabelText(name));
    expect(screen.getByLabelText(name)).toHaveValue(draft);
    expect(screen.getByLabelText(name)).toHaveAttribute('aria-invalid', 'true');
    expect(validity).toHaveBeenLastCalledWith(false);
  }
  expect(change).toHaveBeenCalledTimes(1);
  edit('预期错误码', 'ERR_1');
  edit('预期页数', '2');
  edit('预期候选数', '0');
  expect(validity).toHaveBeenLastCalledWith(false);
  edit('最多展示差异', '1000');
  expect(validity).toHaveBeenLastCalledWith(true);
  expect(change).toHaveBeenLastCalledWith(expect.objectContaining({ expectedErrorCode: 'ERR_1', expectedPageCount: 2, expectedCandidateCount: 0, maximumDifferences: 1000 }));
});
