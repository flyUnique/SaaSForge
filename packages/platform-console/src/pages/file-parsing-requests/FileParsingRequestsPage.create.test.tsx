import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, expect, it, vi } from 'vitest';
import { MemoryRouter } from 'react-router-dom';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { PlatformConsoleAuthProvider } from '../../features/auth/AuthProvider';
import type { PlatformConsoleAuthState } from '../../types';
import * as api from '../../shared/api/fileParsingApi';
import * as files from '../../shared/api/fileApi';
import { FileParsingRequestsPage } from './FileParsingRequestsPage';
const profile={id:'201',profileId:'201',profileCode:'documents',displayName:'Documents',businessHandlerCode:'handler',currentVersionId:'301',status:'ACTIVE' as const,rowVersionNo:'1',summaryColumns:[]};
const accepted={requestId:'9007199254740993999',asyncJobId:'9101',profileVersionId:'301',status:'PROCESSING' as const,reusedExisting:false};
const request={id:accepted.requestId,requestId:accepted.requestId,profileCode:'documents',bizType:'DOCUMENT',bizId:'1',status:'PROCESSING' as const,inputItemCount:1,artifactCount:0,groupCount:0,candidateItemCount:0,blockingIssueCount:0,warningIssueCount:0,safeSummary:{},artifacts:[],groups:[],issues:[],stageTimeline:[],retryEligible:false,cancelEligible:false,detailStatusRevealed:true,asyncJobId:'9101',createdAt:'2026-11-02T00:00:00Z',versionNo:'1'};
function setup(read=true,execute=true){
 vi.spyOn(api,'listFileParseProfiles').mockResolvedValue([profile]);vi.spyOn(api,'listFileParseRequests').mockResolvedValue({items:[],pageNo:1,pageSize:20,total:0,totalPages:0,hasNext:false});vi.spyOn(api,'getFileParseRequest').mockResolvedValue(request);vi.spyOn(api,'listFileParseCandidateItems').mockResolvedValue([]);vi.spyOn(api,'submitFileParseDebugRequest').mockResolvedValue(accepted);vi.spyOn(files,'directUploadFile').mockResolvedValue({fileCode:'file',originalFilename:'a.pdf',contentType:'application/pdf',sizeBytes:1,uploadMode:'DIRECT',status:'AVAILABLE',sensitivityLevel:'INTERNAL',createdAt:'',updatedAt:''});
 const auth={me:{app:{appId:'2',appCode:'a',appName:'A',appVersion:'0'},tenant:{tenantId:'9',tenantCode:'a',tenantName:'A',tenantType:'ADMIN',tenantVersion:'0'},principal:{principalId:'1',principalType:'SYS_USER',displayName:'User',userType:'INTERNAL'},roleCodes:[],permissionCodes:[],dataScopes:[],primaryOrgId:null,orgIds:[],positionIds:[],traceId:null,authMethod:'BEARER'},sessionVersion:'a',permissionsSet:new Set(['file-parsing:profile:read',...(read?['file-parsing:request:read']:[]),...(execute?['file-parsing:request:debug']:[])]),rolesSet:new Set(),isAuthenticated:true,isInitializing:false,isSwitchingTenant:false,availableTenants:[],logout:vi.fn(),refreshMe:vi.fn(),loadAvailableTenants:vi.fn(),switchTenant:vi.fn()} as PlatformConsoleAuthState;
 return {...renderWithDesign(page(auth)),auth};
}
function page(state:PlatformConsoleAuthState){return <PlatformConsoleAuthProvider auth={state}><MemoryRouter><FileParsingRequestsPage/></MemoryRouter></PlatformConsoleAuthProvider>;}
afterEach(()=>{cleanup();vi.restoreAllMocks();});
async function create(){fireEvent.click(await screen.findByRole('button',{name:/新建解析/}));const dialog=await screen.findByRole('dialog',{name:'新建解析'});await waitFor(()=>expect(within(dialog).getByRole('combobox',{name:'解析配置'})).not.toBeDisabled());
 fireEvent.change(within(dialog).getByLabelText('业务类型'),{target:{value:'DOCUMENT'}});fireEvent.change(within(dialog).getByLabelText('业务 ID'),{target:{value:'1'}});fireEvent.change(within(dialog).getByLabelText('文件角色前缀'),{target:{value:'SOURCE'}});await userEvent.upload(within(dialog).getByLabelText('选择本地文件'),new File(['a'],'a.pdf',{type:'application/pdf'}));fireEvent.click(within(dialog).getByRole('button',{name:'上传并提交解析'}));await within(dialog).findByText(accepted.requestId);return dialog;}
it('locates the accepted request and opens its actual detail after explicit view',async()=>{setup();const dialog=await create();fireEvent.click(within(dialog).getByRole('button',{name:'查看解析任务'}));expect(await screen.findByRole('dialog',{name:`文件解析任务：${accepted.requestId}`})).toBeVisible();expect(api.getFileParseRequest).toHaveBeenCalledWith(accepted.requestId);expect(api.listFileParseRequests).toHaveBeenLastCalledWith(expect.objectContaining({keyword:accepted.requestId,profileCode:'documents'}));});
it('loads the profile catalog once and only on demand for a create-only account', async () => {
  setup(false);
  const add = await screen.findByRole('button', { name: /新建解析/ });
  expect(api.listFileParseProfiles).not.toHaveBeenCalled();
  fireEvent.click(add);
  const dialog = await screen.findByRole('dialog', { name: '新建解析' });
  await waitFor(() => expect(within(dialog).getByRole('combobox', { name: '解析配置' })).toBeEnabled());
  expect(api.listFileParseProfiles).toHaveBeenCalledTimes(1);
  expect(api.listFileParseRequests).not.toHaveBeenCalled();
  expect(api.getFileParseRequest).not.toHaveBeenCalled();
});

it('preserves the old create action without granting request reads',async()=>{setup(false);const dialog=await create();expect(api.listFileParseRequests).not.toHaveBeenCalled();expect(api.getFileParseRequest).not.toHaveBeenCalled();expect(within(dialog).queryByRole('button',{name:'查看解析任务'})).not.toBeInTheDocument();expect(within(dialog).getByText('当前权限允许创建解析；任务详情需要请求读取权限。')).toBeVisible();});
it('keeps readers outside request submission',async()=>{setup(true,false);await waitFor(()=>expect(api.listFileParseRequests).toHaveBeenCalled());expect(screen.queryByRole('button',{name:/新建解析/})).not.toBeInTheDocument();expect(api.submitFileParseDebugRequest).not.toHaveBeenCalled();});

it('clears already-open private request detail when read is revoked but create remains',async()=>{
 const view=setup();const dialog=await create();fireEvent.click(within(dialog).getByRole('button',{name:'查看解析任务'}));await screen.findByRole('dialog',{name:`文件解析任务：${accepted.requestId}`});
 view.rerender(page({...view.auth,permissionsSet:new Set(['file-parsing:profile:read','file-parsing:request:debug'])}));await waitFor(()=>expect(screen.queryByRole('dialog',{name:`文件解析任务：${accepted.requestId}`})).not.toBeInTheDocument());expect(screen.getByRole('button',{name:/新建解析/})).toBeEnabled();
});
it('invalidates an in-flight request detail and its candidate reads on read revocation',async()=>{
 const view=setup();let resolve!:(value:typeof request)=>void;vi.mocked(api.getFileParseRequest).mockImplementation(()=>new Promise<typeof request>(yes=>{resolve=yes;}));const dialog=await create();fireEvent.click(within(dialog).getByRole('button',{name:'查看解析任务'}));await waitFor(()=>expect(api.getFileParseRequest).toHaveBeenCalledOnce());
 view.rerender(page({...view.auth,permissionsSet:new Set(['file-parsing:profile:read','file-parsing:request:debug'])}));await act(async()=>resolve(request));expect(screen.queryByRole('dialog',{name:`文件解析任务：${accepted.requestId}`})).not.toBeInTheDocument();expect(api.listFileParseCandidateItems).not.toHaveBeenCalled();expect(screen.getByRole('button',{name:/新建解析/})).toBeEnabled();
});
