import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App } from 'antd';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { CapabilityStageDrawer } from './CapabilityStageDrawer';
const api = vi.hoisted(() => ({ listAgentCapabilityPublicationTargets: vi.fn(), stageAgentCapability: vi.fn() }));
vi.mock('../../shared/api/agentCapabilityPublicationApi', () => api);
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({ permissionsSet: new Set(['agent:capability:manage']), me: { tenant: { tenantType: 'ADMIN' }, app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const } }) }));
vi.mock('../metadata-change/MetadataVersionsAction', () => ({ MetadataVersionsAction: ({ identity, onPublished }: { identity: { scope: string; resourceKey: string }; onPublished: () => void }) => <button onClick={onPublished}>历史 {identity.scope} {identity.resourceKey}</button> }));
const staged = { metadataScope: 'APP', capabilityCode: 'registered.tool', versionId: '9007199254740993', capabilityVersion: 1, versionNo: '0', lifecycle: 'STAGED', contentHash: 'hash' };
beforeEach(() => { api.listAgentCapabilityPublicationTargets.mockResolvedValue(['LOCAL_TRUSTED']); api.stageAgentCapability.mockResolvedValue(staged); });
afterEach(() => { cleanup(); vi.clearAllMocks(); });
it('loads supported targets, blocks duplicate stage, and shows the exact saved version history with refresh', async () => {
  let finish!: (value: unknown) => void; api.stageAgentCapability.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
  const refreshed = vi.fn(); const user = userEvent.setup(); renderDrawer(refreshed);
  await screen.findByText('本地已注册处理器');
  await user.type(screen.getByLabelText('能力编码'), 'registered.tool');
  await user.type(screen.getByLabelText('能力名称'), 'Registered');
  const save = screen.getByRole('button', { name: '暂存版本' });
  await user.click(save);
  expect(await screen.findByText('请至少选择一项所需权限')).toBeInTheDocument();
  await waitFor(() => expect(screen.getByLabelText('所需权限')).toHaveFocus());
  expect(api.stageAgentCapability).not.toHaveBeenCalled();
  await choosePermission(user);
  fireEvent.click(save); fireEvent.click(save);
  await waitFor(() => expect(api.stageAgentCapability).toHaveBeenCalledTimes(1));
  expect(api.stageAgentCapability).toHaveBeenCalledWith(expect.objectContaining({ metadataScope: 'APP', code: 'registered.tool', specification: expect.objectContaining({ executionTarget: 'LOCAL_TRUSTED', requiredPermissions: ['agent:capability:manage'], inputSchema: { type: 'object' }, timeoutMillis: '30000' }) }));
  expect(screen.getAllByRole('button', { name: /关\s*闭/ }).at(-1)!).toBeDisabled();
  await act(async () => { finish(staged); });
  expect(await screen.findByText(/9007199254740993/)).toBeInTheDocument();
  await user.click(screen.getByRole('button', { name: '历史 APP registered.tool' })); expect(refreshed).toHaveBeenCalledTimes(1);
});
it('retains edits when stage fails and confirms dirty dismissal', async () => {
  api.stageAgentCapability.mockRejectedValueOnce(new Error('处理器不支持该能力'));
  const user = userEvent.setup(); renderDrawer(vi.fn()); await screen.findByText('本地已注册处理器');
  await user.type(screen.getByLabelText('能力编码'), 'unknown.tool'); await user.type(screen.getByLabelText('能力名称'), 'Unknown');
  await choosePermission(user);
  await user.click(screen.getByRole('button', { name: '暂存版本' }));
  expect(await screen.findByText('处理器不支持该能力')).toBeInTheDocument(); expect(screen.getByLabelText('能力编码')).toHaveValue('unknown.tool');
  await user.click(screen.getAllByRole('button', { name: /关\s*闭/ }).at(-1)!);
  expect(await screen.findByRole('dialog', { name: '放弃未保存的修改？' })).toBeInTheDocument();
});
it('blocks submission when the target directory is empty and supports failed catalog retry', async () => {
  api.listAgentCapabilityPublicationTargets.mockRejectedValueOnce(new Error('目录加载失败')).mockResolvedValueOnce([]);
  const user = userEvent.setup(); renderDrawer(vi.fn());
  expect(await screen.findByText('目录加载失败')).toBeInTheDocument(); expect(screen.getByRole('button', { name: '暂存版本' })).toBeDisabled();
  await user.click(screen.getByRole('button', { name: '重试执行目标' }));
  expect(await screen.findByText(/尚未注册可暂存的执行处理器/)).toBeInTheDocument();
  expect(screen.getByRole('button', { name: '暂存版本' })).toBeDisabled(); expect(api.stageAgentCapability).not.toHaveBeenCalled();
});
async function choosePermission(user: ReturnType<typeof userEvent.setup>) {
  await user.click(screen.getByLabelText('所需权限'));
  await user.click(await screen.findByTitle('agent:capability:manage'));
  await user.keyboard('{Escape}');
}

function renderDrawer(onUpdated: () => void) { return render(<App><CapabilityStageDrawer open metadataScope="APP" capabilities={[]} onClose={vi.fn()} onUpdated={onUpdated} /></App>); }
