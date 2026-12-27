import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import * as api from '../../../shared/api/exchangeTemplateApi';
import * as files from './exchangeFiles';
import { ExchangeTemplateDrawer } from './ExchangeTemplateDrawer';
const access = vi.hoisted(() => ({ write: true }));
vi.mock('../../permissions/usePermission', () => ({ usePermission: () => access.write }));
const template: api.ExchangeTemplate = { id: '9007199254740993', templateCode: 'sample_import', direction: 'IMPORT', metadataScope: 'APP', enabled: true };
const version: api.ExchangeTemplateVersion = { versionId: '9007199254740993999', resourceId: template.id, versionNo: 2, source: 'ONLINE', status: 'DRAFT', contentDigest: 'exact-digest', processingMode: 'STRICT_TEMPLATE', importHandlerCode: 'handler', definition: {}, maxRows: 1000, timeoutSeconds: 60 };
beforeEach(() => {
 access.write = true;
 vi.spyOn(api, 'listExchangeTemplateVersions').mockResolvedValue({ items: [version], total: 1, pageNo: 1, pageSize: 10, totalPages: 1, hasNext: false });
 vi.spyOn(api, 'listExchangeImportHandlers').mockResolvedValue([{ handlerCode: 'handler', supportedCommitModes: ['ATOMIC'] }]);
});
afterEach(() => { cleanup(); vi.restoreAllMocks(); });
async function openVersion() { render(<ExchangeTemplateDrawer template={template} onClose={vi.fn()} onChanged={vi.fn()} />); fireEvent.click(await screen.findByRole('button', { name: '查看版本 2' })); return screen.findByRole('tab', { name: /配置定义$/ }); }
it('separates version management and preserves unfinished JSON across sections and cancelled return', async () => {
 render(<ExchangeTemplateDrawer template={template} onClose={vi.fn()} onChanged={vi.fn()} />);
 expect(await screen.findByRole('button', { name: '查看版本 2' })).toBeVisible(); expect(screen.queryByText('模板配置')).not.toBeInTheDocument();
 fireEvent.click(screen.getByRole('button', { name: '查看版本 2' })); fireEvent.click(await screen.findByRole('button', { name: /新增参数/ }));
 fireEvent.click(screen.getByRole('tab', { name: '模板工作簿' })); fireEvent.click(screen.getByRole('tab', { name: /配置定义$/ }));
 expect(screen.getByLabelText('模板配置键 1')).toHaveValue(''); fireEvent.click(screen.getByRole('button', { name: '返回版本列表' }));
 fireEvent.click(await screen.findByRole('button', { name: '继续编辑' })); expect(screen.getByLabelText('模板配置键 1')).toHaveValue('');
});
it('retains a rejected save and preserves the exact version and content digest while blocking duplicate writes', async () => {
 let reject!: (error: Error) => void; const update = vi.spyOn(api, 'updateExchangeTemplateDraft').mockImplementation(() => new Promise<never>((_resolve, fail) => { reject = fail; }));
 await openVersion(); fireEvent.click(await screen.findByRole('button', { name: /新增参数/ })); fireEvent.change(screen.getByLabelText('模板配置键 1'), { target: { value: 'sheet' } });
 const save = screen.getByRole('button', { name: '保存模板配置' }); fireEvent.click(save); fireEvent.click(save);
 await waitFor(() => expect(update).toHaveBeenCalledTimes(1)); expect(update).toHaveBeenCalledWith(version.versionId, 'exact-digest', { sheet: '' });
 expect(screen.getByRole('button', { name: '返回版本列表' })).toBeDisabled(); expect(screen.getByRole('button', { name: '关闭模板管理' })).toBeDisabled();
 await act(async () => reject(new Error('digest rejected'))); expect(await screen.findByText('digest rejected')).toBeVisible(); expect(screen.getByLabelText('模板配置键 1')).toHaveValue('sheet');
 fireEvent.change(screen.getByLabelText('模板配置键 1'), { target: { value: 'sheetName' } });
 expect(screen.queryByText('digest rejected')).not.toBeInTheDocument();
 update.mockResolvedValueOnce({ ...version, contentDigest: 'saved-digest', definition: { sheetName: '' } });
 fireEvent.click(save);
 expect(await screen.findByText('模板配置已保存')).toBeVisible();
 expect(update).toHaveBeenCalledTimes(2);
 expect(update).toHaveBeenLastCalledWith(version.versionId, 'exact-digest', { sheetName: '' });
 fireEvent.change(screen.getByLabelText('模板配置值 1'), { target: { value: 'Sheet1' } });
 expect(screen.queryByText('模板配置已保存')).not.toBeInTheDocument();
});
it('keeps the selected workbook across sections and submits its original binding and digest', async () => {
 const file = new File(['workbook'], 'sample.xlsx', { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' });
 const upload = vi.spyOn(files, 'uploadExchangeWorkbook').mockResolvedValue({ fileCode: 'file-code', originalFilename: 'sample.xlsx', contentType: file.type, sizeBytes: file.size, uploadMode: 'DIRECT', status: 'AVAILABLE', sensitivityLevel: 'INTERNAL', createdAt: '', updatedAt: '' });
 const seal = vi.spyOn(api, 'uploadExchangeTemplateWorkbook').mockResolvedValue({
   versionId: version.versionId, valid: true, validationStatus: 'VALID', templateFileCode: 'file-code', contentDigest: 'sealed'
 });
 const detail = vi.spyOn(api, 'getExchangeTemplateVersion').mockRejectedValue(new Error('offline'));
 await openVersion(); fireEvent.click(screen.getByRole('tab', { name: '模板工作簿' }));
 fireEvent.change(document.querySelector('input[type=file]')!, { target: { files: [file] } }); await screen.findByText('sample.xlsx');
 fireEvent.click(screen.getByRole('tab', { name: /配置定义$/ })); fireEvent.click(screen.getByRole('tab', { name: '模板工作簿' }));
 expect(await screen.findByText('sample.xlsx')).toBeVisible(); fireEvent.click(screen.getByRole('button', { name: '上传并封存工作簿' }));
 await waitFor(() => expect(seal).toHaveBeenCalledWith(version.versionId, 'exact-digest', 'file-code'));
 expect(upload).toHaveBeenCalledWith(file, 'exchange_template_version', version.versionId, 'EXCHANGE_TEMPLATE_SOURCE', expect.any(AbortSignal));
 expect(await screen.findByText('工作簿已校验并封存')).toBeVisible();
 expect(within(screen.getByRole('dialog')).getByText('工作簿引用：file-code')).toBeVisible();
 fireEvent.click(screen.getByRole('tab', { name: '校验与发布' }));
 expect(screen.getByText('sealed')).toBeVisible();
 expect(detail).not.toHaveBeenCalled();
 expect(within(screen.getByRole('dialog')).queryByText('工作簿已校验并封存')).not.toBeInTheDocument();
});
it('only refreshes a changed definition and retries a failed read without resubmitting', async () => {
 const receipt: api.TemplateVersionReceipt = {
   resourceId: template.id, versionId: version.versionId, source: 'ONLINE',
   versionNo: 2, status: 'PENDING_REVIEW', contentDigest: 'changed'
 };
 const submit = vi.spyOn(api, 'submitExchangeTemplateVersion').mockResolvedValue(receipt);
 const read = vi.spyOn(api, 'getExchangeTemplateVersion')
   .mockRejectedValueOnce(new Error('offline'))
   .mockResolvedValueOnce({ ...version, ...receipt, definition: { sheetName: '新工作表' } });
 await openVersion();
 fireEvent.click(screen.getByRole('tab', { name: '校验与发布' }));
 fireEvent.click(screen.getByRole('button', { name: '提交审核' }));
 expect(await screen.findByText('offline')).toBeVisible();
 expect(screen.queryByRole('button', { name: '提交审核' })).not.toBeInTheDocument();
 expect(screen.queryByRole('button', { name: '审批发布' })).not.toBeInTheDocument();
 fireEvent.click(screen.getByRole('button', { name: '重试加载指定版本' }));
 expect(await screen.findByLabelText('模板配置值 1')).toHaveValue('新工作表');
 expect(screen.getByLabelText('模板配置值 1')).toBeDisabled();
 fireEvent.click(screen.getByRole('tab', { name: '校验与发布' }));
 expect(screen.getByText('changed')).toBeVisible();
 expect(screen.getByRole('button', { name: '审批发布' })).toBeEnabled();
 expect(submit).toHaveBeenCalledTimes(1);
 expect(read.mock.calls).toEqual([[version.versionId], [version.versionId]]);
});
it('keeps read-only viewers outside lifecycle mutations', async () => {
 access.write = false;
 await openVersion();
 const configuration = within(screen.getByRole('tabpanel', { name: /配置定义$/ }));
 expect(configuration.getByText('严格模板导入')).toBeVisible();
 expect(configuration.getByText('草稿')).toBeVisible();
 expect(configuration.queryByText('exact-digest')).not.toBeInTheDocument();
 expect(screen.queryByRole('button', { name: '保存模板配置' })).not.toBeInTheDocument();

 fireEvent.click(screen.getByRole('tab', { name: '校验与发布' }));
 expect(within(screen.getByRole('tabpanel', { name: '校验与发布' })).getByText('exact-digest')).toBeVisible();
 expect(screen.queryByRole('button', { name: '提交审核' })).not.toBeInTheDocument();
 expect(screen.queryByRole('button', { name: '审批发布' })).not.toBeInTheDocument();
});
it('retains the review state after the server refuses creator self-approval', async () => {
 const pending = { ...version, status: 'PENDING_REVIEW' as const };
 vi.mocked(api.listExchangeTemplateVersions).mockResolvedValue({ items: [pending], total: 1, pageNo: 1, pageSize: 10, totalPages: 1, hasNext: false });
 const approve = vi.spyOn(api, 'approveExchangeTemplateVersion').mockRejectedValue(new Error('创建人不能审核自己的版本'));
 await openVersion(); fireEvent.click(screen.getByRole('tab', { name: '校验与发布' }));
 expect(screen.queryByRole('button', { name: '提交审核' })).not.toBeInTheDocument();
 fireEvent.click(await screen.findByRole('button', { name: '审批发布' })); fireEvent.click(await screen.findByRole('button', { name: /^发\s*布$/ }));
 await waitFor(() => expect(approve).toHaveBeenCalledWith(version.versionId));
 expect(await screen.findByText('创建人不能审核自己的版本')).toBeVisible(); expect(screen.getByRole('button', { name: '审批发布' })).toBeEnabled(); expect(screen.queryByRole('button', { name: '归档版本' })).not.toBeInTheDocument();
});
it('returns keyboard focus to the version entry after leaving the workspace', async () => {
 await openVersion(); fireEvent.click(screen.getByRole('button', { name: '返回版本列表' }));
 await waitFor(() => expect(screen.getByRole('button', { name: '查看版本 2' })).toHaveFocus());
});

it('does not seal an uploaded workbook after its editor owner has been removed', async () => {
 const file = new File(['workbook'], 'late.xlsx', { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' });
 let finish!: (value: Awaited<ReturnType<typeof files.uploadExchangeWorkbook>>) => void;
 const upload = vi.spyOn(files, 'uploadExchangeWorkbook').mockImplementation(() => new Promise<Awaited<ReturnType<typeof files.uploadExchangeWorkbook>>>(resolve => { finish = resolve; }));
 const seal = vi.spyOn(api, 'uploadExchangeTemplateWorkbook');
 await openVersion(); fireEvent.click(screen.getByRole('tab', { name: '模板工作簿' }));
 fireEvent.change(document.querySelector('input[type=file]')!, { target: { files: [file] } });
 await screen.findByText('late.xlsx'); fireEvent.click(screen.getByRole('button', { name: '上传并封存工作簿' }));
 await waitFor(() => expect(upload).toHaveBeenCalledTimes(1));
 cleanup();
 await act(async () => finish({ fileCode: 'late-file', originalFilename: file.name, contentType: file.type, sizeBytes: file.size, uploadMode: 'DIRECT', status: 'AVAILABLE', sensitivityLevel: 'INTERNAL', createdAt: '', updatedAt: '' }));
 expect(seal).not.toHaveBeenCalled();
});
it('keeps version selection locked until an explicitly requested historical version finishes loading', async () => {
 let finish!: (value: api.ExchangeTemplateVersion) => void;
 vi.spyOn(api, 'getExchangeTemplateVersion').mockImplementation(() => new Promise<Awaited<ReturnType<typeof api.getExchangeTemplateVersion>>>(resolve => { finish = resolve; }));
 render(<ExchangeTemplateDrawer template={template} initialVersionId={version.versionId} presentation="workspace" onClose={vi.fn()} onChanged={vi.fn()} />);
 const entry = await screen.findByRole('button', { name: '查看版本 2' });
 await waitFor(() => expect(api.listExchangeTemplateVersions).toHaveBeenCalled());
 expect(entry).toBeDisabled();
 await act(async () => finish(version));
 expect(await screen.findByRole('tab', { name: /配置定义$/ })).toBeInTheDocument();
});

it('only accepts the requested template and version on each retry', async () => {
 const get = vi.spyOn(api, 'getExchangeTemplateVersion')
   .mockResolvedValueOnce({ ...version, resourceId: '399' })
   .mockResolvedValueOnce({ ...version, versionId: '998' })
   .mockResolvedValueOnce(version);
 render(<ExchangeTemplateDrawer template={template} initialVersionId={version.versionId} presentation="workspace" onClose={vi.fn()} onChanged={vi.fn()} />);
 for (const message of ['版本归属与当前模板不一致', '版本标识与请求不一致']) {
   expect(await screen.findByText(message)).toBeVisible();
   expect(screen.getByRole('button', { name: '查看版本 2' })).toBeDisabled();
   expect(screen.queryByRole('tab', { name: /配置定义$/ })).not.toBeInTheDocument();
   fireEvent.click(screen.getByRole('button', { name: '重试加载指定版本' }));
 }
 expect(await screen.findByRole('tab', { name: /配置定义$/ })).toHaveFocus();
 expect(get.mock.calls.map(([id]) => id)).toEqual(Array(3).fill(version.versionId));
 expect(api.listExchangeTemplateVersions).toHaveBeenCalledOnce();
});

it('keeps the confirmed version read-only when an older list response arrives later', async () => {
 type Result = Awaited<ReturnType<typeof api.listExchangeTemplateVersions>>;
 let finish!: (page: Result) => void;
 vi.mocked(api.listExchangeTemplateVersions).mockImplementation(() => new Promise<Result>(resolve => { finish = resolve; }));
 vi.spyOn(api, 'getExchangeTemplateVersion').mockResolvedValue({ ...version, status: 'PUBLISHED', contentDigest: 'published' });
 render(<ExchangeTemplateDrawer template={template} initialVersionId={version.versionId} presentation="workspace" onClose={vi.fn()} onChanged={vi.fn()} />);
 fireEvent.click(await screen.findByRole('tab', { name: '校验与发布' }));
 await act(async () => finish({ items: [version], total: 1, pageNo: 1, pageSize: 10, totalPages: 1, hasNext: false }));
 expect(screen.getByText('published')).toBeVisible();
 expect(screen.getByRole('button', { name: '归档版本' })).toBeEnabled();
 expect(screen.queryByRole('button', { name: '提交审核' })).not.toBeInTheDocument();
});
