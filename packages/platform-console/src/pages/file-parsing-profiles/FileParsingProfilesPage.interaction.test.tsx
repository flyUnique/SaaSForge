import { act, fireEvent, screen, waitFor, within, cleanup } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Routes, Route, useLocation } from 'react-router-dom';
import { beforeEach, afterEach, it, expect, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { PlatformConsoleAuthProvider } from '../../features/auth/AuthProvider';
import type { PlatformConsoleAuthState } from '../../types';
import type { FileParseCapabilityCatalog, FileParseProfileDetail, FileParseProfileVersion } from '../../entities/file-parsing/types';
import * as api from '../../shared/api/fileParsingApi';
import { FileParseProfileDetailPage } from './FileParseProfileDetailPage';
import { FileParseProfileEditorPage } from './FileParseProfileEditorPage';
import { FileParsingProfilesPage } from './FileParsingProfilesPage';
import { createDefaultDefinitionFormValue } from '../../features/file-parsing/profile-editor/fileParseProfileEditorOptions';

const registeredCatalog: FileParseCapabilityCatalog = {
  businessHandlers: [{ handlerCode: 'documents' }], contentTypes: ['application/pdf'],
  routePolicies: [{ policyCode: 'local-only-v1' }],
  processors: ['INPUT_VALIDATE', 'EXTRACT', 'CLEAN', 'BUSINESS_VALIDATE', 'BUILD_CANDIDATE'].map(stageCode => ({
    stageCode: stageCode as FileParseCapabilityCatalog['processors'][number]['stageCode'],
    processorCode: `registered.${stageCode}`, processorVersion: '1', allowedTargets: ['IN_PROCESS'], safeParameterSchema: { type: 'object' }, skippable: false
  }))
};
const definition = createDefaultDefinitionFormValue(registeredCatalog);
const draft: FileParseProfileVersion = { ...definition, id: '301', profileVersionId: '301', profileId: '201', profileCode: 'documents', versionNo: 1, businessHandlerCode: 'documents', status: 'DRAFT', contentHash: 'a'.repeat(64), rowVersionNo: '7' };
const detail: FileParseProfileDetail = { id: '201', profileId: '201', profileCode: 'documents', displayName: '文档配置', businessHandlerCode: 'documents', status: 'ACTIVE', rowVersionNo: '9', draftVersion: draft, versions: [draft] };
const auth: PlatformConsoleAuthState = {
  me: { app: { appId: '2', appCode: 'platform', appName: '平台', appVersion: '0' }, dataScopes: [], tenant: { tenantId: '9', tenantCode: 'admin', tenantName: '管理租户', tenantType: 'ADMIN', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: '管理员', userType: 'INTERNAL' }, roleCodes: [], permissionCodes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const },
  sessionVersion: 'session-a', permissionsSet: new Set(['file-parsing:profile:read', 'file-parsing:profile:write']), rolesSet: new Set(), availableTenants: [], isAuthenticated: true, isInitializing: false, isSwitchingTenant: false,
  logout: vi.fn(), refreshMe: async () => null, loadAvailableTenants: async () => [], switchTenant: async () => undefined
};
beforeEach(() => {
  vi.spyOn(window, 'scrollTo').mockImplementation(() => {});
  vi.spyOn(api, 'listFileParseProfiles').mockResolvedValue([detail]);
  vi.spyOn(api, 'getFileParseProfile').mockResolvedValue(detail);
  vi.spyOn(api, 'getFileParseCapabilityCatalog').mockResolvedValue(registeredCatalog);
});
afterEach(() => { cleanup(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });
it('loads the capability catalog only when opening the full editor from the details', async () => {
  renderWithDesign(subject());
  await screen.findByText('文档配置');
  expect(api.getFileParseCapabilityCatalog).not.toHaveBeenCalled();
  await userEvent.click(await screen.findByRole('button', { name: /查看/ }));
  const quick = await screen.findByRole('dialog', { name: '文件解析配置：documents' });
  expect(api.getFileParseCapabilityCatalog).not.toHaveBeenCalled();
  await userEvent.click(within(quick).getByRole('button', { name: '编辑配置' }));
  const workspace = await screen.findByRole('region', { name: '文件解析配置：documents' });
  expect(await within(workspace).findByLabelText('最大页数')).toBeInTheDocument();
  expect(api.getFileParseCapabilityCatalog).toHaveBeenCalledOnce();
});

it('uses the capability catalog to initialize a new configuration', async () => {
  renderWithDesign(subject());
  await screen.findByText('文档配置');
  expect(api.getFileParseCapabilityCatalog).not.toHaveBeenCalled();
  await userEvent.click(screen.getByRole('button', { name: /新建配置/ }));
  const create = await screen.findByRole('dialog', { name: '新建文件解析配置' });
  await advanceCreate(create);
  expect(within(create).getByLabelText('最大页数')).toHaveValue(String(definition.inputPolicy.maxPages));
  expect(api.getFileParseCapabilityCatalog).toHaveBeenCalledOnce();
});

it('retries a failed demanded catalog without initializing an incomplete create form', async () => {
  vi.mocked(api.getFileParseCapabilityCatalog).mockRejectedValueOnce(new Error('能力目录暂不可用'));
  renderWithDesign(subject());
  await screen.findByText('文档配置');
  await userEvent.click(screen.getByRole('button', { name: /新建配置/ }));
  const dialog = await screen.findByRole('dialog', { name: '新建文件解析配置' });
  expect(await within(dialog).findByText('能力目录暂不可用')).toBeInTheDocument();
  expect(within(dialog).queryByLabelText('最大页数')).not.toBeInTheDocument();
  await userEvent.click(within(dialog).getByRole('button', { name: '重试能力目录' }));
  await advanceCreate(dialog);
  expect(await within(dialog).findByLabelText('最大页数')).toHaveValue(String(definition.inputPolicy.maxPages));
  expect(api.getFileParseCapabilityCatalog).toHaveBeenCalledTimes(2);
});

it.each(['success', 'error'])('discards a late %s catalog from the previous authenticated owner', async outcome => {
  let finish!: (catalog: FileParseCapabilityCatalog) => void, fail!: (error: Error) => void;
  vi.mocked(api.getFileParseCapabilityCatalog).mockImplementationOnce(() => new Promise<FileParseCapabilityCatalog>((resolve, reject) => { finish = resolve; fail = reject; }));
  const view = renderWithDesign(subject());
  await screen.findByText('文档配置');
  await userEvent.click(screen.getByRole('button', { name: /新建配置/ }));
  expect(await screen.findByText('正在读取解析能力目录')).toBeInTheDocument();
  expect(api.getFileParseCapabilityCatalog).toHaveBeenCalledOnce();
  view.rerender(subject('session-b'));
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  await userEvent.click(screen.getByRole('button', { name: /新建配置/ }));
  const dialog = await screen.findByRole('dialog', { name: '新建文件解析配置' });
  await waitFor(() => expect(within(dialog).getByRole('button', { name: '继续配置' })).toBeEnabled());
  await act(async () => { if (outcome === 'success') finish({ ...registeredCatalog, businessHandlers: [{ handlerCode: 'old-only' }] }); else fail(new Error('old catalog denied')); });
  fireEvent.mouseDown(within(dialog).getByRole('combobox', { name: 'businessHandlerCode' }));
  expect((await screen.findAllByText('documents')).at(-1)).toBeInTheDocument();
  expect(screen.queryByText('old-only')).not.toBeInTheDocument();
  expect(screen.queryByText('old catalog denied')).not.toBeInTheDocument();
  expect(api.getFileParseCapabilityCatalog).toHaveBeenCalledTimes(2);
});
it('opens the standalone tool catalog directly from profile management', async () => {
  renderWithDesign(subject());
  await userEvent.click(screen.getByRole('button', { name: '工具目录' }));
  expect(screen.getByLabelText('当前路由')).toHaveTextContent('/platform/file-parsing/tools');
});
it('keeps the saved configuration readable when its capability catalog fails', async () => {
  vi.mocked(api.getFileParseCapabilityCatalog).mockRejectedValueOnce(new Error('能力目录暂不可用'));
  renderWithDesign(subject());
  const dialog = await open();
  await within(dialog).findByText('能力目录暂不可用');
  expect(within(dialog).getByLabelText('最大页数')).toHaveValue(String(draft.inputPolicy.maxPages));
  expect(within(dialog).getByRole('button', { name: '保存草稿' })).toBeDisabled();
  await userEvent.click(within(dialog).getByRole('button', { name: '重试能力目录' }));
  await waitFor(() => expect(within(dialog).getByRole('button', { name: '保存草稿' })).toBeEnabled());
});
function Location() { const location=useLocation(); return <output aria-label="当前路由">{location.pathname+location.search}</output>; }
async function advanceCreate(dialog: HTMLElement, code = 'created-docs', name = '新配置') {
  fireEvent.change(within(dialog).getByLabelText('profileCode'), { target: { value: code } });
  fireEvent.change(within(dialog).getByLabelText('显示名称'), { target: { value: name } });
  await waitFor(() => expect(within(dialog).getByRole('button', { name: '继续配置' })).toBeEnabled());
  fireEvent.mouseDown(within(dialog).getByRole('combobox', { name: 'businessHandlerCode' }));
  await userEvent.click((await screen.findAllByText('documents')).at(-1)!);
  await userEvent.click(within(dialog).getByRole('button', { name: '继续配置' }));
}

it('collects basic information before the full creation form and only writes on explicit submit', async () => {
  const created = { ...detail, profileCode: 'created-docs', draftVersion: { ...draft, profileCode: 'created-docs' } };
  const create = vi.spyOn(api, 'createFileParseProfile').mockResolvedValue(created);
  renderWithDesign(subject());
  await userEvent.click(await screen.findByRole('button', { name: /新建配置/ }));
  const dialog = await screen.findByRole('dialog', { name: '新建文件解析配置' });
  expect(within(dialog).queryByRole('button', { name: '创建草稿' })).not.toBeInTheDocument();
  expect(dialog.querySelectorAll('form form')).toHaveLength(0);
  await advanceCreate(dialog);
  expect(create).not.toHaveBeenCalled();
  await userEvent.click(within(dialog).getByRole('button', { name: '返回基础信息' }));
  expect(within(dialog).getByLabelText('profileCode')).toHaveValue('created-docs');
  await userEvent.click(within(dialog).getByRole('button', { name: '继续配置' }));
  await userEvent.click(profileSection(dialog, /质量与留存/));
  expect(within(dialog).getByLabelText('profileCode')).not.toBeVisible();
  await userEvent.click(within(dialog).getByRole('button', { name: '创建草稿' }));
  await waitFor(() => expect(create).toHaveBeenCalledWith(expect.objectContaining({ profileCode: 'created-docs', businessHandlerCode: 'documents' })));
  await waitFor(() => expect(screen.getByLabelText('当前路由')).toHaveTextContent('/profiles/201/editor?versionId=301'));
});

it('keeps the compact basic form visible when required creation fields are missing', async () => {
  const create = vi.spyOn(api, 'createFileParseProfile').mockResolvedValue(detail);
  renderWithDesign(subject());
  await userEvent.click(await screen.findByRole('button', { name: /新建配置/ }));
  const dialog = await screen.findByRole('dialog', { name: '新建文件解析配置' });
  await userEvent.click(within(dialog).getByRole('button', { name: '继续配置' }));
  expect(await within(dialog).findByText('请输入 profileCode')).toBeVisible();
  expect(within(dialog).getByLabelText('profileCode')).toBeVisible();
  expect(create).not.toHaveBeenCalled();
});

it('keeps refresh in the more menu and save in the fixed footer', async () => {
  renderWithDesign(subject());
  const dialog = await open();
  const save = within(dialog).getByRole('button', { name: /保存草稿/ });
  expect(save.closest('.management-workspace__footer')).not.toBeNull();
  expect(within(dialog).queryByRole('button', { name: /^刷\s*新$/ })).not.toBeInTheDocument();
  await userEvent.click(within(dialog).getByRole('button', { name: '更多操作' }));
  await userEvent.click(await screen.findByRole('menuitem', { name: '刷新配置' }));
  await waitFor(() => expect(api.getFileParseProfile).toHaveBeenCalledTimes(3));
});

it('discards unfinished editor state on refresh even when the server returns the same version', async () => {
  renderWithDesign(subject());
  const dialog = await open();
  await userEvent.click(profileSection(dialog, /输出结构/));
  await userEvent.click(within(dialog).getByRole('button', { name: '新增 Schema 字段' }));
  expect(within(dialog).getAllByLabelText(/^输出 Schema键 /).at(-1)).toHaveValue('');
  await userEvent.click(within(dialog).getByRole('button', { name: '更多操作' }));
  await userEvent.click(await screen.findByRole('menuitem', { name: '刷新配置' }));
  await userEvent.click(await screen.findByRole('button', { name: '放弃修改' }));
  await waitFor(() => expect(api.getFileParseProfile).toHaveBeenCalledTimes(3));
  await waitFor(() => expect(within(dialog).getAllByLabelText(/^输出 Schema键 /).map(input => (input as HTMLInputElement).value)).toEqual(['type', 'additionalProperties']));
});

it('removes a previous validation result as soon as a draft field changes', async () => {
  vi.spyOn(api, 'validateFileParseProfileDraft').mockResolvedValue({ valid: true, errors: [] });
  renderWithDesign(subject());
  const dialog = await open();
  await userEvent.click(within(dialog).getByRole('button', { name: '校验草稿' }));
  expect(await within(dialog).findByText('草稿校验通过')).toBeVisible();
  fireEvent.change(within(dialog).getByLabelText('最大页数'), { target: { value: '44' } });
  expect(within(dialog).queryByText('草稿校验通过')).not.toBeInTheDocument();
  expect(within(dialog).getByText(/已修改，保存后请重新校验/)).toBeVisible();
});

it('rejects a late validation belonging to a newer server revision', async () => {
  let resolve!: (value: { valid: boolean; errors: string[] }) => void;
  vi.spyOn(api, 'validateFileParseProfileDraft').mockImplementation(() => new Promise<{ valid: boolean; errors: string[] }>(r => { resolve = r; }));
  const publisher = { ...auth, permissionsSet: new Set([...auth.permissionsSet, 'file-parsing:profile:publish']) };
  renderWithDesign(subject('session-a', false, publisher));
  const dialog = await open();
  await userEvent.click(within(dialog).getByRole('button', { name: '校验草稿' }));
  vi.mocked(api.getFileParseProfile).mockResolvedValueOnce({ ...detail, draftVersion: { ...draft, rowVersionNo: '8', contentHash: 'b'.repeat(64) } });
  await act(async () => resolve({ valid: true, errors: [] }));
  expect(await within(dialog).findByText(/草稿版本已变化/)).toBeVisible();
  expect(within(dialog).queryByText('草稿校验通过')).not.toBeInTheDocument();
  expect(within(dialog).getByRole('button', { name: /^发\s*布$/ })).toBeDisabled();
});

it('requires saving dirty input before validating or publishing the saved draft', async () => {
  const publisher = { ...auth, permissionsSet: new Set([...auth.permissionsSet, 'file-parsing:profile:publish']) };
  renderWithDesign(subject('session-a', false, publisher));
  const dialog = await open();
  expect(within(dialog).getByRole('button', { name: /^发\s*布$/ })).toBeEnabled();
  fireEvent.change(within(dialog).getByLabelText('最大页数'), { target: { value: '44' } });
  expect(within(dialog).getByRole('button', { name: /^发\s*布$/ })).toBeDisabled();
  expect(within(dialog).getByRole('button', { name: '校验草稿' })).toBeDisabled();
});

it('opens version history from the more menu using the trusted App identity', async () => {
  const history = vi.fn(async () => new Response(JSON.stringify({ success: true, data: { items: [], total: '0', pageNo: 1, pageSize: 20, totalPages: '0', hasNext: false } })));
  vi.stubGlobal('fetch', history);
  renderWithDesign(subject());
  const dialog = await open();
  await userEvent.click(within(dialog).getByRole('button', { name: '更多操作' }));
  await userEvent.click(await screen.findByRole('menuitem', { name: '版本历史' }));
  await waitFor(() => expect(history).toHaveBeenCalled());
  const request = history.mock.calls[0] as unknown as [string];
  expect(request[0]).toContain('/metadata-changes/FILE_PARSE_PROFILE/documents/versions?');
  expect(request[0]).toContain('metadataScope=APP');
  expect(request[0]).not.toMatch(/[?&](appId|tenantId)=/);
});
function subject(sessionVersion = 'session-a', golden=false, state=auth, initialEntry='/platform/file-parsing/profiles') { return <PlatformConsoleAuthProvider auth={{ ...state, sessionVersion, permissionsSet:new Set([...state.permissionsSet,...(golden?['file-parsing:debug-run:execute']:[])]) }}><MemoryRouter initialEntries={[initialEntry]}><Routes><Route path="/platform/file-parsing/profiles/:profileId/editor" element={<FileParseProfileEditorPage />} /><Route path="/platform/file-parsing/profiles/:profileId" element={<FileParseProfileDetailPage />} /><Route path="*" element={<FileParsingProfilesPage />} /></Routes><Location /></MemoryRouter></PlatformConsoleAuthProvider>; }
function profileSection(container: HTMLElement, name: RegExp) { return within(container).queryByRole('tab', { name }) ?? within(container).getByRole('menuitem', { name }); }
async function showCleaning(dialog: HTMLElement) {
  await userEvent.click(profileSection(dialog, /阶段处理/));
  const button = within(dialog).queryByRole('button', { name: '选择清洗阶段' });
  if (button) await userEvent.click(button);
  else {
    const select = within(dialog).getByRole('combobox', { name: '当前处理阶段' });
    fireEvent.mouseDown(select); await userEvent.click((await screen.findAllByText('7. 清洗')).at(-1)!);
  }
}
async function open() {
  const existing = screen.queryByRole('region', { name: '文件解析配置：documents' });
  if (existing) return existing.closest('.management-workspace') as HTMLElement;
  if (screen.queryByLabelText('当前路由')?.textContent?.includes('/editor')) {
    const workspace = await screen.findByRole('region', { name: '文件解析配置：documents' });
    return workspace.closest('.management-workspace') as HTMLElement;
  }
  await userEvent.click(await screen.findByRole('button', { name: /查看/ }));
  const quick = await screen.findByRole('dialog', { name: '文件解析配置：documents' });
  await userEvent.click(within(quick).getByRole('button', { name: '编辑配置' }));
  const workspace = await screen.findByRole('region', { name: '文件解析配置：documents' });
  await within(workspace).findByLabelText('最大页数');
  return workspace.closest('.management-workspace') as HTMLElement;
}
it('blocks an excessive artifact retention period and allows correcting only that field', async () => {
  const save = vi.spyOn(api, 'saveFileParseProfileDraft').mockResolvedValue(draft);
  renderWithDesign(subject());
  const dialog = await open();
  await userEvent.click(profileSection(dialog, /质量与留存/));
  expect(within(dialog).getByLabelText('中间产物保留天数')).toHaveValue('7');
  expect(within(dialog).queryByLabelText('终态后候选结果保留天数')).not.toBeInTheDocument();
  const retention = within(dialog).getByLabelText('中间产物保留天数');
  const submit = within(dialog).getByRole('button', { name: /保存草稿/ });
  fireEvent.change(retention, { target: { value: '14' } });
  await userEvent.click(submit);
  expect(await within(dialog).findByText('请输入 1 至 7 的整数')).toBeVisible();
  await waitFor(() => expect(retention).toHaveFocus());
  expect(save).not.toHaveBeenCalled();
  fireEvent.change(retention, { target: { value: '6' } });
  await userEvent.click(submit);
  await waitFor(() => expect(save).toHaveBeenCalledWith('documents', expect.objectContaining({
    retentionPolicy: { intermediateDays: 6 }, expectedVersionNo: '7'
  })));
});
it('submits only enabled stages after switching a built-in optional stage off and on', async () => {
  const save = vi.spyOn(api, 'saveFileParseProfileDraft').mockResolvedValue(draft);
  renderWithDesign(subject());
  const dialog = await open();
  await showCleaning(dialog);
  const cleaning = within(dialog).getByRole('switch', { name: '启用清洗阶段' });
  await userEvent.click(cleaning);
  await userEvent.click(cleaning);
  expect(cleaning).not.toBeChecked();
  await userEvent.click(cleaning);
  await userEvent.click(within(dialog).getByRole('button', { name: /保存草稿/ }));
  await waitFor(() => expect(save).toHaveBeenCalledOnce());
  expect(save.mock.calls[0]![1]).toMatchObject({
    expectedVersionNo: '7',
    stageConfig: [
      { stageCode: 'INPUT_VALIDATE', processorCode: 'registered.INPUT_VALIDATE', weight: 20 },
      { stageCode: 'EXTRACT', processorCode: 'registered.EXTRACT', weight: 20 },
      { stageCode: 'CLEAN', processorCode: 'registered.CLEAN', processorVersion: '1', routePolicyCode: 'local-only-v1', safeParameters: {}, weight: 20 },
      { stageCode: 'BUSINESS_VALIDATE', processorCode: 'registered.BUSINESS_VALIDATE', weight: 20 },
      { stageCode: 'BUILD_CANDIDATE', processorCode: 'registered.BUILD_CANDIDATE', weight: 20 }
    ]
  });
});
it('protects an existing draft on return, pending save and failure without losing its input or version', async () => {
  let reject!: (error: Error) => void;
  const save = vi.spyOn(api, 'saveFileParseProfileDraft').mockImplementation(() => new Promise<FileParseProfileVersion>((_, fail) => { reject = fail; }));
  renderWithDesign(subject());
  const dialog = await open();
  fireEvent.change(within(dialog).getByLabelText('最大页数'), { target: { value: '200' } });
  await userEvent.click(within(dialog).getByRole('button', { name: '返回列表' }));
  await userEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
  expect(within(dialog).getByLabelText('最大页数')).toHaveValue('200');
  fireEvent.click(within(dialog).getByRole('button', { name: /保存草稿/ }));
  await waitFor(() => expect(save).toHaveBeenCalledWith('documents', expect.objectContaining({
    expectedVersionNo: '7', inputPolicy: expect.objectContaining({ maxPages: 200 })
  })));
  expect(within(dialog).getByRole('button', { name: '返回列表' })).toBeDisabled();
  fireEvent.keyDown(dialog, { key: 'Escape', keyCode: 27 });
  await act(async () => reject(new Error('草稿保存暂不可用')));
  expect(await screen.findByText('草稿保存暂不可用')).toBeInTheDocument();
  expect(within(dialog).getByLabelText('最大页数')).toHaveValue('200');
});
it('ignores a late old-session save after reopening the existing draft in a new session', async () => {
  let finish!: (value: FileParseProfileVersion) => void;
  const save = vi.spyOn(api, 'saveFileParseProfileDraft').mockImplementation(() => new Promise<FileParseProfileVersion>(resolve => { finish = resolve; }));
  const view = renderWithDesign(subject());
  let dialog = await open();
  fireEvent.change(within(dialog).getByLabelText('最大页数'), { target: { value: '200' } });
  await userEvent.click(within(dialog).getByRole('button', { name: /保存草稿/ }));
  await waitFor(() => expect(save).toHaveBeenCalledOnce());
  view.rerender(subject('session-b'));
  dialog = await open();
  fireEvent.change(within(dialog).getByLabelText('最大页数'), { target: { value: '156' } });
  await act(async () => finish({ ...draft, rowVersionNo: '8' }));
  expect(within(dialog).getByLabelText('最大页数')).toHaveValue('156');
  expect(api.getFileParseProfile).toHaveBeenCalledTimes(3);
});
it('protects unfinished JSON rows before they have a valid definition projection', async () => {
  renderWithDesign(subject());
  const dialog = await open();
  await userEvent.click(profileSection(dialog, /输出结构/));
  await userEvent.click(within(dialog).getByRole('button', { name: '新增 Schema 字段' }));
  await userEvent.click(within(dialog).getByRole('button', { name: '返回列表' }));
  expect(await screen.findByRole('button', { name: '继续编辑' })).toBeInTheDocument();
});
it('reports refresh failure without a success notification', async () => {
  renderWithDesign(subject());
  await screen.findByText('文档配置');
  vi.mocked(api.listFileParseProfiles).mockRejectedValueOnce(new Error('刷新不可用'));
  await userEvent.click(screen.getByRole('button', { name: /刷新/ }));
  expect(await screen.findByText('刷新不可用')).toBeInTheDocument();
  expect(screen.queryByText('已刷新')).not.toBeInTheDocument();
});
it('keeps publication confirmation visible until the server responds', async () => {
  let finish!: (value: FileParseProfileDetail) => void;
  const publish = vi.spyOn(api, 'publishFileParseProfileDraft').mockImplementation(() => new Promise<FileParseProfileDetail>(resolve => { finish = resolve; }));
  renderWithDesign(subject('session-a', false, { ...auth, permissionsSet: new Set([...auth.permissionsSet, 'file-parsing:profile:publish']) }));
  const dialog = await open();
  await userEvent.click(within(dialog).getByRole('button', { name: /^发\s*布$/ }));
  const confirmation = await screen.findByText('确认发布草稿？');
  const popover = confirmation.closest('.ant-popover')!;
  await userEvent.click(within(popover as HTMLElement).getByRole('button', { name: /^发\s*布$/ }));
  await waitFor(() => expect(publish).toHaveBeenCalledOnce());
  expect(confirmation).toBeVisible();
  await act(async () => finish({ ...detail, currentVersion: { ...draft, status: 'PUBLISHED' } }));
});

it('removes the configuration debug tab including the old query entry',async()=>{
 renderWithDesign(subject('session-a',false,auth,'/platform/file-parsing/profiles?tab=debug'));await screen.findByRole('button',{name:/查看/});expect(screen.queryByRole('tab',{name:'调试'})).not.toBeInTheDocument();expect(screen.queryByLabelText('选择本地文件')).not.toBeInTheDocument();
});
it.each(['DRAFT','PUBLISHED'] as const)('enters Golden with the exact displayed %s version',async(status)=>{
 const version={...draft,status};const loaded={...detail,draftVersion:status==='DRAFT'?version:undefined,currentVersion:status==='PUBLISHED'?version:undefined,versions:[version]};vi.mocked(api.getFileParseProfile).mockResolvedValue(loaded);
 renderWithDesign(subject('session-a',true));const dialog=await open();fireEvent.click(within(dialog).getByRole('button',{name:'进入 Golden 验证'}));await waitFor(()=>expect(screen.getByLabelText('当前路由')).toHaveTextContent('/platform/file-parsing/debug?'));const params=new URL(screen.getByLabelText('当前路由').textContent!,'http://local').searchParams;expect(Object.fromEntries(params)).toEqual({profileCode:'documents',profileVersionId:'301',profileRowVersion:'7',profileContentHash:'a'.repeat(64)});
});
it('keeps the saved version link blocked through dirty input, pending save, and save rejection',async()=>{
 let reject!:(failure:Error)=>void;vi.spyOn(api,'saveFileParseProfileDraft').mockImplementation(()=>new Promise<never>((_yes,no)=>{reject=no;}));renderWithDesign(subject('session-a',true));const dialog=await open();const link=within(dialog).getByRole('button',{name:'进入 Golden 验证'});
 expect(link).toBeEnabled();fireEvent.change(within(dialog).getByLabelText('最大页数'),{target:{value:'42'}});expect(link).toBeDisabled();expect(within(dialog).getByText('请先保存当前草稿，再进入 Golden 验证。')).toBeVisible();fireEvent.click(within(dialog).getByRole('button',{name:/保存草稿/}));await waitFor(()=>expect(api.saveFileParseProfileDraft).toHaveBeenCalledOnce());expect(link).toBeDisabled();await act(async()=>reject(new Error('conflict')));expect(link).toBeDisabled();expect(screen.getByLabelText('当前路由')).not.toHaveTextContent('/debug');
});
it('uses the new persistent CAS and hash after saving before entering Golden',async()=>{
 const saved={...draft,rowVersionNo:'9007199254740993123',contentHash:'b'.repeat(64)};vi.spyOn(api,'saveFileParseProfileDraft').mockResolvedValue(saved);vi.mocked(api.getFileParseProfile).mockResolvedValueOnce(detail).mockResolvedValueOnce(detail).mockResolvedValue({...detail,draftVersion:saved,versions:[saved]});
 renderWithDesign(subject('session-a',true));const dialog=await open();fireEvent.change(within(dialog).getByLabelText('最大页数'),{target:{value:'42'}});fireEvent.click(within(dialog).getByRole('button',{name:/保存草稿/}));const link=within(dialog).getByRole('button',{name:'进入 Golden 验证'});await waitFor(()=>expect(link).toBeEnabled());fireEvent.click(link);await waitFor(()=>expect(screen.getByLabelText('当前路由')).toHaveTextContent('profileRowVersion=9007199254740993123'));expect(screen.getByLabelText('当前路由')).toHaveTextContent('profileContentHash='+saved.contentHash);
});
it('does not grant Golden execution through profile maintenance permission',async()=>{renderWithDesign(subject());const dialog=await open();expect(within(dialog).getByRole('button',{name:'进入 Golden 验证'})).toBeDisabled();expect(within(dialog).getByText('需要 Golden 运行执行权限。')).toBeVisible();});
it.each(['app','tenant'] as const)('clears an old version entry when trusted %s changes even without changing the session label',async(scope)=>{
 const view=renderWithDesign(subject('session-a',true));await open();const next={...auth,me:{...auth.me!,app:scope==='app'?{...auth.me!.app,appId:'3'}:auth.me!.app,tenant:scope==='tenant'?{...auth.me!.tenant,tenantId:'10'}:auth.me!.tenant}};view.rerender(subject('session-a',true,next));await waitFor(()=>expect(api.getFileParseProfile).toHaveBeenCalledTimes(3)); expect(screen.getByRole('region',{name:'文件解析配置：documents'})).toBeInTheDocument();
});
it('blocks Golden navigation for unfinished output-schema JSON that has no valid projection',async()=>{
 renderWithDesign(subject('session-a',true));const dialog=await open();await userEvent.click(profileSection(dialog, /输出结构/));fireEvent.click(within(dialog).getByRole('button',{name:'新增 Schema 字段'}));expect(within(dialog).getByRole('button',{name:'进入 Golden 验证'})).toBeDisabled();expect(within(dialog).getAllByLabelText(/^输出 Schema键 /).at(-1)).toHaveValue('');
});

it('keeps a create failure inside its editor and clears it after a successful retry', async () => {
  const create = vi.spyOn(api, 'createFileParseProfile').mockRejectedValueOnce(new Error('safeParameters violates processor schema')).mockResolvedValueOnce({ ...detail, profileCode: 'retry-create' });
  renderWithDesign(subject());
  await userEvent.click(await screen.findByRole('button', { name: /新建配置/ }));
  const dialog = await screen.findByRole('dialog', { name: '新建文件解析配置' });
  await advanceCreate(dialog, 'retry-create', '重试配置');
  await userEvent.click(profileSection(dialog, /质量与留存/));
  await userEvent.click(within(dialog).getByRole('button', { name: '创建草稿' }));
  expect(await within(dialog).findByText('safeParameters violates processor schema')).toBeVisible();
  expect(screen.getAllByText('safeParameters violates processor schema')).toHaveLength(1);
  await userEvent.click(within(dialog).getByRole('button', { name: '创建草稿' }));
  await waitFor(() => expect(create).toHaveBeenCalledTimes(2));
  await waitFor(() => expect(screen.queryByText('safeParameters violates processor schema')).not.toBeInTheDocument());
});

it('saves a numeric processor union parameter through the actual profile editor without coercion', async () => {
  const unionCatalog = { ...registeredCatalog, processors: registeredCatalog.processors.map(processor => ({ ...processor,
    safeParameterSchema: processor.stageCode === 'EXTRACT' ? { type: 'object', properties: { choice: { type: ['string', 'number'] } }, required: ['choice'] } : { type: 'object' }
  })) };
  const unionDraft = { ...draft, stageConfig: draft.stageConfig.map(stage => stage.stageCode === 'EXTRACT' ? { ...stage, safeParameters: { choice: 42 } } : stage) };
  const saved = { ...unionDraft, rowVersionNo: '8' };
  vi.mocked(api.getFileParseCapabilityCatalog).mockResolvedValue(unionCatalog);
  vi.mocked(api.getFileParseProfile).mockResolvedValueOnce({ ...detail, draftVersion: unionDraft, versions: [unionDraft] }).mockResolvedValueOnce({ ...detail, draftVersion: unionDraft, versions: [unionDraft] })
    .mockResolvedValue({ ...detail, draftVersion: saved, versions: [saved] });
  const save = vi.spyOn(api, 'saveFileParseProfileDraft').mockResolvedValue(saved);
  renderWithDesign(subject());
  const dialog = await open();
  await userEvent.click(within(dialog).getByRole('button', { name: /保存草稿/ }));
  await waitFor(() => expect(save).toHaveBeenCalledWith('documents', expect.objectContaining({
    stageConfig: expect.arrayContaining([expect.objectContaining({ stageCode: 'EXTRACT', safeParameters: { choice: 42 } })])
  })));
});

it('restores list filters after the full workspace and resets both controls and actual conditions', async () => {
  vi.mocked(api.listFileParseProfiles).mockResolvedValue([detail, { ...detail, id: '202', profileId: '202', profileCode: 'other', displayName: '另一配置', businessHandlerCode: 'other' }]);
  renderWithDesign(subject('session-a', false, auth, '/platform/file-parsing/profiles?keyword=documents&status=ACTIVE'));
  await screen.findByText('文档配置'); expect(screen.queryByText('另一配置')).not.toBeInTheDocument();
  expect(screen.getByLabelText('关键字')).toHaveValue('documents');
  const workspace = await open(); await userEvent.click(within(workspace).getByRole('button', { name: '返回列表' }));
  await screen.findByText('文档配置'); expect(screen.getByLabelText('关键字')).toHaveValue('documents'); expect(screen.getByLabelText('当前路由')).toHaveTextContent('keyword=documents&status=ACTIVE');
  await userEvent.click(screen.getByRole('button', { name: /重\s*置/ }));
  expect(await screen.findByText('另一配置')).toBeInTheDocument(); expect(screen.getByLabelText('关键字')).toHaveValue('');
  expect(screen.getByLabelText('当前路由')).not.toHaveTextContent('keyword=');
});

it('moves keyboard focus into the current step of the creation dialog', async () => {
  renderWithDesign(subject());
  await userEvent.click(await screen.findByRole('button', { name: /新建配置/ }));
  const modal = await screen.findByRole('dialog', { name: '新建文件解析配置' });
  await advanceCreate(modal);
  await waitFor(() => expect(modal.querySelector('[role="tab"][aria-selected="true"]')).toHaveFocus());
  expect(document.activeElement).toHaveTextContent('输入策略');
  await userEvent.click(within(modal).getByRole('button', { name: '返回基础信息' }));
  await waitFor(() => expect(within(modal).getByLabelText('profileCode')).toHaveFocus());
  expect(within(modal).getByLabelText('显示名称')).toHaveValue('新配置');
});
