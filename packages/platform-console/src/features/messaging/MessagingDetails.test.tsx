import { App } from 'antd';
import { cleanup, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, expect, it, vi } from 'vitest';
import { MessagingDetails } from './MessagingDetails';
import type { MessagingResource, MessagingRevision } from '../../entities/messaging/types';
import { getMessagingResource, getMessagingReferences, listMessagingActions, listMessagingRevisions } from '../../shared/api/messagingApi';
const state = vi.hoisted(() => ({ head: {} }));
vi.mock('../permissions/usePermission', () => ({ usePermission: () => true }));
vi.mock('../../shared/api/messagingApi', () => ({
  getMessagingResource: vi.fn().mockImplementation(() => Promise.resolve(state.head)),
  listMessagingRevisions: vi.fn().mockResolvedValue({ items: [{ id: '302', revisionNo: '1', createdAt: '2026-11-06T08:30:00Z', credentialConfigured: false, settings: { brokerType: 'KAFKA', endpoints: ['host:9092'], timeout: 'PT3S' } }], total: 1 }),
  listMessagingActions: vi.fn().mockResolvedValue({ items: [], total: 0 }),
  getMessagingReferences: vi.fn().mockResolvedValue({ pendingOutbox: '0', retainedTaskTargets: '0', activeSubscriptions: '0', brokerBacklog: 'UNKNOWN' }),
  getMessagingDraining: vi.fn(), getMessagingObservations: vi.fn(), probeMessaging: vi.fn()
}));
afterEach(() => { cleanup(); vi.clearAllMocks(); vi.unstubAllGlobals(); });
it('can reactivate a disabled resource at its retained current revision', async () => {
  const head: MessagingResource = { id: '301', owner: { scope: 'APP', appId: '1' }, name: 'Cluster', code: 'main', status: 'DISABLED', activeRevisionId: '302', versionNo: '3', latestRevisionNo: '1' };
  state.head = head; const action = vi.fn().mockResolvedValue(undefined); const user = userEvent.setup();
  render(<App><MessagingDetails kind="connections" scope="APP" resource={head} pending={false} onClose={() => {}} onReload={() => {}} onEdit={() => {}} onAction={action} /></App>);
  await user.click(await screen.findByRole('button', { name: /激.*活/ }));
  const confirm = await screen.findByRole('tooltip');
  await user.click(within(confirm).getByRole('button', { name: /激.*活/ }));
  expect(action).toHaveBeenCalledWith('activate', '302');
});

it('explicitly cancels a disabled default with confirmation, pending lock and retry after failure', async () => {
  const head: MessagingResource = { id: '301', owner: { scope: 'APP', appId: '1' }, name: 'Jobs', code: 'jobs', status: 'DISABLED', defaultTarget: true, channelCode: 'async-job', activeRevisionId: '302', versionNo: '3', latestRevisionNo: '1' };
  state.head = head;
  let reject!: (error: Error) => void;
  const action = vi.fn().mockImplementationOnce(() => new Promise<void>((_resolve, fail) => { reject = fail; })).mockResolvedValue(undefined);
  const user = userEvent.setup();
  render(<App><MessagingDetails kind="bindings" scope="APP" resource={head} pending={false} onClose={() => {}} onReload={() => {}} onEdit={() => {}} onAction={action} /></App>);
  await user.click(await screen.findByRole('button', { name: '取消默认' }));
  let dialog = await screen.findByRole('dialog', { name: /取消默认/ });
  expect(within(dialog).getByText(/未指定目标的新通知将使用后台线程/)).toBeInTheDocument();
  await user.click(within(dialog).getByRole('button', { name: /^取\s*消$/ }));
  expect(action).not.toHaveBeenCalled();
  await user.click(screen.getByRole('button', { name: '取消默认' }));
  dialog = await screen.findByRole('dialog', { name: /取消默认/ });
  await user.click(within(dialog).getByRole('button', { name: '确认取消默认' }));
  expect(within(dialog).getByRole('button', { name: /^取\s*消$/ })).toBeDisabled();
  expect(action).toHaveBeenCalledTimes(1);
  reject(new Error('version conflict'));
  expect(await within(dialog).findByText(/取消默认失败/)).toBeInTheDocument();
  const retry = await within(dialog).findByRole('button', { name: '确认取消默认' });
  await waitFor(() => expect(retry).toBeEnabled());
  await user.click(retry);
  expect(action).toHaveBeenNthCalledWith(2, 'clear-default');
});

const cluster: MessagingResource = {
  id: '301', owner: { scope: 'APP', appId: '1' }, name: '测试集群', code: 'test', status: 'ACTIVE',
  activeRevisionId: '302', versionNo: '3', latestRevisionNo: '21'
};

function showDetails(onAction = vi.fn().mockResolvedValue(undefined)) {
  return render(
    <App><MessagingDetails kind="connections" scope="APP" resource={cluster} pending={false}
      onClose={vi.fn()} onReload={vi.fn()} onEdit={vi.fn()} onAction={onAction} /></App>
  );
}

it('paginates only the visible history and retries a failed tab without discarding the revision page', async () => {
  vi.stubGlobal('innerWidth', 375);
  state.head = cluster;
  const user = userEvent.setup();
  const revision = (index: number): MessagingRevision => ({
    owner: cluster.owner, id: String(302 + index), revisionNo: String(index + 1), changedBy: '13',
    createdAt: '2026-11-06T08:30:00Z', settings: { brokerType: 'KAFKA', endpoints: ['host:9092'], timeout: 'PT3S' }
  });
  const info = { total: 21, pageSize: 20, totalPages: 2 };
  vi.mocked(listMessagingRevisions)
    .mockResolvedValueOnce({ ...info, items: Array.from({ length: 20 }, (_, i) => revision(i)), pageNo: 1, hasNext: true })
    .mockResolvedValueOnce({ ...info, items: [revision(20)], pageNo: 2, hasNext: false });
  vi.mocked(listMessagingActions).mockRejectedValueOnce(new Error('unavailable'));
  const view = showDetails();
  await screen.findByText('修订 1');
  expect(listMessagingActions).not.toHaveBeenCalled();
  const next = view.baseElement.querySelector('.ant-pagination-next') as HTMLElement;
  await user.click(next);
  expect(await screen.findByText('修订 21')).toBeVisible();
  expect(listMessagingRevisions).toHaveBeenLastCalledWith('connections', 'APP', '301', { pageNo: 2, pageSize: 20 });
  await user.click(screen.getByRole('tab', { name: '动作历史' }));
  expect(await screen.findByText('动作历史加载失败，请重试。')).toBeVisible();
  await user.click(screen.getByRole('button', { name: /重\s*试/ }));
  expect(await screen.findByText('暂无动作历史')).toBeVisible();
  await user.click(screen.getByRole('tab', { name: '不可变修订' }));
  expect(await screen.findByText('修订 21')).toBeVisible();
  expect(listMessagingRevisions).toHaveBeenCalledTimes(2);
  expect(listMessagingActions).toHaveBeenCalledTimes(2);
  expect(getMessagingResource).toHaveBeenCalledOnce();
  expect(getMessagingReferences).toHaveBeenCalledOnce();
});

it('keeps the detail open and disables changes when the returned resource belongs to a different app', async () => {
  const user = userEvent.setup();
  state.head = { ...cluster, owner: { scope: 'APP', appId: '2' }, name: '另一应用' };
  showDetails();
  expect(await screen.findByText('详情加载失败，请重试。')).toBeVisible();
  expect(screen.queryByText('另一应用')).toBeNull();
  expect(screen.getByRole('button', { name: /停\s*用/ })).toBeDisabled();
  state.head = cluster;
  await user.click(screen.getByRole('button', { name: /重\s*试/ }));
  expect(screen.getByRole('button', { name: /停\s*用/ })).toBeEnabled();
});

it('shows a failed operation inside the open drawer and lets the user refresh there', async () => {
  const action = vi.fn().mockRejectedValueOnce(new Error('conflict'));
  state.head = cluster;
  const user = userEvent.setup();
  showDetails(action);
  await screen.findByText('修订 1');
  await user.click(screen.getByRole('button', { name: /停\s*用/ }));
  const confirmation = await screen.findByRole('tooltip');
  await user.click(within(confirmation).getByRole('button', { name: /确\s*认/ }));
  const drawer = within(screen.getByRole('dialog', { name: '测试集群详情' }));
  expect(await drawer.findByText(/配置操作失败/)).toBeVisible();
  expect(action).toHaveBeenCalledOnce();
  expect(action).toHaveBeenCalledWith('disable', undefined);
});
