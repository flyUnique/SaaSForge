import * as downloadTools from '../../../shared/utils/downloadBlob';
import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { PlatformConsoleAuthProvider } from '../../auth/AuthProvider';
import type { PlatformConsoleAuthState } from '../../../types';
import * as api from '../../../shared/api/fileParsingApi';
import * as files from '../../../shared/api/fileApi';
import { FileParseRequestCreateModal } from './FileParseRequestCreateModal';
const profile={id:'201',profileId:'201',profileCode:'documents',displayName:'Documents',businessHandlerCode:'handler',currentVersionId:'301',status:'ACTIVE' as const,rowVersionNo:'1',summaryColumns:[]};
const auth:PlatformConsoleAuthState={me:{app:{appId:'2',appCode:'app-a',appName:'A',appVersion:'0'},tenant:{tenantId:'9',tenantCode:'tenant-a',tenantName:'A',tenantType:'ADMIN',tenantVersion:'0'},principal:{principalId:'1',principalType:'SYS_USER',displayName:'User',userType:'INTERNAL'},roleCodes:[],permissionCodes:[],dataScopes:[],primaryOrgId:null,orgIds:[],positionIds:[],traceId:null,authMethod:'BEARER'},sessionVersion:'a',permissionsSet:new Set(['file-parsing:request:debug','file-parsing:profile:read']),rolesSet:new Set(),isAuthenticated:true,isInitializing:false,isSwitchingTenant:false,availableTenants:[],logout:vi.fn(),refreshMe:vi.fn(),loadAvailableTenants:vi.fn(),switchTenant:vi.fn()};
const callbacks={onClose:vi.fn(),onSubmitted:vi.fn()};
const result={requestId:'9007199254740993999',asyncJobId:'9101',profileVersionId:'301',status:'WAITING_CONFIRMATION' as const,reusedExisting:false};
function subject(state=auth){return <PlatformConsoleAuthProvider auth={state}><FileParseRequestCreateModal open initialProfileCode="documents" {...callbacks}/></PlatformConsoleAuthProvider>;}
function asset(file:File){return {fileCode:file.name,originalFilename:file.name,contentType:file.type,sizeBytes:file.size,uploadMode:'DIRECT' as const,status:'AVAILABLE' as const,sensitivityLevel:'INTERNAL' as const,createdAt:'',updatedAt:''};}
beforeEach(()=>{vi.spyOn(api,'listFileParseProfiles').mockResolvedValue([profile]);vi.spyOn(api,'submitFileParseDebugRequest').mockResolvedValue(result);vi.spyOn(files,'directUploadFile').mockImplementation(async file=>asset(file));callbacks.onClose.mockReset();callbacks.onSubmitted.mockReset();});
afterEach(()=>{cleanup();vi.restoreAllMocks();});
async function fill(){await screen.findByRole('dialog',{name:'新建解析'});await waitFor(()=>expect(api.listFileParseProfiles).toHaveBeenCalled());fireEvent.change(screen.getByLabelText('业务类型'),{target:{value:'DOCUMENT'}});fireEvent.change(screen.getByLabelText('业务 ID'),{target:{value:'ref-1'}});fireEvent.change(screen.getByLabelText('文件角色前缀'),{target:{value:'SOURCE'}});fireEvent.change(screen.getByLabelText('幂等键'),{target:{value:'exact-key'}});await userEvent.upload(screen.getByLabelText('选择本地文件'),[new File(['a'],'a.pdf',{type:'application/pdf'}),new File(['b'],'b.png',{type:'image/png'})]);}
it('submits the original file binding and exact business command and displays the accepted result',async()=>{
 renderWithDesign(subject());await fill();fireEvent.click(screen.getByRole('button',{name:'上传并提交解析'}));await waitFor(()=>expect(callbacks.onSubmitted).toHaveBeenCalledWith({...result,profileCode:'documents'}));
 expect(api.submitFileParseDebugRequest).toHaveBeenCalledWith({profileCode:'documents',bizType:'DOCUMENT',bizId:'ref-1',files:[{fileCode:'a.pdf',clientFileId:'a.pdf',bizRole:'SOURCE_1'},{fileCode:'b.png',clientFileId:'b.png',bizRole:'SOURCE_2'}],idempotencyKey:'exact-key',priority:5});
 expect(files.directUploadFile).toHaveBeenNthCalledWith(1,expect.any(File),{filePurpose:'FILE_PARSE_DEBUG',bizType:'DOCUMENT',bizId:'ref-1',bizRole:'SOURCE_1',visibility:'INTERNAL',sensitivityLevel:'INTERNAL'},expect.any(AbortSignal));
 expect(await screen.findByText(result.requestId)).toBeVisible();expect(api.submitFileParseDebugRequest).toHaveBeenCalledTimes(1);
});
it('reuses completed uploads after a partial upload failure',async()=>{
 vi.mocked(files.directUploadFile).mockImplementationOnce(async file=>asset(file)).mockRejectedValueOnce(new Error('upload failed')).mockImplementationOnce(async file=>asset(file));
 renderWithDesign(subject());await fill();fireEvent.click(screen.getByRole('button',{name:'上传并提交解析'}));await screen.findByText('upload failed');fireEvent.click(screen.getByRole('button',{name:'上传并提交解析'}));
 await waitFor(()=>expect(callbacks.onSubmitted).toHaveBeenCalledOnce());expect(files.directUploadFile).toHaveBeenCalledTimes(3);
});
it('keeps a frozen exact request after an ambiguous submission failure and retries without uploading or changing key',async()=>{
 vi.mocked(api.submitFileParseDebugRequest).mockRejectedValueOnce(new TypeError('response lost'));
 renderWithDesign(subject());await fill();fireEvent.click(screen.getByRole('button',{name:'上传并提交解析'}));await screen.findByText('response lost');const command=vi.mocked(api.submitFileParseDebugRequest).mock.calls[0][0];
 expect(screen.getByLabelText('业务 ID')).toBeDisabled();fireEvent.click(screen.getByRole('button',{name:'重试同一解析请求'}));await waitFor(()=>expect(callbacks.onSubmitted).toHaveBeenCalledOnce());
 expect(api.submitFileParseDebugRequest).toHaveBeenNthCalledWith(2,command);expect(files.directUploadFile).toHaveBeenCalledTimes(2);
});
it('confirms dirty close and locks pending duplicate submission and close',async()=>{
 let reject!:(e:Error)=>void;vi.mocked(files.directUploadFile).mockImplementationOnce(()=>new Promise<never>((_r,no)=>{reject=no;}));renderWithDesign(subject());await fill();
 fireEvent.click(screen.getByRole('button',{name:'取消新建解析'}));fireEvent.click(await screen.findByRole('button',{name:'继续编辑'}));expect(callbacks.onClose).not.toHaveBeenCalled();
 const button=screen.getByRole('button',{name:'上传并提交解析'});fireEvent.click(button);fireEvent.click(button);await waitFor(()=>expect(files.directUploadFile).toHaveBeenCalledTimes(1));expect(screen.getByRole('button',{name:'取消新建解析'})).toBeDisabled();
 await act(async()=>reject(new Error('upload failed')));expect(await screen.findByText('upload failed')).toBeVisible();expect(screen.getByLabelText('业务 ID')).toHaveValue('ref-1');
});
it.each(['app','tenant'] as const)('does not continue old uploads or publish their result after %s changes',async(scope)=>{
 let finish!:(value:files.FileAsset)=>void;vi.mocked(files.directUploadFile).mockImplementationOnce(()=>new Promise<files.FileAsset>(resolve=>{finish=resolve;}));const view=renderWithDesign(subject());await fill();fireEvent.click(screen.getByRole('button',{name:'上传并提交解析'}));await waitFor(()=>expect(files.directUploadFile).toHaveBeenCalledOnce());
 const next={...auth,sessionVersion:'b',me:{...auth.me!,app:scope==='app'?{...auth.me!.app,appId:'3'}:auth.me!.app,tenant:scope==='tenant'?{...auth.me!.tenant,tenantId:'10'}:auth.me!.tenant}};view.rerender(subject(next));await act(async()=>finish(asset(new File(['a'],'a.pdf'))));
 expect(api.submitFileParseDebugRequest).not.toHaveBeenCalled();expect(callbacks.onSubmitted).not.toHaveBeenCalled();expect(screen.queryByText('a.pdf')).not.toBeInTheDocument();
});
it('keeps the execute permission boundary even when the modal is rendered directly',async()=>{
 renderWithDesign(subject({...auth,permissionsSet:new Set(['file-parsing:profile:read'])}));expect(screen.queryByRole('button',{name:'上传并提交解析'})).not.toBeInTheDocument();expect(api.submitFileParseDebugRequest).not.toHaveBeenCalled();
});
it('preserves explicit demo initialization as an optional capability',async()=>{
 vi.spyOn(api,'ensureFileParseDemoProfile').mockResolvedValue({profileCode:'demo-batch-document',displayName:'Demo',businessHandlerCode:'demo',profileVersionId:'401',versionNo:1,status:'PUBLISHED'});
 vi.mocked(api.listFileParseProfiles).mockResolvedValueOnce([profile]).mockResolvedValueOnce([{...profile,profileCode:'demo-batch-document',displayName:'Demo',currentVersionId:'401'}]);
 renderWithDesign(subject());await waitFor(()=>expect(api.listFileParseProfiles).toHaveBeenCalledOnce());fireEvent.click(screen.getByText('接入示例（可选）'));fireEvent.click(await screen.findByRole('button',{name:'初始化内置示例 Profile'}));
 await waitFor(()=>expect(screen.getByLabelText('业务类型')).toHaveValue('FILE_PARSE_DEMO_BATCH'));expect(screen.getByLabelText('文件角色前缀')).toHaveValue('DEMO_INPUT');expect(api.submitFileParseDebugRequest).not.toHaveBeenCalled();
});
it('keeps accepted status when a post-acceptance refresh callback fails',async()=>{
 callbacks.onSubmitted.mockRejectedValueOnce(new Error('list unavailable'));renderWithDesign(subject());await fill();fireEvent.click(screen.getByRole('button',{name:'上传并提交解析'}));
 expect(await screen.findByText('请求已受理，列表暂时未能刷新；请按请求编号查询。')).toBeVisible();expect(screen.getByText(result.requestId)).toBeVisible();expect(screen.queryByRole('button',{name:'重试同一解析请求'})).not.toBeInTheDocument();expect(api.submitFileParseDebugRequest).toHaveBeenCalledTimes(1);
});
it('preserves PDF, image and ZIP batch acceptance and file role ordering',async()=>{
 renderWithDesign(subject());await fill();const input=screen.getByLabelText('选择本地文件');expect(input).toHaveAttribute('accept',expect.stringContaining('application/zip'));
 await userEvent.upload(input,[new File(['a'],'a.pdf',{type:'application/pdf'}),new File(['b'],'b.png',{type:'image/png'}),new File(['z'],'c.zip',{type:'application/zip'})]);fireEvent.click(screen.getByRole('button',{name:'上传并提交解析'}));await waitFor(()=>expect(callbacks.onSubmitted).toHaveBeenCalledOnce());expect(api.submitFileParseDebugRequest).toHaveBeenCalledWith(expect.objectContaining({files:[{fileCode:'a.pdf',clientFileId:'a.pdf',bizRole:'SOURCE_1'},{fileCode:'b.png',clientFileId:'b.png',bizRole:'SOURCE_2'},{fileCode:'c.zip',clientFileId:'c.zip',bizRole:'SOURCE_3'}]}));
});

it('explains reference steps and downloads independently of profile initialization or formal submission',async()=>{
 const download=vi.spyOn(api,'getFileParseDemoReferenceFile').mockResolvedValue({blob:new Blob(['zip']),filename:'reference.zip',contentType:'application/zip'});
 const original=URL.createObjectURL;const revoke=URL.revokeObjectURL;URL.createObjectURL=vi.fn(()=> 'blob:reference');URL.revokeObjectURL=vi.fn();const click=vi.spyOn(HTMLAnchorElement.prototype,'click').mockImplementation(()=>undefined);
 try {renderWithDesign(subject());await waitFor(()=>expect(api.listFileParseProfiles).toHaveBeenCalledOnce());fireEvent.click(screen.getByText('接入示例（可选）'));
 await waitFor(()=>expect(screen.getByText(/原生 Flow 参考/)).toBeVisible());fireEvent.click(screen.getByRole('button',{name:'下载两页参考 ZIP'}));await waitFor(()=>expect(click).toHaveBeenCalledOnce());
 expect(download).toHaveBeenCalledOnce();expect(api.submitFileParseDebugRequest).not.toHaveBeenCalled();expect(files.directUploadFile).not.toHaveBeenCalled();expect(screen.getByLabelText('业务类型')).toHaveValue('');expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:reference');
 }finally{URL.createObjectURL=original;URL.revokeObjectURL=revoke;}
});
it('keeps the reference download retry local and rejects a late download after the owner changes',async()=>{
 const save=vi.spyOn(downloadTools,'downloadBlob').mockImplementation(()=>undefined);let finish!:(response:{blob:Blob;filename:string})=>void;vi.spyOn(api,'getFileParseDemoReferenceFile').mockRejectedValueOnce(new Error('download unavailable')).mockImplementationOnce(()=>new Promise<{blob:Blob;filename:string}>(resolve=>{finish=resolve;}));
 const view=renderWithDesign(subject());await waitFor(()=>expect(api.listFileParseProfiles).toHaveBeenCalledOnce());fireEvent.click(screen.getByText('接入示例（可选）'));fireEvent.click(await screen.findByRole('button',{name:'下载两页参考 ZIP'}));await screen.findByText('download unavailable');expect(screen.getByLabelText('业务 ID')).not.toHaveValue('');
 fireEvent.click(screen.getByRole('button',{name:'下载两页参考 ZIP'}));await waitFor(()=>expect(finish).toBeTypeOf('function'));view.rerender(subject({...auth,me:{...auth.me!,app:{...auth.me!.app,appId:'3'}}}));await act(async()=>finish({blob:new Blob(['zip']),filename:'reference.zip'}));expect(screen.queryByText('download unavailable')).not.toBeInTheDocument();expect(save).not.toHaveBeenCalled();expect(api.submitFileParseDebugRequest).not.toHaveBeenCalled();
});

it('rejects invalid priorities before upload and submits the selected files once with priority zero', async () => {
  renderWithDesign(subject());
  await fill();
  const priority = screen.getByLabelText('优先级');
  const submit = screen.getByRole('button', { name: '上传并提交解析' });
  for (const original of ['101', '-1', '3.5', '']) {
    fireEvent.change(priority, { target: { value: original } });
    fireEvent.blur(priority);
    fireEvent.click(submit);
    expect(await screen.findByText('请输入 0 至 100 的整数')).toBeVisible();
    await waitFor(() => expect(priority).toHaveFocus());
    expect(priority).toHaveValue(original);
    expect(files.directUploadFile).not.toHaveBeenCalled();
    expect(api.submitFileParseDebugRequest).not.toHaveBeenCalled();
  }
  fireEvent.change(priority, { target: { value: '0' } });
  fireEvent.click(submit);
  await waitFor(() => expect(callbacks.onSubmitted).toHaveBeenCalledOnce());
  expect(files.directUploadFile).toHaveBeenCalledTimes(2);
  expect(api.submitFileParseDebugRequest).toHaveBeenCalledWith(expect.objectContaining({ priority: 0 }));
});

it('returns to the close action when an accepted request cannot be opened', async () => {
  const state = { ...auth, permissionsSet: new Set(['file-parsing:profile:read', 'file-parsing:request:debug']) };
  renderWithDesign(<PlatformConsoleAuthProvider auth={state}>
    <FileParseRequestCreateModal open initialProfileCode="documents" {...callbacks} onViewRequest={vi.fn()} />
  </PlatformConsoleAuthProvider>);
  await fill();
  await userEvent.click(screen.getByRole('button', { name: '上传并提交解析' }));
  const close = await screen.findByRole('button', { name: '关闭新建解析' });
  await waitFor(() => expect(close).toHaveFocus());
  expect(screen.getByText('当前权限允许创建解析；任务详情需要请求读取权限。')).toBeVisible();
  expect(screen.queryByRole('button', { name: '查看解析任务' })).not.toBeInTheDocument();
  await userEvent.click(close);
  expect(callbacks.onClose).toHaveBeenCalledOnce();
});
