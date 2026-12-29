import { createRef } from 'react';
import type { NotificationMqTargetSelectHandle } from './NotificationMqTargetSelect';
import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import { NotificationMqTargetSelect } from './NotificationMqTargetSelect';
const state = vi.hoisted(() => ({ session: 'first' }));
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({ sessionVersion: state.session }) }));
vi.mock('../../shared/api/notificationApi', () => ({ listNotificationDeliveryOptions: vi.fn() }));
import { listNotificationDeliveryOptions } from '../../shared/api/notificationApi';
const options = { mode: 'MQ' as const, canSelectTarget: true, defaultAvailable: true, defaultState: 'AVAILABLE' as const, defaultTarget: { code: 'default-jobs', name: 'Default', brokerType: 'KAFKA', destinationLabel: 'default' },
  selectedTarget: null, items: [{ code: 'rocket-jobs', name: 'Rocket jobs', brokerType: 'ROCKETMQ', destinationLabel: 'notices' }], total: 21, pageNo: 1, pageSize: 20 };
beforeEach(() => { state.session = 'first'; vi.mocked(listNotificationDeliveryOptions).mockReset().mockResolvedValue(options); });
afterEach(cleanup);
it('keeps the selected code and loads bounded server search/pages without emitting changes', async () => {
  const change = vi.fn();
  render(<NotificationMqTargetSelect active value="old-jobs" onChange={change} />);
  expect(await screen.findByText(/old-jobs/)).toBeInTheDocument();
  await waitFor(() => expect(listNotificationDeliveryOptions).toHaveBeenCalledWith(expect.objectContaining({ pageNo: 1, pageSize: 20, selectedCode: 'old-jobs' })));
  fireEvent.mouseDown(screen.getByRole('combobox', { name: 'MQ 发送目标' }));
  expect(await screen.findByText(/Rocket jobs/)).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '下一页' }));
  await waitFor(() => expect(listNotificationDeliveryOptions).toHaveBeenLastCalledWith(expect.objectContaining({ pageNo: 2, pageSize: 20 })));
  expect(change).not.toHaveBeenCalled();
});
it('offers the existing default without explicit use permission and explains THREAD mode', async () => {
  vi.mocked(listNotificationDeliveryOptions).mockResolvedValueOnce({ ...options, canSelectTarget: false, items: [], total: 0 });
  const view = render(<NotificationMqTargetSelect active value={null} />);
  expect(await screen.findByText(/没有指定 MQ 目标的使用权限/)).toBeInTheDocument();
  view.rerender(<NotificationMqTargetSelect active value="old-jobs" identity="thread" />);
  vi.mocked(listNotificationDeliveryOptions).mockResolvedValue({ ...options, mode: 'THREAD', defaultState: 'UNCONFIGURED', defaultAvailable: false, defaultTarget: null, canSelectTarget: false, items: [], total: 0 });
  view.rerender(<NotificationMqTargetSelect active value="old-jobs" identity="thread-next" />);
  expect(await screen.findByText(/没有指定 MQ 目标的使用权限/)).toBeInTheDocument();
  expect(screen.getByText('old-jobs')).toBeInTheDocument();
});
it('discards late success and failure after close or session change and supports explicit retry', async () => {
  let resolve!: (value: typeof options) => void;
  vi.mocked(listNotificationDeliveryOptions).mockImplementationOnce(() => new Promise<typeof options>(done => { resolve = done; }));
  const view = render(<NotificationMqTargetSelect active value={null} />);
  view.rerender(<NotificationMqTargetSelect active={false} value={null} />);
  await act(async () => resolve(options));
  expect(screen.queryByText(/Rocket jobs/)).not.toBeInTheDocument();
  vi.mocked(listNotificationDeliveryOptions).mockRejectedValueOnce(new Error('offline'));
  state.session = 'second';
  view.rerender(<NotificationMqTargetSelect active value={null} />);
  expect(await screen.findByRole('button', { name: '重试加载目标' })).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '重试加载目标' }));
  await waitFor(() => expect(screen.queryByRole('button', { name: '重试加载目标' })).not.toBeInTheDocument());
});

it('ignores an old-session rejection after the new-session query has succeeded', async () => {
  let reject!: (error:Error) => void;
  vi.mocked(listNotificationDeliveryOptions).mockImplementationOnce(() => new Promise<typeof options>((_done,fail) => {reject=fail;}))
    .mockResolvedValue({ ...options, mode:'THREAD',defaultState:'UNCONFIGURED',defaultAvailable:false,defaultTarget:null,canSelectTarget:false,items:[],total:0 });
  const view=render(<NotificationMqTargetSelect active value={null} />);
  state.session='next'; view.rerender(<NotificationMqTargetSelect active value={null} />);
  expect(await screen.findByText(/THREAD/)).toBeInTheDocument();
  await act(async () => reject(new Error('old session')));
  expect(screen.queryByRole('button',{name:'重试加载目标'})).not.toBeInTheDocument();
  expect(screen.getByText(/THREAD/)).toBeInTheDocument();
});

it('shows automatic THREAD without a default while retaining a usable named selection', async () => {
  const handle = createRef<NotificationMqTargetSelectHandle>();
  vi.mocked(listNotificationDeliveryOptions).mockResolvedValue({ ...options, mode: 'THREAD', defaultAvailable: false,
    defaultState: 'UNCONFIGURED', defaultTarget: null, selectedTarget: options.items[0] });
  const change = vi.fn();
  const view = render(<NotificationMqTargetSelect ref={handle} active value={null} onChange={change} />);
  expect(await screen.findByText(/未配置应用默认 MQ/)).toBeInTheDocument();
  expect(() => handle.current!.validate()).not.toThrow();
  expect(screen.getByRole('combobox', { name: 'MQ 发送目标' })).toBeEnabled();
  view.rerender(<NotificationMqTargetSelect ref={handle} active value="rocket-jobs" onChange={change} />);
  await waitFor(() => expect(listNotificationDeliveryOptions).toHaveBeenLastCalledWith(expect.objectContaining({ selectedCode: 'rocket-jobs' })));
  await waitFor(() => expect(() => handle.current!.validate()).not.toThrow());
  expect(change).not.toHaveBeenCalled();
});

it('blocks an unavailable automatic default but permits a valid explicit target and retains it on read failure', async () => {
  const handle = createRef<NotificationMqTargetSelectHandle>();
  vi.mocked(listNotificationDeliveryOptions).mockResolvedValue({ ...options, defaultAvailable: false, defaultState: 'UNAVAILABLE', defaultTarget: null, selectedTarget: options.items[0] });
  const change = vi.fn();
  const view = render(<NotificationMqTargetSelect ref={handle} active value={null} onChange={change} />);
  expect(await screen.findByText(/默认 MQ 目标不可用/)).toBeInTheDocument();
  expect(() => handle.current!.validate()).toThrow();
  view.rerender(<NotificationMqTargetSelect ref={handle} active value="rocket-jobs" onChange={change} />);
  await waitFor(() => expect(() => handle.current!.validate()).not.toThrow());
  vi.mocked(listNotificationDeliveryOptions).mockRejectedValue(new Error('offline'));
  view.rerender(<NotificationMqTargetSelect ref={handle} active identity="offline" value="rocket-jobs" onChange={change} />);
  expect(await screen.findByRole('button', { name: '重试加载目标' })).toBeInTheDocument();
  expect(() => handle.current!.validate()).toThrow();
  expect(screen.getByText('rocket-jobs')).toBeInTheDocument();
  expect(change).not.toHaveBeenCalled();
});

it('keeps the chosen label separate from an empty search and clears the filter independently', async () => {
  const selectedTarget = options.items[0];
  const list = vi.mocked(listNotificationDeliveryOptions).mockResolvedValue({ ...options, selectedTarget });
  const change = vi.fn();
  render(<NotificationMqTargetSelect active value={selectedTarget.code} onChange={change} />);
  const input = screen.getByRole('combobox', { name: 'MQ 发送目标' });
  await screen.findByText('第 1 页 · 21 个目标');
  fireEvent.mouseDown(input);
  list.mockResolvedValueOnce({ ...options, selectedTarget, items: [], total: 0 });
  fireEvent.change(input, { target: { value: 'absent' } });
  expect(await screen.findByText('没有匹配的可用目标')).toBeInTheDocument();
  expect(list).toHaveBeenLastCalledWith({ keyword: 'absent', selectedCode: selectedTarget.code, pageNo: 1, pageSize: 20 });
  expect(screen.getByText('指定 MQ：ROCKETMQ · notices')).toBeInTheDocument();
  expect(screen.queryByRole('option')).not.toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '清除目标筛选' }));
  await screen.findByText('第 1 页 · 21 个目标');
  expect(list).toHaveBeenLastCalledWith({ keyword: undefined, selectedCode: selectedTarget.code, pageNo: 1, pageSize: 20 });
  expect(input).toHaveFocus();
  expect(change).not.toHaveBeenCalled();
});
