import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter, RouterProvider, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { PlatformConsoleAuthProvider } from '../../features/auth/AuthProvider';
import type { PlatformConsoleAuthState } from '../../types';
import type { FileParseCapabilityCatalog, FileParseProfileDetail, FileParseProfileVersion } from '../../entities/file-parsing/types';
import * as api from '../../shared/api/fileParsingApi';
import { ApiError } from '../../shared/api/httpClient';
import { FileParsingProfilesPage } from './FileParsingProfilesPage';
import { FileParseProfileDetailPage } from './FileParseProfileDetailPage';
import { FileParseProfileEditorPage } from './FileParseProfileEditorPage';
import { checkProfileTransition, matchesInitialProfile } from '../../features/file-parsing/profile-editor/profileTransition';
import { createDefaultDefinitionFormValue } from '../../features/file-parsing/profile-editor/fileParseProfileEditorOptions';

const catalog: FileParseCapabilityCatalog = { businessHandlers: [{ handlerCode: 'documents' }], contentTypes: ['application/pdf'], routePolicies: [{ policyCode: 'local-only-v1' }], processors: ['INPUT_VALIDATE', 'EXTRACT', 'BUSINESS_VALIDATE', 'BUILD_CANDIDATE'].map(stageCode => ({ stageCode: stageCode as FileParseCapabilityCatalog['processors'][number]['stageCode'], processorCode: `registered.${stageCode}`, processorVersion: '1', allowedTargets: ['IN_PROCESS'], safeParameterSchema: { type: 'object' }, skippable: false })) };
const draft: FileParseProfileVersion = { ...createDefaultDefinitionFormValue(catalog), id: '9007199254740993301', profileVersionId: '9007199254740993301', profileId: '9007199254740993201', profileCode: 'documents', versionNo: 2, businessHandlerCode: 'documents', status: 'DRAFT', contentHash: 'a'.repeat(64), rowVersionNo: '9007199254740993007' };
const published: FileParseProfileVersion = { ...draft, id: '9007199254740993300', profileVersionId: '9007199254740993300', status: 'PUBLISHED', versionNo: 1, inputPolicy: { ...draft.inputPolicy, maxPages: 11 } };
const detail: FileParseProfileDetail = { id: draft.profileId, profileId: draft.profileId, profileCode: 'documents', displayName: '文档配置', businessHandlerCode: 'documents', status: 'ACTIVE', rowVersionNo: '9007199254740993009', draftVersion: draft, currentVersion: published, currentVersionId: published.profileVersionId, versions: [published, draft] };
const NativeRequest = globalThis.Request;
const auth: PlatformConsoleAuthState = { me: { app: { appId: '2', appCode: 'platform', appName: '平台', appVersion: '0' }, dataScopes: [], tenant: { tenantId: '9', tenantCode: 'admin', tenantName: '管理租户', tenantType: 'ADMIN', tenantVersion: '0' }, principal: { principalType: 'SYS_USER', principalId: '1', displayName: '管理员', userType: 'INTERNAL' }, roleCodes: [], permissionCodes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' }, sessionVersion: 'a', permissionsSet: new Set(['file-parsing:profile:read', 'file-parsing:profile:write']), rolesSet: new Set(), availableTenants: [], isAuthenticated: true, isInitializing: false, isSwitchingTenant: false, logout: vi.fn(), refreshMe: async () => null, loadAvailableTenants: async () => [], switchTenant: async () => undefined };
beforeEach(() => { vi.stubGlobal('Request', class extends NativeRequest { constructor(input: RequestInfo | URL, init?: RequestInit) { super(input, { ...init, signal: undefined }); } }); vi.spyOn(api, 'listFileParseProfiles').mockResolvedValue([detail]); vi.spyOn(api, 'getFileParseProfile').mockResolvedValue(detail); vi.spyOn(api, 'getFileParseCapabilityCatalog').mockResolvedValue(catalog); vi.spyOn(api, 'createFileParseProfileDraft').mockResolvedValue(detail); });
afterEach(() => { cleanup(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });
function Location() { const location = useLocation(); return <output aria-label="当前位置">{location.pathname + location.search}</output>; }
function setup(mode = 'editor', state = auth, extra = '') {
 const router = createMemoryRouter([{ path: '/platform/file-parsing/profiles', element: <><span>配置来源列表</span><Location /></> }, { path: '/platform/file-parsing/profiles/:profileId', element: <><FileParseProfileDetailPage /><Location /></> }, { path: '/platform/file-parsing/profiles/:profileId/editor', element: <><FileParseProfileEditorPage /><Location /></> }], { initialEntries: ['/platform/file-parsing/profiles?keyword=documents&status=ACTIVE', { pathname: `/platform/file-parsing/profiles/${draft.profileId}${mode === 'editor' ? '/editor' : ''}`, search: extra, state: { profileCode: 'documents', returnTo: '/platform/file-parsing/profiles?keyword=documents&status=ACTIVE' } }] });
 const view = renderWithDesign(<PlatformConsoleAuthProvider auth={state}><RouterProvider router={router} /></PlatformConsoleAuthProvider>);
 return { router, view };
}
it('loads the exact string identity directly without creating a draft and keeps read permission readonly', async () => {
 setup('detail', { ...auth, permissionsSet: new Set(['file-parsing:profile:read']) });
 expect(await screen.findByLabelText('最大页数')).toBeDisabled();
 expect(screen.getByRole('button', { name: '返回列表' })).toBeEnabled();
 expect(screen.queryByRole('button', { name: '编辑配置' })).not.toBeInTheDocument();
 expect(api.getFileParseProfile).toHaveBeenCalledWith('documents');
 expect(api.createFileParseProfileDraft).not.toHaveBeenCalled();
});
it('rejects an identity mismatch instead of rendering another profile', async () => {
 vi.mocked(api.getFileParseProfile).mockResolvedValue({ ...detail, profileId: '999' }); setup();
 expect(await screen.findByText('配置不存在或当前无权访问')).toBeInTheDocument();
 expect(screen.queryByLabelText('最大页数')).not.toBeInTheDocument();
 expect(api.createFileParseProfileDraft).not.toHaveBeenCalled();
});
it('resolves a refreshed direct URL through the authorized list when no code hint exists', async () => {
 const router = createMemoryRouter([{ path: '/platform/file-parsing/profiles/:profileId', element: <FileParseProfileDetailPage /> }], { initialEntries: [`/platform/file-parsing/profiles/${draft.profileId}`] });
 renderWithDesign(<PlatformConsoleAuthProvider auth={auth}><RouterProvider router={router} /></PlatformConsoleAuthProvider>);
 await screen.findByLabelText('最大页数'); expect(api.listFileParseProfiles).toHaveBeenCalledOnce(); expect(api.getFileParseProfile).toHaveBeenCalledWith('documents');
});
it('selects a historical exact version without enabling draft writes and restores latest draft explicitly', async () => {
 setup('editor', auth, `?versionId=${published.profileVersionId}`);
 expect(await screen.findByLabelText('最大页数')).toHaveValue('11'); expect(screen.getByLabelText('最大页数')).toBeDisabled();
 expect(screen.queryByRole('button', { name: '保存草稿' })).not.toBeInTheDocument();
 await userEvent.click(screen.getByRole('button', { name: '查看最新版本' }));
 expect(await screen.findByRole('button', { name: '保存草稿' })).toBeEnabled();
 expect(screen.getByLabelText('最大页数')).toHaveValue(String(draft.inputPolicy.maxPages));
});
it('retains unfinished fields on canceled browser Back and restores source filters after confirmed departure', async () => {
 const { router } = setup(); await screen.findByLabelText('最大页数');
 fireEvent.change(screen.getByLabelText('最大页数'), { target: { value: '321' } });
 act(() => { void router.navigate(-1); });
 await userEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
 expect(screen.getByLabelText('最大页数')).toHaveValue('321');
 await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
 await userEvent.click(screen.getByRole('button', { name: '返回列表' }));
 await userEvent.click(await screen.findByRole('button', { name: /离\s*开/ }));
 expect(await screen.findByText('配置来源列表')).toBeInTheDocument(); expect(screen.getByLabelText('当前位置')).toHaveTextContent('?keyword=documents&status=ACTIVE');
});
it('blocks browser Back during a pending save and sends the precise draft CAS', async () => {
 let finish!: (version: FileParseProfileVersion) => void; const save = vi.spyOn(api, 'saveFileParseProfileDraft').mockImplementation(() => new Promise<Awaited<ReturnType<typeof api.saveFileParseProfileDraft>>>(resolve => { finish = resolve; }));
 const { router } = setup(); await screen.findByLabelText('最大页数'); fireEvent.change(screen.getByLabelText('最大页数'), { target: { value: '121' } });
 await userEvent.click(screen.getByRole('button', { name: '保存草稿' })); await waitFor(() => expect(save).toHaveBeenCalledWith('documents', expect.objectContaining({ expectedVersionNo: '9007199254740993007' })));
 act(() => { void router.navigate(-1); }); await waitFor(() => expect([...router.state.blockers.values()].every(blocker => blocker.state === 'unblocked')).toBe(true)); expect(screen.getByLabelText('当前位置')).toHaveTextContent('/editor');
 expect(screen.queryByRole('button', { name: /离\s*开/ })).not.toBeInTheDocument(); expect(screen.getByLabelText('最大页数')).toHaveValue('121');
 await act(async () => finish(draft));
});
it('clears old-owner direct detail and discards a late old-owner load', async () => {
 let finish!: (value: FileParseProfileDetail) => void; vi.mocked(api.getFileParseProfile).mockImplementationOnce(() => new Promise<Awaited<ReturnType<typeof api.getFileParseProfile>>>(resolve => { finish = resolve; }));
 const { router, view } = setup(); await waitFor(() => expect(api.getFileParseProfile).toHaveBeenCalledOnce());
 view.rerender(<PlatformConsoleAuthProvider auth={{ ...auth, sessionVersion: 'b', me: { ...auth.me!, tenant: { ...auth.me!.tenant, tenantId: '10' } } }}><RouterProvider router={router} /></PlatformConsoleAuthProvider>);
 expect(await screen.findByLabelText('最大页数')).toHaveValue(String(draft.inputPolicy.maxPages));
 await act(async () => finish({ ...detail, displayName: '旧租户的配置' })); expect(screen.queryByText('旧租户的配置')).not.toBeInTheDocument();
});

it('labels retired revisions consistently and prevents edits and Golden runs on that selection', async () => {
 const id = '9007199254740993303';
 const retired: FileParseProfileVersion = { ...published, id, profileVersionId: id, status: 'RETIRED', versionNo: 3 };
 vi.mocked(api.getFileParseProfile).mockResolvedValue({ ...detail, versions: [retired, ...detail.versions] });
 setup();
 await screen.findByLabelText('最大页数');
 fireEvent.mouseDown(screen.getByRole('combobox', { name: '查看配置版本' }));
 await userEvent.click((await screen.findAllByText('已退役 v3 · ' + id)).at(-1)!);
 expect(await screen.findByText('已退役 v3')).toBeVisible();
 expect(screen.getByLabelText('最大页数')).toBeDisabled();
 expect(screen.getByRole('button', { name: '进入 Golden 验证' })).toBeDisabled();
 await userEvent.click(screen.getByRole('button', { name: '查看最新版本' }));
 await waitFor(() => expect(screen.getByLabelText('最大页数')).toBeEnabled());
});

it('confirms an unfinished version switch once and keeps the historical selection readonly', async () => {
 setup(); await screen.findByLabelText('最大页数');
 fireEvent.change(screen.getByLabelText('最大页数'), { target: { value: '321' } });
 fireEvent.mouseDown(screen.getByRole('combobox', { name: '查看配置版本' }));
 await userEvent.click((await screen.findAllByText('已发布 v1 · 9007199254740993300')).at(-1)!);
 await userEvent.click(await screen.findByRole('button', { name: '放弃修改' }));
 await waitFor(() => expect(screen.getByLabelText('最大页数')).toHaveValue('11'));
 expect(screen.getByLabelText('最大页数')).toBeDisabled();
 await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
 expect(screen.getByLabelText('当前位置')).toHaveTextContent('versionId=9007199254740993300');
});
it('does not fetch or create a configuration after read permission is removed', async () => {
 setup('detail', { ...auth, permissionsSet: new Set(['file-parsing:profile:write']) });
 expect(await screen.findByText('无权查看文件解析配置')).toBeInTheDocument();
 expect(api.listFileParseProfiles).not.toHaveBeenCalled(); expect(api.getFileParseProfile).not.toHaveBeenCalled(); expect(api.getFileParseCapabilityCatalog).not.toHaveBeenCalled(); expect(api.createFileParseProfileDraft).not.toHaveBeenCalled();
});
it('does not silently replace an unavailable historical version with the latest draft', async () => {
 setup('detail', auth, '?versionId=999'); expect(await screen.findByText('指定配置版本不存在或当前无权访问')).toBeInTheDocument();
 expect(screen.queryByLabelText('最大页数')).not.toBeInTheDocument(); expect(api.createFileParseProfileDraft).not.toHaveBeenCalled();
});

it('creates a draft only by explicit action and switches its version URL to the latest draft', async () => {
 vi.mocked(api.getFileParseProfile).mockResolvedValue({ ...detail, draftVersion: undefined, versions: [published] });
 setup('editor', auth, `?versionId=${published.profileVersionId}`);
 expect(await screen.findByLabelText('最大页数')).toBeDisabled(); expect(api.createFileParseProfileDraft).not.toHaveBeenCalled();
 await userEvent.click(screen.getByRole('button', { name: /创建草稿/ }));
 await waitFor(() => expect(screen.getByRole('button', { name: '保存草稿' })).toBeEnabled());
 expect(screen.getByLabelText('最大页数')).toHaveValue(String(draft.inputPolicy.maxPages));
 await waitFor(() => expect(screen.getByLabelText('当前位置')).not.toHaveTextContent('versionId='));
});

it('keeps an unfinished create form when browser Back is canceled', async () => {
 const router = createMemoryRouter([{ path: '/platform/previous', element: <p>前一页面</p> }, { path: '/platform/file-parsing/profiles', element: <FileParsingProfilesPage /> }], { initialEntries: ['/platform/previous', '/platform/file-parsing/profiles'] });
 renderWithDesign(<PlatformConsoleAuthProvider auth={auth}><RouterProvider router={router} /></PlatformConsoleAuthProvider>);
 await userEvent.click(await screen.findByRole('button', { name: /新建配置/ }));
 fireEvent.change(await screen.findByLabelText('profileCode'), { target: { value: 'unsaved-profile' } });
 act(() => { void router.navigate(-1); });
 await userEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
 expect(screen.getByLabelText('profileCode')).toHaveValue('unsaved-profile'); expect(screen.queryByText('前一页面')).not.toBeInTheDocument();
});

it('rejects a refreshed response for another identity without replacing the displayed profile', async () => {
 vi.mocked(api.getFileParseProfile).mockResolvedValueOnce(detail).mockResolvedValue({ ...detail, profileId: '999', displayName: '另一配置的详情' });
 setup(); await screen.findByLabelText('最大页数');
 await userEvent.click(screen.getByRole('button', { name: '更多操作' }));
 await userEvent.click(await screen.findByRole('menuitem', { name: '刷新配置' }));
 expect(await screen.findByText('配置不存在或当前无权访问')).toBeInTheDocument(); expect(screen.queryByText('另一配置的详情')).not.toBeInTheDocument();
 expect(screen.getByLabelText('最大页数')).toHaveValue(String(draft.inputPolicy.maxPages));
});

it('keeps save, validate and publication reachable in the shared persistent action region', async () => {
 setup('editor', { ...auth, permissionsSet: new Set([...auth.permissionsSet, 'file-parsing:profile:publish']) });
 const save = await screen.findByRole('button', { name: '保存草稿' });
 expect(save.closest('.management-workspace__footer')).not.toBeNull();
 expect(screen.getByRole('button', { name: '校验草稿' }).closest('.management-workspace__footer')).not.toBeNull();
 expect(screen.getByRole('button', { name: /^发\s*布$/ }).closest('.management-workspace__footer')).not.toBeNull();
});

it('keeps section navigation separate from draft actions and retains input when switching sections', async () => {
 setup();
 fireEvent.change(await screen.findByLabelText('最大页数'), { target: { value: '42' } });
 const steps = screen.getByRole('group', { name: '配置分区导航' });
 await userEvent.click(within(steps).getByRole('button', { name: '下一步' }));
 expect(screen.getByRole('region', { name: '阶段处理配置' })).toBeVisible();
 expect(within(steps).queryByRole('button', { name: '保存草稿' })).not.toBeInTheDocument();
 await userEvent.click(within(steps).getByRole('button', { name: '上一步' }));
 expect(screen.getByLabelText('最大页数')).toHaveValue('42');
});

function renderProfileRoutes(state = auth) {
 const router = createMemoryRouter([
  { path: '/platform/file-parsing/profiles', element: <FileParsingProfilesPage /> },
  { path: '/platform/file-parsing/profiles/:profileId', element: <FileParseProfileDetailPage /> },
  { path: '/platform/file-parsing/profiles/:profileId/editor', element: <FileParseProfileEditorPage /> }
 ], { initialEntries: ['/platform/file-parsing/profiles?keyword=documents&status=ACTIVE'] });
 renderWithDesign(<PlatformConsoleAuthProvider auth={state}><RouterProvider router={router} /></PlatformConsoleAuthProvider>);
 return router;
}

function useMobileViewport() {
 const matchMedia = window.matchMedia.bind(window);
 vi.spyOn(window, 'matchMedia').mockImplementation(query => ({ ...matchMedia(query), matches: query === '(max-width: 767px)' }));
}

it('shows real mobile profile fields and opens a compact editor without creating a draft', async () => {
 useMobileViewport();
 vi.mocked(api.getFileParseProfile).mockResolvedValue({ ...detail, draftVersion: undefined, versions: [published] });
 const router = renderProfileRoutes();
 const list = await screen.findByRole('region', { name: '解析配置列表' });
 expect(await within(list).findByText('文档配置')).toBeVisible();
 expect(within(list).queryByRole('table')).not.toBeInTheDocument();
 expect(within(list).getByText('9007199254740993300')).toBeVisible();
 expect(within(list).getByText('9007199254740993009')).toBeVisible();
 expect(within(list).getByRole('button', { name: '查看' })).toBeVisible();
 await userEvent.click(within(list).getByRole('button', { name: '编辑' }));
 const quick = await screen.findByRole('dialog', { name: '编辑解析配置 · 文档配置' });
 expect(within(quick).getByLabelText('最大页数')).toBeDisabled();
 expect(api.createFileParseProfileDraft).not.toHaveBeenCalled();
 await userEvent.click(within(quick).getByRole('button', { name: '打开完整编辑' }));
 expect(router.state.location.pathname).toBe('/platform/file-parsing/profiles/9007199254740993201/editor');
 expect(await screen.findByLabelText('最大页数')).toBeDisabled();
 expect(api.createFileParseProfileDraft).not.toHaveBeenCalled();
});

it('saves a draft from the edit drawer with the original version lock and other sections intact', async () => {
 const save = vi.spyOn(api, 'saveFileParseProfileDraft').mockResolvedValue(draft);
 renderProfileRoutes();
 await userEvent.click(await screen.findByRole('button', { name: '编辑' }));
 const quick = await screen.findByRole('dialog', { name: '编辑解析配置 · 文档配置' });
 const pages = await within(quick).findByLabelText('最大页数');
 await waitFor(() => expect(pages).toBeEnabled());
 fireEvent.change(pages, { target: { value: '37' } });
 await userEvent.click(within(quick).getByRole('button', { name: '保存草稿' }));
 await waitFor(() => expect(save).toHaveBeenCalledWith('documents', expect.objectContaining({
  expectedVersionNo: draft.rowVersionNo,
  inputPolicy: { ...draft.inputPolicy, maxPages: 37 },
  outputSchema: draft.outputSchema,
  retentionPolicy: draft.retentionPolicy
 })));
 expect(api.createFileParseProfileDraft).not.toHaveBeenCalled();
});

it('offers mobile view without exposing edit to a read-only user', async () => {
 useMobileViewport();
 renderProfileRoutes({ ...auth, permissionsSet: new Set(['file-parsing:profile:read']) });
 const list = await screen.findByRole('region', { name: '解析配置列表' });
 const view = await within(list).findByRole('button', { name: /查看/ });
 expect(within(list).queryByRole('button', { name: '编辑' })).not.toBeInTheDocument();
 await userEvent.click(view);
 const quick = await screen.findByRole('dialog', { name: '文件解析配置：documents' });
 expect(within(quick).getByRole('button', { name: '查看完整详情' })).toBeVisible();
 expect(within(quick).queryByRole('button', { name: '编辑配置' })).not.toBeInTheDocument();
});

it('restores the chosen detail section after returning from the editor', async () => {
 vi.spyOn(window, 'scrollTo').mockImplementation(() => {});
 const router = renderProfileRoutes();
 await userEvent.click(await screen.findByRole('button', { name: /查看/ }));
 await userEvent.click(await screen.findByRole('button', { name: '查看完整详情' }));
 await userEvent.click(await screen.findByRole('tab', { name: '输出结构' }));
 await userEvent.click(screen.getByRole('button', { name: '编辑配置' }));
 await screen.findByRole('button', { name: '保存草稿' });
 await userEvent.click(screen.getByRole('button', { name: '返回来源页面' }));
 expect(await screen.findByRole('tab', { name: '输出结构' })).toHaveAttribute('aria-selected', 'true');
 expect(router.state.location.search).toBe('?versionId=9007199254740993301');
 await userEvent.click(screen.getByRole('button', { name: '返回列表' }));
 const view = await screen.findByRole('button', { name: '查看' });
 await waitFor(() => expect(view).toHaveFocus());
});

it('returns to the original detail version when a newer default becomes available', async () => {
 vi.mocked(api.getFileParseProfile).mockResolvedValueOnce({ ...detail, draftVersion: undefined, versions: [published] });
 const { router } = setup('detail');
 expect(await screen.findByLabelText('最大页数')).toHaveValue('11');
 await userEvent.click(screen.getByRole('button', { name: '编辑配置' }));
 expect(await screen.findByLabelText('最大页数')).toHaveValue('11');
 await userEvent.click(screen.getByRole('button', { name: '返回来源页面' }));
 expect(await screen.findByLabelText('最大页数')).toHaveValue('11');
 expect(router.state.location.search).toBe(`?versionId=${published.profileVersionId}`);
});

it('restores list scroll and the exact edit button after the returned list finishes loading', async () => {
 const scrollTo = vi.spyOn(window, 'scrollTo').mockImplementation(() => {});
 vi.stubGlobal('scrollY', 248);
 const other = { ...detail, profileId: '9007199254740993202', id: '9007199254740993202', displayName: '另一文档配置', profileCode: 'documents-secondary' };
 let finish!: (items: FileParseProfileDetail[]) => void;
 vi.mocked(api.listFileParseProfiles).mockResolvedValueOnce([other, detail])
  .mockImplementationOnce(() => new Promise<FileParseProfileDetail[]>(resolve => { finish = resolve; }));
 const router = renderProfileRoutes();
 const source = (await screen.findByText('文档配置')).closest('tr')!;
 await userEvent.click(within(source).getByRole('button', { name: '编辑' }));
 const quick = await screen.findByRole('dialog', { name: '编辑解析配置 · 文档配置' });
 await userEvent.click(within(quick).getByRole('button', { name: '打开完整编辑' }));
 await screen.findByRole('button', { name: '保存草稿' });
 await userEvent.click(screen.getByRole('button', { name: '返回列表' }));
 await waitFor(() => expect(api.listFileParseProfiles).toHaveBeenCalledTimes(2));
 expect(scrollTo).not.toHaveBeenCalledWith(0, 248);
 await act(async () => finish([other, detail]));
 const restored = (await screen.findByText('文档配置')).closest('tr')!;
 await waitFor(() => expect(within(restored).getByRole('button', { name: '编辑' })).toHaveFocus());
 expect(scrollTo).toHaveBeenCalledWith(0, 248);
 expect(router.state.location.search).toBe('?keyword=documents&status=ACTIVE');
});

it('shows mobile loading and lets the user retry a failed list without losing filters', async () => {
 useMobileViewport();
 let rejectLoad!: (error: Error) => void;
 vi.mocked(api.listFileParseProfiles)
  .mockImplementationOnce(() => new Promise<FileParseProfileDetail[]>((_resolve, reject) => { rejectLoad = reject; }))
  .mockResolvedValueOnce([]);
 const router = renderProfileRoutes();
 const list = await screen.findByRole('region', { name: '解析配置列表' });
 expect(list).toHaveAttribute('aria-busy', 'true');
 expect(within(list).getByText('正在加载…')).toBeVisible();
 await act(async () => rejectLoad(new Error('配置列表暂不可用')));
 expect(await within(list).findByRole('alert')).toHaveTextContent('配置列表暂不可用');
 await userEvent.click(within(list).getByRole('button', { name: /重\s*试/ }));
 expect(await within(list).findByText('暂无数据')).toBeVisible();
 expect(list).toHaveAttribute('aria-busy', 'false');
 expect(router.state.location.search).toBe('?keyword=documents&status=ACTIVE');
});

it('uses the confirmed draft response for the next save without replacing it from a second read', async () => {
 const saved = { ...draft, inputPolicy: { ...draft.inputPolicy, maxPages: 37 }, rowVersionNo: '9007199254740993008' };
 const save = vi.spyOn(api, 'saveFileParseProfileDraft').mockResolvedValue(saved);
 setup();
 fireEvent.change(await screen.findByLabelText('最大页数'), { target: { value: '37' } });
 const button = screen.getByRole('button', { name: '保存草稿' });
 await userEvent.click(button);
 await waitFor(() => expect(button).toHaveAttribute('aria-busy', 'false'));
 expect(screen.getByLabelText('最大页数')).toHaveValue('37');
 expect(api.getFileParseProfile).toHaveBeenCalledTimes(1);
 fireEvent.change(screen.getByLabelText('最大页数'), { target: { value: '38' } });
 await userEvent.click(button);
 await waitFor(() => expect(save).toHaveBeenLastCalledWith('documents', expect.objectContaining({
  expectedVersionNo: saved.rowVersionNo, inputPolicy: expect.objectContaining({ maxPages: 38 })
 })));
});

it('preserves dirty input when the save response points at another draft', async () => {
 vi.spyOn(api, 'saveFileParseProfileDraft').mockResolvedValue({ ...draft, profileVersionId: '9007199254740993309' });
 setup();
 fireEvent.change(await screen.findByLabelText('最大页数'), { target: { value: '39' } });
 await userEvent.click(screen.getByRole('button', { name: '保存草稿' }));
 expect(await screen.findByText(/保存回执与当前草稿不一致/)).toBeInTheDocument();
 expect(screen.getByLabelText('最大页数')).toHaveValue('39');
 expect(screen.getByRole('button', { name: '校验草稿' })).toBeDisabled();
 expect(api.getFileParseProfile).toHaveBeenCalledTimes(1);
});

it('keeps the local draft on a concurrent save and requires explicit discard before replacing it', async () => {
 const other = { ...draft, rowVersionNo: '9007199254740993008', inputPolicy: { ...draft.inputPolicy, maxPages: 41 } };
 vi.mocked(api.getFileParseProfile).mockResolvedValueOnce(detail).mockResolvedValue({
  ...detail, draftVersion: other, versions: [other, published]
 });
 const save = vi.spyOn(api, 'saveFileParseProfileDraft').mockRejectedValue(new ApiError('network', '网络异常'));
 setup();
 fireEvent.change(await screen.findByLabelText('最大页数'), { target: { value: '39' } });
 const button = screen.getByRole('button', { name: '保存草稿' });
 await userEvent.click(button);
 expect(await screen.findByText(/草稿版本已变化/)).toBeInTheDocument();
 expect(screen.getByLabelText('最大页数')).toHaveValue('39');
 expect(button).toBeDisabled();
 expect(screen.getByRole('button', { name: '校验草稿' })).toBeDisabled();
 await userEvent.click(screen.getByRole('button', { name: '刷新配置' }));
 await userEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
 await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
 expect(screen.getByLabelText('最大页数')).toHaveValue('39');
 await userEvent.click(screen.getByRole('button', { name: '刷新配置' }));
 await userEvent.click(await screen.findByRole('button', { name: '放弃修改' }));
 await waitFor(() => expect(screen.getByLabelText('最大页数')).toHaveValue('41'));
 expect(screen.queryByText(/草稿版本已变化/)).not.toBeInTheDocument();
 expect(button).toBeEnabled();
 expect(save).toHaveBeenCalledOnce();
});

it('accepts only the exact published revision after a missing response', () => {
  const promoted = { ...draft, status: 'PUBLISHED' as const, rowVersionNo: '9007199254740993008' };
  const result = { ...detail, status: 'ACTIVE' as const, rowVersionNo: '9007199254740993010', draftVersion: undefined,
    currentVersionId: draft.profileVersionId, currentVersion: promoted, versions: [published, promoted] };
  const check = (after: FileParseProfileDetail) => checkProfileTransition('publish-draft', detail, after);
  expect(check(detail)).toBe('unchanged');
  expect(check(result)).toBe('verified');
  expect(check({ ...result, profileId: '9007199254740993202' })).toBe('conflict');
  expect(check({ ...result, rowVersionNo: '9007199254740993011' })).toBe('conflict');
  expect(check({ ...result, currentVersion: { ...promoted, rowVersionNo: '9007199254740993009' } })).toBe('conflict');
  expect(check({ ...result, currentVersion: { ...promoted, inputPolicy: published.inputPolicy } })).toBe('conflict');
  expect(check({ ...result, currentVersionId: published.profileVersionId })).toBe('conflict');
});

it('requires the next new version to clone current content and preserves the draft revision on status changes', () => {
  const original = { ...detail, draftVersion: undefined, versions: [published] };
  const clone = { ...draft, rowVersionNo: '0', inputPolicy: published.inputPolicy };
  const created = { ...detail, draftVersion: clone, versions: [published, clone] };
  expect(checkProfileTransition('create-draft', original, created)).toBe('verified');
  for (const changed of [{ ...clone, rowVersionNo: '1' }, { ...clone, versionNo: 3 },
    { ...clone, inputPolicy: draft.inputPolicy }, { ...clone, profileVersionId: published.profileVersionId }]) {
    expect(checkProfileTransition('create-draft', original, { ...created, draftVersion: changed })).toBe('conflict');
  }
  const disabled = { ...detail, rowVersionNo: '9007199254740993010', status: 'DISABLED' as const };
  expect(checkProfileTransition('disable', detail, disabled)).toBe('verified');
  expect(checkProfileTransition('enable', detail, disabled)).toBe('conflict');
  expect(checkProfileTransition('disable', detail, { ...disabled, draftVersion: clone })).toBe('conflict');
});

it('requires the unmodified first draft of the same profile before leaving the creation dialog', () => {
  const first = { ...draft, rowVersionNo: '0', versionNo: 1 };
  const receipt = { ...detail, status: 'DRAFT' as const, rowVersionNo: '0', currentVersionId: undefined,
    currentVersion: undefined, versions: [first], draftVersion: first };
  const submitted = { ...draft, displayName: detail.displayName };
  expect(matchesInitialProfile(receipt, submitted)).toBe(true);
  expect(matchesInitialProfile({ ...receipt, currentVersionId: '5' }, submitted)).toBe(false);
  expect(matchesInitialProfile({ ...receipt, versions: [published, first] }, submitted)).toBe(false);
  expect(matchesInitialProfile({ ...receipt, rowVersionNo: '1' }, submitted)).toBe(false);
  expect(matchesInitialProfile(receipt, { ...submitted, displayName: 'other' })).toBe(false);
  expect(matchesInitialProfile(receipt, { ...submitted, inputPolicy: published.inputPolicy })).toBe(false);
});
