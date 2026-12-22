import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { GoldenRevisionForm } from './GoldenRevisionForm';
const item = { caseId: '6', code: 'sample', description: '', tags: [], currentRevisionId: null, archived: false, versionNo: '1', createdAt: 'now', updatedAt: 'now' };
const assertions = { ignoredPaths: [], decimalTolerances: {}, arrayKeys: {}, requiredPaths: [], absentPaths: [], canonicalDatePaths: [], expectedErrorCode: null, maximumDifferences: 100, expectedPageCount: 2, expectedCandidateCount: 1 };
const reference = { profileCode: 'demo-batch-document', profileVersionNo: 4, sampleFilename: 'reference.zip', sampleContentType: 'application/zip', sampleSizeBytes: 441, sampleChecksumSha256: 'a'.repeat(64), description: '两页真实原生参考', instructions: ['使用固定文件并选择真实来源。'], expected: null, assertions };
const response = () => new Response(JSON.stringify({ success: true, data: reference }).replace('"expected":null', '"expected":{"amount":9007199254740993.01}'));
const callbacks = { onAppended: vi.fn(), onReloadCase: vi.fn() };
afterEach(() => { cleanup(); vi.unstubAllGlobals(); vi.restoreAllMocks(); });
it('previews before replacing a manual draft, preserves exact JSON, resets assertion controls, and never writes or selects sources', async () => {
  const fetcher = vi.fn().mockImplementation(async () => response()); vi.stubGlobal('fetch', fetcher);
  renderWithDesign(<GoldenRevisionForm item={item} {...callbacks} />);
  const raw = screen.getByLabelText('Golden JSON 源码'); fireEvent.change(raw, { target: { value: '{"manual":true}' } });
  fireEvent.click(screen.getByRole('button', { name: '内置示例 Golden 参考' }));
  let dialog = await screen.findByRole('dialog', { name: '内置示例期望与断言' });
  await within(dialog).findByText('两页真实原生参考'); expect(raw).toHaveValue('{"manual":true}');
  fireEvent.click(within(dialog).getByRole('button', { name: '取消' }));
  await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  expect(raw).toHaveValue('{"manual":true}');
  fireEvent.click(screen.getByRole('button', { name: '内置示例 Golden 参考' }));
  dialog = await screen.findByRole('dialog', { name: '内置示例期望与断言' }); await within(dialog).findByText('两页真实原生参考');
  fireEvent.click(within(dialog).getByRole('button', { name: '应用到当前草稿' }));
  await waitFor(() => expect(raw).toHaveValue('{"amount":9007199254740993.01}'));
  expect(screen.getByLabelText('预期页数')).toHaveValue('2'); expect(screen.getByLabelText('预期候选数')).toHaveValue('1');
  expect(screen.getByRole('button', { name: '保存新 Golden 版本' })).toBeDisabled();
  expect(screen.getByLabelText('来源请求 ID')).toHaveValue('');
  expect(fetcher.mock.calls.every(([, init]) => !init?.method || init.method === 'GET')).toBe(true);
  expect(callbacks.onAppended).not.toHaveBeenCalled();
});
it('keeps an unfinished JSON draft on read failure and supports an explicit retry', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(new Response('{"success":false,"message":"reference unavailable"}', { status: 503 })).mockImplementation(async () => response()));
  renderWithDesign(<GoldenRevisionForm item={item} {...callbacks} />);
  const raw = screen.getByLabelText('Golden JSON 源码'); fireEvent.change(raw, { target: { value: '{"unfinished":' } });
  fireEvent.click(screen.getByRole('button', { name: '内置示例 Golden 参考' }));
  const dialog = await screen.findByRole('dialog', { name: '内置示例期望与断言' }); await within(dialog).findByText(/reference unavailable/);
  expect(raw).toHaveValue('{"unfinished":'); expect(within(dialog).getByRole('button', { name: '应用到当前草稿' })).toBeDisabled();
  fireEvent.click(within(dialog).getByRole('button', { name: '重试读取' })); await within(dialog).findByText('两页真实原生参考');
  expect(raw).toHaveValue('{"unfinished":');
});
it('aborts an old owner read and never applies late reference data into a replacement form', async () => {
  let finish!: (response: Response) => void; let signal: AbortSignal | undefined;
  vi.stubGlobal('fetch', vi.fn((_url: string, init: RequestInit) => { signal = init.signal as AbortSignal; return new Promise<Response>(resolve => { finish = resolve; }); }));
  const view = renderWithDesign(<GoldenRevisionForm key="app-a" item={item} {...callbacks} />);
  fireEvent.click(screen.getByRole('button', { name: '内置示例 Golden 参考' })); await waitFor(() => expect(finish).toBeTypeOf('function'));
  view.rerender(<GoldenRevisionForm key="app-b" item={item} {...callbacks} />);
  expect(signal?.aborted).toBe(true); await act(async () => finish(response()));
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument(); expect(screen.getByLabelText('Golden JSON 源码')).toHaveValue('null');
});
it('does not open a reference action for a locked or archived revision draft', () => {
  renderWithDesign(<GoldenRevisionForm item={{ ...item, archived: true }} {...callbacks} />);
  expect(screen.getByRole('button', { name: '内置示例 Golden 参考' })).toBeDisabled();
});

it('closes a preview when the draft locks and requires a new explicit open after unlocking', async () => {
  const fetcher=vi.fn().mockImplementation(async()=>response());vi.stubGlobal('fetch',fetcher);
  const view=renderWithDesign(<GoldenRevisionForm item={item} {...callbacks}/>);
  fireEvent.click(screen.getByRole('button',{name:'内置示例 Golden 参考'}));await screen.findByRole('dialog',{name:'内置示例期望与断言'});await screen.findByText('两页真实原生参考');
  view.rerender(<GoldenRevisionForm item={item} disabled {...callbacks}/>);await waitFor(()=>expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  view.rerender(<GoldenRevisionForm item={item} {...callbacks}/>);expect(screen.queryByRole('dialog')).not.toBeInTheDocument();expect(fetcher).toHaveBeenCalledOnce();
});
