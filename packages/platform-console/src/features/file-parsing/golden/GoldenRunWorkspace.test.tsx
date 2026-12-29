import { cleanup, fireEvent, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { emptyGoldenAssertions } from './GoldenAssertionsEditor';
import { GoldenRunWorkspace } from './GoldenRunWorkspace';
const hash = 'a'.repeat(64);
const wire = (data: unknown) => new Response(JSON.stringify({ success: true, data }));
const run = { runId: '7', asyncJobId: '17', mode: 'RULE_REPLAY', state: 'COMPLETED', frozenDigest: hash, resumeFromRunId: null, reuseDepth: 0, caseCount: 2, passCount: 2, failCount: 0, errorCount: 0, cancelledCount: 0, outputBytes: '0', createdAt: 'now', deadline: 'later', completedAt: 'done', selections: [{ caseOrder: 5, revisionId: '51', sourceRequestId: '11', targets: [] }, { caseOrder: 9, revisionId: '52', sourceRequestId: '12', targets: [] }] };
const cases = [{ runCaseId: '81', revisionId: '51', caseOrder: 5, state: 'PASS', attempt: 1, nextRunAt: null, reusedFromRunCaseId: null, resultAvailable: true, outputBytes: '0', errorCode: null }, { runCaseId: '82', revisionId: '52', caseOrder: 9, state: 'PASS', attempt: 1, nextRunAt: null, reusedFromRunCaseId: null, resultAvailable: true, outputBytes: '0', errorCode: null }];
const revision = { revisionId: '51', caseId: '6', revisionNo: 3, previousRevisionId: null, source: { sourceRequestId: '11', roots: [] }, sourceDigest: hash, expectedDigest: hash, assertions: emptyGoldenAssertions(), actionAt: 'now' };
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });
it('resolves a selected run-case by explicit caseOrder rather than its filtered array position', async () => {
  const selected = vi.fn();
  vi.stubGlobal('fetch', vi.fn((url: string) => Promise.resolve(wire(url.endsWith('/runs/7/snapshot') ? { run, cases } : url.includes('/revisions/') ? revision : url.endsWith('/cases/6') ? { caseId: '6', code: 'sample', description: '', tags: [], archived: false, currentRevisionId: '51', versionNo: '1', createdAt: 'now', updatedAt: 'now' } : []))));
  renderWithDesign(<GoldenRunWorkspace selection={{ runId: '7', runCaseId: '81', side: 'BASELINE' }} onSelect={selected} canReadProfile={false} canWriteProfile={false} />);
  expect(await screen.findByText('此执行项没有基线目标')).toBeVisible();
  fireEvent.click(screen.getByRole('button', { name: /打开运行样本 10/ }));
  expect(selected).toHaveBeenCalledWith({ runId: '7', runCaseId: '82', side: 'CANDIDATE' });
});
it('does not replace an explicit missing run-case with the first visible case', async () => {
  const fetcher = vi.fn((url: string) => { expect(url).toBe('/api/v1/file-parsing/debug/runs/7/snapshot'); return Promise.resolve(wire({ run, cases })); }); vi.stubGlobal('fetch', fetcher);
  renderWithDesign(<GoldenRunWorkspace selection={{ runId: '7', runCaseId: '999', side: 'CANDIDATE' }} onSelect={vi.fn()} canReadProfile={false} canWriteProfile={false} />);
  expect(await screen.findByText('当前运行中没有可读取的该执行项')).toBeVisible();
  expect(fetcher.mock.calls.every(([url]) => !url.includes('/output') && !url.includes('/diagnostics'))).toBe(true);
});

it.each(['PENDING', 'RUNNING', 'WAITING_NODES', 'WAITING_RESOURCE', 'CANCELLED'])('does not read unpublished result bodies for %s cases', async state => {
  const fetcher = vi.fn((url: string) => Promise.resolve(wire(url.endsWith('/runs/7/snapshot') ? { run: { ...run, state: state === 'CANCELLED' ? 'CANCELLED' : 'RUNNING' }, cases: [{ ...cases[0], state }] } : url.includes('/revisions/') ? revision : [])));
  vi.stubGlobal('fetch', fetcher);
  renderWithDesign(<GoldenRunWorkspace selection={{ runId: '7', runCaseId: '81', side: 'CANDIDATE' }} onSelect={vi.fn()} canReadProfile={false} canWriteProfile={false} />);
  expect(await screen.findByText(state === 'CANCELLED' ? '本执行项已取消，未生成评估结果。' : '本执行项正在处理，完成后会自动显示评估结果。')).toBeVisible();
  expect(fetcher.mock.calls.every(([url]) => !url.includes('/output') && !url.includes('/diff') && !url.includes('/diagnostics'))).toBe(true);
});

it.each(['0', '1282'])('shows a hard error with %s staged bytes without requesting nonexistent output or diagnostics', async outputBytes => {
  const fetcher = vi.fn((url: string) => Promise.resolve(wire(url.endsWith('/runs/7/snapshot') ? { run: { ...run, errorCount: 1 }, cases: [{ ...cases[0], state: 'ERROR', outputBytes, resultAvailable: false, errorCode: 'DEBUG_SOURCE_UNAVAILABLE' }] } : url.includes('/revisions/') ? revision : [])));
  vi.stubGlobal('fetch', fetcher);
  renderWithDesign(<GoldenRunWorkspace selection={{ runId: '7', runCaseId: '81', side: 'CANDIDATE' }} onSelect={vi.fn()} canReadProfile={false} canWriteProfile={false} />);
  expect(await screen.findByText('本执行项未生成评估结果：DEBUG_SOURCE_UNAVAILABLE')).toBeVisible();
  expect(fetcher.mock.calls.every(([url]) => !url.includes('/output') && !url.includes('/diff') && !url.includes('/diagnostics'))).toBe(true);
});

it('pages by visible position while preserving the frozen case number and selection', async () => {
  const visible = Array.from({ length: 21 }, (_, index) => ({
    ...cases[0], caseOrder: index * 2, runCaseId: String(100 + index)
  }));
  vi.stubGlobal('fetch', vi.fn(() => Promise.resolve(wire({ run: { ...run, caseCount: 41 }, cases: visible }))));
  const select = vi.fn();
  const view = (id: string) => <GoldenRunWorkspace selection={{ runId: '7', runCaseId: id, side: 'CANDIDATE' }}
    onSelect={select} canReadProfile={false} canWriteProfile={false} />;
  const { rerender } = renderWithDesign(view('120'));
  expect(await screen.findByRole('button', { name: '打开运行样本 41' })).toHaveAttribute('aria-pressed', 'true');
  expect(screen.getByText('第 2 / 2 页 · 共 21 项')).toBeVisible();
  fireEvent.click(screen.getByRole('button', { name: '上一页' }));
  expect(screen.getByText('第 1 / 2 页 · 共 21 项')).toBeVisible();
  expect(screen.getByText('当前样本 41')).toBeVisible();
  expect(select).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('button', { name: '下一页' }));
  rerender(view('103'));
  expect(await screen.findByRole('button', { name: '打开运行样本 7' })).toHaveAttribute('aria-pressed', 'true');
  expect(screen.queryByRole('button', { name: '打开运行样本 41' })).toBeNull();
});
