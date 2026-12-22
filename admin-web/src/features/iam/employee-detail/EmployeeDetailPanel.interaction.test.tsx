import { act, fireEvent, screen, waitFor, within, cleanup } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../../../packages/platform-console/src/test-support/renderWithDesign';
import { AuthProvider } from '../../auth/AuthProvider';
import { clearAuthMeSession } from '../../auth/authMeSessionStorage';
import { clearAuthSession, setAuthSession } from '../../../shared/api/authSessionStorage';
import * as authApi from '../../../shared/api/authApi';
import * as iamApi from '../../../shared/api/iamApi';
import { usePermission } from '../../permissions/usePermission';
import { RoleUsersTab } from '../role-detail/RoleUsersTab';
import { EmployeeDetailPanel } from './EmployeeDetailPanel';

beforeEach(() => {
  setAuthSession({ accessToken: 'fixture-session', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  vi.spyOn(authApi, 'fetchAuthMe').mockResolvedValue({ app: { appId: '2', appCode: 'platform', appName: '平台', appVersion: '0' }, dataScopes: [], tenant: { tenantId: '9', tenantCode: 'admin', tenantName: '管理租户', tenantType: 'ADMIN', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: '管理员', userType: 'INTERNAL' }, roleCodes: [], permissionCodes: ['iam:user:update', 'iam:org:update', 'iam:org:delete', 'iam:user:grant-role'], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const });
  vi.spyOn(iamApi, 'getEmployeeDetail').mockImplementation(async userId => ({
    employee: { userId, username: `employee-${userId}`, displayName: `员工${userId}`, status: 'ACTIVE', organizationMemberships: [] }, roles: []
  }));
});
afterEach(() => { cleanup(); clearAuthSession(); clearAuthMeSession(); vi.restoreAllMocks(); });
function subject(id: string) { return <AuthProvider><EmployeeDetailPanel userId={id} onBack={vi.fn()} /></AuthProvider>; }
async function edit() {
  await userEvent.click(await screen.findByRole('button', { name: '编辑员工' }));
  return screen.getByRole('dialog', { name: '编辑员工' });
}
it('retains a changed employee through dirty cancellation and failed pending save', async () => {
  let reject!: (error: Error) => void;
  const save = vi.spyOn(iamApi, 'updateEmployee').mockImplementation(() => new Promise<Awaited<ReturnType<typeof iamApi.updateEmployee>>>((_, fail) => { reject = fail; }));
  renderWithDesign(subject('1001'));
  const dialog = await edit();
  fireEvent.change(within(dialog).getByLabelText('姓名'), { target: { value: '未保存员工' } });
  await userEvent.click(within(dialog).getByRole('button', { name: /取\s*消|Cancel/ }));
  await userEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
  expect(within(dialog).getByLabelText('姓名')).toHaveValue('未保存员工');
  const submit = within(dialog).getByRole('button', { name: /确\s*定|OK/ });
  act(() => { fireEvent.click(submit); fireEvent.click(submit); });
  await waitFor(() => expect(save).toHaveBeenCalledOnce());
  expect(within(dialog).getByRole('button', { name: /取\s*消|Cancel/ })).toBeDisabled();
  fireEvent.keyDown(dialog, { key: 'Escape', keyCode: 27 });
  expect(dialog).toBeInTheDocument();
  await act(async () => reject(new Error('save unavailable')));
  expect(await within(dialog).findByRole('alert')).toHaveTextContent('保存失败');
  expect(within(dialog).getByLabelText('姓名')).toHaveValue('未保存员工');
});
it('ignores a late save after the employee owner changes and a new editor opens', async () => {
  let finish!: () => void;
  vi.spyOn(iamApi, 'updateEmployee').mockImplementation(() => new Promise<Awaited<ReturnType<typeof iamApi.updateEmployee>>>(resolve => { finish = () => resolve({ userId: '1001', tenantId: '9', userType: 'INTERNAL', displayName: '旧会话修改', status: 'ACTIVE', createdAt: '', updatedAt: '' }); }));
  const view = renderWithDesign(subject('1001'));
  let dialog = await edit();
  fireEvent.change(within(dialog).getByLabelText('姓名'), { target: { value: '旧会话修改' } });
  await userEvent.click(within(dialog).getByRole('button', { name: /确\s*定|OK/ }));
  view.rerender(subject('1002'));
  await screen.findAllByText('员工1002');
  dialog = await edit();
  fireEvent.change(within(dialog).getByLabelText('姓名'), { target: { value: '新会话修改' } });
  await act(async () => finish());
  expect(within(dialog).getByLabelText('姓名')).toHaveValue('新会话修改');
  expect(iamApi.getEmployeeDetail).toHaveBeenCalledTimes(2);
});

it.each(['role', 'department', 'delete'].flatMap(kind => ['success', 'failure'].map(outcome => ({ kind, outcome }))))('blocks pending $kind close and isolates late $outcome after departure', async ({ kind, outcome }) => {
  let reject!: (error: Error) => void;
  const apiName = kind === 'role' ? 'addRoleUsers' : kind === 'department' ? 'assignOrgMember' : 'deleteEmployee';
  let finish!: () => void;
  const save = vi.spyOn(iamApi, apiName).mockImplementation(() => new Promise<never>((resolve, fail) => { finish = () => resolve(undefined as never); reject = fail; }));
  vi.spyOn(iamApi, 'listRoles').mockResolvedValue([{ tenantId: '9', roleId: '501', roleName: 'Operator', roleCode: 'operator', userType: 'INTERNAL', status: 'ACTIVE', createdAt: '', updatedAt: '' }]);
  vi.spyOn(iamApi, 'listOrgUnits').mockResolvedValue([{ tenantId: '9', orgCode: 'rd', path: '/601/', level: 1, sortNo: 0, createdAt: '', updatedAt: '', orgId: '601', orgName: '研发部', orgType: 'DEPARTMENT', status: 'ACTIVE' }]);
  vi.spyOn(iamApi, 'listOrgPositions').mockResolvedValue([]);
  const view = renderWithDesign(subject('1001'));
  await screen.findByRole('button', { name: '编辑员工' });
  if (kind === 'role') await userEvent.click(screen.getByRole('tab', { name: '角色' }));
  if (kind === 'department') await userEvent.click(screen.getByRole('tab', { name: '部门' }));
  const title = kind === 'role' ? '新增角色' : kind === 'department' ? '新增部门' : '删除员工';
  await userEvent.click(screen.getByRole('button', { name: title }));
  const pending = await screen.findByRole('dialog', { name: title });
  if (kind === 'department') {
    await userEvent.click(within(pending).getByRole('combobox', { name: '部门' }));
    await userEvent.click(await screen.findByText('研发部'));
  }
  if (kind === 'role') {
    expect(within(pending).getByRole('button', { name: '授予角色' })).toBeDisabled();
    await userEvent.click(within(pending).getByRole('combobox', { name: '角色' }));
    await userEvent.click(await screen.findByText('operator · Operator'));
  }
  await userEvent.click(within(pending).getByRole('button', { name: kind === 'role' ? '授予角色' : /确\s*定|OK/ }));
  await waitFor(() => expect(save).toHaveBeenCalledOnce());
  expect(within(pending).getByRole('button', { name: /取\s*消|Cancel/ })).toBeDisabled();
  fireEvent.keyDown(pending, { key: 'Escape', keyCode: 27 });
  expect(pending).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '编辑员工', hidden: true }));
  expect(screen.queryByRole('dialog', { name: '编辑员工' })).not.toBeInTheDocument();
  view.rerender(subject('1002'));
  await screen.findAllByText('员工1002');
  const next = await edit();
  fireEvent.change(within(next).getByLabelText('姓名'), { target: { value: '新编辑' } });
  await act(async () => outcome === 'success' ? finish() : reject(new Error('old owner failure')));
  expect(within(next).getByLabelText('姓名')).toHaveValue('新编辑');
  expect(screen.queryByText(/角色新增失败|部门新增失败|员工停用失败/)).not.toBeInTheDocument();
  expect(iamApi.getEmployeeDetail).toHaveBeenCalledTimes(2);
});

function RoleSubject({ id }: { id: string }) {
  const allowed = usePermission(['iam:user:grant-role']);
  return <RoleUsersTab roleId={id} canGrantRole={allowed} />;
}
it.each(['success', 'failure'])('owns pending role users across role departure and late %s', async outcome => {
  const empty = { items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false };
  vi.spyOn(iamApi, 'listRoleUsers').mockResolvedValue(empty);
  vi.spyOn(iamApi, 'listAssignableRoleUsers').mockResolvedValue({ ...empty, total: 1, items: [{ userId: '1001', username: 'employee', displayName: '待添加员工', userType: 'INTERNAL', status: 'ACTIVE' }] });
  let finish!: () => void;
  let fail!: (error: Error) => void;
  const save = vi.spyOn(iamApi, 'addRoleUsers').mockImplementation(() => new Promise<void>((resolve, reject) => { finish = resolve; fail = reject; }));
  const subject = (id: string) => <AuthProvider><RoleSubject id={id} /></AuthProvider>;
  const view = renderWithDesign(subject('501'));
  const recipientName = '待添加员工 · employee';
  await userEvent.click(await screen.findByRole('button', { name: '添加用户' }));
  const dialog = screen.getByRole('dialog', { name: '添加角色用户' });
  await userEvent.click(await within(dialog).findByRole('checkbox', { name: recipientName }));
  await userEvent.click(within(dialog).getByRole('button', { name: '确认授权' }));
  await waitFor(() => expect(save).toHaveBeenCalledOnce());
  expect(within(dialog).getByRole('checkbox', { name: recipientName })).toBeDisabled();
  expect(within(dialog).getByRole('button', { name: /^(?:取\s*消|Cancel)$/ })).toBeDisabled();
  view.rerender(subject('502'));
  await userEvent.click(await screen.findByRole('button', { name: '添加用户' }));
  const next = screen.getByRole('dialog', { name: '添加角色用户' });
  await userEvent.click(await within(next).findByRole('checkbox', { name: recipientName }));
  await act(async () => outcome === 'success' ? finish() : fail(new Error('old add failure')));
  expect(next).toBeInTheDocument();
  expect(within(next).getByRole('checkbox', { name: recipientName })).toBeChecked();
  expect(within(next).queryByRole('alert')).not.toBeInTheDocument();
  expect(iamApi.listRoleUsers).toHaveBeenCalledTimes(2);
});
