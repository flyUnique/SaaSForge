import { act, fireEvent, screen, waitFor, within, cleanup } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { afterEach, it, expect, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { PlatformConsoleAuthProvider } from '../../features/auth/AuthProvider';
import type { PlatformConsoleAuthState } from '../../types';
import * as iamApi from '../../shared/api/iamApi';
import { TenantAppInitializationPage } from './TenantAppInitializationPage';
const auth: PlatformConsoleAuthState = {
  me: { app: { appId: '2', appCode: 'platform', appName: '平台', appVersion: '0' }, dataScopes: [], tenant: { tenantId: '9', tenantCode: 'admin', tenantName: '管理租户', tenantType: 'ADMIN', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: '管理员', userType: 'INTERNAL' }, roleCodes: [], permissionCodes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const },
  sessionVersion: 'session-a', permissionsSet: new Set(['iam:tenant-initialization:read', 'iam:tenant-initialization:write']), rolesSet: new Set(), availableTenants: [], isAuthenticated: true, isInitializing: false, isSwitchingTenant: false,
  logout: vi.fn(), refreshMe: async () => null, loadAvailableTenants: async () => [], switchTenant: async () => undefined
};
const app = { appId: '1', appCode: 'platform', appName: 'Platform Console', status: 'ACTIVE' as const, appVersion: '0' };
const tenant = { tenantId: '100', tenantCode: 'platform', tenantName: '平台租户', tenantType: 'PLATFORM' as const, status: 'ACTIVE' as const, isolationMode: 'SHARED_SCHEMA' as const, builtin: true, apps: [app], createdAt: '2026-08-27T00:00:00Z', updatedAt: '2026-08-27T00:00:00Z', tenantVersion: '0' };
const template = {
  templateId: '200',
  appId: '1',
  templateCode: 'platform-default',
  templateName: '示例应用默认初始化',
  status: 'ACTIVE' as const,
  activeVersionId: '601',
  description: '默认模板',
  createdByType: 'SYS_USER' as const,
  updatedByType: 'SYS_USER' as const,
  createdAt: '2026-08-27T00:00:00Z',
  updatedAt: '2026-08-27T00:00:00Z',
  versionNo: 1
};
const role = {
  tenantId: '100',
  roleId: '300',
  roleCode: 'EXTERNAL_REVIEWER',
  roleName: '外部审核员',
  userType: 'EXTERNAL' as const,
  status: 'ACTIVE' as const,
  description: '外部用户角色',
  createdAt: '2026-08-27T00:00:00Z',
  updatedAt: '2026-08-27T00:00:00Z'
};
const dataScope = {
  tenantId: '100',
  dataScopeId: '400',
  resourceCode: 'sample:object',
  scopeType: 'ASSIGNED' as const,
  bindingType: 'USER',
  bindingId: 'assigned-owner',
  description: '对象分配范围'
};
const permission = {
  tenantId: '100',
  permissionId: '500',
  permissionCode: 'sample:object:read',
  permissionName: '查看客户',
  permissionType: 'API' as const,
  resourceCode: 'sample:object',
  actionCode: 'read',
  status: 'ACTIVE' as const,
  metadataScope: 'GLOBAL' as const,
  apiKeyEnabled: false,
  apiKeyRiskLevel: 'FORBIDDEN' as const,
  description: '读取客户资料',
  createdAt: '2026-08-27T00:00:00Z',
  updatedAt: '2026-08-27T00:00:00Z'
};

afterEach(() => { cleanup(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });
it('keeps all controlled role, scope and permission selections immutable during publish', async () => {
  let reject!: (error: Error) => void;
  const publish = vi.spyOn(iamApi, 'publishTenantAppInitializationVersion').mockImplementation(() => new Promise<never>((_, fail) => { reject = fail; }));
  vi.spyOn(iamApi, 'listIamApps').mockResolvedValue([app]);
  vi.spyOn(iamApi, 'listManagedTenants').mockResolvedValue([tenant]);
  vi.spyOn(iamApi, 'listTenantAppInitializationTemplates').mockResolvedValue([template]);
  vi.spyOn(iamApi, 'listTenantAppInitializationTemplateVersions').mockResolvedValue([]);
  vi.spyOn(iamApi, 'listTenantAppInitializationPermissions').mockResolvedValue([permission]);
  vi.spyOn(iamApi, 'listRoles').mockResolvedValue([role]);
  vi.spyOn(iamApi, 'listDataScopes').mockResolvedValue([dataScope]);
  renderWithDesign(<PlatformConsoleAuthProvider auth={auth}><TenantAppInitializationPage /></PlatformConsoleAuthProvider>);
  await screen.findByText('示例应用默认初始化');
  await userEvent.click(screen.getByRole('button', { name: '配置版本' }));
  await userEvent.click(screen.getByRole('tab', { name: '角色定义' }));
  await userEvent.click(within(within(screen.getByRole('tabpanel', { name: '角色定义' })).getByText('EXTERNAL_REVIEWER').closest('tr')!).getByRole('checkbox'));
  await userEvent.click(screen.getByRole('tab', { name: '数据范围' }));
  await userEvent.click(within(screen.getByText('对象分配范围').closest('tr')!).getByRole('checkbox'));
  await userEvent.click(screen.getByRole('tab', { name: '权限授权' }));
  await userEvent.click(within(screen.getByText('查看客户').closest('tr')!).getByRole('checkbox'));
  await userEvent.click(screen.getByRole('tab', { name: '数据范围' }));
  await userEvent.click(within(screen.getByText('数据范围授权').closest('.ant-card') as HTMLElement).getByLabelText('EXTERNAL_REVIEWER'));
  await userEvent.click(screen.getByRole('button', { name: '发布版本' }));
  await waitFor(() => expect(publish).toHaveBeenCalledOnce());
  const drawer = screen.getByRole('dialog');
  for (const checkbox of within(drawer).getAllByRole('checkbox', { hidden: true })) expect(checkbox).toBeDisabled();
  expect(screen.getByLabelText('版本说明')).toBeDisabled();
  expect(screen.getByRole('button', { name: '取消发布' })).toBeDisabled();
  const selected = within(drawer).getAllByRole('checkbox', { hidden: true }).filter(node => (node as HTMLInputElement).checked);
  expect(selected.length).toBeGreaterThan(0);
  fireEvent.click(selected[0]);
  expect(selected[0]).toBeChecked();
  await act(async () => reject(new Error('publish unavailable')));
  expect(screen.getByLabelText('版本说明')).not.toBeDisabled();
  expect(selected[0]).toBeChecked();
});

function runtimeSetup(run=true, currentTarget=false) {
 const beta={...app,appId:'3',appCode:'beta',appName:'Beta'};
 vi.spyOn(iamApi,'listIamApps').mockResolvedValue([app,beta]);vi.spyOn(iamApi,'listManagedTenants').mockResolvedValue([tenant]);
 const load=vi.spyOn(iamApi,'listTenantAppInitializationTemplates').mockResolvedValue([template]);
 vi.spyOn(iamApi,'listTenantAppInitializationTemplateVersions').mockResolvedValue([]);vi.spyOn(iamApi,'listTenantAppInitializationPermissions').mockResolvedValue([]);vi.spyOn(iamApi,'listRoles').mockResolvedValue([]);vi.spyOn(iamApi,'listDataScopes').mockResolvedValue([]);
 const runtimeAuth={...auth,...(currentTarget?{me:{...auth.me!,app:{...auth.me!.app,appId:'1'},tenant:{...auth.me!.tenant,tenantId:'100'}}}:{}),permissionsSet:new Set([...auth.permissionsSet,...(run?['iam:tenant-initialization:run']:[])])};
 renderWithDesign(<PlatformConsoleAuthProvider auth={runtimeAuth}><TenantAppInitializationPage/></PlatformConsoleAuthProvider>);return load;
}
async function openExecution(){await screen.findByText('示例应用默认初始化');fireEvent.click(screen.getByRole('tab',{name:'执行与结果'}));fireEvent.click(screen.getByRole('button',{name:'新建初始化'}));return screen.findByRole('dialog',{name:'新建初始化'});}
const execution:iamApi.IamTenantAppInitializationExecution={executionId:'800',tenantId:'100',appId:'3',templateId:'200',templateVersionId:'601',status:'PENDING',triggerMode:'MANUAL',asyncJobId:'900',idempotencyKey:'actual-server-key',summary:{},triggeredByType:'SYS_USER',triggeredById:'1',createdAt:'2026-11-02T08:00:00Z',updatedAt:'2026-11-02T08:00:00Z',versionNo:1};
it('does not treat a failed configuration read as an empty app or offer a duplicate creation', async () => {
  const create = vi.spyOn(iamApi, 'createTenantAppInitializationTemplate');
  const load = runtimeSetup();
  load.mockRejectedValueOnce(new Error('unavailable'));
  await screen.findByText('初始化配置加载失败');
  expect(screen.queryByRole('button', { name: '创建初始化配置' })).not.toBeInTheDocument();
  expect(screen.queryByText(/当前 App 暂无初始化配置/)).not.toBeInTheDocument();
  await userEvent.setup().click(screen.getByRole('button', { name: '重试' }));
  await screen.findByText(template.templateName);
  expect(load.mock.calls).toEqual([['1'], ['1']]);
  expect(create).not.toHaveBeenCalled();
  expect(screen.queryByText('初始化配置加载失败')).not.toBeInTheDocument();
});

it('keeps the latest application when a previous read resolves late', async () => {
  let resolve!: (value: typeof template[]) => void;
  const load = runtimeSetup();
  load.mockImplementationOnce(() => new Promise<typeof template[]>(done => { resolve = done; }))
    .mockResolvedValueOnce([{ ...template, templateId: '201', appId: '3', templateName: 'Beta 配置' }]);
  await waitFor(() => expect(load).toHaveBeenCalledWith('1'));
  expect(screen.queryByRole('button', { name: '创建初始化配置' })).not.toBeInTheDocument();
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '选择应用' }));
  fireEvent.click(await screen.findByText('Beta（beta）'));
  await screen.findByText('Beta 配置');
  await act(async () => resolve([template]));
  expect(screen.queryByText(template.templateName)).not.toBeInTheDocument();
  expect(screen.getByText('Beta 配置')).toBeVisible();
  expect(vi.mocked(iamApi.listTenantAppInitializationTemplateVersions).mock.calls).toEqual([['201']]);
});

it('rejects history from another app even when the template id matches', async () => {
  runtimeSetup();
  const versions = vi.mocked(iamApi.listTenantAppInitializationTemplateVersions);
  await waitFor(() => expect(versions).toHaveBeenCalledWith(template.templateId));
  const revision: iamApi.IamTenantAppInitializationTemplateVersion = {
    ...template, versionId: '601', status: 'PUBLISHED', description: '当前应用版本',
    roles: [], dataScopes: [], rolePermissionGrants: [], roleDataScopeGrants: []
  };
  versions.mockResolvedValueOnce([{ ...revision, appId: '3', description: '其他应用版本' }])
    .mockResolvedValueOnce([revision]);
  const user = userEvent.setup();
  await user.click(screen.getByRole('button', { name: '配置版本' }));
  await screen.findByText('配置版本加载失败');
  expect(screen.queryByText('其他应用版本')).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '发布版本' })).not.toBeInTheDocument();
  await user.click(screen.getByRole('button', { name: '重试' }));
  expect(await screen.findByLabelText('版本说明')).toHaveValue('当前应用版本');
});

it('does not open a blank publication form when the latest version cannot be read', async () => {
  runtimeSetup();
  const versions = vi.mocked(iamApi.listTenantAppInitializationTemplateVersions);
  await waitFor(() => expect(versions).toHaveBeenCalledWith('200'));
  versions.mockRejectedValueOnce(new Error('unavailable'));
  const user = userEvent.setup();
  await user.click(screen.getByRole('button', { name: '配置版本' }));
  await screen.findByText('配置版本加载失败');
  expect(screen.queryByLabelText('版本说明')).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '发布版本' })).not.toBeInTheDocument();
  await user.click(screen.getByRole('button', { name: '重试' }));
  expect(await screen.findByLabelText('版本说明')).toBeEnabled();
  expect(screen.queryByText('配置版本加载失败')).not.toBeInTheDocument();
});

it('separates configuration from execution targets without changing the inspected configuration',async()=>{
 const load=runtimeSetup();const dialog=await openExecution();
 fireEvent.mouseDown(within(dialog).getByRole('combobox',{name:'执行目标应用'}));fireEvent.click(await screen.findByText('Beta（beta）'));
 fireEvent.click(within(dialog).getByRole('button',{name:'取消初始化'}));fireEvent.click(await screen.findByRole('button',{name:'放弃修改'}));
 await waitFor(()=>expect(screen.queryByRole('dialog',{name:'新建初始化'})).not.toBeInTheDocument());
 fireEvent.click(screen.getByRole('tab',{name:'配置管理'}));expect(screen.getByText('示例应用默认初始化')).toBeVisible();expect(load).toHaveBeenCalledTimes(1);expect(load).toHaveBeenLastCalledWith('1');
});
it('keeps the target while editing and restores the original target after discarding the form', async () => {
  runtimeSetup(true, true);
  const dialog = await openExecution();
  const button = (name: string) => within(dialog).getByRole('button', { name });
  expect(button('提交初始化')).toBeDisabled();
  fireEvent.mouseDown(within(dialog).getByRole('combobox', { name: '执行目标应用' }));
  fireEvent.click(await screen.findByText('Beta（beta）'));
  fireEvent.click(button('取消初始化'));
  fireEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
  await waitFor(() => expect(button('提交初始化')).toBeEnabled());
  expect(within(dialog).getByText('Beta（beta）')).toBeVisible();
  fireEvent.click(button('取消初始化'));
  fireEvent.click(await screen.findByRole('button', { name: '放弃修改' }));
  await waitFor(() => expect(screen.queryByRole('dialog', { name: '新建初始化' })).not.toBeInTheDocument());
  fireEvent.click(screen.getByRole('button', { name: '新建初始化' }));
  const reopened = within(await screen.findByRole('dialog', { name: '新建初始化' }));
  expect(reopened.getByRole('button', { name: '提交初始化' })).toBeDisabled();
});

it('keeps the selected execution target after a rejected submit and blocks duplicate writes and close',async()=>{
 let reject!:(reason:Error)=>void;const submit=vi.spyOn(iamApi,'submitTenantAppInitializationExecution').mockImplementation(()=>new Promise<never>((_resolve,fail)=>{reject=fail;}));
 runtimeSetup();const dialog=await openExecution();fireEvent.mouseDown(within(dialog).getByRole('combobox',{name:'执行目标应用'}));fireEvent.click(await screen.findByText('Beta（beta）'));
 const button=within(dialog).getByRole('button',{name:'提交初始化'});fireEvent.click(button);fireEvent.click(button);
 await waitFor(()=>expect(submit).toHaveBeenCalledTimes(1));expect(submit).toHaveBeenCalledWith({tenantId:'100',appId:'3'});expect(within(dialog).getByRole('button',{name:'取消初始化'})).toBeDisabled();
 await act(async()=>reject(new Error('initialization failed')));expect(await within(dialog).findByText('初始化提交失败')).toBeVisible();expect(within(dialog).getByText('Beta（beta）')).toBeVisible();
});
it('opens the actual submitted result with its immutable target and does not invent historical pagination',async()=>{
 vi.spyOn(iamApi,'submitTenantAppInitializationExecution').mockResolvedValue({...execution,status:'SUCCEEDED',summary:{roleCount:2,roleDataScopeGrantCount:0,extraDetail:'from-server'}});runtimeSetup();const dialog=await openExecution();fireEvent.mouseDown(within(dialog).getByRole('combobox',{name:'执行目标应用'}));fireEvent.click(await screen.findByText('Beta（beta）'));fireEvent.click(within(dialog).getByRole('button',{name:'提交初始化'}));
 const detail=await screen.findByRole('dialog',{name:'初始化执行 800'});
 const result=within(detail);
 expect(result.getByText('目标应用 ID')).toBeVisible();expect(result.getByText('3')).toBeVisible();
 expect(result.getByText('目标租户 ID')).toBeVisible();expect(result.getByText('100')).toBeVisible();
 expect(result.getByText('角色数据范围授权')).toBeVisible();expect(result.getByText('0')).toBeVisible();
 expect(result.queryByText(/from-server/)).not.toBeInTheDocument();
 fireEvent.click(result.getByRole('button',{name:/执行摘要原文/}));expect(result.getByText(/from-server/)).toBeVisible();
 fireEvent.click(within(detail).getByRole('button',{name:'关闭执行详情'}));
 await waitFor(() => expect(screen.getByRole('button', { name: '查看初始化执行 800' })).toHaveFocus());
 expect(screen.getByText(/仅展示最近提交或按ID查询的执行/)).toBeVisible();expect(screen.queryByRole('button',{name:'下一页'})).not.toBeInTheDocument();
});
it('allows read-only execution lookup while keeping the execute permission boundary',async()=>{
 runtimeSetup(false);await screen.findByText('示例应用默认初始化');fireEvent.click(screen.getByRole('tab',{name:'执行与结果'}));expect(screen.queryByRole('button',{name:'新建初始化'})).not.toBeInTheDocument();expect(screen.getByRole('searchbox',{name:'执行 ID'})).toBeEnabled();
});

it('keeps the original current tenant and app prohibition',async()=>{
 const submit=vi.spyOn(iamApi,'submitTenantAppInitializationExecution');runtimeSetup(true,true);const dialog=await openExecution();
 await waitFor(()=>expect(within(dialog).getByText('当前租户当前应用不允许初始化')).toBeVisible());expect(within(dialog).getByRole('button',{name:'提交初始化'})).toBeDisabled();expect(submit).not.toHaveBeenCalled();
});
it('ignores a late query after a newer execution lookup',async()=>{
 let resolve!:(value:iamApi.IamTenantAppInitializationExecution)=>void;
 const get=vi.spyOn(iamApi,'getTenantAppInitializationExecution').mockImplementationOnce(()=>new Promise<iamApi.IamTenantAppInitializationExecution>(value=>{resolve=value;})).mockResolvedValueOnce({...execution,executionId:'801',appId:'1'});
 runtimeSetup(false);await screen.findByText('示例应用默认初始化');fireEvent.click(screen.getByRole('tab',{name:'执行与结果'}));
 const input=screen.getByRole('searchbox',{name:'执行 ID'});fireEvent.change(input,{target:{value:'800'}});fireEvent.click(screen.getByRole('button',{name:/查\s*询/}));await waitFor(()=>expect(get).toHaveBeenCalledWith('800'));
 fireEvent.change(input,{target:{value:'801'}});fireEvent.click(screen.getByRole('button',{name:/查\s*询/}));await screen.findByRole('button',{name:'查看初始化执行 801'});
 await act(async()=>resolve(execution));expect(screen.getByRole('button',{name:'查看初始化执行 801'})).toBeVisible();expect(screen.queryByRole('button',{name:'查看初始化执行 800'})).not.toBeInTheDocument();
});
it.each(['success','failure'] as const)('keeps a newly submitted execution after an older query %s arrives',async(outcome)=>{
 let resolve!:(value:iamApi.IamTenantAppInitializationExecution)=>void;let reject!:(error:Error)=>void;
 const get=vi.spyOn(iamApi,'getTenantAppInitializationExecution').mockImplementation(()=>new Promise<iamApi.IamTenantAppInitializationExecution>((yes,no)=>{resolve=yes;reject=no;}));
 vi.spyOn(iamApi,'submitTenantAppInitializationExecution').mockResolvedValue({...execution,executionId:'801'});runtimeSetup();await screen.findByText('示例应用默认初始化');fireEvent.click(screen.getByRole('tab',{name:'执行与结果'}));
 const input=screen.getByRole('searchbox',{name:'执行 ID'});fireEvent.change(input,{target:{value:'800'}});fireEvent.click(screen.getByRole('button',{name:/查\s*询/}));await waitFor(()=>expect(get).toHaveBeenCalledOnce());
 fireEvent.click(screen.getByRole('button',{name:'新建初始化'}));const modal=await screen.findByRole('dialog',{name:'新建初始化'});fireEvent.mouseDown(within(modal).getByRole('combobox',{name:'执行目标应用'}));fireEvent.click(await screen.findByText('Beta（beta）'));fireEvent.click(within(modal).getByRole('button',{name:'提交初始化'}));
 await screen.findByRole('dialog',{name:'初始化执行 801'});await act(async()=>{if(outcome==='success')resolve(execution);else reject(new Error('late failed lookup'));});
 expect(screen.getByRole('dialog',{name:'初始化执行 801'})).toBeVisible();expect(input).toHaveValue('801');expect(screen.queryByText('执行记录查询失败')).not.toBeInTheDocument();
});

it('publishes grants from different permission tabs and resets the search only for a new draft', async () => {
  const dataPermission = {
    ...permission, permissionId: '501', permissionType: 'DATA' as const,
    permissionCode: 'sample:object:team', permissionName: '所属团队'
  };
  const publish = vi.spyOn(iamApi, 'publishTenantAppInitializationVersion').mockImplementation(async (_, values) => ({
    ...template, ...values, versionId: '602', status: 'PUBLISHED' as const
  }));
  vi.spyOn(iamApi, 'listIamApps').mockResolvedValue([app]);
  vi.spyOn(iamApi, 'listManagedTenants').mockResolvedValue([tenant]);
  vi.spyOn(iamApi, 'listTenantAppInitializationTemplates').mockResolvedValue([template]);
  vi.spyOn(iamApi, 'listTenantAppInitializationTemplateVersions').mockResolvedValue([]);
  vi.spyOn(iamApi, 'listTenantAppInitializationPermissions').mockResolvedValue([permission, dataPermission]);
  vi.spyOn(iamApi, 'listRoles').mockResolvedValue([role]);
  vi.spyOn(iamApi, 'listDataScopes').mockResolvedValue([]);
  const user = userEvent.setup();
  renderWithDesign(<PlatformConsoleAuthProvider auth={auth}><TenantAppInitializationPage /></PlatformConsoleAuthProvider>);
  await screen.findByText('示例应用默认初始化');
  const open = () => user.click(screen.getByRole('button', { name: '配置版本' }));
  const tab = (name: string) => user.click(screen.getByRole('tab', { name }));
  const search = () => screen.getByLabelText('查找权限编码 / 名称 / 资源 / 动作');
  await open();
  await tab('角色定义');
  await user.click(screen.getByRole('checkbox', { name: /选择角色 外部审核员/ }));
  await tab('权限授权');
  await user.click(screen.getByRole('checkbox', { name: /选择权限 查看客户/ }));
  await tab('DATA');
  await user.type(search(), 'team');
  await user.click(screen.getByRole('checkbox', { name: /选择权限 所属团队/ }));
  await user.click(screen.getByRole('button', { name: '取消发布' }));
  await user.click(await screen.findByRole('button', { name: '继续编辑' }));
  expect(search()).toHaveValue('team');
  await user.click(screen.getByRole('button', { name: '发布版本' }));
  await waitFor(() => expect(publish).toHaveBeenCalledOnce());
  expect(publish.mock.calls[0][1].rolePermissionGrants).toEqual([
    { roleCode: role.roleCode, permissionCode: permission.permissionCode },
    { roleCode: role.roleCode, permissionCode: dataPermission.permissionCode }
  ]);
  await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  await waitFor(() => expect(screen.getByRole('button', { name: '配置版本' })).toHaveFocus());
  await open();
  await tab('权限授权');
  expect(search()).toHaveValue('');
  expect(screen.getByRole('tab', { name: 'API' })).toHaveAttribute('aria-selected', 'true');
});

it('keeps publication selections and description mounted across sections and preserves them after cancelled close', async () => {
  vi.stubGlobal('innerWidth', 375);
  const publish = vi.spyOn(iamApi, 'publishTenantAppInitializationVersion');
  vi.spyOn(iamApi, 'listIamApps').mockResolvedValue([app]); vi.spyOn(iamApi, 'listManagedTenants').mockResolvedValue([tenant]);
  vi.spyOn(iamApi, 'listTenantAppInitializationTemplates').mockResolvedValue([template]); vi.spyOn(iamApi, 'listTenantAppInitializationTemplateVersions').mockResolvedValue([]);
  vi.spyOn(iamApi, 'listTenantAppInitializationPermissions').mockResolvedValue([permission]); vi.spyOn(iamApi, 'listRoles').mockResolvedValue([role]); vi.spyOn(iamApi, 'listDataScopes').mockResolvedValue([dataScope]);
  const user = userEvent.setup();
  renderWithDesign(<PlatformConsoleAuthProvider auth={auth}><TenantAppInitializationPage /></PlatformConsoleAuthProvider>);
  await screen.findByText('示例应用默认初始化'); await user.click(screen.getByRole('button', { name: '配置版本' }));
  const drawer = screen.getByRole('dialog');
  await user.type(within(drawer).getByLabelText('版本说明'), '保留角色与授权');
  await user.click(within(drawer).getByRole('tab', { name: '角色定义' }));
  const roles = within(screen.getByRole('tabpanel', { name: '角色定义' }));
  const selectedRole = () => roles.getByRole('checkbox', { name: '选择角色 外部审核员（EXTERNAL_REVIEWER）' });
  await user.click(selectedRole());
  await user.click(roles.getByRole('button', { name: '切换为表格视图' }));
  expect(selectedRole()).toBeChecked();
  await user.click(roles.getByRole('button', { name: '切换为卡片视图' }));
  expect(selectedRole()).toBeChecked();
  await user.click(within(drawer).getByRole('tab', { name: '数据范围' }));
  await user.click(within(drawer).getByRole('checkbox', { name: /选择数据范围 sample:object.*ASSIGNED/ }));
  await user.click(within(screen.getByText('数据范围授权').closest('.ant-card') as HTMLElement).getByLabelText('EXTERNAL_REVIEWER'));
  await user.click(within(drawer).getByRole('tab', { name: '权限授权' }));
  await user.click(within(drawer).getByRole('checkbox', { name: '选择权限 查看客户（sample:object:read）' }));
  await user.click(within(drawer).getByRole('tab', { name: '版本概览' }));
  expect(within(drawer).getByLabelText('版本说明')).toHaveValue('保留角色与授权');
  await user.click(within(drawer).getByRole('button', { name: '取消发布' }));
  await user.click(await screen.findByRole('button', { name: '继续编辑' }));
  await user.click(within(drawer).getByRole('tab', { name: '角色定义' }));
  expect(selectedRole()).toBeChecked();
  expect(publish).not.toHaveBeenCalled();
});

it('guards role-only publication changes on browser navigation with a single page blocker', async () => {
  vi.spyOn(iamApi, 'listIamApps').mockResolvedValue([app]); vi.spyOn(iamApi, 'listManagedTenants').mockResolvedValue([tenant]);
  vi.spyOn(iamApi, 'listTenantAppInitializationTemplates').mockResolvedValue([template]); vi.spyOn(iamApi, 'listTenantAppInitializationTemplateVersions').mockResolvedValue([]);
  vi.spyOn(iamApi, 'listTenantAppInitializationPermissions').mockResolvedValue([permission]); vi.spyOn(iamApi, 'listRoles').mockResolvedValue([role]); vi.spyOn(iamApi, 'listDataScopes').mockResolvedValue([dataScope]);
  const NativeRequest = Request;
  vi.stubGlobal('Request', class extends NativeRequest { constructor(input: RequestInfo | URL, init?: RequestInit) { super(input, { ...init, signal: undefined }); } });
  const router = createMemoryRouter([{ path: '/init', element: <TenantAppInitializationPage /> }, { path: '/other', element: <div>Other page</div> }], { initialEntries: ['/init'] });
  renderWithDesign(<PlatformConsoleAuthProvider auth={auth}><RouterProvider router={router} /></PlatformConsoleAuthProvider>);
  const user = userEvent.setup(); await screen.findByText('示例应用默认初始化'); await user.click(screen.getByRole('button', { name: '配置版本' }));
  await user.click(screen.getByRole('tab', { name: '角色定义' }));
  const roleBox = within(within(screen.getByRole('tabpanel', { name: '角色定义' })).getByText('EXTERNAL_REVIEWER').closest('tr')!).getByRole('checkbox');
  await user.click(roleBox);
  await act(async () => { await router.navigate('/other'); });
  await user.click(await screen.findByRole('button', { name: '继续编辑' }));
  expect(roleBox).toBeChecked(); expect(router.state.location.pathname).toBe('/init');
});
