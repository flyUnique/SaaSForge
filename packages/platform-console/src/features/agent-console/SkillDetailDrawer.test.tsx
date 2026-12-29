import { App as AntdApp } from 'antd';
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../../shared/api/httpClient';
import { SkillDetailDrawer } from './SkillDetailDrawer';

const access = vi.hoisted(() => ({
  permissions: ['agent:skill:read', 'agent:skill:publish'],
  admin: true,
  scope: 'ALL',
  method: 'BEARER'
}));
vi.mock('../../features/auth/AuthProvider', () => ({
  useAuth: () => ({
    me: {
      app: { appId: '2' },
      tenant: { tenantId: '9', tenantType: 'ADMIN' },
      principal: { principalType: 'SYS_USER', principalId: '1' },
      dataScopes: [{ resourceCode: 'agent:skill', scopeType: access.scope }],
      authMethod: access.method
    },
    sessionVersion: 'test-session',
    rolesSet: new Set(access.admin ? ['SUPER_ADMIN'] : []),
    permissionsSet: new Set(access.permissions),
    isAuthenticated: true
  })
}));

const api = vi.hoisted(() => ({
  getAgentSkill: vi.fn(),
  getAgentSkillContent: vi.fn(),
  getAgentSkillRetirementImpact: vi.fn(),
  publishAgentSkillRelease: vi.fn(),
  getAgentSkillOperation: vi.fn(),
  submitAgentSkillOperation: vi.fn()
}));
vi.mock('../../shared/api/agentApi', () => api);
afterEach(() => {
  cleanup();
  Object.assign(access, { permissions: ['agent:skill:read', 'agent:skill:publish'], admin: true, scope: 'ALL', method: 'BEARER' });
  vi.resetAllMocks();
});
const impact = {
  definitionId: '10', releaseId: '21', metadataScope: 'TENANT', versionNo: '4', status: 'ACTIVE',
  canRetire: true, canAbandon: false, hasOtherBlockers: false, references: [], pageNo: 1, pageSize: 20, hasNext: false, total: '0', blockingTotal: '0', inFlightTotal: '0'
};

function setup(metadataScope: 'TENANT' | 'APP' = 'TENANT') {
  api.getAgentSkillRetirementImpact.mockResolvedValue(impact);
  api.getAgentSkill.mockResolvedValue({
    definition: { definitionId: '10', skillName: 'Guide', metadataScope },
    releases: [
      {
        definitionId: '10',
        releaseId: '22',
        releaseNo: 2,
        metadataScope,
        status: 'STAGED',
        versionNo: '3',
        skillDependencies: [],
        capabilityDependencies: []
      },
      {
        definitionId: '10',
        releaseId: '21',
        releaseNo: 1,
        metadataScope,
        status: 'ACTIVE',
        versionNo: '4',
        skillDependencies: [{ skillCode: 'base-guide', releaseNo: 2 }],
        capabilityDependencies: []
      }
    ]
  });
  api.getAgentSkillContent.mockResolvedValue({
    definitionId: '10',
    releaseId: '21',
    body: '<img src=x onerror=alert(1)> exact body',
    resourceRefs: [{ type: 'MCP_RESOURCE', uri: 'mcp://rules' }],
    applicability: {}
  });
}
async function proceed(label = '停用') {
  const input = await screen.findByRole('textbox', { name: '操作原因' });
  const next = screen.getByRole('button', { name: '继续' + label });
  expect(next).toBeDisabled();
  fireEvent.change(input, { target: { value: '  更换依赖  ' } });
  await waitFor(() => expect(next).toBeEnabled());
  fireEvent.click(next);
  return screen.findByRole('button', { name: '确认' + label });
}

describe('SkillDetailDrawer', () => {
  it('allows a manager to abandon only an unreferenced staged release and preserves the receipt status', async () => {
    setup();
    access.permissions = ['agent:skill:read', 'agent:skill:manage'];
    const review = { ...impact, releaseId: '22', versionNo: '3', status: 'STAGED', canRetire: false };
    api.getAgentSkillRetirementImpact.mockResolvedValueOnce({ ...review, hasOtherBlockers: true, canAbandon: false })
      .mockResolvedValueOnce({ ...review, canAbandon: true });
    api.submitAgentSkillOperation.mockResolvedValue({ ...review, action: 'ABANDON', status: 'ABANDONED', versionNo: '4' });
    render(<AntdApp><SkillDetailDrawer open definitionId="10" initialReleaseId="22" allowManagement onClose={vi.fn()} /></AntdApp>);
    fireEvent.click(await screen.findByRole('button', { name: '废弃所选版本' }));
    expect(await screen.findByText('暂时无法废弃')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '发布所选版本' })).toBeNull();
    expect(screen.getByRole('button', { name: '继续废弃' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: '重新检查' }));
    fireEvent.click(await proceed('废弃'));
    await screen.findByText(/r2 · 已废弃/);
    expect(api.submitAgentSkillOperation).toHaveBeenCalledWith(expect.objectContaining({
      action: 'ABANDON', releaseId: '22', expectedVersionNo: '3', reason: '更换依赖'
    }));
    expect(screen.queryByRole('button', { name: '废弃所选版本' })).toBeNull();
  });

  it('previews and retires the explicitly selected release with frozen dependencies', async () => {
    setup();
    api.submitAgentSkillOperation.mockResolvedValue({
      definitionId: '10', releaseId: '21', releaseNo: 1, metadataScope: 'TENANT',
      skillDependencies: [], capabilityDependencies: [], status: 'RETIRED', versionNo: '5'
    });
    render(
      <AntdApp>
        <SkillDetailDrawer open definitionId="10" initialReleaseId="21" allowManagement onClose={vi.fn()} />
      </AntdApp>
    );
    expect(await screen.findByText('<img src=x onerror=alert(1)> exact body')).toBeInTheDocument();
    expect(screen.queryByRole('img')).not.toHaveAttribute('src', 'x');
    expect(screen.getByText(/base-guide/)).toBeInTheDocument();
    expect(screen.getByText(/mcp:\/\/rules/)).toBeInTheDocument();
    expect(api.getAgentSkillContent).toHaveBeenCalledWith('10', '21');
    expect(screen.getByRole('button', { name: '发布所选版本' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: '停用所选版本' }));
    const confirm = await proceed();
    expect(api.getAgentSkillRetirementImpact).toHaveBeenCalledWith({
      definitionId: '10', releaseId: '21', action: 'RETIRE', metadataScope: 'TENANT', expectedVersionNo: '4'
    }, 1);
    expect(api.submitAgentSkillOperation).not.toHaveBeenCalled();
    fireEvent.click(confirm);
    fireEvent.click(confirm);
    await waitFor(() =>
      expect(api.submitAgentSkillOperation).toHaveBeenCalledWith({
        definitionId: '10', releaseId: '21', action: 'RETIRE', reason: '更换依赖', idempotencyKey: expect.any(String),
        metadataScope: 'TENANT',
        expectedVersionNo: '4'
      })
    );
    expect(api.submitAgentSkillOperation).toHaveBeenCalledTimes(1);
    await waitFor(() => expect(screen.getByRole('button', { name: '停用所选版本' })).toBeDisabled());
  });
  it('shows only visible blockers, allows rechecking and never writes when cancelled', async () => {
    setup();
    api.getAgentSkillRetirementImpact.mockResolvedValueOnce({
      ...impact, canRetire: false, hasOtherBlockers: true, total: '1', blockingTotal: '1',
      references: [{ metadataScope: 'TENANT', resourceType: 'AGENT_RELEASE', resourceCode: 'helper', versionId: '9007199254740995' }]
    });
    render(<AntdApp><SkillDetailDrawer open definitionId="10" initialReleaseId="21" allowManagement onClose={vi.fn()} /></AntdApp>);
    const button = await screen.findByRole('button', { name: '停用所选版本' });
    await waitFor(() => expect(button).toBeEnabled());
    fireEvent.click(button);
    expect(await screen.findByText(/helper.*9007199254740995/)).toBeVisible();
    expect(screen.getByText(/还有其他阻断项/)).toBeVisible();
    expect(screen.queryByRole('button', { name: '确认停用' })).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: '重新检查' }));
    expect(await proceed()).toBeEnabled();
    fireEvent.click(screen.getByRole('button', { name: /^取\s*消$/ }));
    await waitFor(() => expect(screen.queryByRole('button', { name: '确认停用' })).toBeNull());
    fireEvent.click(screen.getByRole('button', { name: '取消操作' }));
    expect(screen.getByRole('button', { name: '停用所选版本' })).toBeEnabled();
    expect(api.submitAgentSkillOperation).not.toHaveBeenCalled();
  });

  it('fails closed after a failed check or version change and refreshes the stale detail', async () => {
    setup();
    api.getAgentSkillRetirementImpact.mockRejectedValueOnce(new Error('检查失败'))
      .mockResolvedValueOnce({ ...impact, versionNo: '5' });
    render(<AntdApp><SkillDetailDrawer open definitionId="10" initialReleaseId="21" allowManagement onClose={vi.fn()} /></AntdApp>);
    const button = await screen.findByRole('button', { name: '停用所选版本' });
    await waitFor(() => expect(button).toBeEnabled());
    fireEvent.click(button);
    expect(await screen.findByText(/检查失败/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '重新检查' }));
    expect(await screen.findByText(/版本已变化/)).toBeInTheDocument();
    expect(api.getAgentSkill).toHaveBeenCalledTimes(2);
    expect(screen.queryByRole('button', { name: '确认停用' })).toBeNull();
    expect(api.submitAgentSkillOperation).not.toHaveBeenCalled();
  });

  it('explains a revision change when refreshing replaces the original action', async () => {
    setup();
    api.getAgentSkillRetirementImpact.mockResolvedValueOnce({ ...impact, canRetire: false, status: 'RETIRED', versionNo: '5' });
    render(<AntdApp><SkillDetailDrawer open definitionId="10" initialReleaseId="21" allowManagement onClose={vi.fn()} /></AntdApp>);
    await screen.findByText(/exact body/);
    api.getAgentSkill.mockResolvedValueOnce({
      definition: { definitionId: '10', skillName: 'Guide', metadataScope: 'TENANT' },
      releases: [{ ...impact, releaseNo: 1, status: 'RETIRED', versionNo: '5' }]
    });
    fireEvent.click(screen.getByRole('button', { name: '停用所选版本' }));
    await screen.findByText(/r1 · 已退役/);
    expect(screen.getByText(/版本已变化/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '停用所选版本' })).toBeDisabled();
    expect(api.submitAgentSkillOperation).not.toHaveBeenCalled();
  });

  it('discards pending checks and closes unanswered confirmations when the owner changes', async () => {
    setup();
    let finish!: (value: unknown) => void;
    api.getAgentSkillRetirementImpact.mockReturnValueOnce(new Promise(resolve => { finish = resolve; }));
    const drawer = (id: string) => <AntdApp><SkillDetailDrawer open definitionId="10" initialReleaseId={id} allowManagement onClose={vi.fn()} /></AntdApp>;
    const view = render(drawer('21'));
    const check = async () => {
      await waitFor(() => expect(screen.getByRole('button', { name: '停用所选版本' })).toBeEnabled());
      fireEvent.click(screen.getByRole('button', { name: '停用所选版本' }));
    };
    await check();
    view.rerender(drawer('22'));
    await act(async () => finish(impact));
    expect(screen.queryByRole('button', { name: '确认停用' })).toBeNull();
    view.rerender(drawer('21'));
    await check();
    expect(await proceed()).toBeEnabled();
    view.rerender(drawer('22'));
    await waitFor(() => expect(screen.queryByRole('button', { name: '确认停用' })).toBeNull());
    expect(api.submitAgentSkillOperation).not.toHaveBeenCalled();
  });

  it('preserves the reason but cancels the old confirmation when write permission changes in place', async () => {
    setup();
    access.admin = false;
    const drawer = () => <AntdApp><SkillDetailDrawer open definitionId="10" initialReleaseId="21" allowManagement onClose={vi.fn()} /></AntdApp>;
    const view = render(drawer());
    fireEvent.click(await screen.findByRole('button', { name: '停用所选版本' }));
    await proceed();
    access.permissions = ['agent:skill:read'];
    view.rerender(drawer());
    await waitFor(() => expect(screen.queryByRole('button', { name: '确认停用' })).toBeNull());
    const versions = screen.getByRole('combobox', { name: '查看 Skill 版本' });
    expect(versions).toBeEnabled();
    expect(screen.getByText(/操作原因已保留/)).toBeVisible();
    fireEvent.mouseDown(versions);
    fireEvent.click(await screen.findByText('r2 · 已暂存'));
    expect(await screen.findByRole('button', { name: '放弃并切换' })).toBeEnabled();
    fireEvent.click(screen.getByRole('button', { name: /^取\s*消$/ }));
    await waitFor(() => expect(screen.queryByRole('button', { name: '放弃并切换' })).toBeNull());
    expect(api.getAgentSkillContent).toHaveBeenCalledOnce();
    access.permissions = ['agent:skill:read', 'agent:skill:publish'];
    view.rerender(drawer());
    fireEvent.click(await screen.findByRole('button', { name: '停用所选版本' }));
    expect(await screen.findByRole('textbox', { name: '操作原因' })).toHaveValue('  更换依赖  ');
    expect(api.getAgentSkillRetirementImpact).toHaveBeenCalledTimes(2);
    expect(api.submitAgentSkillOperation).not.toHaveBeenCalled();
  });

  it('unlocks on changed write permission and re-reads the detail after the detached write settles', async () => {
    setup();
    access.admin = false;
    let finish!: (value: unknown) => void;
    api.submitAgentSkillOperation.mockReturnValueOnce(new Promise(resolve => { finish = resolve; }));
    const close = vi.fn();
    const updated = vi.fn();
    const drawer = () => <AntdApp><SkillDetailDrawer open definitionId="10" initialReleaseId="21" allowManagement
      onClose={close} onUpdated={updated} /></AntdApp>;
    const view = render(drawer());
    fireEvent.click(await screen.findByRole('button', { name: '停用所选版本' }));
    fireEvent.click(await proceed());
    await waitFor(() => expect(api.submitAgentSkillOperation).toHaveBeenCalledOnce());
    access.permissions = ['agent:skill:read', 'agent:skill:security-retire'];
    view.rerender(drawer());
    await waitFor(() => expect(screen.queryByRole('button', { name: '确认停用' })).toBeNull());
    expect(screen.getAllByRole('button', { name: /关\s*闭/ }).at(-1)).toBeEnabled();
    expect(screen.getByRole('button', { name: '安全退役' })).toBeDisabled();
    await act(async () => finish({ action: 'RETIRE', releaseId: '21', status: 'RETIRED', versionNo: '5' }));
    await waitFor(() => expect(api.getAgentSkill).toHaveBeenCalledTimes(2));
    expect(screen.getByText(/r1 · 已发布/)).toBeVisible();
    expect(screen.getByText(/操作原因已保留/)).toBeVisible();
    expect(api.submitAgentSkillOperation).toHaveBeenCalledOnce();
    expect(updated).toHaveBeenCalledOnce();
    fireEvent.click(screen.getAllByRole('button', { name: /关\s*闭/ }).at(-1)!);
    fireEvent.click(await screen.findByRole('button', { name: '放弃并关闭' }));
    await waitFor(() => expect(close).toHaveBeenCalledOnce());
  });

  it('does not refresh or mutate a different drawer after permission loss and a late write', async () => {
    setup();
    access.admin = false;
    let finish!: (value: unknown) => void;
    api.submitAgentSkillOperation.mockReturnValueOnce(new Promise(resolve => { finish = resolve; }));
    const updated = vi.fn();
    const drawer = (id: string) => <AntdApp><SkillDetailDrawer open definitionId="10" initialReleaseId={id} allowManagement
      onClose={vi.fn()} onUpdated={updated} /></AntdApp>;
    const view = render(drawer('21'));
    fireEvent.click(await screen.findByRole('button', { name: '停用所选版本' }));
    fireEvent.click(await proceed());
    await waitFor(() => expect(api.submitAgentSkillOperation).toHaveBeenCalledOnce());
    access.scope = 'SELF';
    view.rerender(drawer('21'));
    await screen.findByText(/正在核对最新状态/);
    view.rerender(drawer('22'));
    await screen.findByText(/r2 · 已暂存/);
    await act(async () => finish({ action: 'RETIRE', releaseId: '21', status: 'RETIRED', versionNo: '5' }));
    expect(api.getAgentSkill).toHaveBeenCalledTimes(2);
    expect(updated).not.toHaveBeenCalled();
    expect(screen.queryByText(/操作原因已保留/)).toBeNull();
    expect(screen.getByText(/r2 · 已暂存/)).toBeVisible();
  });

  it('keeps a failed submission visible and requires a fresh check after a concurrent reference', async () => {
    setup();
    api.submitAgentSkillOperation.mockRejectedValueOnce(
      new ApiError('server', 'in use', 409, 'AGENT_SKILL_RELEASE_IN_USE')
    );
    render(<AntdApp><SkillDetailDrawer open definitionId="10" initialReleaseId="21" allowManagement onClose={vi.fn()} /></AntdApp>);
    await waitFor(() => expect(screen.getByRole('button', { name: '停用所选版本' })).toBeEnabled());
    fireEvent.click(screen.getByRole('button', { name: '停用所选版本' }));
    fireEvent.click(await proceed());
    await waitFor(() => expect(screen.getAllByText(/该版本已被引用/).length).toBeGreaterThan(0));
    await waitFor(() => expect(screen.getByRole('button', { name: '确认停用' })).toBeDisabled());
    expect(screen.getByRole('textbox', { name: '操作原因' })).toHaveValue('  更换依赖  ');
    expect(api.submitAgentSkillOperation).toHaveBeenCalledTimes(1);
    expect(api.getAgentSkill).toHaveBeenCalledTimes(2);
  });

  it('requires the separate emergency right and pages through in-flight indirect dependencies', async () => {
    setup();
    access.admin = false;
    access.permissions = ['agent:skill:read', 'agent:skill:security-retire'];
    api.getAgentSkillRetirementImpact.mockResolvedValueOnce({ ...impact, hasOtherBlockers: true, hasNext: true, total: '21', blockingTotal: '7', inFlightTotal: '2' })
      .mockResolvedValueOnce({ ...impact, hasOtherBlockers: true, pageNo: 2, total: '21', blockingTotal: '7', inFlightTotal: '2', references: [{
        resourceType: 'AGENT_RUN', metadataScope: 'TENANT', resourceCode: 'PRODUCTION', versionId: '42',
        status: 'RUNNING', depth: 3, blocking: true, inFlight: true
      }] });
    api.submitAgentSkillOperation.mockResolvedValueOnce({ releaseId: '21', status: 'RETIRED', versionNo: '5', action: 'SECURITY_RETIRE' });
    render(<AntdApp><SkillDetailDrawer open definitionId="10" initialReleaseId="21" allowManagement onClose={vi.fn()} /></AntdApp>);
    fireEvent.click(await screen.findByRole('button', { name: '安全退役' }));
    expect(screen.queryByRole('button', { name: '停用所选版本' })).toBeNull();
    expect(await screen.findByText(/在途 2 项/)).toBeVisible();
    fireEvent.click(await screen.findByRole('button', { name: '下一页' }));
    expect(await screen.findByText(/第 3 层.*在途/)).toBeVisible();
    expect(screen.getByRole('group', { name: '引用检查' })).toHaveFocus();
    expect(api.getAgentSkillRetirementImpact).toHaveBeenLastCalledWith(expect.objectContaining({ action: 'SECURITY_RETIRE' }), 2);
    const confirm = await proceed('安全退役');
    expect(screen.getAllByText(/在途 2 项/)).toHaveLength(2);
    fireEvent.click(confirm);
    await screen.findByText(/r1 · 已退役/);
    expect(api.submitAgentSkillOperation).toHaveBeenCalledWith(expect.objectContaining({ action: 'SECURITY_RETIRE' }));
  });

  it('does not lock the drawer while the list refreshes after a successful write', async () => {
    setup();
    api.submitAgentSkillOperation.mockResolvedValueOnce({ releaseId: '21', status: 'RETIRED', versionNo: '5' });
    const close = vi.fn();
    const updated = vi.fn(() => new Promise<void>(() => undefined));
    render(<AntdApp><SkillDetailDrawer open definitionId="10" initialReleaseId="21" allowManagement onClose={close} onUpdated={updated} /></AntdApp>);
    fireEvent.click(await screen.findByRole('button', { name: '停用所选版本' }));
    fireEvent.click(await proceed());
    await screen.findByText(/r1 · 已退役/);
    fireEvent.click(screen.getAllByRole('button', { name: /关\s*闭/ }).at(-1)!);
    expect(close).toHaveBeenCalledOnce();
    expect(updated).toHaveBeenCalledOnce();
  });

  it('checks a lost empty deletion receipt without resending the mutation or its reason', async () => {
    setup();
    access.admin = false;
    access.permissions = ['agent:skill:read', 'agent:skill:delete'];
    api.getAgentSkill.mockResolvedValue({ definition: { definitionId: '10', skillName: 'Guide', metadataScope: 'TENANT',
      lastReleaseNo: 0, versionNo: '7' }, releases: [] });
    api.submitAgentSkillOperation.mockRejectedValueOnce(new Error('network error'));
    api.getAgentSkillOperation.mockResolvedValueOnce({ status: 'DELETED', versionNo: '8', action: 'DELETE_EMPTY' });
    const close = vi.fn();
    const updated = vi.fn();
    render(<AntdApp><SkillDetailDrawer open definitionId="10" allowManagement onClose={close} onUpdated={updated} /></AntdApp>);
    fireEvent.click(await screen.findByRole('button', { name: '删除空目录' }));
    fireEvent.click(await proceed('删除'));
    await waitFor(() => expect(close).toHaveBeenCalledTimes(1));
    expect(updated).toHaveBeenCalledTimes(1);
    expect(updated).toHaveBeenCalledWith({ deletedKey: '10' });
    expect(api.submitAgentSkillOperation).toHaveBeenCalledTimes(1);
    expect(api.getAgentSkillOperation).toHaveBeenCalledWith({
      definitionId: '10', expectedVersionNo: '7', metadataScope: 'TENANT', action: 'DELETE_EMPTY',
      idempotencyKey: api.submitAgentSkillOperation.mock.calls[0][0].idempotencyKey
    });
    expect(api.getAgentSkillRetirementImpact).not.toHaveBeenCalled();
  });

  it('retries a missing receipt only on fresh explicit confirmation using the original key', async () => {
    setup();
    api.submitAgentSkillOperation.mockRejectedValueOnce(new Error('network error'))
      .mockResolvedValueOnce({ releaseId: '21', status: 'RETIRED', versionNo: '5' });
    api.getAgentSkillOperation.mockRejectedValueOnce(new ApiError('server', 'unknown', 404, 'AGENT_SKILL_OPERATION_NOT_FOUND'));
    render(<AntdApp><SkillDetailDrawer open definitionId="10" initialReleaseId="21" allowManagement onClose={vi.fn()} /></AntdApp>);
    fireEvent.click(await screen.findByRole('button', { name: '停用所选版本' }));
    fireEvent.click(await proceed());
    await screen.findByText(/暂未查到回执/);
    expect(screen.getByRole('textbox', { name: '操作原因' })).toHaveAttribute('readonly');
    await waitFor(() => expect(screen.getByRole('button', { name: /^取\s*消$/ })).toBeEnabled());
    fireEvent.click(screen.getByRole('button', { name: /^取\s*消$/ }));
    await waitFor(() => expect(screen.queryByRole('button', { name: '确认停用' })).toBeNull());
    const next = screen.getByRole('button', { name: '继续停用' });
    expect(next).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: '重新检查' }));
    await waitFor(() => expect(next).toBeEnabled());
    fireEvent.click(next);
    expect(api.submitAgentSkillOperation).toHaveBeenCalledTimes(1);
    fireEvent.click(await screen.findByRole('button', { name: '确认停用' }));
    await screen.findByText(/r1 · 已退役/);
    expect(api.submitAgentSkillOperation.mock.calls[1]).toEqual(api.submitAgentSkillOperation.mock.calls[0]);
  });

  it('never fetches an unrelated release or displays mismatched content', async () => {
    setup();
    const drawer = (id: string) => <AntdApp><SkillDetailDrawer open definitionId="10" initialReleaseId={id} allowManagement={false} onClose={vi.fn()} /></AntdApp>;
    const view = render(drawer('41'));
    expect(await screen.findByText(/所选版本不可用/)).toBeInTheDocument();
    expect(api.getAgentSkillContent).not.toHaveBeenCalled();
    view.rerender(drawer('22'));
    expect(await screen.findByText(/正文与所选版本不一致/)).toBeInTheDocument();
    expect(screen.queryByText(/exact body/)).toBeNull();
    expect(screen.queryByRole('button', { name: '停用所选版本' })).toBeNull();
    expect(screen.queryByRole('button', { name: '版本历史' })).toBeNull();
    api.getAgentSkillContent.mockResolvedValueOnce({ definitionId: '10', releaseId: '22', body: '新版本内容' });
    fireEvent.click(screen.getByRole('button', { name: '重新加载正文' }));
    expect(await screen.findByText('新版本内容')).toBeInTheDocument();
  });

  it.each([
    ['APP', false, 'ALL', 'BEARER', false],
    ['APP', true, 'ALL', 'BEARER', true],
    ['TENANT', false, 'ALL', 'BEARER', true],
    ['TENANT', false, 'SELF', 'BEARER', false],
    ['TENANT', true, 'ALL', 'API_KEY', false]
  ] as const)('checks %s write access for admin=%s, scope=%s and method=%s', async (owner, admin, scope, method, allowed) => {
    Object.assign(access, { admin, scope, method });
    setup(owner);
    render(<AntdApp><SkillDetailDrawer open definitionId="10" initialReleaseId="21" allowManagement onClose={vi.fn()} /></AntdApp>);
    await screen.findByText(/exact body/);
    expect(Boolean(screen.queryByRole('button', { name: '停用所选版本' }))).toBe(allowed);
    expect(api.getAgentSkillRetirementImpact).not.toHaveBeenCalled();
  });

  it('drops plaintext when closing and ignores the pending old release response', async () => {
    setup();
    let complete!: (value: unknown) => void;
    api.getAgentSkillContent.mockReturnValue(
      new Promise((resolve) => {
        complete = resolve;
      })
    );
    const view = render(
      <AntdApp>
        <SkillDetailDrawer
          open
          definitionId="10"
          initialReleaseId="21"
          allowManagement={false}
          onClose={vi.fn()}
        />
      </AntdApp>
    );
    await waitFor(() => expect(api.getAgentSkillContent).toHaveBeenCalledWith('10', '21'));
    view.rerender(
      <AntdApp>
        <SkillDetailDrawer open={false} definitionId="10" allowManagement={false} onClose={vi.fn()} />
      </AntdApp>
    );
    await act(async () => complete({ body: 'late plaintext', resourceRefs: [], applicability: {} }));
    expect(screen.queryByText('late plaintext')).not.toBeInTheDocument();
  });
});
