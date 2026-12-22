import { act, fireEvent, screen } from '@testing-library/react';
import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { clearAuthSession, replaceAuthSession } from '../../shared/api/authSessionStorage';
import { fixtures } from '../../entities/im/fixtures.test-support';
import { parseConversation, parseMember } from '../../entities/im/messages';
import type { ImHistory } from '../../entities/im/readProjections';
import { ApiError } from '../../shared/api/httpClient';
import { imApi } from '../../shared/api/im/imApi';
import { ImHandlerControls } from './ImHandlerControls';
import { selectOption } from './testSelect';

const conversation = parseConversation({ ...fixtures.conversation, id: '21', handlerId: '31', mode: 'HUMAN' });
const handler = parseMember({ ...fixtures.member, id: '41', conversationId: '21', principalId: '31', active: true, handler: true });
const other = { ...handler, id: '42', principalId: '32', displayName: 'Alice' };
const row: ImHistory = {
  id: '9007199254740993', tenantId: '11', sourceAppId: '12', conversationId: '21', actorId: '31',
  action: 'HUMAN_TRANSFERRED', targetId: '32', occurredAt: '2026-09-09 12:00:00'
};
const props = { conversation, members: [handler, other], userId: '31', dispatches: [], messages: [] };
const showHistory = () => fireEvent.click(screen.getByRole('button', { name: '处理人历史' }));

beforeEach(() => {
  replaceAuthSession({
    accessToken: 'handler-fixture', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
    refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001'
  });
});

afterEach(() => {
  clearAuthSession();
  vi.useRealTimers();
  vi.restoreAllMocks();
});

it('distinguishes a pending or partial member list from an ineligible handler', () => {
  const waiting = { ...conversation, mode: 'WAIT_HUMAN' as const, handlerId: null };
  const waitingProps = { ...props, conversation: waiting, onChanged: vi.fn(), members: [other] };
  const ui = render(<ImHandlerControls {...waitingProps} membersLoading />);
  expect(screen.getByText('正在核对处理人资格')).toBeTruthy();
  ui.rerender(<ImHandlerControls {...waitingProps} membersFailed />);
  expect(screen.getByText(/暂时无法核对处理人资格/)).toBeTruthy();
  ui.rerender(<ImHandlerControls {...waitingProps} moreMembers />);
  expect(screen.getByText(/加载更多成员/)).toBeTruthy();
  expect(screen.queryByText(/请管理员/)).toBeNull();
  expect(screen.queryByRole('button', { name: '认领会话' })).toBeNull();
  ui.rerender(<ImHandlerControls {...waitingProps} moreMembers members={[{ ...handler, handler: false }]} />);
  expect(screen.getByText(/请管理员/)).toBeTruthy();
  ui.rerender(<ImHandlerControls {...waitingProps} members={[other, handler]} />);
  expect(screen.getByRole('button', { name: '认领会话' })).toBeEnabled();
});

it('keeps focus through revalidation but leaves an unrelated field alone', async () => {
  vi.spyOn(imApi, 'history').mockResolvedValue([]);
  const refresh = vi.fn();
  vi.spyOn(imApi, 'setMode').mockResolvedValue(conversation);
  const initial = { ...conversation, mode: 'BOT' as const, handlerId: null };
  const controls = (current?: typeof conversation) => <>
    <input aria-label="其他输入" />
    <ImHandlerControls {...props} conversation={current} onChanged={refresh} />
  </>;
  const ui = render(controls(initial));
  const region = screen.getByRole('region', { name: '人工处理' });
  const reveal = vi.fn();
  region.scrollIntoView = reveal;
  const start = screen.getByRole('button', { name: '请求人工处理' });
  start.focus();
  await act(async () => { fireEvent.click(start); });
  ui.rerender(controls());
  expect(reveal).not.toHaveBeenCalled();
  const waiting = { ...initial, mode: 'WAIT_HUMAN' as const };
  ui.rerender(controls(waiting));
  expect(region).toHaveFocus();
  expect(reveal).toHaveBeenCalledTimes(1);
  ui.rerender(controls({ ...waiting }));
  expect(reveal).toHaveBeenCalledTimes(1);
  const otherField = screen.getByLabelText('其他输入');
  otherField.focus();
  await act(async () => { fireEvent.click(screen.getByRole('button', { name: '认领会话' })); });
  expect(refresh).toHaveBeenCalledTimes(2);
  ui.rerender(controls(conversation));
  expect(otherField).toHaveFocus();
  expect(reveal).toHaveBeenCalledTimes(1);
});

it('cancels a closed history request and discards its late response after reopening', async () => {
  let resolve!: (rows: ImHistory[]) => void;
  const pending = new Promise<ImHistory[]>(accept => { resolve = accept; });
  const history = vi.spyOn(imApi, 'history').mockImplementationOnce(() => pending).mockResolvedValue([]);
  render(<ImHandlerControls {...props} onChanged={vi.fn()} />);
  showHistory();
  const signal = history.mock.calls[0][2];
  fireEvent.click(screen.getByRole('button', { name: '关闭处理历史' }));
  expect(signal?.aborted).toBe(true);
  showHistory();
  await screen.findByText('暂无历史');
  await act(async () => { resolve([row]); });
  expect(screen.queryByText(/HUMAN_TRANSFERRED/)).toBeNull();
  expect(history).toHaveBeenCalledTimes(2);
});

it('preserves the exact history cursor and ends on an empty page', async () => {
  const first = Array.from({ length: 20 }, (_, i) => ({ ...row, id: String(BigInt(row.id) + BigInt(i)) }));
  const history = vi.spyOn(imApi, 'history').mockResolvedValueOnce(first).mockResolvedValue([]);
  render(<ImHandlerControls {...props} onChanged={vi.fn()} />);
  showHistory();
  const more = await screen.findByRole('button', { name: '加载更多处理历史' });
  await act(async () => { fireEvent.click(more); });
  expect(history.mock.calls[1][1]).toEqual({ after: first[19].id, limit: 20 });
  expect(screen.queryByRole('button', { name: '加载更多处理历史' })).toBeNull();
  expect(screen.getAllByText(/HUMAN_TRANSFERRED/)).toHaveLength(20);
});

it('distinguishes a failed read from an empty history and continues after a short page', async () => {
  const history = vi.spyOn(imApi, 'history').mockRejectedValueOnce(new Error('暂时离线')).mockResolvedValueOnce([row]).mockResolvedValue([]);
  render(<ImHandlerControls {...props} onChanged={vi.fn()} />);
  showHistory();
  await screen.findByText('暂时离线');
  expect(screen.queryByText('暂无历史')).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: '重新加载处理历史' }));
  await screen.findByText(/HUMAN_TRANSFERRED/);
  expect(screen.queryByText('暂时离线')).toBeNull();
  await act(async () => { fireEvent.click(screen.getByRole('button', { name: '加载更多处理历史' })); });
  expect(history.mock.calls[2][1]).toEqual({ after: row.id, limit: 20 });
  expect(screen.queryByRole('button', { name: '加载更多处理历史' })).toBeNull();
});

it('drops private controls and requests revalidation immediately when history access is denied', async () => {
  vi.spyOn(imApi, 'history').mockRejectedValue(new ApiError('permission', '已失去处理权限', 403));
  const refresh = vi.fn();
  render(<ImHandlerControls {...props} onChanged={refresh} />);
  await act(async () => { showHistory(); });
  expect(refresh).toHaveBeenCalledTimes(1);
  expect(screen.queryByRole('button', { name: '恢复 Agent 处理' })).toBeNull();
  expect(screen.queryByRole('button', { name: '加载更多处理历史' })).toBeNull();
});

it('revalidates only once when a timed out authority probe rejects on abort', async () => {
  vi.useFakeTimers();
  vi.spyOn(imApi, 'history').mockImplementation((_id, _query, signal) => new Promise((_resolve, reject) => {
    signal?.addEventListener('abort', () => reject(new DOMException('Aborted', 'AbortError')));
  }));
  const refresh = vi.fn();
  render(<ImHandlerControls {...props} onChanged={refresh} />);
  await act(async () => { await vi.advanceTimersByTimeAsync(15000); });
  expect(refresh).toHaveBeenCalledTimes(1);
  expect(screen.queryByRole('button', { name: '恢复 Agent 处理' })).toBeNull();
});

it('clears a transfer choice if the member can no longer handle the conversation', async () => {
  const refresh = vi.fn();
  const ui = render(<ImHandlerControls {...props} onChanged={refresh} />);
  await selectOption('转交处理人', /Alice/);
  const transfer = screen.getByRole('button', { name: '确认转交' });
  expect(transfer).toBeEnabled();
  ui.rerender(<ImHandlerControls {...props} members={[handler, { ...other, handler: false }]} onChanged={refresh} />);
  expect(transfer).toBeDisabled();
  ui.rerender(<ImHandlerControls {...props} onChanged={refresh} />);
  expect(transfer).toBeDisabled();
});
