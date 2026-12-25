import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { decisionResult, fixtures, preview } from '../../entities/im/fixtures.test-support';
import { replaceAuthSession } from '../../shared/api/authSessionStorage';
import { ImActions } from './ImActions';
import { rememberImControl } from './imControlRecovery';

const decision = JSON.stringify({ decision: 'REJECT', reason: '保留原理由' });
const json = (data: unknown) => new Response(JSON.stringify({ success: true, data }), { headers: { 'Content-Type': 'application/json' } });
const click = (name: string | RegExp) => fireEvent.click(screen.getByRole('button', { name }));

beforeEach(() => {
  replaceAuthSession({
    accessToken: 'approval-fixture', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
    refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001'
  });
  sessionStorage.clear();
});
afterEach(() => {
  vi.unstubAllGlobals();
  delete (document as { visibilityState?: string }).visibilityState;
});

function recover() {
  const writes: string[] = [];
  const reads: string[] = [];
  rememberImControl('decision:21', { actionId: fixtures.card.actionId, body: decision });
  vi.stubGlobal('fetch', vi.fn(async (input: string, init?: RequestInit) => {
    if (init?.method === 'POST') { writes.push(String(init.body)); return json(decisionResult); }
    reads.push(input);
    if (input.endsWith('/preview')) return json({ ...preview, canDecide: true });
    return json([fixtures.card]);
  }));
  return { writes, reads };
}

it('does not expose a preview for a different run or enable a decision for that card', async () => {
  const writes: string[] = [];
  const foreign = { ...preview, canDecide: true, detail: { ...preview.detail, approval: { ...preview.detail.approval, runId: '68' } } };
  vi.stubGlobal('fetch', async (path: string, init?: RequestInit) => {
    if (init?.method === 'POST') writes.push(String(init.body));
    return path.endsWith('/preview') ? json(foreign) : json([fixtures.card]);
  });
  render(<ImActions id="21" canDecide onChanged={vi.fn()} />);
  click('审批事项');
  fireEvent.click(await screen.findByRole('button', { name: /查看审批/ }));
  await screen.findByText(/审批记录与当前卡片不匹配/);
  expect(screen.queryByText(preview.capabilityCode)).toBeNull();
  expect(screen.getByRole('button', { name: '批准' })).toBeDisabled();
  expect(writes).toEqual([]);
});

it.each([
  { frozenArgumentDigest: 'changed' }, { versionNo: '12' }, { toolCallId: '33' }
])('rechecks the reviewed version and frozen request before writing (%o)', async change => {
  let previews = 0;
  const writes: string[] = [];
  vi.stubGlobal('fetch', async (path: string, init?: RequestInit) => {
    if (init?.method === 'POST') { writes.push(String(init.body)); return json(decisionResult); }
    if (!path.endsWith('/preview')) return json([fixtures.card]);
    const approval = { ...preview.detail.approval, ...(previews++ ? change : {}) };
    return json({ ...preview, canDecide: true, detail: { ...preview.detail, approval } });
  });
  render(<ImActions id="21" canDecide onChanged={vi.fn()} />);
  click('审批事项');
  fireEvent.click(await screen.findByRole('button', { name: /查看审批/ }));
  await screen.findByText(preview.capabilityCode);
  fireEvent.change(screen.getByRole('textbox', { name: '审批理由' }), { target: { value: '已核对' } });
  click('批准');
  await screen.findByText(/审批内容已变化/);
  expect(writes).toEqual([]);
  expect(screen.queryByText('审批决定已接收')).toBeNull();
});

it('does not confirm a different approval receipt and still requires a read-only check before retry', async () => {
  const writes: string[] = [];
  const changed = vi.fn();
  vi.stubGlobal('fetch', async (path: string, init?: RequestInit) => {
    if (init?.method === 'POST') {
      writes.push(String(init.body));
      return json({ ...decisionResult, detail: { ...decisionResult.detail, approval: { ...decisionResult.detail.approval, approvalId: '71' } } });
    }
    return path.endsWith('/preview') ? json({ ...preview, canDecide: true }) : json([fixtures.card]);
  });
  render(<ImActions id="21" canDecide onChanged={changed} />);
  click('审批事项');
  fireEvent.click(await screen.findByRole('button', { name: /查看审批/ }));
  await screen.findByText(preview.capabilityCode);
  fireEvent.change(screen.getByRole('textbox', { name: '审批理由' }), { target: { value: '保留原理由' } });
  click('拒绝');
  await screen.findByText('审批结果未知，保留原决定');
  expect(screen.queryByText('审批决定已接收')).toBeNull();
  expect(screen.queryByRole('button', { name: '重试原拒绝决定' })).toBeNull();
  click('核对原审批');
  await screen.findByRole('button', { name: '重试原拒绝决定' });
  expect(changed).not.toHaveBeenCalled();
  expect(writes).toEqual([decision]);
});

it.each([false, true])('keeps keyboard focus during approval recheck unless the operator moves it (move: %s)', async move => {
  let resolve!: (response: Response) => void;
  const recheck = new Promise<Response>(done => { resolve = done; });
  let reviewed = false;
  const writes: string[] = [];
  vi.stubGlobal('fetch', async (path: string, init?: RequestInit) => {
    if (init?.method === 'POST') {
      writes.push(String(init.body));
      throw new TypeError('Lost receipt');
    }
    if (!path.endsWith('/preview')) return json([fixtures.card]);
    if (reviewed) return recheck;
    reviewed = true;
    return json({ ...preview, canDecide: true });
  });
  render(<ImActions id="21" canDecide onChanged={vi.fn()} />);
  click('审批事项');
  fireEvent.click(await screen.findByRole('button', { name: /查看审批/ }));
  await screen.findByText(preview.capabilityCode);
  fireEvent.change(screen.getByRole('textbox', { name: '审批理由' }), { target: { value: '保留原理由' } });
  const reject = screen.getByRole('button', { name: '拒绝' });
  reject.focus();
  fireEvent.click(reject);
  expect(await screen.findByText('正在核对审批内容')).toHaveFocus();
  expect(writes).toEqual([]);
  const close = screen.getByRole('button', { name: '关闭审批预览' });
  if (move) close.focus();
  await act(async () => { resolve(json({ ...preview, canDecide: true })); });
  const check = await screen.findByRole('button', { name: '核对原审批' });
  expect(move ? close : check).toHaveFocus();
  expect(writes).toEqual([decision]);
});

it('only repairs a damaged local decision after explicit confirmation, without contacting the server', () => {
  rememberImControl('decision:21', { actionId: fixtures.card.actionId, body: 'damaged sensitive contents' });
  const request = vi.fn();
  vi.stubGlobal('fetch', request);
  render(<ImActions id="21" canDecide onChanged={vi.fn()} />);
  expect(screen.queryByText(/damaged sensitive/)).toBeNull();
  click('检查核对记录');
  click('仅清除损坏记录');
  expect(screen.queryByRole('button', { name: '检查核对记录' })).toBeNull();
  expect(screen.getByRole('button', { name: '审批事项' })).toBeEnabled();
  expect(request).not.toHaveBeenCalled();
});

it('checks an unused approval without submitting until the operator explicitly retries the original decision', async () => {
  const { writes, reads } = recover();
  const changed = vi.fn();
  render(<ImActions id="21" canDecide onChanged={changed} />);
  await act(async () => { click('核对原审批'); });
  expect(writes).toEqual([]);
  expect(reads[0]).toContain('after=9007199254740992');
  expect(reads[0]).toContain('limit=1');
  await screen.findByText(preview.capabilityCode);
  expect(screen.getByText('保留原理由')).toBeTruthy();
  expect(screen.queryByRole('button', { name: '批准' })).toBeNull();
  click('重试原拒绝决定');
  await screen.findByText('审批决定已接收');
  expect(reads.filter(url => url.endsWith('/preview'))).toHaveLength(2);
  expect(writes).toEqual([decision]);
  expect(changed).toHaveBeenCalledTimes(1);
});

it('allows a read-only user to leave and resume an unknown approval without reissuing it', async () => {
  const { writes } = recover();
  render(<ImActions id="21" canDecide={false} onChanged={vi.fn()} />);
  await act(async () => { click('核对原审批'); });
  expect(writes).toEqual([]);
  expect(screen.queryByRole('button', { name: '重试原拒绝决定' })).toBeNull();
  click('稍后核对');
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  click('继续核对审批');
  await screen.findByRole('button', { name: '核对原审批' });
  expect(screen.queryByRole('textbox', { name: '审批理由' })).toBeNull();
  expect(writes).toEqual([]);
});

it('aborts a preview when hidden and never restores the stale result after becoming visible', async () => {
  let resolve!: (response: Response) => void;
  let first: AbortSignal | undefined;
  vi.stubGlobal('fetch', vi.fn(async (path: string, init?: RequestInit) => {
    if (!path.endsWith('/preview')) return json([fixtures.card]);
    if (first) return json({ ...preview, capabilityCode: 'fresh-preview' });
    first = init?.signal ?? undefined;
    return new Promise<Response>(accept => { resolve = accept; });
  }));
  render(<ImActions id="21" canDecide onChanged={vi.fn()} />);
  click('审批事项');
  fireEvent.click(await screen.findByRole('button', { name: /查看审批/ }));
  await waitFor(() => expect(first).toBeDefined());
  expect(screen.getByText('正在核对审批内容')).toHaveAttribute('role', 'status');
  fireEvent.change(screen.getByRole('textbox', { name: '审批理由' }), { target: { value: '等待核对' } });
  expect(screen.getByRole('button', { name: '拒绝' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '批准' })).toBeDisabled();
  function visibility(state: string) {
    Object.defineProperty(document, 'visibilityState', { configurable: true, value: state });
    act(() => { document.dispatchEvent(new Event('visibilitychange')); });
  }
  visibility('hidden');
  expect(first?.aborted).toBe(true);
  visibility('visible');
  await screen.findByText('fresh-preview');
  expect(screen.queryByText('正在核对审批内容')).not.toBeInTheDocument();
  await act(async () => { resolve(json(preview)); });
  expect(screen.queryByText(preview.capabilityCode)).toBeNull();
  expect(screen.getByText('fresh-preview')).toBeTruthy();
});

it('does not commit a decision after the tab was hidden during the final eligibility read', async () => {
  let complete!: (response: Response) => void;
  let previews = 0;
  const writes: string[] = [];
  vi.stubGlobal('fetch', vi.fn(async (path: string, init?: RequestInit) => {
    if (init?.method === 'POST') { writes.push(String(init.body)); return json(decisionResult); }
    if (!path.endsWith('/preview')) return json([fixtures.card]);
    if (++previews === 2) return new Promise<Response>(resolve => { complete = resolve; });
    return json({ ...preview, canDecide: true });
  }));
  render(<ImActions id="21" canDecide onChanged={vi.fn()} />);
  click('审批事项');
  fireEvent.click(await screen.findByRole('button', { name: /查看审批/ }));
  await screen.findByText(preview.capabilityCode);
  fireEvent.change(screen.getByRole('textbox', { name: '审批理由' }), { target: { value: '同意' } });
  click('批准');
  await waitFor(() => expect(previews).toBe(2));
  Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'hidden' });
  act(() => { document.dispatchEvent(new Event('visibilitychange')); });
  Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'visible' });
  act(() => { document.dispatchEvent(new Event('visibilitychange')); });
  await act(async () => { complete(json({ ...preview, canDecide: true })); });
  expect(writes).toEqual([]);
});
