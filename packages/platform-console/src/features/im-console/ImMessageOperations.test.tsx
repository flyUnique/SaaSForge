import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import { afterEach, expect, it, vi } from 'vitest';
import { parseMessage } from '../../entities/im/messages';
import { fixtures } from '../../entities/im/fixtures.test-support';
import { getAuthSessionVersion, replaceAuthSession } from '../../shared/api/authSessionStorage';
import { ImDeliveryControls } from './ImDeliveryControls';
import { ImMessageOperations } from './ImMessageOperations';
const json = (data: unknown) => new Response(JSON.stringify({ success: true, data }), { headers: { 'Content-Type': 'application/json' } });
afterEach(() => { vi.unstubAllGlobals(); vi.restoreAllMocks(); sessionStorage.clear(); });
const answer = parseMessage(fixtures.message);
const feedback = { ...fixtures.feedback, messageId: answer.id, rating: 'POSITIVE', reason: 'HELPFUL' };
function feedbackSession() {
  replaceAuthSession({ accessToken: 'feedback', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
}
const feedbackView = (read = true, write = true) =>
  <ImMessageOperations userId={fixtures.feedback.submittedBy} message={answer} canReadFeedback={read} canWriteFeedback={write} canReadDiagnostics={false} />;
const openFeedback = () => fireEvent.click(screen.getByRole('button', { name: '评价回答' }));
const closeDetails = () => fireEvent.click(screen.getByRole('button', { name: '关闭消息详情' }));
it('retries failed delivery independently and never creates an Agent Run', async () => {
  replaceAuthSession({ accessToken: 'delivery', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); const paths: string[] = [];
  vi.stubGlobal('fetch', vi.fn(async (input: string) => { paths.push(input); return input.endsWith('/retry') ? json(null) : json([{ ...fixtures.delivery, state: 'RETRYABLE' }]); }));
  render(<ImDeliveryControls id="21" canManage />);
  expect(paths).toHaveLength(0); fireEvent.click(screen.getByRole('button', { name: '投递状态' }));
  fireEvent.click(await screen.findByRole('button', { name: '重试投递' }));
  await waitFor(() => expect(paths.some((p) => p.endsWith('/retry'))).toBe(true));
  expect(paths.every((p) => p.includes('/im/'))).toBe(true); expect(paths.some((p) => /runs|messages$/.test(p))).toBe(false);
  expect(screen.getByText('接收状态与已读状态分别确认')).toBeTruthy();
});
it('feedback is lazy and unknown submit reuses the exact feedback operation key', async () => {
  replaceAuthSession({ accessToken: 'feedback', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); const bodies: string[] = []; let lost = true;
  vi.stubGlobal('fetch', vi.fn(async (input: string, init?: RequestInit) => {
    if (init?.method === 'POST') { bodies.push(String(init.body)); if (lost) throw new TypeError('lost'); return json(feedback); }
    return json([]);
  }));
  render(<ImMessageOperations userId={fixtures.feedback.submittedBy} message={parseMessage({ ...fixtures.message, role: 'BOT', draft: false })} canReadFeedback canWriteFeedback canReadDiagnostics={false} />);
  fireEvent.click(screen.getByRole('button', { name: '评价回答' }));
  await waitFor(() => expect(screen.getByRole('button', { name: '提交评价' }).hasAttribute('disabled')).toBe(false));
  fireEvent.click(screen.getByRole('button', { name: '提交评价' }));
  await screen.findByText('评价结果未知'); lost = false;
  fireEvent.click(screen.getByRole('button', { name: '重试原评价' }));
  await waitFor(() => expect(bodies).toHaveLength(2)); expect(bodies[1]).toBe(bodies[0]);
  expect(await screen.findByText('评价已提交')).toBeVisible();
  expect(within(screen.getByRole('dialog')).queryByText('评价已提交')).not.toBeInTheDocument();
});
const diagnosticTool = (id: string, capabilityCode = 'lookup.' + id) =>
  ({ id, capabilityCode, capabilityVersion: 1, status: 'SUCCEEDED', startedAt: null, finishedAt: null });
const diagnosticMessage = () => parseMessage({ ...fixtures.message, role: 'USER', draft: false });
const runningDiagnostic = () => ({ ...fixtures.diagnostics, role: 'USER', messageId: diagnosticMessage().id, run: { ...fixtures.diagnostics.run, status: 'RUNNING' }, tools: { items: [], nextCursor: null }, ttftMillis: null, settledUsage: [] });
const completedDiagnostic = () => ({ ...runningDiagnostic(), run: { ...fixtures.diagnostics.run, status: 'SUCCEEDED' }, ttftMillis: '37', settledUsage: [{ unit: 'INPUT_TOKEN', amount: 5, entryCount: '1' }], invocations: { ...fixtures.diagnostics.invocations, pending: 0, measured: 2 } });
it('reads current diagnostics from zero on every reopen and removes old details on a fresh denial', async () => {
  replaceAuthSession({ accessToken: 'diagnostics', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); const paths: string[] = []; let state = 'running';
  vi.stubGlobal('fetch', async (path: string) => { paths.push(path); return state === 'denied' ? new Response(JSON.stringify({ success: false, message: '诊断权限已撤销', code: 'FORBIDDEN' }), { status: 403 }) : json(state === 'running' ? runningDiagnostic() : completedDiagnostic()); });
  render(<ImMessageOperations userId={fixtures.feedback.submittedBy} message={diagnosticMessage()} canReadFeedback={false} canWriteFeedback={false} canReadDiagnostics />);
  fireEvent.click(screen.getByRole('button', { name: '消息诊断' })); await screen.findByText('运行：RUNNING'); expect(screen.getByText('首字延迟：未知')).toBeTruthy(); expect(screen.queryByRole('button', { name: '加载更多工具调用' })).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: '关闭消息详情' })); state = 'completed'; fireEvent.click(screen.getByRole('button', { name: '消息诊断' })); await screen.findByText('运行：SUCCEEDED'); expect(screen.getByText('首字延迟：37 ms')).toBeTruthy(); expect(screen.getByText('已结算 INPUT_TOKEN：5')).toBeTruthy(); expect(paths).toHaveLength(2);
  fireEvent.click(screen.getByRole('button', { name: '关闭消息详情' })); state = 'denied'; fireEvent.click(screen.getByRole('button', { name: '消息诊断' })); await screen.findByText(/诊断权限已撤销/); expect(screen.queryByText('运行：SUCCEEDED')).toBeNull(); expect(paths).toHaveLength(3); expect(paths.every(path => path.endsWith('afterTool=0&limit=20'))).toBe(true);
});
it('aborts closed diagnostics and drops a late first response after a fresh reopen', async () => {
  replaceAuthSession({ accessToken: 'diagnostic-late', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); const signals: AbortSignal[] = []; let finish!: (r: Response) => void;
  vi.stubGlobal('fetch', async (_path: string, init: RequestInit) => { signals.push(init.signal!); return signals.length === 1 ? new Promise<Response>(resolve => { finish = resolve; }) : json(completedDiagnostic()); });
  render(<ImMessageOperations userId={fixtures.feedback.submittedBy} message={diagnosticMessage()} canReadFeedback={false} canWriteFeedback={false} canReadDiagnostics />);
  fireEvent.click(screen.getByRole('button', { name: '消息诊断' })); await waitFor(() => expect(finish).toBeDefined()); fireEvent.click(screen.getByRole('button', { name: '关闭消息详情' })); expect(signals[0].aborted).toBe(true);
  fireEvent.click(screen.getByRole('button', { name: '消息诊断' })); await screen.findByText('运行：SUCCEEDED'); await act(async () => finish(json(runningDiagnostic()))); expect(screen.queryByText('运行：RUNNING')).toBeNull(); expect(screen.getByText('首字延迟：37 ms')).toBeTruthy();
});
it('appends tool pages only when requested and clears them on explicit current refresh', async () => {
  replaceAuthSession({ accessToken: 'diagnostic-pages', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); const paths: string[] = []; let refreshed = false;
  vi.stubGlobal('fetch', async (path: string) => { paths.push(path); const later = path.includes('afterTool=71'); return json({ ...completedDiagnostic(), tools: refreshed ? { items: [], nextCursor: null } : { items: [diagnosticTool(later ? '72' : '71', later ? 'second.tool' : 'first.tool')], nextCursor: later ? null : '71' } }); });
  render(<ImMessageOperations userId={fixtures.feedback.submittedBy} message={diagnosticMessage()} canReadFeedback={false} canWriteFeedback={false} canReadDiagnostics />);
  fireEvent.click(screen.getByRole('button', { name: '消息诊断' })); fireEvent.click(await screen.findByRole('button', { name: '加载更多工具调用' })); await screen.findByText(/second.tool/); expect(screen.getByText(/first.tool/)).toBeTruthy();
  refreshed = true; fireEvent.click(screen.getByRole('button', { name: '刷新消息诊断' })); await waitFor(() => expect(screen.queryByText(/second.tool/)).toBeNull()); expect(screen.queryByText(/first.tool/)).toBeNull(); await waitFor(() => expect(paths).toHaveLength(3)); expect(paths[1]).toContain('afterTool=71'); expect(paths[2]).toContain('afterTool=0');
});

it('shows independent mixed invocation observations including failed and explicitly measured zero', async () => {
  replaceAuthSession({ accessToken: 'diagnostic-observations', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  vi.stubGlobal('fetch', async () => json({ ...completedDiagnostic(), invocations: { total: 5, pending: 1, failed: 1, measured: 3, unknown: 1, knownZero: 1 } }));
  render(<ImMessageOperations userId={fixtures.feedback.submittedBy} message={diagnosticMessage()} canReadFeedback={false} canWriteFeedback={false} canReadDiagnostics />);
  fireEvent.click(screen.getByRole('button', { name: '消息诊断' }));
  await screen.findByText('调用总数：5');
  expect(screen.getByText('运行成功，投递另行确认')).toBeVisible();
  expect(screen.getByText('处理完成')).toBeVisible();
  expect(screen.getByText('接受结果未知')).toBeVisible();
  expect(screen.getByText('没有精确的用量关联')).toBeVisible();
  expect(screen.getByText('状态观察：待定 1；失败 1')).toBeTruthy();
  expect(screen.getByText('用量观察：已测量 3；其中明确为零 1；未知 1')).toBeTruthy();
  expect(screen.getByText('状态与用量观察可能重叠，不能相加')).toBeTruthy();
});

it('only offers feedback on visible bot and human answers and reads recovery only when writing', async () => {
  feedbackSession();
  const storage = vi.spyOn(sessionStorage, 'getItem');
  const reads = () => storage.mock.calls.filter(([key]) => key.includes(':feedback:'));
  const request = vi.fn(async () => json([]));
  vi.stubGlobal('fetch', request);
  const view = render(feedbackView());
  expect(reads()).toHaveLength(0);
  for (const role of ['USER', 'SYSTEM', 'HUMAN']) {
    view.rerender(<ImMessageOperations userId={fixtures.feedback.submittedBy} message={parseMessage({ ...fixtures.message, role })} canReadFeedback canWriteFeedback canReadDiagnostics />);
    expect(Boolean(screen.queryByRole('button', { name: '评价回答' }))).toBe(role === 'HUMAN');
  }
  for (const message of [
    { ...fixtures.message, draft: true },
    { ...fixtures.message, content: null, contentStatus: 'UNAVAILABLE' },
    { ...fixtures.message, content: { parts: [{ ...fixtures.message.content.parts[0], kind: 'ACTION', referenceId: '31', text: null }] } }
  ]) {
    view.rerender(<ImMessageOperations userId={fixtures.feedback.submittedBy} message={parseMessage(message)} canReadFeedback canWriteFeedback canReadDiagnostics />);
    expect(screen.queryByRole('button', { name: '评价回答' })).toBeNull();
  }
  view.rerender(feedbackView(true, false));
  expect(request).not.toHaveBeenCalled();
  openFeedback();
  expect(await screen.findByText('暂无评价')).toBeVisible();
  expect(reads()).toHaveLength(0);
  expect(screen.queryByRole('button', { name: '提交评价' })).toBeNull();
  closeDetails();
  view.rerender(feedbackView(false));
  openFeedback();
  expect(reads()).toHaveLength(1);
  expect(request).toHaveBeenCalledTimes(1);
});

it('refreshes feedback on reopen and discards old rows when read permission is removed', async () => {
  feedbackSession();
  const paths: string[] = [];
  vi.stubGlobal('fetch', async (path: string) => {
    paths.push(path);
    return json([{ ...feedback, revision: String(paths.length) }]);
  });
  const view = render(feedbackView());
  openFeedback();
  await screen.findByText(/修订 1/);
  closeDetails();
  openFeedback();
  expect(screen.queryByText(/修订 1/)).toBeNull();
  await screen.findByText(/修订 2/);
  expect(paths).toHaveLength(2);
  expect(paths.every(path => path.endsWith('after=0&limit=20'))).toBe(true);
  view.rerender(feedbackView(false));
  expect(screen.queryByText(/修订 2/)).toBeNull();
  expect(screen.queryByRole('dialog')).toBeNull();
  openFeedback();
  expect(screen.getByRole('button', { name: '提交评价' })).toBeEnabled();
  expect(screen.queryByText(/修订 2/)).toBeNull();
  expect(paths).toHaveLength(2);
});

it('cancels feedback on close and suppresses stale results and empty states after denial', async () => {
  feedbackSession();
  const signals: AbortSignal[] = [];
  let finish!: (r: Response) => void;
  vi.stubGlobal('fetch', async (_path: string, init: RequestInit) => {
    signals.push(init.signal!);
    return signals.length === 1 ? new Promise<Response>(resolve => { finish = resolve; })
      : new Response(JSON.stringify({ success: false, code: 'FORBIDDEN', message: '评价权限已撤销' }), { status: 403 });
  });
  render(feedbackView(true, false));
  openFeedback();
  await waitFor(() => expect(finish).toBeDefined());
  closeDetails();
  expect(signals[0].aborted).toBe(true);
  openFeedback();
  await screen.findByText(/评价权限已撤销/);
  await act(async () => finish(json([feedback])));
  expect(screen.queryByText(/修订 1|暂无评价/)).toBeNull();
  expect(screen.queryByRole('button', { name: '加载更多评价' })).toBeNull();
});

it('keeps the original submission after a mismatched receipt and reloads history only on success', async () => {
  feedbackSession();
  const bodies: string[] = [];
  let reads = 0;
  vi.stubGlobal('fetch', async (_path: string, init: RequestInit) => {
    if (init.method === 'POST') {
      bodies.push(String(init.body));
      return json(bodies.length === 1 ? { ...feedback, messageId: '62' } : feedback);
    }
    reads++;
    return json(bodies.length === 2 ? [feedback] : []);
  });
  render(feedbackView());
  openFeedback();
  await screen.findByText('暂无评价');
  fireEvent.click(screen.getByRole('button', { name: '提交评价' }));
  await screen.findByText('评价结果未知');
  expect(screen.queryByText('评价已提交')).toBeNull();
  expect(reads).toBe(1);
  closeDetails();
  openFeedback();
  await screen.findByText('暂无评价');
  expect(bodies).toHaveLength(1);
  fireEvent.click(screen.getByRole('button', { name: '重试原评价' }));
  await screen.findByText(/满意.*有帮助.*修订 1/);
  expect(bodies).toHaveLength(2);
  expect(bodies[1]).toBe(bodies[0]);
  expect(reads).toBe(3);
});

it('discards diagnostics if the server returns another conversation on a later page', async () => {
  feedbackSession();
  vi.stubGlobal('fetch', async (path: string) => json(path.includes('afterTool=71')
    ? { ...completedDiagnostic(), conversationId: '71' }
    : { ...runningDiagnostic(), tools: { items: [diagnosticTool('71')], nextCursor: '71' } }));
  render(<ImMessageOperations userId={fixtures.feedback.submittedBy} message={diagnosticMessage()} canReadFeedback={false} canWriteFeedback={false} canReadDiagnostics />);
  fireEvent.click(screen.getByRole('button', { name: '消息诊断' }));
  fireEvent.click(await screen.findByRole('button', { name: '加载更多工具调用' }));
  await screen.findByText(/诊断与当前消息不匹配/);
  expect(screen.queryByText(/lookup\.71/)).toBeNull();
  expect(screen.queryByText(/运行：/)).toBeNull();
});

it('aborts on close without forgetting a pending submission or replaying it on reopen', async () => {
  feedbackSession();
  const attempts: RequestInit[] = [];
  let finish!: (r: Response) => void;
  vi.stubGlobal('fetch', async (_path: string, init: RequestInit) => {
    attempts.push(init);
    return attempts.length === 1 ? new Promise<Response>(resolve => { finish = resolve; }) : json(feedback);
  });
  render(feedbackView(false));
  openFeedback();
  fireEvent.click(screen.getByRole('button', { name: '提交评价' }));
  await waitFor(() => expect(finish).toBeDefined());
  closeDetails();
  expect(attempts[0].signal?.aborted).toBe(true);
  openFeedback();
  await act(async () => finish(json(feedback)));
  expect(screen.getByText('评价结果未知')).toBeVisible();
  expect(screen.queryByText('评价已提交')).toBeNull();
  expect(attempts).toHaveLength(1);
  fireEvent.click(screen.getByRole('button', { name: '重试原评价' }));
  await screen.findByText('评价已提交');
  expect(attempts).toHaveLength(2);
  expect(attempts[1].body).toBe(attempts[0].body);
});

it('discards feedback on an unrelated page and never renders a foreign message', async () => {
  feedbackSession();
  vi.stubGlobal('fetch', async (path: string) => json(path.includes('after=0')
    ? [feedback] : [{ ...fixtures.feedback, id: '9007199254740994', revision: '2' }]));
  render(feedbackView(true, false));
  openFeedback();
  await screen.findByText(/修订 1/);
  fireEvent.click(screen.getByRole('button', { name: '加载更多评价' }));
  await screen.findByText(/评价与当前消息不匹配/);
  expect(screen.queryByText(/修订 [12]/)).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: '重新加载评价' }));
  expect(await screen.findByText(/修订 1/)).toHaveFocus();
  expect(screen.queryByText(/修订 2/)).toBeNull();
});

it('does not display feedback from a different user for the same message', async () => {
  feedbackSession();
  vi.stubGlobal('fetch', async () => json([{ ...feedback, submittedBy: '88' }]));
  render(feedbackView(true, false));
  openFeedback();
  await screen.findByText(/评价与当前消息不匹配/);
  expect(screen.queryByText(/修订 1/)).toBeNull();
});

it('distinguishes a known rejection from an unresolved earlier submission', async () => {
  feedbackSession();
  let attempts = 0;
  vi.stubGlobal('fetch', async () => {
    if (++attempts === 2) throw new TypeError('lost');
    return new Response(JSON.stringify({ success: false, message: '本次操作已拒绝', code: 'IM_REQUEST_INVALID' }), { status: 400 });
  });
  render(feedbackView(false));
  openFeedback();
  const submit = () => fireEvent.click(screen.getByRole('button', { name: '提交评价' }));
  submit();
  await screen.findByText(/本次操作已拒绝/);
  expect(screen.queryByText('评价结果未知')).toBeNull();
  submit();
  fireEvent.click(await screen.findByRole('button', { name: '重试原评价' }));
  await screen.findByText(/本次操作已拒绝/);
  expect(screen.getByText('评价结果未知')).toBeVisible();
  closeDetails();
  openFeedback();
  expect(screen.getByRole('button', { name: '重试原评价' })).toBeEnabled();
  expect(attempts).toBe(3);
});

it('keeps damaged feedback until explicit repair without sending it, and keeps unrelated operations', async () => {
  feedbackSession();
  const key = `saasforge.im.controls:${getAuthSessionVersion()}:feedback:${answer.id}`;
  const raw = JSON.stringify({ operationKey: 'invalid key', rating: 'POSITIVE', reason: 'HELPFUL' });
  sessionStorage.setItem(key, raw);
  sessionStorage.setItem(key + '1', 'unrelated');
  const request = vi.fn();
  vi.stubGlobal('fetch', request);
  render(feedbackView(false));
  openFeedback();
  const review = () => fireEvent.click(screen.getByRole('button', { name: '检查核对记录' }));
  expect(screen.queryByRole('button', { name: '提交评价' })).toBeNull();
  review();
  expect(sessionStorage.getItem(key)).toBe(raw);
  fireEvent.click(screen.getByRole('button', { name: '保留并关闭' }));
  expect(sessionStorage.getItem(key)).toBe(raw);
  review();
  fireEvent.click(screen.getByRole('button', { name: '仅清除损坏记录' }));
  expect(await screen.findByRole('button', { name: '提交评价' })).toBeEnabled();
  expect(sessionStorage.getItem(key)).toBeNull();
  expect(sessionStorage.getItem(key + '1')).toBe('unrelated');
  expect(request).not.toHaveBeenCalled();
});

it('defaults a negative rating to a matching reason but preserves a deliberate choice', async () => {
  feedbackSession();
  const request = vi.fn();
  vi.stubGlobal('fetch', request);
  render(feedbackView(false));
  openFeedback();
  const choose = (label: string, value: string) => {
    fireEvent.mouseDown(screen.getByRole('combobox', { name: label }));
    const option = screen.getAllByText(value).find(node => node.classList.contains('ant-select-item-option-content'));
    expect(option).toBeDefined();
    fireEvent.click(option!);
  };
  choose('评价', '不满意');
  expect(within(screen.getByRole('dialog')).getByText('无帮助')).toBeVisible();
  choose('评价原因', '其他');
  choose('评价', '满意');
  expect(within(screen.getByRole('dialog')).getByText('其他')).toBeVisible();
  expect(request).not.toHaveBeenCalled();
});

it.each(['denied', 'different run', 'duplicate tool', 'wrong cursor'])('drops old tools on an unsafe page (%s)', async failure => {
  feedbackSession();
  const data = completedDiagnostic();
  vi.stubGlobal('fetch', async (path: string) => {
    if (path.includes('afterTool=0')) return json({ ...data, tools: { items: [diagnosticTool('71')], nextCursor: '71' } });
    if (failure === 'denied') return new Response(JSON.stringify({ success: false, code: 'FORBIDDEN', message: '诊断权限已撤销' }), { status: 403 });
    return json({
      ...data,
      run: failure === 'different run' ? { ...data.run, id: '99384' } : data.run,
      tools: { items: [diagnosticTool(failure === 'duplicate tool' ? '71' : '72')], nextCursor: failure === 'wrong cursor' ? '71' : null }
    });
  });
  render(<ImMessageOperations userId={fixtures.feedback.submittedBy} message={diagnosticMessage()} canReadFeedback={false} canWriteFeedback={false} canReadDiagnostics />);
  fireEvent.click(screen.getByRole('button', { name: '消息诊断' }));
  fireEvent.click(await screen.findByRole('button', { name: '加载更多工具调用' }));
  await screen.findByText(failure === 'denied' ? /诊断权限已撤销/ : /请刷新后重试/);
  expect(screen.queryByText(/lookup\./)).toBeNull();
  expect(screen.queryByRole('button', { name: /加载.*工具调用/ })).toBeNull();
  await waitFor(() => expect(screen.getByRole('button', { name: '刷新消息诊断' })).toHaveFocus());
});
