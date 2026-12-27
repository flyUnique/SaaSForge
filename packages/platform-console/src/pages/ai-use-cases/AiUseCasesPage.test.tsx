const authState = vi.hoisted(() => ({ tenantType: 'ADMIN' }));
vi.mock('../../shared/api/metadataChangeApi', () => ({ listMetadataVersions: vi.fn(), getMetadataRevision: vi.fn(), compareMetadataVersions: vi.fn() }));
import * as metadataApi from '../../shared/api/metadataChangeApi';
vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => ({ me: { app: { appId: '2' }, tenant: { tenantId: '9', tenantType: authState.tenantType }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const }, sessionVersion: 'test-session', rolesSet: new Set(['SUPER_ADMIN']), permissionsSet: new Set<string>(), isAuthenticated: true }) }));
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App as AntdApp } from 'antd';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { AiUseCasesPage } from './AiUseCasesPage';
import { ApiError } from '../../shared/api/httpClient';

const apiMock = vi.hoisted(() => ({
  listAiUseCases: vi.fn(),
  listAiModelProfiles: vi.fn(),
  getAiUseCase: vi.fn(),
  createAiUseCaseTenantOverride: vi.fn(),
  createAiUseCaseDraft: vi.fn(),
  createAiUseCaseSharedDraft: vi.fn(),
  saveAiUseCaseSharedDraft: vi.fn(),
  activateAiUseCaseSharedTemplate: vi.fn(),
  saveAiUseCaseDraft: vi.fn(),
  updateAiUseCaseModelProfile: vi.fn(),
  activateAiUseCaseTemplate: vi.fn(),
  enableAiUseCaseOverride: vi.fn(),
  disableAiUseCaseOverride: vi.fn(),
  deleteAiUseCaseTenantOverride: vi.fn()
}));

const permissionState = vi.hoisted(() => ({
  write: true
}));

vi.mock('../../shared/api/aiUseCaseApi', () => apiMock);
vi.mock('../../features/permissions/usePermission', () => ({
  usePermissionRequirement: ({ permissions }: { permissions?: string[] }) => {
    if (permissions?.includes('ai:use-case:write')) {
      return permissionState.write;
    }
    return true;
  },
  usePermission: () => true
}));

describe('AiUseCasesPage', () => {
  beforeEach(() => {
    permissionState.write = true; authState.tenantType = 'ADMIN';
    apiMock.listAiUseCases.mockResolvedValue([summary()]);
    apiMock.listAiModelProfiles.mockResolvedValue([{ code: 'structured-default', providerCode: 'gateway', modelName: 'model-a', inputModalities: ['TEXT'], maxInputTokens: 16000, maxOutputTokens: 2000 }]);
    apiMock.getAiUseCase.mockResolvedValue(detail());
    apiMock.createAiUseCaseTenantOverride.mockResolvedValue(detail({
      tenantUseCase: snapshot('3'),
      tenantTemplates: [template('DRAFT', 'tenant system')]
    }));
    apiMock.activateAiUseCaseTemplate.mockResolvedValue(detail({
      tenantUseCase: snapshot('4'),
      tenantTemplates: [template('ACTIVE', 'tenant system')]
    }));
    apiMock.deleteAiUseCaseTenantOverride.mockResolvedValue(undefined);
    apiMock.updateAiUseCaseModelProfile.mockResolvedValue(detail({ tenantUseCase: { ...snapshot('4'), modelProfileCode: 'alternate' }, tenantTemplates: [template('ACTIVE', 'tenant system')] }));
  });

  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });

  it('creates, saves and activates an App shared draft without touching the tenant draft', async () => {
    const shared = detail({ sharedUseCase: snapshot('10'), sharedTemplates: [template('DRAFT', 'shared draft')],
      tenantUseCase: snapshot('20'), tenantTemplates: [template('DRAFT', 'tenant untouched')] });
    apiMock.createAiUseCaseSharedDraft.mockResolvedValue(shared);
    apiMock.saveAiUseCaseSharedDraft.mockResolvedValue(shared);
    apiMock.activateAiUseCaseSharedTemplate.mockResolvedValue({ ...shared, sharedTemplates: [template('ACTIVE', 'shared draft')] });
    const user = userEvent.setup(); renderPage();
    await user.click(within(await screen.findByRole('row', { name: /document-summary/ })).getByRole('button', { name: /查看/ }));
    await user.click(screen.getByRole('button', { name: '编辑 App 共享' }));
    await user.click(screen.getByRole('button', { name: '新建共享草稿' }));
    expect(await screen.findByDisplayValue('shared draft')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /保存草稿/ }));
    await waitFor(() => expect(apiMock.saveAiUseCaseSharedDraft).toHaveBeenCalledWith('document-summary', expect.objectContaining({
      systemPromptTemplate: 'shared draft', modelProfileCode: 'structured-default', expectedUseCaseVersionNo: '10'
    })));
    await user.click(screen.getByRole('button', { name: /激活草稿/ }));
    await waitFor(() => expect(apiMock.activateAiUseCaseSharedTemplate).toHaveBeenCalledWith('document-summary', 1, '10', '0'));
    await user.click(screen.getByRole('button', { name: '编辑租户覆盖' }));
    expect(screen.getByDisplayValue('tenant untouched')).toBeInTheDocument();
    expect(apiMock.createAiUseCaseDraft).not.toHaveBeenCalled();
    expect(apiMock.saveAiUseCaseDraft).not.toHaveBeenCalled();
    expect(apiMock.activateAiUseCaseTemplate).not.toHaveBeenCalled();
  });

  it('keeps changed prompts away from activation and tenant state changes until the draft is saved', async () => {
    const draft = detail({ tenantUseCase: snapshot('3'), tenantTemplates: [template('DRAFT', 'saved prompt')] });
    const saved = detail({ tenantUseCase: snapshot('4'), tenantTemplates: [template('DRAFT', 'new prompt')] });
    apiMock.getAiUseCase.mockResolvedValue(draft);
    apiMock.saveAiUseCaseDraft.mockResolvedValue(saved);
    const user = userEvent.setup();
    renderPage();
    await user.click(within(await screen.findByRole('row', { name: /document-summary/ })).getByRole('button', { name: /查看/ }));
    fireEvent.change(screen.getByLabelText('系统提示词'), { target: { value: 'new prompt' } });
    const activate = screen.getByRole('button', { name: /激活草稿/ });
    expect(activate).toBeDisabled();
    expect(screen.getByRole('button', { name: /停用覆盖/ })).toBeDisabled();
    expect(screen.getByRole('button', { name: /移除覆盖/ })).toBeDisabled();
    expect(screen.getByText(/有未保存的修改/)).toBeVisible();
    fireEvent.click(activate);
    expect(apiMock.activateAiUseCaseTemplate).not.toHaveBeenCalled();
    expect(screen.getByLabelText('系统提示词')).toHaveValue('new prompt');
    await user.click(screen.getByRole('button', { name: /保存草稿/ }));
    await waitFor(() => expect(activate).toBeEnabled());
    expect(apiMock.saveAiUseCaseDraft).toHaveBeenCalledWith('document-summary', expect.objectContaining({
      systemPromptTemplate: 'new prompt', expectedUseCaseVersionNo: '3'
    }));
    expect(screen.queryByText(/有未保存的修改/)).not.toBeInTheDocument();
    await user.click(activate);
    await waitFor(() => expect(apiMock.activateAiUseCaseTemplate).toHaveBeenCalledWith('document-summary', 1, '4', '0'));
  });

  it('shows a failed draft write inside the drawer and retries only the same edited version', async () => {
    const draft = detail({ tenantUseCase: snapshot('3'), tenantTemplates: [template('DRAFT', 'saved prompt')] });
    apiMock.getAiUseCase.mockResolvedValue(draft);
    apiMock.saveAiUseCaseDraft.mockRejectedValueOnce(new Error('保存请求未通过'))
      .mockResolvedValueOnce(detail({ tenantUseCase: snapshot('4'), tenantTemplates: [template('DRAFT', 'retry prompt')] }));
    const user = userEvent.setup();
    renderPage();
    await user.click(within(await screen.findByRole('row', { name: /document-summary/ })).getByRole('button', { name: /查看/ }));
    const editor = within(await screen.findByRole('dialog', { name: '用例 document-summary' }));
    const prompt = editor.getByLabelText('系统提示词');
    fireEvent.change(prompt, { target: { value: 'retry prompt' } });
    const save = editor.getByRole('button', { name: /保存草稿/ });
    fireEvent.click(save);
    fireEvent.click(save);
    expect(await editor.findByText('保存请求未通过')).toBeVisible();
    expect(apiMock.saveAiUseCaseDraft).toHaveBeenCalledTimes(1);
    expect(prompt).toHaveValue('retry prompt');
    expect(editor.getByRole('button', { name: /激活草稿/ })).toBeDisabled();
    await user.click(save);
    await waitFor(() => expect(editor.getByRole('button', { name: /激活草稿/ })).toBeEnabled());
    expect(apiMock.saveAiUseCaseDraft).toHaveBeenCalledTimes(2);
    expect(apiMock.saveAiUseCaseDraft.mock.calls[1]).toEqual(apiMock.saveAiUseCaseDraft.mock.calls[0]);
    expect(screen.queryByText('保存请求未通过')).not.toBeInTheDocument();
  });

  it('keeps invalid drafts editable and retries the corrected value without an unhandled rejection', async () => {
    const draft = detail({ tenantUseCase: snapshot('3'), tenantTemplates: [template('DRAFT', 'saved prompt')] });
    apiMock.getAiUseCase.mockResolvedValue(draft);
    apiMock.saveAiUseCaseDraft.mockResolvedValue(detail({ tenantUseCase: snapshot('4'), tenantTemplates: [template('DRAFT', 'fixed')] }));
    const user = userEvent.setup();
    renderPage();
    await user.click(within(await screen.findByRole('row', { name: /document-summary/ })).getByRole('button', { name: /查看/ }));
    const prompt = screen.getByLabelText('系统提示词');
    fireEvent.change(prompt, { target: { value: '' } });
    const save = screen.getByRole('button', { name: /保存草稿/ });
    await user.click(save);
    await waitFor(() => expect(prompt).toHaveAttribute('aria-invalid', 'true'));
    await waitFor(() => expect(prompt).toHaveFocus());
    expect(apiMock.saveAiUseCaseDraft).not.toHaveBeenCalled();
    expect(screen.getByRole('button', { name: /激活草稿/ })).toBeDisabled();
    fireEvent.change(prompt, { target: { value: 'fixed' } });
    await user.click(save);
    await waitFor(() => expect(apiMock.saveAiUseCaseDraft).toHaveBeenCalledTimes(1));
    expect(apiMock.saveAiUseCaseDraft).toHaveBeenCalledWith('document-summary', expect.objectContaining({ systemPromptTemplate: 'fixed' }));
    await waitFor(() => expect(screen.getByRole('button', { name: /激活草稿/ })).toBeEnabled());
  });

  it('validates the draft before sending changes and retains input through correction', async () => {
    const draft = detail({ tenantUseCase: snapshot('3'), tenantTemplates: [template('DRAFT', 'pending')] });
    apiMock.getAiUseCase.mockResolvedValue(draft);
    apiMock.saveAiUseCaseDraft.mockResolvedValue(draft);
    const user = userEvent.setup();
    renderPage();
    await user.click(within(await screen.findByRole('row', { name: /document-summary/ })).getByRole('button', { name: /查看/ }));
    const save = screen.getByRole('button', { name: /保存草稿/ });
    const change = (name: string, value: string) => fireEvent.change(screen.getByLabelText(name), { target: { value } });
    await user.click(screen.getByLabelText('允许原文'));
    change('用户提示词', '保留该提示词');
    change('敏感权限码', '  ');
    change('temperature', '2.0000000000000000001');
    change('变量 Schema JSON', '{"a":1,"a":2}');
    change('输出 Schema JSON', 'null');
    await user.click(save);
    await waitFor(() => expect(screen.getByLabelText('敏感权限码')).toHaveFocus());
    expect(apiMock.saveAiUseCaseDraft).not.toHaveBeenCalled();
    for (const name of ['temperature', '变量 Schema JSON', '输出 Schema JSON']) {
      expect(screen.getByLabelText(name), name).toHaveAttribute('aria-invalid', 'true');
    }
    change('敏感权限码', '  source:read  ');
    change('temperature', '  2  ');
    change('变量 Schema JSON', '{}');
    change('输出 Schema JSON', '{"type":"object"}');
    await user.click(save);
    await waitFor(() => expect(apiMock.saveAiUseCaseDraft).toHaveBeenCalledWith('document-summary', expect.objectContaining({
      allowRawInput: true, requiredSensitivePermission: 'source:read', userPromptTemplate: '保留该提示词', temperature: '2',
      expectedUseCaseVersionNo: '3'
    })));
  });

  it('protects unsaved prompts when switching from tenant editing to shared editing', async () => {
    apiMock.getAiUseCase.mockResolvedValue(detail({ tenantUseCase: snapshot('3'), tenantTemplates: [template('DRAFT', 'tenant original')], sharedTemplates: [template('DRAFT', 'shared original')] }));
    const user = userEvent.setup(); renderPage();
    await user.click(within(await screen.findByRole('row', { name: /document-summary/ })).getByRole('button', { name: /查看/ }));
    fireEvent.change(screen.getByLabelText('系统提示词'), { target: { value: 'unsaved tenant' } });
    await user.click(screen.getByRole('button', { name: '编辑 App 共享' }));
    expect(await screen.findByRole('dialog', { name: '放弃未保存的修改？' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '继续编辑' }));
    expect(screen.getByLabelText('系统提示词')).toHaveValue('unsaved tenant');
    expect(apiMock.saveAiUseCaseSharedDraft).not.toHaveBeenCalled();
  });

  it('does not offer App shared mutation from an organization tenant', async () => {
    authState.tenantType = 'ORGANIZATION';
    const user = userEvent.setup(); renderPage();
    await user.click(within(await screen.findByRole('row', { name: /document-summary/ })).getByRole('button', { name: /查看/ }));
    expect(screen.queryByRole('button', { name: '编辑 App 共享' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: /创建租户覆盖/ })).toBeInTheDocument();
  });

  it('keeps use cases visible when the model catalog fails and allows catalog retry', async () => {
    apiMock.listAiModelProfiles.mockRejectedValueOnce(new Error('模型目录暂时不可用'));
    const user = userEvent.setup(); renderPage();
    expect(await screen.findByRole('row', { name: /document-summary/ })).toBeInTheDocument();
    expect(await screen.findByText('模型目录暂时不可用')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '重试模型目录' }));
    await waitFor(() => expect(apiMock.listAiModelProfiles).toHaveBeenCalledTimes(2));
    expect(screen.queryByText('模型目录暂时不可用')).not.toBeInTheDocument();
  });

  it('selects and saves a searchable registered model without creating a prompt draft', async () => {
    apiMock.listAiModelProfiles.mockResolvedValue([
      { code: 'structured-default', providerCode: 'gateway', modelName: 'model-a', inputModalities: ['TEXT'], maxInputTokens: 16000, maxOutputTokens: 2000 },
      { code: 'alternate', providerCode: 'gateway', modelName: 'model-b', inputModalities: ['TEXT', 'IMAGE'], maxInputTokens: 64000, maxOutputTokens: 4000 }
    ]);
    apiMock.getAiUseCase.mockResolvedValue(detail({ tenantUseCase: snapshot('3'), tenantTemplates: [template('ACTIVE', 'tenant system')] }));
    const user = userEvent.setup(); renderPage();
    await user.click(within(await screen.findByRole('row', { name: /document-summary/ })).getByRole('button', { name: /查看/ }));
    const select = screen.getByRole('combobox', { name: '选择模型' });
    await user.click(select); await user.type(select, 'model-b');
    await user.click(await screen.findByText('model-b · alternate'));
    expect(await screen.findByText('文本、图片')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '保存模型' }));
    await waitFor(() => expect(apiMock.updateAiUseCaseModelProfile).toHaveBeenCalledWith('document-summary', 'alternate', '3'));
    expect(apiMock.createAiUseCaseDraft).not.toHaveBeenCalled();
  });

  it('preserves an unavailable selected profile instead of choosing the first model', async () => {
    apiMock.getAiUseCase.mockResolvedValue(detail({ tenantUseCase: { ...snapshot('3'), modelProfileCode: 'removed' }, tenantTemplates: [template('ACTIVE', 'tenant system')] }));
    const user = userEvent.setup(); renderPage();
    await user.click(within(await screen.findByRole('row', { name: /document-summary/ })).getByRole('button', { name: /查看/ }));
    expect(await screen.findByText('当前选择的模型档案已不可用，请重新选择。')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '保存模型' })).toBeDisabled();
    expect(apiMock.updateAiUseCaseModelProfile).not.toHaveBeenCalled();
  });

  it('keeps unsaved prompts while model saving is pending and rejects duplicate submissions', async () => {
    apiMock.listAiModelProfiles.mockResolvedValue([
      { code: 'structured-default', providerCode: 'gateway', modelName: 'model-a', inputModalities: ['TEXT'], maxInputTokens: 16000, maxOutputTokens: 2000 },
      { code: 'alternate', providerCode: 'gateway', modelName: 'model-b', inputModalities: ['TEXT'], maxInputTokens: 8000, maxOutputTokens: 1000 }
    ]);
    const before = detail({ tenantUseCase: snapshot('3'), tenantTemplates: [template('DRAFT', 'tenant system')] });
    apiMock.getAiUseCase.mockResolvedValue(before);
    let finish!: (value: ReturnType<typeof detail>) => void;
    apiMock.updateAiUseCaseModelProfile.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    const user = userEvent.setup(); renderPage();
    await user.click(within(await screen.findByRole('row', { name: /document-summary/ })).getByRole('button', { name: /查看/ }));
    fireEvent.change(screen.getByRole('textbox', { name: '系统提示词' }), { target: { value: 'unsaved prompt' } });
    await user.click(screen.getByRole('combobox', { name: '选择模型' }));
    await user.click(await screen.findByText('model-b · alternate'));
    const save = screen.getByRole('button', { name: '保存模型' });
    fireEvent.click(save); fireEvent.click(save);
    await waitFor(() => expect(apiMock.updateAiUseCaseModelProfile).toHaveBeenCalledTimes(1));
    expect(screen.getAllByRole('button', { name: /关\s*闭/ }).at(-1)!).toBeDisabled();
    await act(async () => { finish(detail({ tenantUseCase: { ...snapshot('4'), modelProfileCode: 'alternate' }, tenantTemplates: [template('DRAFT', 'tenant system')] })); });
    expect(screen.getByRole('textbox', { name: '系统提示词' })).toHaveValue('unsaved prompt');
    await user.click(screen.getAllByRole('button', { name: /关\s*闭/ }).at(-1)!);
    expect(await screen.findByRole('dialog', { name: '放弃未保存的修改？' })).toBeInTheDocument();
  });

  it('keeps a failed model selection and allows explicit retry', async () => {
    apiMock.listAiModelProfiles.mockResolvedValue([
      { code: 'alternate', providerCode: 'gateway', modelName: 'model-b', inputModalities: ['TEXT'], maxInputTokens: 8000, maxOutputTokens: 1000 }
    ]);
    apiMock.getAiUseCase.mockResolvedValue(detail({ tenantUseCase: snapshot('3'), tenantTemplates: [template('ACTIVE', 'tenant system')] }));
    apiMock.updateAiUseCaseModelProfile.mockRejectedValueOnce(new Error('服务暂时不可用'));
    const user = userEvent.setup(); renderPage();
    await user.click(within(await screen.findByRole('row', { name: /document-summary/ })).getByRole('button', { name: /查看/ }));
    await user.click(screen.getByRole('combobox', { name: '选择模型' }));
    await user.click(await screen.findByText('model-b · alternate'));
    await user.click(screen.getByRole('button', { name: '保存模型' }));
    expect(await screen.findByText('服务暂时不可用')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /停用覆盖/ })).toBeDisabled();
    expect(screen.getAllByText('model-b · alternate').length).toBeGreaterThan(0);
    await user.click(screen.getByRole('button', { name: '保存模型' }));
    await waitFor(() => expect(apiMock.updateAiUseCaseModelProfile).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(screen.getByRole('button', { name: /停用覆盖/ })).toBeEnabled());
  });

  it('handles an empty model catalog and keeps the model selector read-only without write permission', async () => {
    permissionState.write = false;
    apiMock.listAiModelProfiles.mockResolvedValue([]);
    apiMock.getAiUseCase.mockResolvedValue(detail({ tenantUseCase: snapshot('3'), tenantTemplates: [template('ACTIVE', 'tenant system')] }));
    const user = userEvent.setup(); renderPage();
    await user.click(within(await screen.findByRole('row', { name: /document-summary/ })).getByRole('button', { name: /查看/ }));
    expect(await screen.findByText('暂无可选模型，请由管理员在模型管理中新增或启用模型后刷新。')).toBeInTheDocument();
    expect(screen.getByRole('combobox', { name: '选择模型' })).toBeDisabled();
    expect(screen.queryByRole('button', { name: '保存模型' })).not.toBeInTheDocument();
  });

  it('loads merged use case list and opens shared-only detail', async () => {
    const user = userEvent.setup();
    renderPage();

    const row = await screen.findByRole('row', { name: /document-summary/ });
    expect(within(row).getByText('App 共享')).toBeInTheDocument();
    await user.click(within(row).getByRole('button', { name: /查看/ }));

    expect(await screen.findByText('创建租户覆盖')).toBeInTheDocument();
    expect(screen.getByText('App 共享（只读）')).toBeInTheDocument();
    expect(screen.queryByRole('switch', { name: '保留结果' })).not.toBeInTheDocument();
    expect(screen.getByText('请求和响应按保留策略保存，仅向具有敏感信息查看权限的账号开放，到期后清理。')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'App共享历史' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '当前租户历史' })).not.toBeInTheDocument();
    expect(apiMock.createAiUseCaseTenantOverride).not.toHaveBeenCalled();
    expect(apiMock.getAiUseCase).toHaveBeenCalledWith('document-summary');
  });

  it('opens separate exact App and tenant prompt chains through the common viewer', async () => {
    apiMock.getAiUseCase.mockResolvedValue(detail({
      tenantUseCase: snapshot('2'), tenantTemplates: [template('ACTIVE', 'tenant system')]
    }));
    const history = vi.mocked(metadataApi.listMetadataVersions).mockImplementation(async identity => ({ items: [{ id: '31', identity,
      versionNo: '2', current: true, canRestore: false, changedAt: undefined,
      snapshot: { schemaVersion: 1, digest: 'a'.repeat(64), canonicalJson: JSON.stringify({ systemPromptTemplate: identity.scope === 'APP' ? 'active shared prompt' : 'private tenant prompt' }) }
    }], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false }));
    const user = userEvent.setup();
    renderPage();
    await user.click(within(await screen.findByRole('row', { name: /document-summary/ })).getByRole('button', { name: /查看/ }));
    await user.click(screen.getByRole('button', { name: 'App共享历史' }));
    expect(await screen.findByText('active shared prompt')).toBeInTheDocument();
    expect(history).toHaveBeenLastCalledWith(expect.objectContaining({ scope: 'APP', resourceType: 'AI_PROMPT', resourceKey: 'document-summary' }), { pageNo: 1, pageSize: 20 });
    await user.click(screen.getAllByRole('button', { name: '关闭' }).at(-1)!);
    await user.click(screen.getByRole('button', { name: '当前租户历史' }));
    expect(await screen.findByText('private tenant prompt')).toBeInTheDocument();
    expect(history).toHaveBeenLastCalledWith(expect.objectContaining({ scope: 'TENANT', tenantId: '9', resourceKey: 'document-summary' }), { pageNo: 1, pageSize: 20 });
    expect(apiMock.saveAiUseCaseDraft).not.toHaveBeenCalled();
    history.mockRestore();
  });

  it('creates tenant override, activates draft, and can reset to shared', async () => {
    const user = userEvent.setup();
    renderPage();
    const row = await screen.findByRole('row', { name: /document-summary/ });
    await user.click(within(row).getByRole('button', { name: /查看/ }));
    await user.click(await screen.findByRole('button', { name: /创建租户覆盖/ }));

    await waitFor(() => expect(apiMock.createAiUseCaseTenantOverride).toHaveBeenCalledWith('document-summary'));
    expect(await screen.findByRole('button', { name: /激活草稿/ })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '当前租户历史' })).toBeInTheDocument();
    expect(screen.queryByRole('switch', { name: '保留结果' })).not.toBeInTheDocument();
    expect(screen.getByText('请求和响应按保留策略保存，仅向具有敏感信息查看权限的账号开放，到期后清理。')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /激活草稿/ }));
    await waitFor(() => expect(apiMock.activateAiUseCaseTemplate).toHaveBeenCalled());

    apiMock.getAiUseCase.mockResolvedValue(detail({
      tenantUseCase: snapshot('4'),
      tenantTemplates: [template('ACTIVE', 'tenant system')]
    }));
    await user.click(screen.getByRole('button', { name: /移除覆盖/ }));
    await user.click(await screen.findByRole('button', { name: '确认移除' }));
    await waitFor(() => expect(apiMock.deleteAiUseCaseTenantOverride).toHaveBeenCalledWith(
      'document-summary',
      '4'
    ));
  });

  it('hides write actions without write permission', async () => {
    permissionState.write = false;
    const user = userEvent.setup();
    renderPage();
    const row = await screen.findByRole('row', { name: /document-summary/ });
    await user.click(within(row).getByRole('button', { name: /查看/ }));
    expect(await screen.findByText('App 共享（只读）')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '创建租户覆盖' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'App共享历史' })).toBeInTheDocument();
  });
  it('keeps deletion confirmation after rejection and allows only explicit retry', async () => {
    apiMock.getAiUseCase.mockResolvedValue(detail({ tenantUseCase: snapshot('4'), tenantTemplates: [template('ACTIVE', 'tenant system')] }));
    apiMock.deleteAiUseCaseTenantOverride.mockRejectedValueOnce(new ApiError('validation', 'Version changed', 409)).mockResolvedValueOnce(undefined);
    const user = userEvent.setup(); renderPage();
    await user.click(within(await screen.findByRole('row', { name: /document-summary/ })).getByRole('button', { name: /查看/ }));
    await user.click(await screen.findByRole('button', { name: /移除覆盖/ }));
    await user.click(await screen.findByRole('button', { name: /^(OK|确认移除)$/ }));
    expect(await screen.findByText('操作失败，请重试')).toBeInTheDocument();
    expect(apiMock.deleteAiUseCaseTenantOverride).toHaveBeenCalledTimes(1);
    expect(screen.getByDisplayValue('tenant system')).toBeInTheDocument();
    const retry = screen.getByRole('button', { name: '确认移除' });
    await waitFor(() => expect(retry).toBeEnabled());
    await user.click(retry);
    await waitFor(() => expect(apiMock.deleteAiUseCaseTenantOverride).toHaveBeenCalledTimes(2));
  });
  it('retains the confirmation and blocks dismissal or duplicate removal while pending', async () => {
    let resolve!: () => void;
    apiMock.getAiUseCase.mockResolvedValue(detail({ tenantUseCase: snapshot('4'), tenantTemplates: [template('ACTIVE', 'tenant system')] }));
    apiMock.deleteAiUseCaseTenantOverride.mockImplementationOnce(() => new Promise<void>(done => { resolve = done; }));
    const user = userEvent.setup(); renderPage();
    await user.click(within(await screen.findByRole('row', { name: /document-summary/ })).getByRole('button', { name: /查看/ }));
    await user.click(await screen.findByRole('button', { name: /移除覆盖/ }));
    const confirm = await screen.findByRole('button', { name: /^(OK|确认移除)$/ });
    fireEvent.click(confirm); fireEvent.click(confirm);
    await waitFor(() => expect(apiMock.deleteAiUseCaseTenantOverride).toHaveBeenCalledTimes(1));
    expect(screen.getByRole('button', { name: /^(Cancel|保留覆盖)$/ })).toBeDisabled();
    await act(async () => { resolve(); });
    await waitFor(() => expect(screen.queryByText('用例 document-summary')).not.toBeInTheDocument());
  });
});

function renderPage() {
  render(
    <AntdApp>
      <AiUseCasesPage />
    </AntdApp>
  );
}

function summary() {
  return {
    useCaseCode: 'document-summary',
    executionMode: 'SYNC',
    modelProfileCode: 'structured-default',
    activeTemplateVersion: 1,
    enabled: true,
    scope: 'APP_SHARED',
    hasTenantOverride: false
  };
}

function detail(overrides: Record<string, unknown> = {}) {
  return {
    useCaseCode: 'document-summary',
    sharedUseCase: snapshot('1'),
    tenantUseCase: undefined,
    sharedTemplates: [template('ACTIVE', 'shared system')],
    tenantTemplates: [],
    ...overrides
  };
}

function snapshot(versionNo: string) {
  return {
    useCaseCode: 'document-summary',
    executionMode: 'SYNC',
    allowRawInput: false,
    modelProfileCode: 'structured-default',
    activeTemplateVersion: 1,
    enabled: true,
    versionNo,
    createdAt: '2026-08-31T15:00:00Z',
    updatedAt: '2026-08-31T15:00:00Z'
  };
}

function template(status: string, systemPromptTemplate: string) {
  return {
    templateVersion: 1,
    systemPromptTemplate,
    userPromptTemplate: 'user',
    variableSchemaJson: '{"type":"object"}',
    outputJsonSchema: '{"type":"object"}',
    temperature: '0.1',
    maxOutputTokens: 200,
    status,
    versionNo: '0',
    createdAt: '2026-08-31T15:00:00Z',
    updatedAt: '2026-08-31T15:00:00Z'
  };
}
