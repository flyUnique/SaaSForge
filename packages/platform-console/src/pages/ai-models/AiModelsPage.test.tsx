import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App as AntdApp } from 'antd';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AiModelsPage } from './AiModelsPage';
import { ApiError } from '../../shared/api/httpClient';

const state = vi.hoisted(() => ({ write: true, disable: true, tenantType: 'ADMIN', sessionVersion: 'one', superAdmin: true }));
const api = vi.hoisted(() => ({ listAiModels: vi.fn(), listAiDeploymentDefaults: vi.fn(), listAiGatewayModels: vi.fn(), syncAiGatewayModels: vi.fn(), createAiModel: vi.fn(), updateAiModel: vi.fn(), setAiModelEnabled: vi.fn(), listAiModelRevisions: vi.fn() }));
vi.mock('../../shared/api/aiModelApi', () => api);
vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => ({ me: { app: { appId: '2' }, tenant: { tenantType: state.tenantType } }, sessionVersion: state.sessionVersion, rolesSet: new Set(state.superAdmin ? ['SUPER_ADMIN'] : []) }) }));
vi.mock('../../features/permissions/usePermission', () => ({ usePermissionRequirement: ({ permissions }: { permissions: string[] }) => permissions.includes('ai:model:write') ? state.write : permissions.includes('ai:model:disable') ? state.disable : true }));
const model = { code: 'catalog-a', modelName: 'Gateway A', maxInputTokens: 16000, maxOutputTokens: 2000, inputModalities: ['TEXT'],
  imageInputTokenReserve: 4096, audioInputTokenReserve: 8192, enabled: true, versionNo: '9007199254740993', createdAt: '2026-10-15T00:00:00Z', updatedAt: '2026-10-15T01:00:00Z' };
const page = <T,>(items: T[] = [model] as T[], total = items.length) => ({ items, total, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
function show() { return render(<AntdApp><AiModelsPage /></AntdApp>); }
async function createForm() {
  await userEvent.click(screen.getByRole('button', { name: /新增模型/ }));
  fireEvent.change(screen.getByLabelText('模型编码'), { target: { value: 'new-model' } });
  fireEvent.change(screen.getByLabelText('网关模型名称'), { target: { value: 'gateway-new' } });
  fireEvent.change(screen.getByLabelText('最大输入 Token'), { target: { value: '8000' } });
  fireEvent.change(screen.getByLabelText('最大输出 Token'), { target: { value: '1000' } });
}
describe('App managed AI model catalog', () => {
  beforeEach(() => { vi.resetAllMocks(); Object.assign(state, { write: true, disable: true, tenantType: 'ADMIN', sessionVersion: 'one', superAdmin: true });
    api.listAiModels.mockResolvedValue(page()); api.listAiDeploymentDefaults.mockResolvedValue([{ ...model, code: 'deployment-only', modelName: 'Deployment model' }]);
    api.listAiGatewayModels.mockResolvedValue(page([]));
    api.createAiModel.mockResolvedValue({ ...model, code: 'new-model' }); api.updateAiModel.mockResolvedValue({ ...model, versionNo: '9007199254740994' });
    api.setAiModelEnabled.mockResolvedValue({ ...model, enabled: false }); api.listAiModelRevisions.mockResolvedValue(page([{ ...model, action: 'UPDATE', actorId: '9007199254740995', occurredAt: model.updatedAt }]));
  });
  afterEach(() => { cleanup(); });
  it('synchronizes the shared gateway catalog once and reloads the imported models', async () => {
    let finish!: (result: { imported: number; skipped: number }) => void;
    api.syncAiGatewayModels.mockReturnValue(new Promise(resolve => { finish = resolve; }));
    api.listAiGatewayModels.mockResolvedValueOnce(page([])).mockResolvedValue(page([{ ...model, modelName: 'Imported model' }]));
    show();
    const button = await screen.findByRole('button', { name: '从模型网关同步' });
    await userEvent.dblClick(button);
    expect(api.syncAiGatewayModels).toHaveBeenCalledTimes(1);
    await act(async () => finish({ imported: 1, skipped: 2 }));
    expect(await screen.findByText('Imported model')).toBeInTheDocument();
    expect(await screen.findByText('已同步 1 个全局模型，跳过 2 个。')).toBeInTheDocument();
  });

  it('shows shared models to ordinary catalog readers without offering global sync', async () => {
    state.superAdmin = false;
    api.listAiGatewayModels.mockResolvedValue(page([{ ...model, modelName: 'Shared model' }]));
    show();
    expect(await screen.findByText('Shared model')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '从模型网关同步' })).not.toBeInTheDocument();
  });
  it('shows managed and readonly deployment models, and sends search and reset to server pages', async () => {
    show(); expect(await screen.findByText('Gateway A')).toBeInTheDocument(); expect(await screen.findByText('Deployment model')).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('搜索模型'), { target: { value: 'gateway' } });
    await userEvent.click(screen.getByRole('button', { name: /^查\s*询$/ }));
    await waitFor(() => expect(api.listAiModels).toHaveBeenLastCalledWith({ pageNo: 1, pageSize: 20, search: 'gateway' }));
    await userEvent.click(screen.getByRole('button', { name: /^重\s*置$/ }));
    await waitFor(() => expect(api.listAiModels).toHaveBeenLastCalledWith({ pageNo: 1, pageSize: 20, search: '' }));
    expect(screen.getByLabelText('搜索模型')).toHaveValue('');
    expect(screen.queryByLabelText(/供应商|API Key|URL/)).not.toBeInTheDocument();
  });
  it('creates a saved model and refreshes the App catalog', async () => {
    show(); await createForm(); await userEvent.click(screen.getByRole('button', { name: '保存模型' }));
    await waitFor(() => expect(api.createAiModel).toHaveBeenCalledWith({ code: 'new-model', modelName: 'gateway-new', maxInputTokens: 8000,
      maxOutputTokens: 1000, inputModalities: ['TEXT'], imageInputTokenReserve: 4096, audioInputTokenReserve: 8192, enabled: true }));
    await waitFor(() => expect(screen.queryByRole('dialog', { name: '新增模型' })).not.toBeInTheDocument());
    expect(api.listAiModels).toHaveBeenCalledTimes(2);
  });
  it('retains edited inputs on version conflict and synchronously suppresses double submit', async () => {
    let fail!: (reason: Error) => void;
    api.updateAiModel.mockReturnValue(new Promise((_, reject) => { fail = reject; }));
    show(); await userEvent.click(await screen.findByRole('button', { name: '编辑 catalog-a' }));
    expect(screen.getByLabelText('模型编码')).toBeDisabled();
    fireEvent.change(screen.getByLabelText('网关模型名称'), { target: { value: 'my-edited-name' } });
    await userEvent.dblClick(screen.getByRole('button', { name: '保存模型' }));
    await waitFor(() => expect(api.updateAiModel).toHaveBeenCalledTimes(1));
    expect(api.updateAiModel).toHaveBeenCalledWith('catalog-a', expect.objectContaining({ expectedVersionNo: '9007199254740993', modelName: 'my-edited-name' }));
    expect(screen.getByRole('button', { name: /^取\s*消$/ })).toBeDisabled();
    await act(async () => fail(new ApiError('validation', '版本已变更', 409, 'AI_MODEL_VERSION_CONFLICT')));
    expect(await screen.findByText(/版本已变更/)).toBeInTheDocument(); expect(screen.getByLabelText('网关模型名称')).toHaveValue('my-edited-name');
    expect(screen.getAllByText(/重新打开/).length).toBeGreaterThan(0);
  });
  it('confirms dirty close and leaves the draft intact when cancelled', async () => {
    show(); await createForm(); await userEvent.click(screen.getByRole('button', { name: /^取\s*消$/ }));
    expect(await screen.findByRole('dialog', { name: '放弃未保存的修改？' })).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: '继续编辑' }));
    expect(screen.getByLabelText('模型编码')).toHaveValue('new-model');
    await userEvent.click(screen.getByRole('button', { name: /^取\s*消$/ })); await userEvent.click(screen.getByRole('button', { name: '放弃修改' }));
    await waitFor(() => expect(screen.queryByRole('dialog', { name: '新增模型' })).not.toBeInTheDocument());
  });
  it('rejects a 101-character code and accepts the backend 100-character boundary', async () => {
    show(); await createForm();
    fireEvent.change(screen.getByLabelText('模型编码'), { target: { value: 'x'.repeat(101) } });
    await userEvent.click(screen.getByRole('button', { name: '保存模型' }));
    expect(await screen.findByText('模型编码最多100个字符')).toBeInTheDocument();
    expect(api.createAiModel).not.toHaveBeenCalled();
    fireEvent.change(screen.getByLabelText('模型编码'), { target: { value: 'x'.repeat(100) } });
    expect(screen.getByLabelText('模型编码')).toHaveAttribute('maxlength', '100');
    await userEvent.click(screen.getByRole('button', { name: '保存模型' }));
    await waitFor(() => expect(api.createAiModel).toHaveBeenCalledWith(expect.objectContaining({ code: 'x'.repeat(100) })));
  });
  it('preserves invalid token budgets, focuses the first error and sends only a valid integer', async () => {
    show();
    await createForm();
    const input = screen.getByLabelText('最大输入 Token');
    const save = screen.getByRole('button', { name: '保存模型' });
    for (const value of ['', '0', '1.5', '2147483648']) {
      fireEvent.change(input, { target: { value } });
      await userEvent.click(save);
      await waitFor(() => expect(input).toHaveFocus());
      expect(input).toHaveAttribute('aria-invalid', 'true');
      expect(input).toHaveValue(value);
      expect(screen.getByText('请输入 1 至 2147483647 的整数')).toBeInTheDocument();
      expect(api.createAiModel).not.toHaveBeenCalled();
    }
    fireEvent.change(input, { target: { value: '2147483647' } });
    await userEvent.click(save);
    await waitFor(() => expect(api.createAiModel).toHaveBeenCalledWith(expect.objectContaining({ maxInputTokens: 2147483647 })));
    expect(api.createAiModel).toHaveBeenCalledTimes(1);
  });
  it('provides read-only history while hiding writes for non-admin viewers', async () => {
    state.tenantType = 'ORGANIZATION'; show(); expect(await screen.findByText('Gateway A')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /新增模型|编辑 catalog-a|停用 catalog-a/ })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: '修订历史 catalog-a' }));
    const drawer = await screen.findByRole('dialog', { name: '模型修订 · catalog-a' });
    expect(await within(drawer).findByText('9007199254740995')).toBeInTheDocument();
    expect(within(drawer).getByText('9007199254740993')).toBeInTheDocument();
    await userEvent.click(within(drawer).getAllByRole('button', { name: /^关\s*闭$/ }).at(-1)!);
  });
  it('requires confirmation before disabling with an exact version and refreshes the catalog', async () => {
    const { container } = show();
    await userEvent.click(await screen.findByRole('button', { name: '停用 catalog-a' }));
    expect(api.setAiModelEnabled).not.toHaveBeenCalled();
    await userEvent.click(screen.getByRole('button', { name: '确认停用' }));
    await waitFor(() => expect(api.setAiModelEnabled).toHaveBeenCalledWith('catalog-a', false, '9007199254740993'));
    await waitFor(() => expect(api.listAiModels).toHaveBeenCalledTimes(2));
    expect(await screen.findByText('模型 catalog-a 已停用。')).toBeVisible();
    expect(within(container).queryByText('模型 catalog-a 已停用。')).not.toBeInTheDocument();
  });
  it('keeps the first disable confirmation current when its trigger fires twice synchronously', async () => {
    show(); const trigger = await screen.findByRole('button', { name: '停用 catalog-a' });
    fireEvent.click(trigger); fireEvent.click(trigger);
    await userEvent.click(await screen.findByRole('button', { name: '确认停用' }));
    await waitFor(() => expect(api.listAiModels).toHaveBeenCalledTimes(2));
    expect(api.setAiModelEnabled).toHaveBeenCalledTimes(1);
  });
  it('uses server paging and resets to page one for a new search', async () => {
    api.listAiModels.mockResolvedValue({ ...page(), total: 60, totalPages: 3, hasNext: true });
    show(); await screen.findByText('Gateway A');
    await userEvent.click(screen.getByTitle('2'));
    await waitFor(() => expect(api.listAiModels).toHaveBeenLastCalledWith({ pageNo: 2, pageSize: 20, search: '' }));
    fireEvent.change(screen.getByLabelText('搜索模型'), { target: { value: 'later' } });
    await userEvent.click(screen.getByRole('button', { name: /^查\s*询$/ }));
    await waitFor(() => expect(api.listAiModels).toHaveBeenLastCalledWith({ pageNo: 1, pageSize: 20, search: 'later' }));
  });
  it('keeps disable permissions separate from model editing and enabling', async () => {
    state.write = false; state.disable = true; show(); await screen.findByText('Gateway A');
    expect(screen.queryByRole('button', { name: /新增模型|编辑 catalog-a/ })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '停用 catalog-a' })).toBeEnabled();
    cleanup(); state.write = true; state.disable = false; api.listAiModels.mockResolvedValue(page([{ ...model, enabled: false }])); show();
    await userEvent.click(await screen.findByRole('button', { name: '启用 catalog-a' }));
    await waitFor(() => expect(api.setAiModelEnabled).toHaveBeenCalledWith('catalog-a', true, '9007199254740993'));
  });
  it('closes an editor when write permission is revoked and does not revive the old draft', async () => {
    const view = show(); await createForm(); state.write = false;
    view.rerender(<AntdApp><AiModelsPage /></AntdApp>);
    await waitFor(() => expect(screen.queryByRole('dialog', { name: '新增模型' })).not.toBeInTheDocument());
    state.write = true; view.rerender(<AntdApp><AiModelsPage /></AntdApp>);
    expect(screen.queryByRole('dialog', { name: '新增模型' })).not.toBeInTheDocument();
    expect(api.createAiModel).not.toHaveBeenCalled();
  });
  it('discards old session writes and closes the old editor on trusted session changes', async () => {
    let finish!: (value: unknown) => void;
    api.createAiModel.mockReturnValue(new Promise(resolve => { finish = resolve; }));
    const view = show(); await createForm(); await userEvent.click(screen.getByRole('button', { name: '保存模型' }));
    await waitFor(() => expect(api.createAiModel).toHaveBeenCalledTimes(1));
    state.sessionVersion = 'two'; view.rerender(<AntdApp><AiModelsPage /></AntdApp>);
    await waitFor(() => expect(screen.queryByRole('dialog', { name: '新增模型' })).not.toBeInTheDocument());
    await act(async () => finish({ ...model, code: 'stale-old-write' }));
    expect(screen.queryByText(/stale-old-write/)).not.toBeInTheDocument();
    expect(api.listAiModels).toHaveBeenCalledTimes(2);
  });
  it('ignores closed history errors after another model history has opened', async () => {
    let fail!: (reason: Error) => void;
    api.listAiModels.mockResolvedValue(page([model, { ...model, code: 'second' }]));
    api.listAiModelRevisions.mockReturnValueOnce(new Promise((_, reject) => { fail = reject; }));
    show(); await userEvent.click(await screen.findByRole('button', { name: '修订历史 catalog-a' }));
    await userEvent.click(within(screen.getByRole('dialog', { name: '模型修订 · catalog-a' })).getAllByRole('button', { name: /^关\s*闭$/ }).at(-1)!);
    await userEvent.click(screen.getByRole('button', { name: '修订历史 second' }));
    await act(async () => fail(new Error('Old history unavailable')));
    expect(screen.queryByText('Old history unavailable')).not.toBeInTheDocument();
    expect(screen.getByRole('dialog', { name: '模型修订 · second' })).toBeInTheDocument();
  });
  it('ignores an old search response and its error after a newer query', async () => {
    let finish!: (value: unknown) => void;
    api.listAiModels.mockReturnValueOnce(new Promise(resolve => { finish = resolve; })); show();
    fireEvent.change(screen.getByLabelText('搜索模型'), { target: { value: 'new' } }); await userEvent.click(screen.getByRole('button', { name: /^查\s*询$/ }));
    expect(await screen.findByText('Gateway A')).toBeInTheDocument();
    await act(async () => finish(page([{ ...model, modelName: 'Stale old model' }])));
    expect(screen.queryByText('Stale old model')).not.toBeInTheDocument(); expect(screen.getByText('Gateway A')).toBeInTheDocument();
  });
});
