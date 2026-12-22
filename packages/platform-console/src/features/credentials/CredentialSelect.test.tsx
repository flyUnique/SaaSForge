import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, expect, it, vi } from 'vitest';
import { CredentialSelect } from './CredentialSelect';
const state = vi.hoisted(() => ({ allowed:true,session:'a',list: vi.fn(), get: vi.fn(), all: true, switching: false, tenant: '9' }));
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({ sessionVersion: state.session,
  isSwitchingTenant: state.switching, me: { app: { appId: '2' }, principal: { principalId: '5' },
    tenant: { tenantType: 'ADMIN', tenantId: state.tenant },
    dataScopes: ['credential:record', 'credential:app-record'].map(resourceCode => ({
      resourceCode, scopeType: state.all ? 'ALL' : 'SELF'
    })) }, rolesSet: new Set() }) }));
vi.mock('../permissions/usePermission', () => ({ usePermission: () => state.allowed }));
vi.mock('../../shared/api/credentialApi', () => ({ listCredentials: state.list, getCredential: state.get }));
afterEach(() => { cleanup(); vi.resetAllMocks(); Object.assign(state, { allowed: true, all: true, session: 'a', switching: false, tenant: '9' }); });

it.each(['switch', 'scope'])('clears inaccessible options and cancels requests after %s', async reason => {
  state.list.mockImplementation(() => new Promise(() => {}));
  state.get.mockResolvedValue({ id: '301', name: 'Previous', kind: 'API_KEY', status: 'ACTIVE' });
  const view = render(<CredentialSelect value="301" />);
  await screen.findByText(/Previous/);
  await userEvent.click(screen.getByRole('combobox', { name: '通用凭据' }));
  expect(screen.getByRole('combobox')).toHaveFocus();
  state.switching = reason === 'switch';
  state.all = reason !== 'scope';
  view.rerender(<CredentialSelect value="301" />);
  expect(screen.getByRole('combobox', { name: '通用凭据' })).toBeDisabled();
  expect(screen.getByRole('group', { name: /需要凭据/ })).toHaveFocus();
  expect(screen.queryByText(/Previous|301/)).not.toBeInTheDocument();
  expect(state.list.mock.calls[0][2].aborted).toBe(true);
  expect(state.get.mock.calls[0][2].aborted).toBe(true);
  expect(state.list).toHaveBeenCalledOnce();
});

it('leaves focus alone when a different control owns it on withdrawal', async () => {
  state.list.mockResolvedValue({ items: [], hasNext: false });
  const renderField = () => <><CredentialSelect /><button>其他字段</button></>;
  const view = render(renderField());
  await userEvent.click(screen.getByRole('combobox'));
  const other = screen.getByRole('button', { name: '其他字段' });
  await userEvent.click(other);
  state.allowed = false;
  view.rerender(renderField());
  expect(screen.getByRole('combobox')).toBeDisabled();
  expect(other).toHaveFocus();
});

it('coalesces typing, excludes the current label from a search and allows keyboard paging', async () => {
  const user = userEvent.setup();
  const first = { id: '301', name: 'Original', kind: 'API_KEY', status: 'ACTIVE' };
  state.get.mockResolvedValue(first);
  state.list.mockImplementation(async ({ pageNo, keyword }) => ({
    items: keyword ? [{ ...first, id: '40' + pageNo, name: 'New ' + pageNo }] : [first], hasNext: pageNo === 1
  }));
  render(<CredentialSelect value="301" />);
  const input = screen.getByRole('combobox', { name: '通用凭据' });
  await user.type(input, 'new-item');
  await screen.findByRole('option', { name: /New 1/ });
  expect(state.list).toHaveBeenCalledTimes(2);
  expect(screen.queryByRole('option', { name: /Original/ })).not.toBeInTheDocument();
  fireEvent.keyDown(input, { key: 'PageDown', keyCode: 34, which: 34 });
  await screen.findByRole('option', { name: /New 2/ });
  expect(state.list).toHaveBeenCalledTimes(3);
  expect(input).toHaveFocus();
});
it('loads another authorized page on request', async () => {
  const user = userEvent.setup();
  const profile = { id: '301', name: 'Endpoint A', status:'ACTIVE',kind:'API_KEY' };
  state.list.mockResolvedValueOnce({ items: [profile], hasNext: true }).mockResolvedValueOnce({ items: [{ ...profile, id: '302', name: 'Endpoint B' }], hasNext: false });
  render(<CredentialSelect />);
  await waitFor(() => expect(state.list).toHaveBeenCalledOnce());
  await user.click(screen.getByRole('combobox', { name: '通用凭据' }));
  await user.click(await screen.findByRole('button', { name: /加载更多/ }));
  await waitFor(() => expect(state.list).toHaveBeenLastCalledWith(expect.objectContaining({ pageNo: 2, status: 'ACTIVE' }), 'tenant', expect.any(AbortSignal)));
  expect(await screen.findByText(/Endpoint B/)).toBeInTheDocument();
});
it('does not request options or detail without read permission', () => {
  state.allowed = false;
  render(<CredentialSelect value="301" />);
  expect(screen.getByRole('combobox', { name: '通用凭据' })).toBeDisabled();
  expect(state.list).not.toHaveBeenCalled(); expect(state.get).not.toHaveBeenCalled();
});

it('uses only the App catalogue and denies the platform chooser to an ordinary App admin', async () => {
  state.list.mockResolvedValue({ items: [], hasNext: false });
  state.get.mockResolvedValue({ id: '301', name: 'App material', kind: 'API_KEY', status: 'ACTIVE' });
  const view = render(<CredentialSelect value="301" scope="app" kinds={['API_KEY']} />);
  await waitFor(() => expect(state.list).toHaveBeenCalledWith(expect.objectContaining({ kind: 'API_KEY', status: 'ACTIVE' }), 'app', expect.any(AbortSignal)));
  expect(state.get).toHaveBeenCalledWith('301', 'app', expect.any(AbortSignal));
  view.rerender(<CredentialSelect value="301" scope="platform" />);
  expect(screen.getByRole('combobox', { name: '通用凭据' })).toBeDisabled();
  expect(state.list).toHaveBeenCalledTimes(1);
  expect(state.get).toHaveBeenCalledTimes(1);
});

it('retries the failed next page and retains the selected detail during search', async () => {
  const user = userEvent.setup();
  state.get.mockResolvedValue({id:'399',name:'Selected endpoint',status:'ACTIVE',kind:'API_KEY'});
  state.list.mockResolvedValueOnce({items:[],hasNext:true}).mockResolvedValueOnce({items:[],hasNext:true}).mockRejectedValueOnce(new Error('unavailable')).mockResolvedValue({items:[],hasNext:false});
  render(<CredentialSelect value="399" />);
  await user.click(screen.getByRole('combobox',{name:'通用凭据'}));
  await user.click(await screen.findByRole('button',{name:/加载更多/}));
  await waitFor(()=>expect(state.list).toHaveBeenLastCalledWith(expect.objectContaining({pageNo:2}), 'tenant', expect.any(AbortSignal)));
  await waitFor(()=>expect(screen.getByRole('button',{name:/加载更多/})).not.toBeDisabled());
  await user.click(screen.getByRole('button',{name:/加载更多/}));
  await user.click(await screen.findByRole('button',{name:/重\s*试/}));
  await waitFor(()=>expect(state.list).toHaveBeenLastCalledWith(expect.objectContaining({pageNo:3}), 'tenant', expect.any(AbortSignal)));
  await user.type(screen.getByRole('combobox',{name:'通用凭据'}),'query');
  await waitFor(()=>expect(state.list).toHaveBeenLastCalledWith(expect.objectContaining({pageNo:1,keyword:'query'}), 'tenant', expect.any(AbortSignal)));
  expect(screen.getAllByText(/Selected endpoint/).length).toBeGreaterThan(0);
});

it('rejects late list and selected detail from a previous session',async()=>{
 let finish!:(value:unknown)=>void;state.list.mockImplementationOnce(()=>new Promise(resolve=>{finish=resolve;}));state.get.mockResolvedValue({id:'301',name:'old selected',kind:'API_KEY',status:'ACTIVE'});
 const view=render(<CredentialSelect value="301" kinds={['API_KEY']}/>);await waitFor(()=>expect(state.list).toHaveBeenCalledOnce());
 state.session='b';state.list.mockResolvedValue({items:[{id:'302',name:'current',kind:'API_KEY',status:'ACTIVE'}],hasNext:false});state.get.mockResolvedValue({id:'301',name:'current selected',kind:'API_KEY',status:'ACTIVE'});
 view.rerender(<CredentialSelect value="301" kinds={['API_KEY']}/>);await waitFor(()=>expect(state.list).toHaveBeenCalledTimes(2));
 finish({items:[{id:'303',name:'stale result',kind:'API_KEY',status:'ACTIVE'}],hasNext:false});
 await userEvent.click(screen.getByRole('combobox',{name:'通用凭据'}));expect((await screen.findAllByText(/current selected/)).length).toBeGreaterThan(0);expect(screen.queryByText(/stale result/)).not.toBeInTheDocument();
});

it('requests the authorized catalogue for the exact cloud vendor and disables a mismatched saved reference', async () => {
  const user = userEvent.setup();
  state.get.mockResolvedValue({id:'301',name:'Wrong vendor',kind:'CLOUD_ACCESS_KEY',cloudVendor:'TENCENT',status:'ACTIVE'});
  state.list.mockResolvedValue({hasNext:false,items:[
    {id:'302',name:'Correct vendor',kind:'CLOUD_ACCESS_KEY',cloudVendor:'ALIYUN',status:'ACTIVE'},
    {id:'303',name:'Unrelated vendor',kind:'CLOUD_ACCESS_KEY',cloudVendor:'HUAWEI',status:'ACTIVE'}
  ]});
  const onChange = vi.fn();
  render(<CredentialSelect value="301" cloudVendor="ALIYUN" scope="app" onChange={onChange}/>);
  await waitFor(() => expect(state.list).toHaveBeenCalledWith(expect.objectContaining({
    kind:'CLOUD_ACCESS_KEY',cloudVendor:'ALIYUN',status:'ACTIVE'
  }), 'app', expect.any(AbortSignal)));
  await user.click(screen.getByRole('combobox',{name:'通用凭据'}));
  expect(await screen.findByRole('option',{name:/Correct vendor/})).toHaveAttribute('aria-selected','false');
  const wrongVendor = await screen.findByText(/Wrong vendor/, { selector: '.ant-select-item-option-content' });
  expect(wrongVendor.closest('.ant-select-item-option')).toHaveClass('ant-select-item-option-disabled');
  await user.click(wrongVendor);
  expect(onChange).not.toHaveBeenCalled();
  expect(screen.queryByText(/Unrelated vendor/)).not.toBeInTheDocument();
});
