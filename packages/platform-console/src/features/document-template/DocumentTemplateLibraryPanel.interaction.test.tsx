import { act, fireEvent, screen, waitFor, within, cleanup } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, it, expect, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { PlatformConsoleAuthProvider } from '../auth/AuthProvider';
import type { PlatformConsoleAuthState } from '../../types';
import * as api from '../../shared/api/documentTemplateApi';
import { DocumentTemplateLibraryPanel } from './DocumentTemplateLibraryPanel';
const publicationEntrypoint = vi.hoisted(() => vi.fn());
vi.mock('../metadata-change/MetadataVersionsAction', () => ({
  MetadataVersionsAction: (props: { identity: unknown; label?: string; onPublished?: (id: string) => void }) => {
    publicationEntrypoint(props.identity);
    return <button onClick={() => props.onPublished?.('published')}>{props.label}</button>;
  }
}));
const auth: PlatformConsoleAuthState = {
  me: { app: { appId: '2', appCode: 'platform', appName: '平台', appVersion: '0' }, dataScopes: [], tenant: { tenantId: '9', tenantCode: 'admin', tenantName: '管理租户', tenantType: 'ADMIN', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: '管理员', userType: 'INTERNAL' }, roleCodes: [], permissionCodes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const },
  sessionVersion: 'session-a', permissionsSet: new Set(['ai:invocation:read', 'document:template:manage']), rolesSet: new Set(), availableTenants: [], isAuthenticated: true, isInitializing: false, isSwitchingTenant: false,
  logout: vi.fn(), refreshMe: async () => null, loadAvailableTenants: async () => [], switchTenant: async () => undefined
};

afterEach(() => { cleanup(); vi.restoreAllMocks(); });

function sampleTemplate(): api.DocumentTemplate {
  return {
    id: '12', appId: '2', templateCode: 'AGREEMENT', templateVersion: 'v1', templateName: 'Agreement',
    templateType: 'DOCX_TEXT', sourceType: 'FILE_ASSET', contentType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
    checksumSha256: 'checksum', status: 'ACTIVE', configPayload: { company: 'existing' }, versionNo: '7', currentFile: null, mappings: [],
    draftRevisionId: null, publishedRevisionId: null
  };
}

it('keeps the empty narrow template list free of unused scroll and pagination controls', async () => {
  vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(() => ({ width: 320 } as DOMRect));
  vi.spyOn(api, 'listDocumentTemplates').mockResolvedValue([]);
  renderWithDesign(<PlatformConsoleAuthProvider auth={auth}><DocumentTemplateLibraryPanel /></PlatformConsoleAuthProvider>);
  const region = screen.getByRole('region', { name: '文档模板列表' });
  await waitFor(() => expect(region).toHaveAttribute('aria-busy', 'false'));
  expect(within(region).queryByRole('button', { name: '切换为表格视图' })).toBeNull();
  expect(within(region).queryByRole('group', { name: /左右方向键/ })).toBeNull();
  expect(region.querySelector('.ant-pagination')).toBeNull();
});

it('preserves keyboard scrolling when switching from a template card to the full table', async () => {
  vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(() => ({ width: 320 } as DOMRect));
  vi.spyOn(api, 'listDocumentTemplates').mockResolvedValue([sampleTemplate()]);
  renderWithDesign(<PlatformConsoleAuthProvider auth={auth}><DocumentTemplateLibraryPanel /></PlatformConsoleAuthProvider>);
  const region = screen.getByRole('region', { name: '文档模板列表' });
  expect(await within(region).findByRole('article', { name: /Agreement/ })).toBeVisible();
  fireEvent.click(within(region).getByRole('button', { name: '切换为表格视图' }));
  const viewport = within(region).getByRole('group', { name: /左右方向键/ });
  expect(viewport).toHaveAttribute('tabindex', '0');
  viewport.focus();
  expect(viewport).toHaveFocus();
  fireEvent.keyDown(viewport, { key: 'ArrowRight' });
  expect(viewport.scrollLeft).toBeGreaterThan(0);
  fireEvent.keyDown(viewport, { key: 'ArrowLeft' });
  expect(viewport.scrollLeft).toBe(0);
  expect(region.querySelector('.ant-pagination')).toBeNull();
});

it('blocks duplicate configuration keys and retains the editable draft until corrected', async () => {
  const template = sampleTemplate();
  vi.spyOn(api, 'listDocumentTemplates').mockResolvedValue([template]);
  const save = vi.spyOn(api, 'updateDocumentTemplate').mockResolvedValue(template);
  renderWithDesign(<PlatformConsoleAuthProvider auth={auth}><DocumentTemplateLibraryPanel /></PlatformConsoleAuthProvider>);

  await userEvent.click(await screen.findByRole('button', { name: /编辑/ }));
  const editor = within(screen.getByRole('dialog', { name: '编辑文档模板' }));
  expect(editor.getByLabelText('配置值 1')).toHaveValue('existing');
  await userEvent.click(editor.getByRole('button', { name: '新增配置字段' }));
  await userEvent.type(editor.getByLabelText('配置键 2'), 'company');
  await userEvent.click(editor.getByRole('button', { name: /确\s*定/ }));
  expect(editor.getByText('配置 key 不能重复')).toBeInTheDocument();
  await waitFor(() => expect(editor.getByLabelText('配置键 2')).toHaveFocus());
  expect(save).not.toHaveBeenCalled();

  await userEvent.clear(editor.getByLabelText('配置键 2'));
  await userEvent.type(editor.getByLabelText('配置键 2'), 'branch');
  await userEvent.type(editor.getByLabelText('配置值 2'), 'Shanghai');
  await userEvent.click(editor.getByRole('button', { name: /确\s*定/ }));
  await waitFor(() => expect(save).toHaveBeenCalledWith('12', expect.objectContaining({
    configPayload: { company: 'existing', branch: 'Shanghai' }
  })));
});

it.each([
  ['mixed arrays', { mixed: [1, false, { branch: 'Shanghai' }] }],
  ['exact legacy keys', { nested: { ' first ': 1, '': 2 } }]
])('edits existing document configuration while preserving %s', async (_case, existing) => {
  const template: api.DocumentTemplate = {
    id: '12', appId: '2', templateCode: 'AGREEMENT', templateVersion: 'v1', templateName: 'Agreement',
    templateType: 'DOCX_TEXT', sourceType: 'FILE_ASSET', contentType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
    checksumSha256: 'checksum', status: 'ACTIVE', configPayload: { company: 'existing', ...existing },
    versionNo: '7', currentFile: null, mappings: [], draftRevisionId: null, publishedRevisionId: null
  };
  vi.spyOn(api, 'listDocumentTemplates').mockResolvedValue([template]);
  const save = vi.spyOn(api, 'updateDocumentTemplate').mockResolvedValue(template);
  renderWithDesign(<PlatformConsoleAuthProvider auth={auth}><DocumentTemplateLibraryPanel /></PlatformConsoleAuthProvider>);

  await userEvent.click(await screen.findByRole('button', { name: /编辑/ }));
  const editor = within(screen.getByRole('dialog', { name: '编辑文档模板' }));
  await userEvent.click(editor.getByText(/导入或查看 配置 JSON 源码/));
  fireEvent.change(editor.getByLabelText('配置 JSON 源码'), {
    target: { value: JSON.stringify({ company: 'updated', ...existing }) }
  });
  await userEvent.click(editor.getByRole('button', { name: /确\s*定/ }));
  await waitFor(() => expect(save).toHaveBeenCalledWith('12', expect.objectContaining({
    configPayload: { company: 'updated', ...existing }
  })));
});

it('does not replace a mapping with an empty definition when the fields key is edited away', async () => {
  const mapping: api.DocumentTemplateMapping = {
    id: '13', appId: '2', templateId: '12', mappingCode: 'default', mappingName: '默认字段映射', status: 'ACTIVE',
    versionNo: '3', definition: { fields: [{ targetField: 'name', sourcePath: 'business.name', type: 'TEXT', required: true }] }
  };
  const template: api.DocumentTemplate = {
    id: '12', appId: '2', templateCode: 'AGREEMENT', templateVersion: 'v1', templateName: 'Agreement',
    templateType: 'DOCX_TEXT', sourceType: 'FILE_ASSET', contentType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
    checksumSha256: 'checksum', status: 'ACTIVE', configPayload: {}, versionNo: '7', currentFile: null, mappings: [mapping],
    draftRevisionId: null, publishedRevisionId: null
  };
  vi.spyOn(api, 'listDocumentTemplates').mockResolvedValue([template]);
  const save = vi.spyOn(api, 'updateDocumentTemplateMapping').mockResolvedValue(template);
  renderWithDesign(<PlatformConsoleAuthProvider auth={auth}><DocumentTemplateLibraryPanel /></PlatformConsoleAuthProvider>);

  await userEvent.click(await screen.findByRole('button', { name: '管理映射 Agreement' }));
  await userEvent.click(await screen.findByRole('button', { name: '编辑映射 默认字段映射' }));
  const editor = within(await screen.findByRole('dialog'));
  const key = editor.getByLabelText('字段映射键 1');
  await userEvent.clear(key);
  await userEvent.type(key, 'field');
  await userEvent.click(editor.getByRole('button', { name: /确\s*定/ }));
  expect(await editor.findByText('字段映射的 fields 必须是数组')).toBeInTheDocument();
  expect(save).not.toHaveBeenCalled();
  expect(key).toHaveValue('field');
});

it('freezes the actual upload and metadata snapshot until failed save restores editing', async () => {
  vi.spyOn(api, 'listDocumentTemplates').mockResolvedValue([]);
  let reject!: (error: Error) => void;
  const save = vi.spyOn(api, 'createDocumentTemplate').mockImplementation(() => new Promise<never>((_, fail) => { reject = fail; }));
  renderWithDesign(<PlatformConsoleAuthProvider auth={auth}><DocumentTemplateLibraryPanel /></PlatformConsoleAuthProvider>);
  await userEvent.click(await screen.findByRole('button', { name: /新增模板/ }));
  const dialog = screen.getByRole('dialog', { name: '新增文档模板' });
  fireEvent.change(within(dialog).getByLabelText('模板编码'), { target: { value: 'fixture' } });
  fireEvent.change(within(dialog).getByLabelText('模板名称'), { target: { value: 'Fixture' } });
  const input = dialog.querySelector<HTMLInputElement>('input[type="file"]')!;
  await userEvent.upload(input, new File(['fixture'], 'fixture.docx', { type: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document' }));
  await within(dialog).findByText('fixture.docx');
  await userEvent.click(within(dialog).getByRole('button', { name: /确\s*定/ }));
  await waitFor(() => expect(save).toHaveBeenCalledOnce());
  expect(dialog.querySelector('input[type="file"]')).toBeDisabled();
  expect(within(dialog).getByLabelText('模板名称')).toBeDisabled();
  expect(within(dialog).getByRole('button', { name: /选择 DOCX \/ PDF/ })).toBeDisabled();
  expect(within(dialog).queryByRole('button', { name: /remove file|删除文件/i })).not.toBeInTheDocument();
  await act(async () => reject(new Error('upload unavailable')));
  expect(dialog.querySelector('input[type="file"]')).not.toBeDisabled();
  expect(within(dialog).getByText('fixture.docx')).toBeInTheDocument();
  expect(within(dialog).getByLabelText('模板名称')).toHaveValue('Fixture');
});

it('checks trimmed mapping codes against other mappings only and keeps case significant', async () => {
  const original = sampleTemplate();
  original.mappings = ['DEFAULT', 'default'].map((mappingCode, index) => ({
    id: String(13 + index), appId: original.appId, templateId: original.id, mappingCode,
    mappingName: index ? '额外映射' : '主映射', status: 'ACTIVE', versionNo: '3', definition: { fields: [] }
  }));
  vi.spyOn(api, 'listDocumentTemplates').mockResolvedValue([original]);
  const update = vi.spyOn(api, 'updateDocumentTemplateMapping').mockResolvedValue(original);
  const user = userEvent.setup();
  renderWithDesign(<PlatformConsoleAuthProvider auth={auth}><DocumentTemplateLibraryPanel /></PlatformConsoleAuthProvider>);
  await user.click(await screen.findByRole('button', { name: '管理映射 Agreement' }));
  await user.click(await screen.findByRole('button', { name: '编辑映射 额外映射' }));
  const form = within(await screen.findByRole('dialog'));
  const field = form.getByLabelText('映射编码');
  expect(field).toHaveValue('default');
  const submit = form.getByRole('button', { name: '确定' });
  fireEvent.change(field, { target: { value: ' DEFAULT ' } });
  await user.click(submit);
  expect(await form.findByText('字段映射编码重复')).toBeVisible();
  expect(field).toHaveFocus();
  fireEvent.change(field, { target: { value: '\u00a0default' } });
  await user.click(submit);
  expect(await form.findByText(/编码只能包含/)).toBeVisible();
  expect(update).not.toHaveBeenCalled();
  fireEvent.change(field, { target: { value: ' default ' } });
  await user.click(submit);
  await waitFor(() => expect(update).toHaveBeenCalledWith('12', '14', expect.objectContaining({
    mappingCode: 'default', mappingName: '额外映射', versionNo: '3'
  })));
  expect(update).toHaveBeenCalledOnce();
});

it('uses the new template version for the next edit after a mapping deletion', async () => {
  const original = sampleTemplate();
  original.mappings = [{
    id: '13', appId: original.appId, templateId: original.id, mappingCode: 'extra', mappingName: '额外映射',
    status: 'ACTIVE', versionNo: '3', definition: { fields: [] }
  }];
  const afterRemoval = { ...original, versionNo: '8', mappings: [], draftRevisionId: '9001' };
  const list = vi.spyOn(api, 'listDocumentTemplates').mockResolvedValueOnce([original]).mockResolvedValue([afterRemoval]);
  const remove = vi.spyOn(api, 'deleteDocumentTemplateMapping').mockResolvedValue(undefined);
  const save = vi.spyOn(api, 'updateDocumentTemplate').mockResolvedValue(afterRemoval);
  const user = userEvent.setup();
  renderWithDesign(<PlatformConsoleAuthProvider auth={auth}><DocumentTemplateLibraryPanel /></PlatformConsoleAuthProvider>);
  const manage = await screen.findByRole('button', { name: '管理映射 Agreement' });
  await user.click(manage);
  await user.click(await screen.findByRole('button', { name: '编辑映射 额外映射' }));
  await user.click(await screen.findByRole('button', { name: '删除映射' }));
  await user.click(within(await screen.findByRole('tooltip')).getByText('确定'));
  await waitFor(() => expect(remove).toHaveBeenCalledWith('12', '13', '3'));
  await waitFor(() => expect(list).toHaveBeenCalledTimes(2));
  await screen.findByText('有待发布修改');
  await waitFor(() => expect(manage).toHaveFocus());
  expect(screen.getByRole('button', { name: '管理映射 Agreement' })).toBe(manage);
  await user.click(screen.getByText('编辑'));
  const editor = within(await screen.findByRole('dialog', { name: '编辑文档模板' }));
  await user.type(editor.getByLabelText('模板名称'), '修改');
  await user.click(editor.getByRole('button', { name: '确定' }));
  await waitFor(() => expect(save).toHaveBeenCalledWith('12', expect.objectContaining({ versionNo: '8' })));
});

it('shows pending document content and reloads after the atomic publication callback', async () => {
  const template: api.DocumentTemplate = {
    id: '90071992547409933', appId: '2', templateCode: 'AGREEMENT', templateVersion: 'v1', templateName: 'Agreement',
    templateType: 'DOCX_TEXT', sourceType: 'FILE_ASSET', contentType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
    checksumSha256: 'checksum', status: 'ACTIVE', configPayload: {}, versionNo: '7', currentFile: null, mappings: [],
    draftRevisionId: '90071992547409934', publishedRevisionId: '90071992547409932'
  };
  const list = vi.spyOn(api, 'listDocumentTemplates').mockResolvedValue([template]);
  renderWithDesign(<PlatformConsoleAuthProvider auth={auth}><DocumentTemplateLibraryPanel /></PlatformConsoleAuthProvider>);
  expect(await screen.findByText('有待发布修改')).toBeInTheDocument();
  expect(publicationEntrypoint).toHaveBeenCalledWith({ scope: 'APP', appId: '2', resourceType: 'DOCUMENT_TEMPLATE', resourceKey: template.id });
  expect(screen.queryByRole('button', { name: /^删除$/ })).not.toBeInTheDocument();
  const previous = list.mock.calls.length;
  await userEvent.click(screen.getByRole('button', { name: '版本与发布' }));
  await waitFor(() => expect(list.mock.calls.length).toBe(previous + 1));
});

it('rejects an oversized source visibly without losing the already selected publishable document', async () => {
  vi.spyOn(api, 'listDocumentTemplates').mockResolvedValue([]);
  const save = vi.spyOn(api, 'createDocumentTemplate');
  renderWithDesign(<PlatformConsoleAuthProvider auth={auth}><DocumentTemplateLibraryPanel /></PlatformConsoleAuthProvider>);
  await userEvent.click(await screen.findByRole('button', { name: /新增模板/ }));
  const dialog = screen.getByRole('dialog', { name: '新增文档模板' });
  const input = dialog.querySelector<HTMLInputElement>('input[type="file"]')!;
  const type = 'application/vnd.openxmlformats-officedocument.wordprocessingml.document';
  await userEvent.upload(input, new File(['fixture'], 'valid.docx', { type }));
  await within(dialog).findByText('valid.docx');
  await userEvent.upload(dialog.querySelector<HTMLInputElement>('input[type="file"]')!, new File([new Uint8Array(16 * 1024 * 1024 + 1)], 'oversized.docx', { type }));
  expect(await within(dialog).findByRole('alert')).toHaveTextContent('模板文件不能超过 16 MiB');
  expect(within(dialog).getByText('valid.docx')).toBeInTheDocument();
  expect(within(dialog).queryByText('oversized.docx')).not.toBeInTheDocument();
  expect(save).not.toHaveBeenCalled();
});

it('uses one hidden replacement picker and retries the same file on the exact row after failure', async () => {
  const sample = sampleTemplate();
  const other = { ...sample, templateName: 'Beta', id: '14', versionNo: '12' };
  vi.spyOn(api, 'listDocumentTemplates').mockResolvedValue([sample, other]);
  let fail!: (error: Error) => void;
  const replace = vi.spyOn(api, 'replaceDocumentTemplateFile')
    .mockImplementationOnce(() => new Promise<api.DocumentTemplate>((_, reject) => { fail = reject; }))
    .mockResolvedValue(other);
  const user = userEvent.setup();
  const { container } = renderWithDesign(
    <PlatformConsoleAuthProvider auth={auth}><DocumentTemplateLibraryPanel /></PlatformConsoleAuthProvider>
  );
  await screen.findByText('Beta');
  const inputs = container.querySelectorAll<HTMLInputElement>('input[type="file"]');
  expect(inputs).toHaveLength(1);
  const picker = inputs[0];
  expect(picker).not.toBeVisible();
  const trigger = screen.getByRole('button', { name: '替换文件 Beta' });
  const click = vi.spyOn(picker, 'click');
  trigger.focus();
  await user.keyboard('{Enter}');
  expect(click).toHaveBeenCalledOnce();
  const file = new File(['sample'], 'fixture.pdf', { type: 'application/pdf' });
  await user.upload(picker, file);
  await waitFor(() => expect(replace).toHaveBeenCalledWith('14', '12', file));
  expect(picker).toBeDisabled();
  expect(trigger).toBeDisabled();
  await user.upload(picker, file);
  await act(async () => fail(new Error('文件服务暂不可用')));
  expect(await screen.findByText('文件服务暂不可用')).toBeInTheDocument();
  expect(replace).toHaveBeenCalledOnce();
  await user.click(trigger);
  await user.upload(picker, file);
  await waitFor(() => expect(replace).toHaveBeenCalledTimes(2));
  expect(replace).toHaveBeenLastCalledWith('14', '12', file);
  expect(screen.queryByText('文件服务暂不可用')).not.toBeInTheDocument();
});

it('keeps a failed read inside the list and retries without reporting a false empty result', async () => {
  const load = vi.spyOn(api, 'listDocumentTemplates')
    .mockRejectedValueOnce(new Error('目录暂不可用'))
    .mockResolvedValue([sampleTemplate()]);
  renderWithDesign(<PlatformConsoleAuthProvider auth={auth}><DocumentTemplateLibraryPanel /></PlatformConsoleAuthProvider>);

  const list = within(screen.getByRole('region', { name: '文档模板列表' }));
  await screen.findByText(/目录暂不可用/);
  expect(list.queryByText('暂无数据')).not.toBeInTheDocument();
  fireEvent.click(list.getByRole('button', { name: '重试' }));
  await list.findByText('Agreement');
  expect(screen.queryByText(/目录暂不可用/)).not.toBeInTheDocument();
  expect(load).toHaveBeenCalledTimes(2);
});
