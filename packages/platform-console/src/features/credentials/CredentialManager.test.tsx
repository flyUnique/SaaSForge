import { App } from 'antd';
import { MemoryRouter } from 'react-router-dom';
import { ApiError } from '../../shared/api/httpClient';
import * as api from '../../shared/api/credentialApi';
import type { Credential } from '../../entities/credential/types';
import { act, fireEvent, render, screen, waitFor, cleanup, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { CredentialManager } from './CredentialManager';
const state=vi.hoisted(()=>({session:'one',permissions:new Set(['credential:record:read']),list:vi.fn()}));
vi.mock('../auth/AuthProvider',()=>({useAuth:()=>({sessionVersion:state.session})}));
vi.mock('../permissions/usePermission', () => ({
  usePermission: (permissions: string[]) => permissions.every(p => state.permissions.has(p)),
  usePermissionRequirement: ({ permissions }: { permissions: string[] }) => permissions.some(p => state.permissions.has(p))
}));
vi.mock('../../shared/api/credentialApi',()=>({listCredentials:state.list,getCredential:vi.fn(),listCredentialBindings:vi.fn(),credentialHistory:vi.fn(),getOAuthRegistration:vi.fn(),listCredentialConnections:vi.fn(),changeCredentialStatus:vi.fn(),renameCredential:vi.fn(),unbindCredential:vi.fn(),createCredential:vi.fn(),rotateCredential:vi.fn()}));
const row=(name:string)=>({id:'41',code:'key',name,kind:'API_KEY' as const,status:'ACTIVE' as const,currentVersion:'1',policyGeneration:'1',versionNo:'0',createdAt:'now',updatedAt:'now'});
const page=(name:string)=>({items:[row(name)],total:1,totalPages:1,pageNo:1,pageSize:20,hasNext:false});
afterEach(()=>{cleanup();vi.restoreAllMocks();vi.resetAllMocks();state.session='one';state.permissions=new Set(['credential:record:read']);});
it('retries a persistent loading failure without granting material or maintenance authority',async()=>{
 state.list.mockRejectedValueOnce(Error('failed')).mockResolvedValue(page('safe metadata'));
 render(<App><CredentialManager/></App>);
 expect(await screen.findByText('凭据加载失败，请重试。')).toBeInTheDocument();
 fireEvent.click(screen.getByRole('button',{name:/重\s*试/}));
 expect(await screen.findByText('safe metadata')).toBeInTheDocument();
 expect(screen.queryByRole('button',{name:'创建凭据'})).not.toBeInTheDocument();
 expect(screen.queryByRole('button',{name:'替换材料'})).not.toBeInTheDocument();
});
it('discards the previous session list after an account switch',async()=>{
 let finish!:(value:unknown)=>void;state.list.mockImplementationOnce(()=>new Promise(resolve=>{finish=resolve;}));
 const view=render(<App><CredentialManager/></App>);await waitFor(()=>expect(state.list).toHaveBeenCalledOnce());
 state.session='two';state.list.mockResolvedValue(page('current session'));view.rerender(<App><CredentialManager/></App>);
 expect(await screen.findByText('current session')).toBeInTheDocument();
 await act(async()=>finish(page('stale session')));
 expect(screen.queryByText('stale session')).not.toBeInTheDocument();
});

it('does not replace the selected object after an earlier rename completes late',async()=>{
 state.permissions.add('credential:record:write');
 const first=row('first');const second={...row('second'),id:'42'};
 state.list.mockResolvedValue({...page('first'),items:[first,second],total:2});
 vi.mocked(api.getCredential).mockImplementation(async id=>id==='41'?first:second);
 vi.mocked(api.credentialHistory).mockResolvedValue([]);vi.mocked(api.listCredentialBindings).mockResolvedValue([]);
 let finish!:(value:Credential)=>void;
 vi.mocked(api.renameCredential).mockImplementation(()=>new Promise<Credential>(resolve=>{finish=resolve;}));
 render(<App><CredentialManager/></App>);
 fireEvent.click(await screen.findByRole('button',{name:'first'}));
 await screen.findByRole('dialog',{name:'first'});
 fireEvent.click(screen.getByRole('button',{name:'修改名称'}));
 fireEvent.click(await screen.findByRole('button',{name:'保存名称'}));
 await waitFor(()=>expect(api.renameCredential).toHaveBeenCalledOnce());
 fireEvent.click(screen.getByRole('button',{name:'关闭'}));
 fireEvent.click(await screen.findByRole('button',{name:'second'}));
 await screen.findByRole('dialog',{name:'second'});
 await act(async()=>{finish({...first,versionNo:'1'});});
 expect(screen.getByRole('dialog',{name:'second'})).toBeInTheDocument();
 expect(api.getCredential).toHaveBeenLastCalledWith('42','tenant');
});

it('keeps a failed rename draft in the themed dialog and retries explicitly',async()=>{
 state.permissions.add('credential:record:write');state.list.mockResolvedValue(page('first'));
 vi.mocked(api.getCredential).mockResolvedValue(row('first'));vi.mocked(api.credentialHistory).mockResolvedValue([]);vi.mocked(api.listCredentialBindings).mockResolvedValue([]);
 vi.mocked(api.renameCredential).mockRejectedValueOnce(Error('private detail')).mockResolvedValueOnce({...row('renamed'),versionNo:'1'});
 render(<App><CredentialManager/></App>);
 fireEvent.click(await screen.findByRole('button',{name:'first'}));await screen.findByRole('dialog',{name:'first'});
 fireEvent.click(screen.getByRole('button',{name:'修改名称'}));
 const input=await screen.findByRole('textbox',{name:'凭据名称'});
 fireEvent.change(input,{target:{value:'  '}});
 fireEvent.click(screen.getByRole('button',{name:'保存名称'}));
 expect(await screen.findByText('请输入凭据名称')).toBeInTheDocument();
 expect(input).toHaveFocus();
 expect(api.renameCredential).not.toHaveBeenCalled();
 fireEvent.change(input,{target:{value:'  renamed  '}});
 fireEvent.click(screen.getByRole('button',{name:'保存名称'}));
 expect(await screen.findByText('操作失败，请重试')).toBeInTheDocument();expect(screen.getByRole('textbox',{name:'凭据名称'})).toHaveValue('  renamed  ');
 expect(screen.queryByText('private detail')).not.toBeInTheDocument();
 fireEvent.click(screen.getByRole('button',{name:'保存名称'}));await waitFor(()=>expect(api.renameCredential).toHaveBeenCalledTimes(2));
 expect(api.renameCredential).toHaveBeenLastCalledWith('41','renamed','0','tenant');
 await waitFor(()=>expect(screen.queryByRole('dialog',{name:'修改凭据名称'})).not.toBeInTheDocument());
});


it('keeps a rejected revocation open with the original version and drops the confirmation on session change', async () => {
 state.permissions.add('credential:record:revoke');
 state.list.mockResolvedValue(page('first'));
 vi.mocked(api.changeCredentialStatus).mockRejectedValueOnce(new ApiError('validation', '凭据仍有活动绑定', 409));
 const view = render(<App><CredentialManager /></App>);
 fireEvent.click(await screen.findByRole('button', { name: '撤销 first' }));
 const dialog = await screen.findByRole('dialog', { name: '撤销凭据“first”（key）？' });
 fireEvent.click(screen.getByRole('button', { name: '撤销凭据' }));
 expect(await within(dialog).findByRole('alert')).toHaveTextContent('凭据仍有活动绑定');
 expect(api.changeCredentialStatus).toHaveBeenCalledWith('41', 'revoke', '0', 'tenant');
 expect(state.list).toHaveBeenCalledOnce();
 expect(screen.getByRole('button', { name: 'first' })).toBeInTheDocument();

 state.session = 'two';
 state.list.mockResolvedValue(page('second'));
 view.rerender(<App><CredentialManager /></App>);
 await waitFor(() => expect(dialog).not.toBeInTheDocument());
 expect(await screen.findByRole('button', { name: 'second' })).toBeInTheDocument();
 expect(api.changeCredentialStatus).toHaveBeenCalledOnce();
});

it('asks before discarding a changed OAuth form when closing credential details', async () => {
  const client = { ...row('被编辑的客户端'), kind: 'OAUTH2_CLIENT' as const };
  state.permissions.add('credential:record:write');
  state.list.mockResolvedValue({ ...page('client'), items: [client] });
  vi.mocked(api.getCredential).mockResolvedValue(client);
  vi.mocked(api.credentialHistory).mockResolvedValue([]);
  vi.mocked(api.listCredentialBindings).mockResolvedValue([]);
  vi.mocked(api.getOAuthRegistration).mockResolvedValue(null);
  vi.mocked(api.listCredentialConnections).mockResolvedValue([]);
  render(<App><CredentialManager /></App>);
  fireEvent.click(await screen.findByRole('button', { name: client.name }));
  fireEvent.click(await screen.findByRole('tab', { name: 'OAuth2' }));
  const input = await screen.findByLabelText('Client ID');
  await waitFor(() => expect(input).toBeEnabled());
  fireEvent.change(input, { target: { value: 'new-client' } });
  fireEvent.click(screen.getByRole('button', { name: '关闭' }));
  fireEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
  expect(input).toHaveValue('new-client');
  expect(screen.getByRole('dialog', { name: client.name })).toBeVisible();
});

it('changes scope without retaining the old list, open drawer or late history', async () => {
  state.permissions.add('credential:app-record:read');
  let complete!: (value: Credential) => void;
  state.list.mockResolvedValueOnce(page('租户记录')).mockResolvedValueOnce(page('应用记录'));
  vi.mocked(api.getCredential).mockImplementationOnce(() => new Promise<Credential>(resolve => { complete = resolve; }));
  vi.mocked(api.credentialHistory).mockResolvedValue([{ id: '100', materialVersion: '1' }]);
  vi.mocked(api.listCredentialBindings).mockResolvedValue([]);
  const view = render(<App><CredentialManager /></App>);
  fireEvent.click(await screen.findByRole('button', { name: '租户记录' }));
  await screen.findByRole('dialog', { name: '租户记录' });
  view.rerender(<App><CredentialManager scope="app" /></App>);
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(screen.queryByText('租户记录')).toBeNull();
  await screen.findByText('应用记录');
  await act(async () => { complete(row('迟到的租户详情')); });
  expect(screen.queryByText('迟到的租户详情')).toBeNull();
  expect(state.list).toHaveBeenLastCalledWith({ pageNo: 1, pageSize: 20 }, 'app');
});

it('keeps the submitted keyword private in the summary and resets an empty search', async () => {
  state.list.mockResolvedValueOnce(page('示例名称'))
    .mockResolvedValueOnce({ ...page('无结果'), total: 0, items: [], totalPages: 0 })
    .mockResolvedValueOnce(page('恢复列表'));
  render(<App><CredentialManager /></App>);
  await screen.findByText('示例名称');
  const search = screen.getByRole('textbox', { name: '搜索凭据' });
  fireEvent.change(search, { target: { value: '  测试关键字  ' } });
  expect(state.list).toHaveBeenCalledTimes(1);
  fireEvent.click(screen.getByRole('button', { name: /查\s*询/ }));
  expect(await screen.findByText('没有符合筛选条件的记录')).toBeVisible();
  expect(state.list).toHaveBeenLastCalledWith(expect.objectContaining({ keyword: '测试关键字', pageNo: 1 }), 'tenant');
  expect(screen.getByRole('group', { name: '生效中的筛选条件' })).not.toHaveTextContent('测试关键字');
  fireEvent.click(screen.getByRole('button', { name: '清除筛选' }));
  await screen.findByText('恢复列表');
  expect(search).toHaveValue('');
  expect(state.list).toHaveBeenLastCalledWith({ pageNo: 1, pageSize: 20 }, 'tenant');
});

it('rejects a mismatched detail and retries without revealing unknown history fields', async () => {
  state.list.mockResolvedValue(page('选中记录'));
  vi.mocked(api.getCredential).mockResolvedValueOnce({ ...row('其他记录'), id: '42' }).mockResolvedValueOnce(row('选中记录'));
  vi.mocked(api.credentialHistory).mockResolvedValue([{ id: '101', materialVersion: '3', kind: 'API_KEY',
    createdAt: '2026-10-28T00:00:00Z', internalNote: '不可显示的字段' }]);
  vi.mocked(api.listCredentialBindings).mockResolvedValue([]);
  render(<App><CredentialManager /></App>);
  fireEvent.click(await screen.findByRole('button', { name: '选中记录' }));
  expect(await screen.findByText('详情加载失败，请重试。')).toBeVisible();
  expect(screen.queryByText('其他记录')).not.toBeInTheDocument();
  expect(screen.queryByRole('tab', { name: '版本' })).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: '刷新详情' }));
  expect(await screen.findByRole('tab', { name: '版本' })).toBeVisible();
  expect(screen.getByText('API_KEY')).toBeVisible();
  expect(screen.queryByText('不可显示的字段')).toBeNull();
});

it.each([
  { target: false, route: true, linked: false },
  { target: true, route: false, linked: false },
  { target: true, route: true, linked: true }
])('only links a visible release target when the destination is accessible ($target, $route)', async ({ target, route, linked }) => {
  state.permissions.add('credential:app-record:read');
  if (target) state.permissions.add('metadata-release:target:read');
  if (route) state.permissions.add('metadata-release:bundle:read');
  state.list.mockResolvedValue(page('应用凭据'));
  vi.mocked(api.getCredential).mockResolvedValue(row('应用凭据'));
  vi.mocked(api.credentialHistory).mockResolvedValue([]);
  const binding = {
    consumer: { type: 'METADATA_RELEASE_TARGET', id: '111' }, purpose: 'demo', status: 'ACTIVE', versionNo: '1'
  };
  vi.mocked(api.listCredentialBindings).mockResolvedValue([
    { ...binding, id: '21', resource: { id: '100', code: 'stage-east' } },
    { ...binding, id: '22', resource: null }
  ]);
  render(<MemoryRouter><App><CredentialManager scope="app" /></App></MemoryRouter>);
  fireEvent.click(await screen.findByRole('button', { name: '应用凭据' }));
  fireEvent.click(await screen.findByRole('tab', { name: '资源绑定' }));
  if (target) expect(await screen.findByText('发布目标 · stage-east')).toBeVisible();
  else expect(screen.queryByText(/stage-east/)).toBeNull();
  const links = screen.queryAllByRole('link', { name: /发布目标/ });
  expect(links).toHaveLength(linked ? 1 : 0);
  if (linked) expect(links[0]).toHaveAttribute('href', '/platform/metadata-releases#release-targets');
});
