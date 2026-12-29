import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { ApiError } from '../../../shared/api/httpClient';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { PlatformConsoleAuthProvider } from '../../auth/AuthProvider';
import type { PlatformConsoleAuthState } from '../../../types';
const calls=vi.hoisted(()=>({createContractInstance:vi.fn(),listContractTemplates:vi.fn(),listContractTemplateVersions:vi.fn(),listContractDocumentOptions:vi.fn(),listSigningIdentities:vi.fn(),saveContractTemplateVersion:vi.fn(),validateContractTemplateVersion:vi.fn(),publishContractTemplateVersion:vi.fn()}));
vi.mock('../../../shared/api/contractApi',async importActual=>({...await importActual<object>(),...calls}));
import { ContractTemplatePanel } from './ContractTemplatePanel';
const time='2026-11-02T08:00:00Z';
const template={id:'100',templateCode:'sample',templateName:'Sample',bizScene:'GENERIC',status:'ACTIVE',createdAt:time,updatedAt:time,versionNo:'1'};
const base={templateId:'100',status:'DRAFT',documentTemplateId:'201',documentRevisionId:'202',documentMappingId:'203',variableSchema:{type:'object',properties:{}},signerSchema:[{signerKey:'party',allowedSignerTypes:['PERSON'],signerRole:'对方',source:'BUSINESS_PARTY',signOrder:1,required:false}],signFieldSchema:[],sampleData:{},validationStatus:'NOT_VALIDATED',validationErrors:[],previewInputHash:'saved-preview',rowVersionNo:'9007199254740993123',signingOptions:{entities:[{id:'1',signingEntityId:'101',defaultOption:true}],signers:[{id:'2',signingAuthorizationId:'102',defaultOption:true}],seals:[]},createdAt:time,updatedAt:time};
const versions=[{...base,id:'102',versionNo:'2',versionName:'Draft A'},{...base,id:'101',versionNo:'1',versionName:'Draft B'}];
const page=(items:unknown[])=>({items,total:items.length,pageNo:1,pageSize:100,totalPages:1,hasNext:false});
function renderPanel(manage=true){const auth={me:{app:{appId:'2',appCode:'test',appName:'Test',appVersion:'0'},tenant:{tenantId:'9',tenantCode:'test',tenantName:'Test',tenantType:'ADMIN',tenantVersion:'0'},principal:{principalId:'1',principalType:'SYS_USER',displayName:'Fixture',userType:'INTERNAL'},roleCodes:[],permissionCodes:[],dataScopes:[],primaryOrgId:null,orgIds:[],positionIds:[],traceId:null,authMethod:'BEARER'},sessionVersion:'test',permissionsSet:new Set(manage?['contract:template:read','contract:template:manage','contract:instance:create']:['contract:template:read']),rolesSet:new Set(),isAuthenticated:true,isInitializing:false,isSwitchingTenant:false,availableTenants:[],logout:vi.fn(),loadAvailableTenants:vi.fn(),switchTenant:vi.fn(),refreshMe:vi.fn()} as PlatformConsoleAuthState;return renderWithDesign(<PlatformConsoleAuthProvider auth={auth}><ContractTemplatePanel/></PlatformConsoleAuthProvider>);}
async function openVersion(manage=true){renderPanel(manage);fireEvent.click(await screen.findByRole('button',{name:'管理版本 Sample'}));fireEvent.click(await screen.findByRole('button',{name:manage?'编辑版本 2':'查看版本 2'}));return screen.findByLabelText('版本名称');}
beforeEach(()=>{calls.listContractTemplates.mockResolvedValue(page([template]));calls.listContractTemplateVersions.mockResolvedValue(page(versions));calls.listContractDocumentOptions.mockResolvedValue({documents:[]});calls.listSigningIdentities.mockResolvedValue({
  entities: [{ id: '101', entityName: '甲方', status: 'ACTIVE' }],
  signers: [{ id: '103', signerName: '经办人', status: 'ACTIVE' }],
  authorizations: [{ id: '102', signingEntityId: '101', signerProfileId: '103', capacity: 'OPERATOR', authorizationStatus: 'ACTIVE' }],
  seals: []
});calls.saveContractTemplateVersion.mockRejectedValue(new Error('CAS conflict'));calls.validateContractTemplateVersion.mockResolvedValue({valid:true,errors:[]});});
afterEach(()=>{cleanup();vi.clearAllMocks();});
it('keeps version management separate from the single-version workspace and confirms dirty return',async()=>{
 renderPanel();fireEvent.click(await screen.findByRole('button',{name:'管理版本 Sample'}));
 expect(await screen.findByRole('button',{name:'编辑版本 2'})).toBeVisible();expect(screen.queryByLabelText('版本名称')).not.toBeInTheDocument();
 fireEvent.click(screen.getByRole('button',{name:'编辑版本 2'}));const name=await screen.findByLabelText('版本名称');
 fireEvent.change(name,{target:{value:'retained draft'}});fireEvent.click(screen.getByRole('button',{name:'返回版本列表'}));
 fireEvent.click(await screen.findByRole('button',{name:'继续编辑'}));await waitFor(()=>expect(screen.queryByRole('button',{name:'继续编辑'})).not.toBeInTheDocument());
 expect(name).toHaveValue('retained draft');fireEvent.click(screen.getByRole('button',{name:'返回版本列表'}));fireEvent.click(await screen.findByRole('button',{name:'放弃修改'}));
 await screen.findByRole('button',{name:'编辑版本 1'});expect(screen.queryByLabelText('版本名称')).not.toBeInTheDocument();
});
it('preserves exact saved version and input on rejection, and exposes only one lifecycle action area',async()=>{
 const name=await openVersion();fireEvent.change(name,{target:{value:'retry me'}});
 expect(screen.getAllByRole('button',{name:'后端校验'})).toHaveLength(1);
 fireEvent.click(screen.getByRole('button',{name:'保存草稿'}));await waitFor(()=>expect(calls.saveContractTemplateVersion).toHaveBeenCalledTimes(1));
 expect(calls.saveContractTemplateVersion).toHaveBeenCalledWith('100','102',expect.objectContaining({versionName:'retry me',versionNo:'9007199254740993123',documentRevisionId:'202'}));
 expect(await screen.findByText(/CAS conflict/)).toBeVisible();expect(name).toHaveValue('retry me');
});
it('locks return and close during save and restores them after a failed submit',async()=>{
 let reject!:(reason:Error)=>void;calls.saveContractTemplateVersion.mockReturnValue(new Promise((_resolve,fail)=>{reject=fail;}));
 const name=await openVersion();fireEvent.change(name,{target:{value:'pending'}});const save=screen.getByRole('button',{name:'保存草稿'});fireEvent.click(save);fireEvent.click(save);
 await waitFor(()=>expect(calls.saveContractTemplateVersion).toHaveBeenCalledTimes(1));expect(screen.getByRole('button',{name:'返回版本列表'})).toBeDisabled();
 expect(within(screen.getByRole('dialog')).getByRole('button',{name:'关闭版本工作区'})).toBeDisabled();
 await act(async()=>reject(new Error('write failed')));expect(await screen.findByText(/write failed/)).toBeVisible();expect(name).toHaveValue('pending');
});
it('reads a draft without exposing write actions to a reader',async()=>{
 const name=await openVersion(false);expect(name).toBeDisabled();expect(screen.queryByRole('button',{name:'保存草稿'})).not.toBeInTheDocument();expect(screen.queryByRole('button',{name:'后端校验'})).not.toBeInTheDocument();expect(calls.saveContractTemplateVersion).not.toHaveBeenCalled();
});
it('protects incomplete advanced JSON while moving between sections and returning',async()=>{
 await openVersion();fireEvent.click(screen.getByRole('tab',{name:'变量与样例'}));fireEvent.click(screen.getByRole('checkbox',{name:'高级 JSON 模式'}));
 const json=screen.getByLabelText('变量 Schema JSON');fireEvent.change(json,{target:{value:'{'}});
 fireEvent.click(screen.getByRole('tab',{name:'基础配置'}));fireEvent.click(screen.getByRole('button',{name:'返回版本列表'}));
 fireEvent.click(await screen.findByRole('button',{name:'继续编辑'}));await waitFor(()=>expect(screen.queryByRole('button',{name:'继续编辑'})).not.toBeInTheDocument());
 fireEvent.click(screen.getByRole('tab',{name:'变量与样例'}));expect(json).toHaveValue('{');expect(calls.saveContractTemplateVersion).not.toHaveBeenCalled();
});
it('reveals and focuses a required basic field when saving from another section',async()=>{
 const name=await openVersion();fireEvent.change(name,{target:{value:''}});fireEvent.click(screen.getByRole('tab',{name:'变量与样例'}));fireEvent.click(screen.getByRole('button',{name:'保存草稿'}));
 await waitFor(()=>expect(screen.getByRole('tab',{name:'基础配置'})).toHaveAttribute('aria-selected','true'));await waitFor(()=>expect(name).toHaveFocus());expect(calls.saveContractTemplateVersion).not.toHaveBeenCalled();
});
it('reveals unfinished advanced JSON when saving from the basic section',async()=>{
 await openVersion();fireEvent.click(screen.getByRole('tab',{name:'变量与样例'}));fireEvent.click(screen.getByRole('checkbox',{name:'高级 JSON 模式'}));const json=screen.getByLabelText('变量 Schema JSON');fireEvent.change(json,{target:{value:'{'}});
 fireEvent.click(screen.getByRole('tab',{name:'基础配置'}));fireEvent.click(screen.getByRole('button',{name:'保存草稿'}));
 await waitFor(()=>expect(screen.getByRole('tab',{name:'变量与样例'})).toHaveAttribute('aria-selected','true'));await waitFor(()=>expect(json).toHaveFocus());expect(json).toHaveValue('{');expect(calls.saveContractTemplateVersion).not.toHaveBeenCalled();
});
it('returns keyboard focus to the version entry after leaving the workspace',async()=>{
 await openVersion();fireEvent.click(screen.getByRole('button',{name:'返回版本列表'}));await waitFor(()=>expect(screen.getByRole('button',{name:'编辑版本 2'})).toHaveFocus());
});

it('retries a contract list failure without presenting a misleading empty table', async () => {
  calls.listContractTemplates.mockRejectedValueOnce(new Error('unavailable'));
  renderPanel();
  const retry = await screen.findByRole('button', { name: '重试加载合同模板' });
  expect(screen.queryByRole('table')).not.toBeInTheDocument();
  fireEvent.click(retry);
  expect(await screen.findByRole('button', { name: '管理版本 Sample' })).toBeEnabled();
});

it('uses one guarded draft for signing JSON, even for syntactically valid but malformed arrays', async () => {
  await openVersion();
  const layout = screen.getByRole('tab', { name: '签署版面' });
  fireEvent.click(layout);
  fireEvent.click(screen.getByRole('button', { name: '高级 JSON' }));
  const raw = await screen.findByRole('textbox', { name: '签署区域定义 JSON' });
  await waitFor(() => expect(raw).toHaveFocus());
  fireEvent.change(raw, { target: { value: '[null]' } });
  expect(await screen.findByText(/签署区域定义第 1 项格式不正确/)).toBeVisible();
  fireEvent.click(screen.getByRole('button', { name: '应用并返回签署版面' }));
  expect(layout).toHaveAttribute('aria-selected', 'false');
  expect(raw).toHaveValue('[null]');
  fireEvent.click(screen.getByRole('button', { name: '返回版本列表' }));
  fireEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
  await waitFor(() => expect(screen.queryByRole('button', { name: '继续编辑' })).not.toBeInTheDocument());
  expect(raw).toHaveValue('[null]');
  fireEvent.change(raw, { target: { value: JSON.stringify([{
    fieldKey: 'STEP_1', signerKey: 'party', positionType: 'COORDINATE', pageNo: 1,
    x: '42', y: '54', width: '100', height: '48', coordinateOrigin: 'PDF_BOTTOM_LEFT', actionsBySignerType: {}
  }]) } });
  fireEvent.click(screen.getByRole('button', { name: '应用并返回签署版面' }));
  expect(layout).toHaveAttribute('aria-selected', 'true');
  expect(screen.getByRole('textbox', { name: '字段标识' })).toHaveValue('STEP_1');
  expect(calls.saveContractTemplateVersion).not.toHaveBeenCalled();
});

const newerDrafts = {
  ...page(Array.from({ length: 100 }, (_, i) => ({
    ...base, id: String(201 - i), versionNo: String(101 - i), versionName: 'Draft ' + (101 - i)
  }))),
  total: 101, totalPages: 2, hasNext: true
};

it('finds the current published version behind a full page of drafts before preparing debug signing', async () => {
  calls.listContractTemplates.mockResolvedValue(page([{ ...template, currentPublishedVersionId: '101' }]));
  calls.listContractTemplateVersions.mockResolvedValueOnce(newerDrafts).mockResolvedValueOnce({
    ...page([{ ...versions[1], status: 'PUBLISHED', validationStatus: 'VALID' }]),
    total: 101, totalPages: 2, pageNo: 2
  });
  renderPanel();
  fireEvent.click(await screen.findByRole('button', { name: '调试签署 Sample' }));
  expect(await screen.findByRole('button', { name: '开始调试签署' })).toBeEnabled();
  expect(calls.listContractTemplateVersions.mock.calls).toEqual([
    ['100', { pageNo: 1, pageSize: 100 }], ['100', { pageNo: 2, pageSize: 100 }]
  ]);
});

it('keeps company and operator distinct and validates the selected signer before requesting an instance', async () => {
  calls.listContractTemplates.mockResolvedValue(page([{ ...template, currentPublishedVersionId: '101' }]));
  const person = base.signerSchema[0];
  calls.listContractTemplateVersions.mockResolvedValue(page([{
    ...versions[1], status: 'PUBLISHED', validationStatus: 'VALID',
    signerSchema: [person, { ...person, signerKey: 'firm', signerRole: '乙方', allowedSignerTypes: ['ORGANIZATION'] }]
  }]));
  calls.createContractInstance.mockRejectedValueOnce(new Error('调试请求失败'));
  renderPanel();
  fireEvent.click(await screen.findByRole('button', { name: '调试签署 Sample' }));
  const drawer = within(await screen.findByRole('dialog', { name: '调试签署流程' }));
  expect(drawer.getByText('调试会创建一条真实合同实例')).toBeVisible();
  const start = await drawer.findByRole('button', { name: '开始调试签署' });
  const fill = (label: string, value: string) => fireEvent.change(drawer.getByLabelText(label), { target: { value } });
  expect(drawer.queryByLabelText('对方机构名称')).not.toBeInTheDocument();
  fill('对方姓名', '演示个人');
  fill('对方邮箱', 'demo@example.invalid');
  fill('乙方姓名', '演示经办人');
  fill('乙方机构名称', '  ');
  fill('乙方邮箱', 'operator@example.invalid');
  fireEvent.click(start);
  await waitFor(() => expect(drawer.getByLabelText('乙方机构名称')).toHaveFocus());
  expect(calls.createContractInstance).not.toHaveBeenCalled();
  fill('乙方姓名', ' 演示经办人 ');
  expect(drawer.getByLabelText('乙方机构名称')).toHaveAttribute('aria-invalid', 'true');
  fill('乙方机构名称', ' 演示单位 ');
  fireEvent.click(start);
  await waitFor(() => expect(calls.createContractInstance).toHaveBeenCalledOnce());
  expect(calls.createContractInstance.mock.calls[0][0].businessSigners).toEqual([
    expect.objectContaining({ signerKey: 'party', name: '演示个人', email: 'demo@example.invalid' }),
    expect.objectContaining({ signerKey: 'firm', name: '演示经办人', organizationName: '演示单位' })
  ]);
  expect(await drawer.findByText('调试请求失败')).toBeVisible();
  expect(drawer.getByLabelText('乙方机构名称')).toHaveValue(' 演示单位 ');
});

it('stops scanning history as soon as the debug drawer is closed', async () => {
  calls.listContractTemplates.mockResolvedValue(page([{ ...template, currentPublishedVersionId: '101' }]));
  let done!: (value: typeof newerDrafts) => void;
  calls.listContractTemplateVersions.mockReturnValueOnce(new Promise(resolve => { done = resolve; }));
  renderPanel();
  fireEvent.click(await screen.findByRole('button', { name: '调试签署 Sample' }));
  const drawer = await screen.findByRole('dialog', { name: '调试签署流程' });
  fireEvent.click(within(drawer).getAllByRole('button', { name: '关闭' })[0]);
  await act(async () => done(newerDrafts));
  expect(calls.listContractTemplateVersions).toHaveBeenCalledTimes(1);
  expect(screen.queryByRole('button', { name: '开始调试签署' })).not.toBeInTheDocument();
});

it('does not replace unsaved edits with a different save after an interrupted response', async () => {
  const name = await openVersion();
  fireEvent.change(name, { target: { value: 'My unsent choices' } });
  calls.saveContractTemplateVersion.mockRejectedValueOnce(new ApiError('network', 'offline'));
  const other = {
    ...versions[0], versionName: 'Different choices', rowVersionNo: '9007199254740993124',
    signingPolicy: { id: '300', signMode: 'SEQUENTIAL', signDeadlineDays: 7, allowRuntimeSelection: false, versionNo: '0' }
  };
  calls.listContractTemplateVersions.mockResolvedValueOnce(page([other]));
  fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
  expect(await screen.findByText(/未找到与本次提交一致的版本/)).toBeVisible();
  expect(name).toHaveValue('My unsent choices');
  expect(screen.getByRole('button', { name: '保存草稿' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '后端校验' })).toBeDisabled();
  calls.listContractTemplateVersions.mockResolvedValueOnce(page([other]));
  fireEvent.click(screen.getByRole('button', { name: '重新核对保存结果' }));
  await waitFor(() => expect(calls.listContractTemplateVersions).toHaveBeenCalledTimes(3));
  expect(calls.saveContractTemplateVersion).toHaveBeenCalledTimes(1);
  expect(name).toHaveValue('My unsent choices');
});

it.each(['签署人授权', '印章'])('调试不拿备用%s替代已停用的默认项，失败后停止准备', async (missing) => {
  calls.listContractTemplates.mockResolvedValue(page([{ ...template, currentPublishedVersionId: '101' }]));
  const defaults = base.signingOptions;
  const version = {
    ...versions[1], status: 'PUBLISHED', validationStatus: 'VALID',
    signingPolicy: { allowRuntimeSelection: false },
    signingOptions: {
      ...defaults,
      signers: [...defaults.signers, { id: '3', signingAuthorizationId: '104', defaultOption: false }],
      seals: [{ id: '4', sealProfileId: '105', defaultOption: true }, { id: '5', sealProfileId: '106', defaultOption: false }]
    }
  };
  calls.listContractTemplateVersions.mockResolvedValue(page([version]));
  calls.listSigningIdentities.mockResolvedValue({
    entities: [{ id: '101', entityName: '甲方', status: 'ACTIVE' }],
    signers: [{ id: '103', signerName: '经办人', status: 'ACTIVE' }],
    authorizations: (missing === '印章' ? ['102', '104'] : ['104']).map((id) => ({
      id, signingEntityId: '101', signerProfileId: '103', capacity: 'OPERATOR', authorizationStatus: 'ACTIVE'
    })),
    seals: [{ id: '106', signingEntityId: '101', status: 'ACTIVE' }]
  });
  renderPanel();
  fireEvent.click(await screen.findByRole('button', { name: '调试签署 Sample' }));
  const drawer = within(await screen.findByRole('dialog', { name: '调试签署流程' }));
  expect(await drawer.findByText(new RegExp('默认.*' + missing + '.*无法调试签署'))).toBeVisible();
  expect(drawer.queryByText(/正在准备/)).not.toBeInTheDocument();
  expect(drawer.queryByRole('button', { name: '开始调试签署' })).not.toBeInTheDocument();
});
