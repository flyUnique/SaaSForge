import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { FileParseDeliverySubscriptionManager } from './FileParseDeliverySubscriptionManager';

const fixture = vi.hoisted(() => ({
  permissions: new Set<string>(),
  tenantId: '9',
  scope: 'ALL',
  credentialScope: 'ALL',
  switching: false,
  list: vi.fn(),
  update: vi.fn(),
  create: vi.fn(),
  credentials: vi.fn(),
  credential: vi.fn()
}));
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({
  sessionVersion: 'session-a', rolesSet: new Set(), isSwitchingTenant: fixture.switching,
  me: { app: { appId: '2' }, principal: { principalId: '31' }, tenant: { tenantId: fixture.tenantId, tenantType: 'ADMIN' },
    dataScopes: [{ resourceCode: 'file-parsing:delivery-subscription', scopeType: fixture.scope },
      { resourceCode: 'credential:record', scopeType: fixture.credentialScope }] }
}) }));
vi.mock('../permissions/usePermission', () => ({
  usePermission: (permissions: string[], mode = 'all') => mode === 'all'
    ? permissions.every(permission => fixture.permissions.has(permission))
    : permissions.some(permission => fixture.permissions.has(permission))
}));
vi.mock('../../shared/api/fileParseDeliveryApi', () => ({
  listFileParseDeliverySubscriptions: fixture.list,
  updateFileParseDeliverySubscription: fixture.update,
  createFileParseDeliverySubscription: fixture.create
}));
vi.mock('../../shared/api/credentialApi', () => ({ listCredentials: fixture.credentials, getCredential: fixture.credential }));

const credentialId = '9007199254740993123';
const row = {
  id: '9007199254740993101',
  code: 'parse-result',
  endpoint: 'https://callback.example.com/wire',
  eventKinds: ['CANDIDATE_READY'],
  active: true,
  allowLoopbackHttp: false,
  versionNo: '9007199254740993102',
  bound: true,
  credentialId
};

beforeEach(() => {
  vi.resetAllMocks();
  Object.assign(fixture, { tenantId: '9', scope: 'ALL', credentialScope: 'ALL', switching: false });
  fixture.permissions = new Set(['file-parsing:delivery-subscription:read']);
  fixture.list.mockResolvedValue({ items: [row], total: 1, pageNo: 1, pageSize: 20 });
  const choice = { id: credentialId, kind: 'SIGNING_KEY', name: '原生 HMAC 样例', status: 'ACTIVE' };
  fixture.credentials.mockResolvedValue({ items: [choice], hasNext: false });
  fixture.credential.mockResolvedValue(choice);
});

it('shows subscriptions to a reader and keeps credential options behind separate grants', async () => {
  renderWithDesign(<FileParseDeliverySubscriptionManager />);
  expect(await screen.findByText(row.code)).toBeInTheDocument();
  expect(fixture.list).toHaveBeenCalledWith({ pageNo: 1, pageSize: 20 }, expect.any(AbortSignal));
  expect(screen.queryByRole('button', { name: /新增订阅|编\s*辑/ })).not.toBeInTheDocument();
  expect(fixture.credentials).not.toHaveBeenCalled();
});

function grantWrite() {
  for (const permission of ['file-parsing:delivery-subscription:write', 'credential:record:read',
    'credential:binding:write', 'credential:material:use']) fixture.permissions.add(permission);
}

it.each(['scope', 'switch'])('does not list or edit subscriptions during %s restrictions', reason => {
  grantWrite();
  fixture.scope = reason === 'scope' ? 'SELF' : 'ALL';
  fixture.switching = reason === 'switch';
  renderWithDesign(<FileParseDeliverySubscriptionManager />);
  expect(screen.getByText('无权限查看完成订阅')).toBeInTheDocument();
  expect(screen.getByRole('heading', { level: 1, name: '文件解析完成订阅' })).toBeVisible();
  expect(screen.queryByRole('button', { name: '新增完成订阅' })).not.toBeInTheDocument();
  expect(fixture.list).not.toHaveBeenCalled();
  expect(fixture.credentials).not.toHaveBeenCalled();
});

it('cancels an old tenant read and ignores a late page even with the same session version', async () => {
  let finish!: (response: unknown) => void;
  fixture.list.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }))
    .mockResolvedValueOnce({ items: [{ ...row, code: 'new-tenant' }], total: 1, pageNo: 1, pageSize: 20 });
  const view = renderWithDesign(<FileParseDeliverySubscriptionManager />);
  await waitFor(() => expect(fixture.list).toHaveBeenCalledOnce());
  fixture.tenantId = '10';
  view.rerender(<FileParseDeliverySubscriptionManager />);
  expect(await screen.findByText('new-tenant')).toBeInTheDocument();
  expect(fixture.list.mock.calls[0][1].aborted).toBe(true);
  await act(async () => finish({ items: [row], total: 1, pageNo: 1, pageSize: 20 }));
  expect(screen.queryByText(row.code)).not.toBeInTheDocument();
});

it('closes the editor when credential access narrows and does not reopen it automatically', async () => {
  grantWrite();
  const view = renderWithDesign(<FileParseDeliverySubscriptionManager />);
  await userEvent.click(await screen.findByRole('button', { name: /编\s*辑/ }));
  await waitFor(() => expect(fixture.credentials).toHaveBeenCalledOnce());
  fixture.credentialScope = 'SELF';
  view.rerender(<FileParseDeliverySubscriptionManager />);
  expect(screen.queryByRole('button', { name: /新增订阅|编\s*辑/ })).not.toBeInTheDocument();
  await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  fixture.credentialScope = 'ALL';
  view.rerender(<FileParseDeliverySubscriptionManager />);
  await screen.findByRole('button', { name: /编\s*辑/ });
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  expect(fixture.update).not.toHaveBeenCalled();
});

it('uses the tenant signing selector and submits the full subscription CAS unchanged', async () => {
  grantWrite();
  fixture.update.mockResolvedValue(row);
  const user = userEvent.setup();
  renderWithDesign(<FileParseDeliverySubscriptionManager />);
  await user.click(await screen.findByRole('button', { name: /编\s*辑/ }));
  const dialog = await screen.findByRole('dialog', { name: '编辑完成订阅' });
  expect(within(dialog).queryByRole('switch', { name: '允许本机回环 HTTP' })).not.toBeInTheDocument();
  expect(within(dialog).getByRole('textbox', { name: '订阅编码' })).toBeDisabled();
  await waitFor(() => expect(fixture.credentials).toHaveBeenCalledWith(
    expect.objectContaining({ kind: 'SIGNING_KEY', status: 'ACTIVE' }), 'tenant', expect.any(AbortSignal)));
  const address = within(dialog).getByRole('textbox', { name: '投递地址' });
  await user.clear(address);
  await user.type(address, 'https://callback.example.com/v2');
  await user.click(within(dialog).getByRole('button', { name: /保\s*存/ }));
  await waitFor(() => expect(fixture.update).toHaveBeenCalledWith(row.id, {
    endpoint: 'https://callback.example.com/v2', eventKinds: ['CANDIDATE_READY'],
    active: true, versionNo: row.versionNo, credentialId
  }));
});
