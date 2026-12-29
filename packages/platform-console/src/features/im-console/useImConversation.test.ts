import { act, renderHook } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { parseEvent } from '../../entities/im/events';
import { fixtures } from '../../entities/im/fixtures.test-support';
import { parseConversation, parseDispatch, parseMember, parseMessage } from '../../entities/im/messages';
import { ApiError } from '../../shared/api/httpClient';
import { imAgUi } from '../../shared/api/im/imAgUi';
import { imApi } from '../../shared/api/im/imApi';
import * as stream from '../../shared/api/im/imStream';
import { useImConversation } from './useImConversation';

const detail = parseConversation({ ...fixtures.conversation, id: '21', mode: 'BOT', handlerId: null, activeDispatchId: null });
const member = parseMember({ ...fixtures.member, id: '23', conversationId: detail.id });
const watermark = { conversationId: detail.id, readSequence: '0', latestVisibleSequence: '0', unreadCount: '0' };

function mockConversation() {
  const connect = vi.fn<[stream.ImStreamConsumer], Promise<void>>(() => new Promise(() => {}));
  vi.spyOn(stream, 'createImStreamSession').mockReturnValue({ cursor: () => '0', connect });
  return {
    connect,
    conversation: vi.spyOn(imApi, 'conversation').mockResolvedValue(detail),
    readState: vi.spyOn(imApi, 'readState').mockResolvedValue(watermark),
    members: vi.spyOn(imApi, 'members').mockResolvedValue([member]),
    dispatches: vi.spyOn(imApi, 'dispatches').mockResolvedValue([]),
    messages: vi.spyOn(imAgUi, 'messages').mockResolvedValue([])
  };
}

afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
});

it('marks the boundary only after paging through visible history and drops it on revalidation', async () => {
  const api = mockConversation();
  vi.spyOn(imApi, 'markRead').mockResolvedValue('40');
  const page = (from: number) => Array.from({ length: 20 }, (_, i) => parseMessage({
    ...fixtures.message, conversationId: detail.id, id: String(100 + from + i), sequenceNo: String(from + i)
  }));
  api.messages.mockResolvedValueOnce(page(21)).mockResolvedValueOnce(page(1));
  const { result } = renderHook(() => useImConversation(detail.id));
  await act(async () => {});
  expect(result.current.olderMessages).toBe('available');
  await act(async () => { result.current.loadMessages(); });
  expect(api.messages.mock.calls[1][1]).toEqual({ before: '21', limit: 20 });
  expect(result.current.olderMessages).toBe('start');
  expect(result.current.timeline.messages).toHaveLength(40);
  await act(async () => { result.current.revalidate(); });
  expect(result.current.olderMessages).toBeUndefined();
  expect(result.current.timeline.messages).toHaveLength(0);
});

it('replaces stalled reads immediately on revalidation while keeping the authenticated stream', async () => {
  const api = mockConversation();
  const stalled = () => new Promise<never>(() => {});
  let release!: (members: typeof member[]) => void;
  api.conversation.mockImplementationOnce(stalled);
  api.readState.mockImplementationOnce(stalled);
  api.members.mockImplementationOnce(() => new Promise<typeof member[]>(resolve => { release = resolve; }));
  api.dispatches.mockImplementationOnce(stalled);
  api.messages.mockImplementationOnce(stalled);
  const { result, unmount } = renderHook(() => useImConversation(detail.id));
  const previous = [
    api.conversation.mock.calls[0][1], api.readState.mock.calls[0][1], api.members.mock.calls[0][2],
    api.dispatches.mock.calls[0][2], api.messages.mock.calls[0][2]
  ];
  await act(async () => { result.current.revalidate(); });
  expect(previous.map(signal => signal?.aborted)).toEqual([true, true, true, true, true]);
  expect(api.connect).toHaveBeenCalledTimes(1);
  expect(api.connect.mock.calls[0][0].signal.aborted).toBe(false);
  expect(result.current.conversation).toEqual(detail);
  expect(result.current.members).toEqual([member]);
  expect(result.current.historyLoading).toBe(false);
  expect(result.current.membersLoading).toBe(false);
  await act(async () => { release([{ ...member, id: '25' }]); });
  expect(result.current.members).toEqual([member]);
  unmount();
  expect(api.members.mock.calls[1][2]?.aborted).toBe(true);
  expect(api.connect.mock.calls[0][0].signal.aborted).toBe(true);
});

it('enforces a late denial even when the parallel read-state query already failed', async () => {
  const api = mockConversation();
  let deny!: (error: Error) => void;
  api.readState.mockRejectedValueOnce(new Error('读取状态失败'));
  api.conversation.mockImplementationOnce(() => new Promise<never>((_resolve, reject) => { deny = reject; }));
  const { result } = renderHook(() => useImConversation(detail.id));
  await act(async () => {});
  expect(result.current.error).toBe('读取状态失败');
  await act(async () => { deny(new ApiError('permission', '成员已移除', 403)); });
  expect(result.current.blocked).toBe(true);
  expect(result.current.members).toEqual([]);
  expect(api.connect.mock.calls[0][0].signal.aborted).toBe(true);
});

it('keeps the newest conversation version when an older refresh settles late', async () => {
  const api = mockConversation();
  let finish!: (value: typeof detail) => void;
  api.conversation.mockImplementationOnce(() => new Promise<typeof detail>(resolve => { finish = resolve; }))
    .mockResolvedValue({ ...detail, version: '9007199254740993' });
  const { result } = renderHook(() => useImConversation(detail.id));
  await act(async () => { result.current.refresh(); });
  await act(async () => { finish({ ...detail, version: '9007199254740992' }); });
  expect(result.current.conversation?.version).toBe('9007199254740993');
  expect(api.conversation).toHaveBeenCalledTimes(2);
});

it('batches a burst of queue events into one metadata refresh and drops scheduled work on revalidation', async () => {
  vi.useFakeTimers();
  const api = mockConversation();
  const { result } = renderHook(() => useImConversation(detail.id));
  await act(async () => {});
  const consumer = api.connect.mock.calls[0][0];
  const burst = (start: number) => {
    for (let i = start; i < start + 20; i++) consumer.onEvent(parseEvent({
      ...fixtures.event, cursor: String(i), kind: 'QUEUE', authority: null, text: null, lifecycle: null
    }));
  };
  await act(async () => { burst(1); await vi.advanceTimersByTimeAsync(1); });
  expect(api.conversation).toHaveBeenCalledTimes(2);
  expect(api.readState).toHaveBeenCalledTimes(2);
  expect(api.dispatches).toHaveBeenCalledTimes(2);
  await act(async () => { burst(21); result.current.revalidate(); await vi.advanceTimersByTimeAsync(1); });
  expect(api.conversation).toHaveBeenCalledTimes(3);
  expect(api.readState).toHaveBeenCalledTimes(3);
  expect(api.dispatches).toHaveBeenCalledTimes(3);
});

it('retries a failed queue refresh from the start and rechecks a previously empty tail without duplicating rows', async () => {
  const api = mockConversation();
  const page = Array.from({ length: 20 }, (_, index) => parseDispatch({ ...fixtures.dispatch, id: String(index + 1) }));
  const added = parseDispatch({ ...fixtures.dispatch, id: '21' });
  api.dispatches.mockResolvedValueOnce(page);
  const { result } = renderHook(() => useImConversation(detail.id));
  await act(async () => {});
  await act(async () => { result.current.loadDispatches(); });
  expect(result.current.moreDispatches).toBe(false);
  api.dispatches.mockRejectedValueOnce(new Error('队列暂不可用'));
  await act(async () => { result.current.refresh(); });
  expect(result.current.dispatchesError).toBe('队列暂不可用');
  expect(result.current.dispatchesBusy).toBe(false);
  expect(result.current.dispatches).toEqual(page);
  api.dispatches.mockResolvedValueOnce(page).mockResolvedValueOnce([added]);
  await act(async () => { result.current.loadDispatches(); });
  expect(api.dispatches.mock.calls.map(call => call[1]?.after)).toEqual(['0', '20', '0', '0', '20']);
  expect(result.current.dispatchesError).toBe('');
  expect(result.current.dispatches).toEqual([...page, added]);
  expect(result.current.moreDispatches).toBe(true);
  await act(async () => { result.current.loadDispatches(); });
  expect(api.dispatches.mock.calls.at(-1)?.[1]?.after).toBe('21');
  expect(result.current.moreDispatches).toBe(false);
});
