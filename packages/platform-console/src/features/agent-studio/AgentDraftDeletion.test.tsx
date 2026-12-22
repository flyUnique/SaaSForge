import { cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, getAuthSessionVersion, replaceAuthSession } from '../../shared/api/authSessionStorage';
import { ApiError } from '../../shared/api/httpClient';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { AgentDraftDeleteButton } from './AgentDraftDeletion';

const api = vi.hoisted(() => ({ deleteAgentStudioDraft: vi.fn(), findAgentDraftDeletion: vi.fn() }));
const auth = vi.hoisted(() => ({
  isAuthenticated: true, rolesSet: new Set<string>(), permissionsSet: new Set<string>(),
  me: { authMethod: 'BEARER', app: { appId: '11' }, tenant: { tenantId: '12', tenantType: 'ADMIN' },
    principal: { principalType: 'SYS_USER', principalId: '42' },
    dataScopes: [{ resourceCode: 'agent:definition', scopeType: 'ALL' }] }
}));
vi.mock('../../shared/api/agentApi', async importOriginal => ({
  ...await importOriginal<typeof import('../../shared/api/agentApi')>(), ...api
}));
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => auth }));

const definition = { definitionId: '10', name: '示例', code: 'demo', metadataScope: 'TENANT',
  status: 'ACTIVE', lastReleaseNo: 0, versionNo: '8' } as const;
const draft = { persisted: true, draftId: '30', versionNo: '5' };
const onReload = vi.fn();
const props = { definition, draft, onReload };
const saved = { definitionId: definition.definitionId, draftId: draft.draftId, expectedVersionNo: draft.versionNo,
  metadataScope: definition.metadataScope, idempotencyKey: 'pending-delete' };
function openSession() {
  replaceAuthSession({ accessToken: 'fixture', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
    refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9' });
  return 'agent-draft-deletions:' + getAuthSessionVersion() + ':pending';
}
function openConfirmation() {
  fireEvent.click(screen.getByRole('button', { name: '删除未提交草稿' }));
  fireEvent.change(screen.getByRole('textbox', { name: '删除原因' }), { target: { value: '试验结束' } });
  fireEvent.click(screen.getByRole('button', { name: '继续删除' }));
  return screen.findByRole('button', { name: '永久删除' });
}

describe('Studio draft deletion boundaries', () => {
  beforeEach(() => {
    auth.permissionsSet = new Set(['agent:definition:read', 'agent:definition:delete']);
    auth.me.dataScopes[0].scopeType = 'ALL';
  });
  afterEach(() => { cleanup(); clearAuthSession(); vi.resetAllMocks(); });

  it('requires the exact authority and an eligible persisted draft', () => {
    const { rerender } = renderWithDesign(<AgentDraftDeleteButton {...props} disabled />);
    expect(screen.getByRole('button', { name: '删除未提交草稿' })).toBeDisabled();
    const expectHidden = () => expect(screen.queryByRole('button', { name: '删除未提交草稿' })).not.toBeInTheDocument();
    for (const changes of [{ baseReleaseId: '3' }, { materializedReleaseId: '4' }, { persisted: false }]) {
      rerender(<AgentDraftDeleteButton {...props} draft={{ ...draft, ...changes }} />);
      expectHidden();
    }
    rerender(<AgentDraftDeleteButton {...props} definition={{ ...definition, metadataScope: 'APP' }} />);
    expectHidden();
    auth.me.dataScopes[0].scopeType = 'SELF';
    rerender(<AgentDraftDeleteButton {...props} />);
    expectHidden();
    auth.me.dataScopes[0].scopeType = 'ALL';
    auth.permissionsSet.delete('agent:definition:read');
    rerender(<AgentDraftDeleteButton {...props} />);
    expectHidden();
  });

  it('invalidates pending confirmation after revocation and keeps the entered reason', async () => {
    const { rerender } = renderWithDesign(<AgentDraftDeleteButton {...props} />);
    await openConfirmation();
    auth.permissionsSet.delete('agent:definition:delete');
    rerender(<AgentDraftDeleteButton {...props} />);
    await waitFor(() => expect(screen.queryByRole('button', { name: '永久删除' })).not.toBeInTheDocument());
    expect(screen.getByRole('textbox', { name: '删除原因' })).toHaveValue('试验结束');
    expect(screen.getByRole('button', { name: '继续删除' })).toBeDisabled();
    expect(api.deleteAgentStudioDraft).not.toHaveBeenCalled();
    auth.permissionsSet.add('agent:definition:delete');
    rerender(<AgentDraftDeleteButton {...props} />);
    expect(screen.getByRole('button', { name: '继续删除' })).toBeEnabled();
  });

  it('checks storage before deletion and repairs only unreadable entries after explicit confirmation', async () => {
    const key = openSession();
    const raw = JSON.stringify([null, { ...saved, reason: '不得回显' }, { ...saved, definitionId: '11', idempotencyKey: 'another' }]);
    sessionStorage.setItem(key, raw);
    renderWithDesign(<AgentDraftDeleteButton {...props} />);
    expect(screen.queryByRole('button', { name: '删除未提交草稿' })).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: '检查核对记录' }));
    expect(screen.getByRole('dialog')).not.toHaveTextContent(/不得回显|pending-delete/);
    fireEvent.click(screen.getByRole('button', { name: '保留并关闭' }));
    expect(sessionStorage.getItem(key)).toBe(raw);
    fireEvent.click(screen.getByRole('button', { name: '检查核对记录' }));
    fireEvent.click(await screen.findByRole('button', { name: '仅清除损坏记录' }));
    expect(await screen.findByRole('button', { name: '核对删除结果' })).toBeVisible();
    expect(JSON.parse(sessionStorage.getItem(key)!)).toEqual([saved, { ...saved, definitionId: '11', idempotencyKey: 'another' }]);
    expect(api.deleteAgentStudioDraft).not.toHaveBeenCalled();
    expect(api.findAgentDraftDeletion).not.toHaveBeenCalled();
  });

  it('retains the newer receipt if the broken record changes before confirmation', async () => {
    const key = openSession();
    sessionStorage.setItem(key, 'broken');
    renderWithDesign(<AgentDraftDeleteButton {...props} />);
    fireEvent.click(screen.getByRole('button', { name: '检查核对记录' }));
    sessionStorage.setItem(key, JSON.stringify([saved]));
    fireEvent.click(screen.getByRole('button', { name: '仅清除损坏记录' }));
    expect(await screen.findByRole('button', { name: '核对删除结果' })).toBeVisible();
    expect(sessionStorage.getItem(key)).toBe(JSON.stringify([saved]));
    expect(api.deleteAgentStudioDraft).not.toHaveBeenCalled();
  });

  it('does not drop a corrupt record on storage failure or permission withdrawal', async () => {
    const key = openSession();
    sessionStorage.setItem(key, '{');
    const { rerender } = renderWithDesign(<AgentDraftDeleteButton {...props} />);
    fireEvent.click(screen.getByRole('button', { name: '检查核对记录' }));
    const remove = vi.spyOn(sessionStorage, 'removeItem').mockImplementationOnce(() => { throw new Error('blocked'); });
    try {
      fireEvent.click(screen.getByRole('button', { name: '仅清除损坏记录' }));
      expect(await screen.findByRole('alert')).toHaveTextContent('无法保存核对记录');
      auth.permissionsSet.delete('agent:definition:delete');
      rerender(<AgentDraftDeleteButton {...props} />);
      expect(screen.queryByRole('dialog')).toBeNull();
      expect(sessionStorage.getItem(key)).toBe('{');
      expect(api.deleteAgentStudioDraft).not.toHaveBeenCalled();
    } finally { remove.mockRestore(); }
  });

  it('keeps storage errors separate from damaged data and permits a read-only retry', async () => {
    const key = openSession();
    sessionStorage.setItem(key, JSON.stringify([saved]));
    const get = vi.spyOn(sessionStorage, 'getItem').mockImplementationOnce(() => { throw new Error('storage denied'); });
    try {
      renderWithDesign(<AgentDraftDeleteButton {...props} />);
      expect(screen.queryByRole('button', { name: '删除未提交草稿' })).toBeNull();
      fireEvent.click(screen.getByRole('button', { name: '检查核对记录' }));
      expect(screen.queryByRole('button', { name: '仅清除损坏记录' })).toBeNull();
      fireEvent.click(screen.getByRole('button', { name: '重新读取' }));
      expect(await screen.findByRole('button', { name: '核对删除结果' })).toBeVisible();
      expect(sessionStorage.getItem(key)).toBe(JSON.stringify([saved]));
      expect(api.deleteAgentStudioDraft).not.toHaveBeenCalled();
    } finally { get.mockRestore(); }
  });

  it('checks only the original receipt after reload, including when the draft has been replaced', async () => {
    openSession();
    const missing = new ApiError('validation', 'missing', 404, 'AGENT_DRAFT_DELETE_NOT_FOUND');
    api.deleteAgentStudioDraft.mockRejectedValueOnce(new ApiError('network', 'interrupted'));
    api.findAgentDraftDeletion.mockRejectedValueOnce(missing).mockRejectedValueOnce(missing)
      .mockResolvedValueOnce({ actionId: '302' });
    const page = renderWithDesign(<AgentDraftDeleteButton {...props} />);
    fireEvent.click(await openConfirmation());
    await screen.findByText(/删除结果尚未确认/);
    const intent = { definitionId: definition.definitionId, draftId: draft.draftId, metadataScope: definition.metadataScope,
      expectedVersionNo: draft.versionNo, idempotencyKey: api.deleteAgentStudioDraft.mock.calls[0][1].idempotencyKey };
    expect(api.findAgentDraftDeletion).toHaveBeenCalledWith(intent);
    const contents = () => Array.from({ length: sessionStorage.length },
      (_, index) => sessionStorage.getItem(sessionStorage.key(index)!)).join('');
    expect(contents()).toContain(intent.idempotencyKey);
    expect(contents()).not.toContain('试验结束');
    page.unmount();
    renderWithDesign(<AgentDraftDeleteButton {...props} draft={{ ...draft, draftId: '99', versionNo: '7' }} />);
    const check = screen.getByRole('button', { name: '核对删除结果' });
    fireEvent.click(check);
    await screen.findByText(/暂未查到删除回执/);
    expect(screen.getByRole('dialog', { name: '核对草稿删除结果' })).toHaveTextContent('修订 ' + draft.versionNo);
    expect(api.deleteAgentStudioDraft).toHaveBeenCalledOnce();
    expect(contents()).toContain(intent.idempotencyKey);
    fireEvent.click(screen.getByRole('button', { name: '再次核对' }));
    await waitFor(() => expect(onReload).toHaveBeenCalledOnce());
    expect(api.findAgentDraftDeletion).toHaveBeenLastCalledWith(intent);
    expect(api.deleteAgentStudioDraft).toHaveBeenCalledOnce();
    expect(contents()).not.toContain(intent.idempotencyKey);
  });

  it('blocks a duplicate submission and offers a fresh read on conflict', async () => {
    api.deleteAgentStudioDraft.mockRejectedValueOnce(new ApiError('validation', '冲突', 409, 'AGENT_DRAFT_VERSION_CONFLICT'));
    renderWithDesign(<AgentDraftDeleteButton {...props} />);
    const button = await openConfirmation();
    fireEvent.click(button);
    fireEvent.click(button);
    await waitFor(() => expect(screen.getByText(/草稿状态或权限已变化/)).toBeVisible());
    expect(screen.getByRole('button', { name: '继续删除' })).toBeDisabled();
    expect(api.deleteAgentStudioDraft).toHaveBeenCalledOnce();
    fireEvent.click(screen.getByRole('button', { name: '重新读取草稿' }));
    expect(onReload).not.toHaveBeenCalled();
    fireEvent.click(await screen.findByRole('button', { name: '放弃修改' }));
    await waitFor(() => expect(onReload).toHaveBeenCalledOnce());
  });
});
