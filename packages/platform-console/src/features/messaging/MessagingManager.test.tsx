import { App } from 'antd';
import { act, cleanup, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, expect, it, vi } from 'vitest';
import { MessagingManager } from './MessagingManager';
const state = vi.hoisted(() => ({ allowed: true, session: 'a', list: vi.fn(), mutate: vi.fn(), catalog: vi.fn(), connectionCatalog: vi.fn(), head: vi.fn() }));
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({ sessionVersion: state.session }) }));
vi.mock('../permissions/usePermission', () => ({ usePermission: () => state.allowed }));
vi.mock('../../shared/api/messagingApi', () => ({ listMessaging: state.list, mutateMessaging: state.mutate, getMessagingCatalog: state.catalog.mockResolvedValue({ channels: [], consumers: [], brokers: [] }), getMessagingConnectionCatalog: state.connectionCatalog.mockResolvedValue({ channels: [], consumers: [], brokers: [] }), getMessagingResource: state.head, listMessagingRevisions: vi.fn().mockResolvedValue({ items: [], total: 0 }), getMessagingReferences: vi.fn(), getMessagingObservations: vi.fn(), listMessagingActions: vi.fn(), probeMessaging: vi.fn(), getMessagingDraining: vi.fn() }));
const row = (name: string) => ({ id: '301', owner: { scope: 'APP', appId: '11' }, code: 'main', name, brokerType: 'KAFKA', status: 'ACTIVE', activeRevisionId: '302', latestRevisionNo: '1', versionNo: '2' });
const page = (name: string) => ({ items: [row(name)], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
afterEach(() => { cleanup(); vi.clearAllMocks(); state.allowed = true; state.session = 'a'; });
it('does not read without resource permission', () => {
  state.allowed = false; render(<App><MessagingManager kind="connections" /></App>);
  expect(screen.getByText('无权限查看消息集群连接')).toBeInTheDocument(); expect(state.list).not.toHaveBeenCalled();
});
it('keeps load failure visible with retry', async () => {
  state.list.mockRejectedValue(new Error('bad'));
  render(<App><MessagingManager kind="connections" /></App>);
  expect(await screen.findByText('配置加载失败，请重试。')).toBeInTheDocument();
});
it('discards previous session results', async () => {
  let finish!: (value: ReturnType<typeof page>) => void;
  state.list.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
  const view = render(<App><MessagingManager kind="connections" /></App>);
  await waitFor(() => expect(state.list).toHaveBeenCalledOnce());
  state.session = 'b'; state.list.mockResolvedValue(page('Current Cluster'));
  view.rerender(<App><MessagingManager kind="connections" /></App>);
  expect(await screen.findByText('Current Cluster')).toBeInTheDocument();
  await act(async () => finish(page('Old Cluster')));
  expect(screen.queryByText('Old Cluster')).not.toBeInTheDocument();
});
it('preserves failed input, blocks double submit and confirms dirty close', async () => {
  state.list.mockResolvedValue({ ...page(''), items: [], total: 0 });
  let fail!: (error: Error) => void;
  state.mutate.mockImplementationOnce(() => new Promise((_, reject) => { fail = reject; }));
  const user = userEvent.setup(); render(<App><MessagingManager kind="connections" /></App>);
  await user.click(await screen.findByRole('button', { name: /新增连接/ }));
  const dialog = await screen.findByRole('dialog', { name: '新增连接' });
  await user.type(within(dialog).getByRole('textbox', { name: '配置编码' }), 'new-cluster');
  await user.type(within(dialog).getByRole('textbox', { name: '显示名称' }), 'New Cluster');
  await user.type(within(dialog).getByRole('textbox', { name: '连接地址' }), 'host:9092');
  const save = within(dialog).getByRole('button', { name: /保存草稿/ });
  await user.dblClick(save);
  await waitFor(() => expect(state.mutate).toHaveBeenCalledOnce());
  await act(async () => fail(new Error('failed')));
  expect(await screen.findByText('保存失败，输入已保留，请检查后重试。')).toBeInTheDocument();
  expect(within(dialog).getByRole('textbox', { name: '显示名称' })).toHaveValue('New Cluster');
  await user.click(within(dialog).getByRole('button', { name: /取.*消/ }));
  const matches = await screen.findAllByText('放弃未保存的修改？');
  const confirmation = matches[0].closest('[role="dialog"]');
  expect(confirmation).toBeInTheDocument();
  await user.click(within(confirmation as HTMLElement).getByRole('button', { name: '放弃修改' }));
  await waitFor(() => expect(screen.queryByRole('textbox', { name: '显示名称' })).not.toBeInTheDocument());
});

it('does not allow a late failure to replace a newer session list', async () => {
  let reject!: (reason: Error) => void;
  state.list.mockImplementationOnce(() => new Promise((_, fail) => { reject = fail; }));
  const view = render(<App><MessagingManager kind="connections" /></App>);
  await waitFor(() => expect(state.list).toHaveBeenCalledOnce());
  state.session = 'new'; state.list.mockResolvedValue(page('New Result'));
  view.rerender(<App><MessagingManager kind="connections" /></App>);
  expect(await screen.findByText('New Result')).toBeInTheDocument();
  await act(async () => reject(new Error('late failure')));
  expect(screen.queryByText('配置加载失败，请重试。')).not.toBeInTheDocument();
});

it('opens connection-only creation without requesting binding permission', async () => {
  state.list.mockResolvedValue({ ...page(''), items: [], total: 0 });
  state.catalog.mockRejectedValueOnce(new Error('binding read forbidden'));
  const user = userEvent.setup(); render(<App><MessagingManager kind="connections" /></App>);
  await user.click(await screen.findByRole('button', { name: /新增连接/ }));
  expect(await screen.findByRole('dialog', { name: '新增连接' })).toBeInTheDocument();
  expect(state.connectionCatalog).toHaveBeenCalledWith('APP');
  expect(state.catalog).not.toHaveBeenCalled();
});

it('refreshes the persisted CAS after a rejected cancellation and uses it on retry', async () => {
  const current = { ...row('Jobs'), channelCode: 'async-job', defaultTarget: true, status: 'DISABLED', versionNo: '3' };
  state.list.mockResolvedValue({ ...page('Jobs'), items: [current] });
  state.head.mockResolvedValue(current);
  state.mutate.mockRejectedValueOnce(new Error('CAS conflict')).mockResolvedValue({ ...current, defaultTarget: false, versionNo: '10' });
  const user = userEvent.setup(); render(<App><MessagingManager kind="bindings" /></App>);
  await user.click(await screen.findByRole('button', { name: /详.*情/ }));
  await user.click(await screen.findByRole('button', { name: '取消默认' }));
  const dialog = await screen.findByRole('dialog', { name: /取消默认/ });
  await user.click(within(dialog).getByRole('button', { name: '确认取消默认' }));
  expect(await within(dialog).findByText(/取消默认失败/)).toBeInTheDocument();
  state.head.mockResolvedValue({ ...current, versionNo: '9' });
  await user.click(within(dialog).getByRole('button', { name: '刷新事实' }));
  await waitFor(() => expect(state.head).toHaveBeenCalledTimes(3));
  await user.click(within(dialog).getByRole('button', { name: '确认取消默认' }));
  await waitFor(() => expect(state.mutate).toHaveBeenLastCalledWith('bindings', 'APP', '301', 'clear-default', { versionNo: '9' }));
});
