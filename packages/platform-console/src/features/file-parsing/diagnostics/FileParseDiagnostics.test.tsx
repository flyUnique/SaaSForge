import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { FileParseDiagnostics } from './FileParseDiagnostics';
import { fixtureEntry } from './diagnosticFixtures';
const wire = (data: unknown) => new Response(JSON.stringify({ success: true, data }));
const page = { version: 2, schema: 'layout-diagnostics-v2', entries: [fixtureEntry(), { ...fixtureEntry(), layer: 'SCOPE', reason: 'SEARCH_SCOPE' }, { ...fixtureEntry(), layer: 'VALUE' }], offset: 0, limit: 100, hasMore: false, truncated: true, truncatedRules: ['/fields/0'], contexts: [{ rootCode: 'root', location: 'strategy:crop', state: 'CONTENT_FAILURE', errorCode: 'FIELD_MISSING', unitId: null, generation: null, attempt: 1 }] };
const target = { kind: 'DEBUG' as const, runId: '7', runCaseId: '8', side: 'CANDIDATE' as const };
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });
it('keeps an equivalent cloned diagnostic target on its current read', async () => {
  let finish!: (response: Response) => void;
  let signal: AbortSignal | undefined;
  const fetch = vi.fn((_url: string, options: RequestInit) => { signal = options.signal as AbortSignal; return new Promise<Response>(resolve => { finish = resolve; }); });
  vi.stubGlobal('fetch', fetch);
  const rendered = renderWithDesign(<FileParseDiagnostics target={target} />);
  rendered.rerender(<FileParseDiagnostics target={{ ...target }} />);
  expect(fetch).toHaveBeenCalledOnce();
  expect(signal?.aborted).toBe(false);
  await act(async () => finish(wire(page)));
  expect(await screen.findByText('FIELD_MISSING', { exact: false })).toBeVisible();
});
it.each(['rootCode', 'evidenceArtifactId'] as const)('aborts the old production diagnostics when %s changes', async field => {
  let oldSignal: AbortSignal | undefined;
  const fetch = vi.fn((_url: string, options: RequestInit) => {
    if (fetch.mock.calls.length === 1) { oldSignal = options.signal as AbortSignal; return new Promise<Response>(() => undefined); }
    return Promise.resolve(wire({ ...page, entries: [], contexts: [] }));
  });
  vi.stubGlobal('fetch', fetch);
  const production = { kind: 'PRODUCTION' as const, requestId: '1', evidenceArtifactId: '11', rootCode: 'root-1' };
  const view = renderWithDesign(<FileParseDiagnostics target={production} />);
  view.rerender(<FileParseDiagnostics target={{ ...production, [field]: field === 'rootCode' ? 'root-2' : '12' }} />);
  await screen.findByText('没有匹配的诊断条目');
  expect(fetch).toHaveBeenCalledTimes(2);
  expect(oldSignal?.aborted).toBe(true);
});
it('shows ordinary stage receipt evidence without a fabricated ROOT or generation', async () => {
  const location = 'stage:EXTRACT/receipt:9007199254740993';
  vi.stubGlobal('fetch', vi.fn(() => Promise.resolve(wire({ ...page, truncated: false, truncatedRules: [],
    entries: [{ ...fixtureEntry(), rootCode: null, location, layer: 'VALUE', state: 'SUCCEEDED', errorCode: null }],
    contexts: [{ rootCode: null, location, state: 'SUCCEEDED', errorCode: null, unitId: null, generation: null, attempt: 1 }] }))));
  renderWithDesign(<FileParseDiagnostics target={{ kind: 'PRODUCTION', requestId: '1', evidenceArtifactId: '11' }} />);
  expect(await screen.findByText(`SUCCEEDED · 普通阶段 · ${location}`)).toBeVisible();
  expect(screen.getByText(`普通阶段 · ${location} · SUCCEEDED · 无错误码 · attempt 1`)).toBeVisible();
  expect(screen.queryByText(/generation/)).not.toBeInTheDocument();
  expect(screen.getByRole('button', { name: '打开诊断预览 1 VALUE' })).toBeEnabled();
});
it('renders real diagnostic states and independent accessible layers, collector truncation and exact query filters', async () => {
  const urls: string[] = []; vi.stubGlobal('fetch', vi.fn((url: string) => { urls.push(url); return Promise.resolve(wire(page)); }));
  renderWithDesign(<FileParseDiagnostics target={target} />);
  expect(await screen.findByText('FIELD_MISSING', { exact: false })).toBeVisible();
  expect(screen.getByText(/失败尝试中的值，未接受/)).toBeVisible();
  expect(screen.getByText(/采集已截断/)).toBeVisible();
  expect(screen.getAllByRole('checkbox')).toHaveLength(5);
  expect(screen.getByRole('checkbox', { name: /标题锚点/ })).toBeChecked();
  fireEvent.click(screen.getByRole('checkbox', { name: /标题锚点/ })); expect(screen.getByRole('checkbox', { name: /搜索范围/ })).toBeChecked();
  fireEvent.change(screen.getByRole('textbox', { name: '精确规则摘要' }), { target: { value: 'f'.repeat(64) } });
  fireEvent.click(screen.getByRole('button', { name: '查询诊断' }));
  await waitFor(() => expect(urls.at(-1)).toContain(`ruleDigest=${'f'.repeat(64)}`));
  fireEvent.click(screen.getByRole('button', { name: '重置诊断筛选' }));
  await waitFor(() => expect(urls).toHaveLength(3));
  expect(urls.at(-1)).not.toContain('ruleDigest=');
  expect(screen.getByRole('textbox', { name: '精确规则摘要' })).toHaveValue('');
  expect(urls.every(url => !url.includes('adopt') && !url.includes('execute'))).toBe(true);
});
it.each(['success', '403'])('discards stale %s when the selected side changes', async late => {
  let finish: (r: Response) => void = () => undefined; let oldSignal: AbortSignal | undefined; const forbidden = vi.fn();
  vi.stubGlobal('fetch', vi.fn((url: string, options: RequestInit) => url.includes('side=CANDIDATE') ? new Promise(resolve => { oldSignal = options.signal as AbortSignal; finish = resolve; }) : Promise.resolve(wire({ ...page, entries: [], contexts: [], truncated: false }))));
  const view = renderWithDesign(<FileParseDiagnostics target={target} onForbidden={forbidden} />);
  view.rerender(<FileParseDiagnostics target={{ ...target, side: 'BASELINE' }} onForbidden={forbidden} />);
  await screen.findByText('没有匹配的诊断条目');
  expect(oldSignal?.aborted).toBe(true);
  await act(async () => finish(late === '403' ? new Response('{"success":false,"message":"old forbidden"}', { status: 403 }) : wire(page)));
  expect(screen.queryByText('FIELD_MISSING', { exact: false })).not.toBeInTheDocument(); expect(forbidden).not.toHaveBeenCalled();
});

it('forwards a current forbidden response and clears diagnostic entries', async () => {
  const forbidden = vi.fn();
  const fetch = vi.fn().mockResolvedValueOnce(wire(page)).mockResolvedValue(new Response('{"success":false,"message":"current forbidden"}', { status: 403 }));
  vi.stubGlobal('fetch', fetch);
  const view = renderWithDesign(<FileParseDiagnostics target={target} onForbidden={forbidden} />);
  await screen.findByRole('button', { name: '打开诊断预览 1 TITLE' });
  view.rerender(<FileParseDiagnostics target={{ ...target, side: 'BASELINE' }} onForbidden={forbidden} />);
  await waitFor(() => expect(forbidden).toHaveBeenCalledOnce());
  expect(screen.queryByRole('button', { name: '打开诊断预览 1 TITLE' })).not.toBeInTheDocument();
  expect(screen.getByText('current forbidden')).toBeVisible();
});

it.each(['DIAGNOSTIC', 'PENDING', 'UNRECOGNIZED'])('keeps %s VALUE acceptance neutral', async state => {
  vi.stubGlobal('fetch', vi.fn(() => Promise.resolve(wire({ ...page, entries: [{ ...fixtureEntry(), layer: 'VALUE', state }], contexts: [] }))));
  renderWithDesign(<FileParseDiagnostics target={target} />);
  expect(await screen.findByText('未记录接受决策，仅供诊断')).toBeVisible();
  expect(screen.queryByText('失败尝试中的值，未接受')).not.toBeInTheDocument();
});
it.each(['CONTENT_FAILURE', 'LOW_QUALITY', 'HARD_ERROR', 'CONTENT_FAILED', 'HARD_FAILED', 'FAILED'])('warns only for known failed or rejected %s VALUE', async state => {
  vi.stubGlobal('fetch', vi.fn(() => Promise.resolve(wire({ ...page, entries: [{ ...fixtureEntry(), layer: 'VALUE', state }], contexts: [] }))));
  renderWithDesign(<FileParseDiagnostics target={target} />);
  expect(await screen.findByText('失败尝试中的值，未接受')).toBeVisible();
  expect(screen.queryByText('未记录接受决策，仅供诊断')).not.toBeInTheDocument();
});
it.each(['SELECTED', 'SUCCEEDED'])('does not label known successful %s VALUE as failed or adopted', async state => {
  vi.stubGlobal('fetch', vi.fn(() => Promise.resolve(wire({ ...page, entries: [{ ...fixtureEntry(), layer: 'VALUE', state }], contexts: [] }))));
  renderWithDesign(<FileParseDiagnostics target={target} />);
  await screen.findByText(`${state} · root · strategy:crop`);
  expect(screen.queryByText('失败尝试中的值，未接受')).not.toBeInTheDocument();
  expect(screen.queryByText('未记录接受决策，仅供诊断')).not.toBeInTheDocument();
});

it('retains the active diagnostic page on invalid filters and restarts at zero only after correction', async () => {
  const requests: URLSearchParams[] = [];
  vi.stubGlobal('fetch', vi.fn((url: string) => {
    const params = new URL(url, 'http://localhost').searchParams;
    requests.push(params);
    const offset = Number(params.get('offset'));
    return Promise.resolve(wire({ ...page, offset, hasMore: offset === 0 }));
  }));
  renderWithDesign(<FileParseDiagnostics target={target} />);
  fireEvent.click(await screen.findByRole('button', { name: '下一页诊断' }));
  expect(await screen.findByText('偏移 100 · 本页 3 条')).toBeVisible();
  const submit = screen.getByRole('button', {name: '查询诊断'});
  for (const [name, invalid, valid] of [
    ['精确规则路径', '/fields/-1', '/tables/007'],
    ['精确 ROOT 编码', ' ', 'root-A'],
    ['精确执行位置', 'a\u007fb', 'body'],
    ['原生 OCR pageId', 'a\u0080b', 'A-2'],
    ['原文件 Artifact ID', '9223372036854775808', '9223372036854775807']
  ]) {
    const input = screen.getByRole('textbox', { name });
    fireEvent.change(input, { target: { value: invalid } });
    fireEvent.click(submit);
    await waitFor(() => expect(input).toHaveFocus());
    expect(screen.getByText('偏移 100 · 本页 3 条')).toBeVisible();
    expect(requests).toHaveLength(2);
    fireEvent.change(input, { target: { value: valid } });
  }
  const pageIndex = screen.getByRole('spinbutton', { name: '原文件页索引（从 0 开始）' });
  fireEvent.change(pageIndex, { target: { value: '0' } });
  fireEvent.click(submit);
  await waitFor(() => expect(requests).toHaveLength(3));
  expect(Object.fromEntries(requests[2])).toMatchObject({
    offset: '0', rulePath: '/tables/007', rootCode: 'root-A', location: 'body', pageId: 'A-2',
    originalArtifactId: '9223372036854775807', originalPageIndex: '0'
  });
  expect(await screen.findByText('偏移 0 · 本页 3 条')).toBeVisible();
});
