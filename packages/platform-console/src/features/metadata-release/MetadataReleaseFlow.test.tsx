import { releaseTestUser } from '../../test-support/releaseDataScopes';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type { PlatformConsoleAuthState } from '../../types';
import { PlatformConsoleAuthProvider } from '../auth/AuthProvider';
import { EnvironmentBindingEditor } from './EnvironmentBindingEditor';
import { TargetDataSourcePicker } from './TargetDataSourcePicker';

const api = vi.hoisted(() => ({
  preflightInstallation: vi.fn(), listEnvironmentBindingCandidates: vi.fn(), listEnvironmentBindings: vi.fn(), saveEnvironmentBinding: vi.fn(), installRelease: vi.fn(),
}));
vi.mock('../../shared/api/metadataReleaseApi', () => api);

const dataSources = vi.hoisted(() => ({
  listExchangeDataSources: vi.fn(), captureDataSourceConfigRevision: vi.fn()
}));
vi.mock('../../shared/api/dataExchangeApi', () => dataSources);

const tenants = vi.hoisted(() => ({ searchManagedTenantCandidates: vi.fn() }));
vi.mock('../../shared/api/iamApi', () => tenants);

beforeEach(() => {
  tenants.searchManagedTenantCandidates.mockResolvedValue({ items: [
    { tenantId: '11', tenantCode: 'alpha', tenantName: '甲公司', available: true },
    { tenantId: '12', tenantCode: 'beta', tenantName: '乙公司', available: true }
  ], total: 2, hasNext: false });
  dataSources.listExchangeDataSources.mockResolvedValue({ items: [], total: 0, hasNext: false });
  api.listEnvironmentBindings.mockResolvedValue([]);
  api.listEnvironmentBindingCandidates.mockResolvedValue({ items: [{ value: executorTarget, label: '当前执行器', targetConfigRevision: 'b'.repeat(64) }], nextOffset: null });
});

afterEach(() => {
  cleanup();
  vi.resetAllMocks();
});

const executorTarget = { kind: 'CODE_EXECUTOR' as const, owner: { scope: 'GLOBAL' as const, appId: null, tenantId: null }, code: 'target-executor', version: 'a'.repeat(64) };
const executorRequirements = [{ logicalKey: 'executor', kind: 'CODE_EXECUTOR' }];
const executorBinding = (installationId: string) => ({ installationId, newVariant: false, bindingId: '801', revision: '1', logicalKey: 'executor', value: executorTarget, targetConfigRevision: 'b'.repeat(64), targetEvidenceDigest: 'c'.repeat(64), bindingDigest: 'd'.repeat(64) });
const bindingPermissions = () => permissions('metadata-release:binding:read', 'metadata-release:binding:write');
async function chooseExecutor() {
  await userEvent.click(screen.getByRole('button', { name: '修改环境绑定' }));
  fireEvent.mouseDown(screen.getByRole('combobox'));
  await userEvent.click(await screen.findByTitle('executor'));
  await userEvent.click(await screen.findByRole('radio', { name: '当前执行器' }));
}

describe('metadata release target flow', () => {
  it('shows task failure without suggesting the installation is still progressing', async () => {
    renderWithAuth(<EnvironmentBindingEditor installationId="701" requirements={[]} installTaskFailed
      installation={{ installationId: '701', bundleId: '703', state: 'INSTALLING', planRevision: '4',
        planDigest: 'a'.repeat(64), bindingSetDigest: 'b'.repeat(64), contentDigest: 'c'.repeat(64), versionNo: '5' }} />,
    permissions('metadata-release:installation:read', 'metadata-release:installation:install'));

    expect(await screen.findByText('安装失败')).toBeInTheDocument();
    expect(screen.queryByText('安装任务已提交；安装完成后仍不会自动激活')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '开始安装' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '保存并检查' })).not.toBeInTheDocument();
    expect(api.installRelease).not.toHaveBeenCalled();
  });
  it('hides resubmission while a submitted installation awaits its first status update', () => {
    renderWithAuth(<EnvironmentBindingEditor installationId="701" requirements={[]} installationStarted
      installation={{ installationId: '701', bundleId: '703', state: 'READY_TO_INSTALL', planRevision: '4',
        planDigest: 'a'.repeat(64), bindingSetDigest: 'b'.repeat(64), contentDigest: 'c'.repeat(64), versionNo: '5' }} />,
    permissions('metadata-release:installation:read', 'metadata-release:installation:install'));
    expect(screen.queryByRole('button', { name: '开始安装' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '保存并检查' })).not.toBeInTheDocument();
    expect(api.installRelease).not.toHaveBeenCalled();
  });

  it('checks a package without environment dependencies using only installation permissions', async () => {
    api.preflightInstallation.mockResolvedValue(preflight('READY_TO_INSTALL', '4'));
    renderWithAuth(<EnvironmentBindingEditor installationId="701" requirements={[]} />,
      permissions('metadata-release:installation:read', 'metadata-release:installation:install'));
    const prepare = screen.getByRole('button', { name: '保存并检查' });
    await waitFor(() => expect(prepare).toBeEnabled());
    await userEvent.click(prepare);
    await waitFor(() => expect(screen.getByRole('button', { name: '开始安装' })).toBeEnabled());
    expect(api.listEnvironmentBindings).not.toHaveBeenCalled();
    expect(dataSources.listExchangeDataSources).not.toHaveBeenCalled();
    expect(api.preflightInstallation).toHaveBeenCalledWith('701');
    expect(api.installRelease).not.toHaveBeenCalled();
  });

  it('recovers a failed initial binding read without requiring configuration write permissions', async () => {
    api.listEnvironmentBindings.mockRejectedValueOnce(new Error('绑定读取暂时失败')).mockResolvedValue([{
      installationId: '701', newVariant: false, bindingId: '801', revision: '3',
      logicalKey: 'finance-db', value: { kind: 'EXCHANGE_DATA_SOURCE', versionId: '901', configRevisionId: '7' }, targetConfigRevision: '7', targetEvidenceDigest: 'a'.repeat(64), bindingDigest: 'd'.repeat(64)
    }]);
    api.preflightInstallation.mockResolvedValue(preflight('READY_TO_INSTALL', '5'));
    renderWithAuth(<EnvironmentBindingEditor installationId="701" requirements={requirements()} />,
      permissions('metadata-release:binding:read', 'metadata-release:installation:install'));
    expect(await screen.findByText('绑定读取暂时失败')).toBeInTheDocument();
    const prepare = screen.getByRole('button', { name: '保存并检查' });
    await waitFor(() => expect(prepare).toBeEnabled());
    await userEvent.click(prepare);
    await waitFor(() => expect(screen.getByRole('button', { name: '开始安装' })).toBeEnabled());
    expect(screen.queryByText('绑定读取暂时失败')).not.toBeInTheDocument();
    expect(api.listEnvironmentBindings).toHaveBeenCalledTimes(2);
    expect(api.saveEnvironmentBinding).not.toHaveBeenCalled();
    expect(dataSources.captureDataSourceConfigRevision).not.toHaveBeenCalled();
  });

  it('finds the exact dependency on a later data-source page', async () => {
    dataSources.listExchangeDataSources.mockResolvedValueOnce({ items: [
      { id: '302', dataSourceCode: 'finance-db-copy', metadataScope: 'APP', enabled: true, currentPublishedVersionId: '902' }
    ], total: 51, hasNext: true }).mockResolvedValueOnce({ items: [
      { id: '301', dataSourceCode: 'finance-db', metadataScope: 'APP', enabled: true, currentPublishedVersionId: '901' }
    ], total: 51, hasNext: false });
    renderWithAuth(<EnvironmentBindingEditor installationId="701" requirements={requirements()} />, setupPermissions());
    await waitFor(() => expect(screen.getByRole('button', { name: '保存并检查' })).toBeEnabled());
    expect(dataSources.listExchangeDataSources).toHaveBeenLastCalledWith({
      pageNo: 2, pageSize: 50, keyword: 'finance-db', enabled: true
    });
    expect(dataSources.captureDataSourceConfigRevision).not.toHaveBeenCalled();
  });

  it('resumes partial preparation without overwriting a binding already saved', async () => {
    const saved: Array<import('../../shared/api/metadataReleaseApi').EnvironmentBindingView> = [];
    let rejectWarehouse = true;
    dataSources.listExchangeDataSources.mockImplementation(async ({ keyword }: { keyword: string }) => ({ items: [
      { id: keyword, dataSourceCode: keyword, metadataScope: 'APP', enabled: true,
        currentPublishedVersionId: keyword === 'finance-db' ? '901' : '902' }
    ], total: 1, hasNext: false }));
    dataSources.captureDataSourceConfigRevision.mockImplementation(async (version: string) => ({ revisionId: `${version}1` }));
    api.listEnvironmentBindings.mockImplementation(async () => [...saved]);
    api.saveEnvironmentBinding.mockImplementation(async (_id: string, input: { logicalKey: string; value: { kind: 'EXCHANGE_DATA_SOURCE'; versionId: string; configRevisionId: string } }) => {
      if (input.logicalKey === 'warehouse' && rejectWarehouse) {
        rejectWarehouse = false;
        throw new Error('仓库绑定暂时失败');
      }
      const binding = { installationId: '701', newVariant: false, bindingId: input.value.versionId,
        revision: '1', logicalKey: input.logicalKey, value: input.value,
        targetConfigRevision: input.value.configRevisionId, targetEvidenceDigest: 'a'.repeat(64), bindingDigest: 'd'.repeat(64) };
      saved.push(binding);
      return binding;
    });
    api.preflightInstallation.mockResolvedValue(preflight('READY_TO_INSTALL', '4'));
    renderWithAuth(<EnvironmentBindingEditor installationId="701" requirements={[
      ...requirements(), { logicalKey: 'warehouse', kind: 'EXCHANGE_DATA_SOURCE', sourceResourceCode: 'warehouse' }
    ]} />, setupPermissions());
    const prepare = await screen.findByRole('button', { name: '保存并检查' });
    await waitFor(() => expect(prepare).toBeEnabled());
    await userEvent.click(prepare);
    expect(await screen.findByText('仓库绑定暂时失败')).toBeInTheDocument();
    expect(api.preflightInstallation).not.toHaveBeenCalled();
    expect(screen.getByRole('button', { name: '开始安装' })).toBeDisabled();
    await userEvent.click(prepare);
    await waitFor(() => expect(screen.getByRole('button', { name: '开始安装' })).toBeEnabled());
    expect(saved.map((binding) => binding.logicalKey)).toEqual(['finance-db', 'warehouse']);
    expect(dataSources.captureDataSourceConfigRevision.mock.calls.map(([version]) => version)).toEqual(['901', '902', '902']);
    expect(api.preflightInstallation).toHaveBeenCalledTimes(1);
  });

  it('does not bind a late captured configuration after switching installations', async () => {
    const capture = deferred<{ revisionId: string }>();
    dataSources.listExchangeDataSources.mockResolvedValue({ items: [
      { id: '301', dataSourceCode: 'finance-db', metadataScope: 'APP', enabled: true, currentPublishedVersionId: '901' }
    ], total: 1, hasNext: false });
    dataSources.captureDataSourceConfigRevision.mockReturnValue(capture.promise);
    const auth = setupPermissions();
    const required = requirements();
    const view = renderWithAuth(<EnvironmentBindingEditor installationId="701" requirements={required} />, auth);
    await waitFor(() => expect(screen.getByRole('button', { name: '保存并检查' })).toBeEnabled());
    await userEvent.click(screen.getByRole('button', { name: '保存并检查' }));
    await waitFor(() => expect(dataSources.captureDataSourceConfigRevision).toHaveBeenCalled());
    view.rerender(<PlatformConsoleAuthProvider auth={auth}>
      <EnvironmentBindingEditor installationId="702" requirements={required} />
    </PlatformConsoleAuthProvider>);
    capture.resolve({ revisionId: '9901' });
    await waitFor(() => expect(screen.getByRole('button', { name: '保存并检查' })).toBeEnabled());
    expect(api.saveEnvironmentBinding).not.toHaveBeenCalled();
    expect(api.preflightInstallation).not.toHaveBeenCalled();
  });

  it('keeps installation disabled when dependency preparation ends in a failed preflight', async () => {
    api.preflightInstallation.mockResolvedValue(preflight('BLOCKED', '5'));
    renderWithAuth(<EnvironmentBindingEditor installationId="701" requirements={[]} />, setupPermissions());
    await waitFor(() => expect(screen.getByRole('button', { name: '保存并检查' })).toBeEnabled());
    await userEvent.click(screen.getByRole('button', { name: '保存并检查' }));
    expect(await screen.findByText('已阻断')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '开始安装' })).toBeDisabled();
    expect(api.installRelease).not.toHaveBeenCalled();
  });

  it('matches a data source by resource code and saves the opaque dependency key', async () => {
    const logicalKey = `configuration:${'a'.repeat(64)}`;
    const requirements = [{ logicalKey, kind: 'EXCHANGE_DATA_SOURCE', sourceResourceCode: 'finance-db' }];
    dataSources.listExchangeDataSources.mockResolvedValue({ items: [
      { id: '301', dataSourceCode: 'finance-db', metadataScope: 'APP', enabled: true, currentPublishedVersionId: '901' },
      { id: '302', dataSourceCode: 'finance-db-copy', metadataScope: 'APP', enabled: true, currentPublishedVersionId: '902' }
    ], total: 2, hasNext: false });
    dataSources.captureDataSourceConfigRevision.mockResolvedValue({ revisionId: '9007199254740993' });
    api.saveEnvironmentBinding.mockResolvedValue({
      installationId: '701', newVariant: false, bindingId: '801', revision: '1',
      logicalKey, value: { kind: 'EXCHANGE_DATA_SOURCE', versionId: '901', configRevisionId: '9007199254740993' }, targetConfigRevision: '9007199254740993', targetEvidenceDigest: 'a'.repeat(64), bindingDigest: 'd'.repeat(64)
    });
    api.preflightInstallation.mockResolvedValue(preflight('READY_TO_INSTALL', '4'));
    renderWithAuth(<EnvironmentBindingEditor installationId="701" requirements={requirements} />,
      setupPermissions());

    const prepare = await screen.findByRole('button', { name: '保存并检查' });
    await waitFor(() => expect(prepare).toBeEnabled());
    expect(dataSources.listExchangeDataSources).toHaveBeenCalledWith({
      pageNo: 1, pageSize: 50, keyword: 'finance-db', enabled: true
    });
    expect(dataSources.captureDataSourceConfigRevision).not.toHaveBeenCalled();
    expect(api.preflightInstallation).not.toHaveBeenCalled();
    expect(screen.queryByLabelText('逻辑依赖键')).not.toBeInTheDocument();
    await userEvent.click(prepare);

    await waitFor(() => expect(api.saveEnvironmentBinding).toHaveBeenCalledWith('701', {
      logicalKey, value: { kind: 'EXCHANGE_DATA_SOURCE', versionId: '901', configRevisionId: '9007199254740993' }, expectedRevision: '0'
    }));
    expect(dataSources.captureDataSourceConfigRevision).toHaveBeenCalledWith('901');
    await waitFor(() => expect(screen.getByRole('button', { name: '开始安装' })).toBeEnabled());
    expect(api.installRelease).not.toHaveBeenCalled();

  });

  it('links to target configuration when no exact published platform source exists', async () => {
    dataSources.listExchangeDataSources.mockResolvedValue({ items: [
      { id: '301', dataSourceCode: 'finance-db', metadataScope: 'TENANT', enabled: true, currentPublishedVersionId: '901' },
      { id: '302', dataSourceCode: 'finance-db-copy', metadataScope: 'APP', enabled: true, currentPublishedVersionId: '902' }
    ], total: 2, hasNext: false });
    renderWithAuth(<EnvironmentBindingEditor installationId="701" requirements={requirements()} />,
      setupPermissions());

    expect(await screen.findByText('未找到已发布且启用的同编码平台数据源')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: '去配置数据源' })).toHaveAttribute('href', '/platform/bi/data-exchange?tab=data-sources');
    expect(screen.getByRole('button', { name: '保存并检查' })).toBeDisabled();
    expect(api.saveEnvironmentBinding).not.toHaveBeenCalled();
  });

  it('rechecks an existing binding without capturing or changing its revision', async () => {
    api.listEnvironmentBindings.mockResolvedValue([{
      installationId: '701', newVariant: false, bindingId: '801', revision: '3',
      logicalKey: 'finance-db', value: { kind: 'EXCHANGE_DATA_SOURCE', versionId: '901', configRevisionId: '7' }, targetConfigRevision: '7', targetEvidenceDigest: 'a'.repeat(64), bindingDigest: 'd'.repeat(64)
    }]);
    api.preflightInstallation.mockResolvedValue(preflight('READY_TO_INSTALL', '5'));
    renderWithAuth(<EnvironmentBindingEditor installationId="701" requirements={requirements()} />,
      permissions('metadata-release:binding:read', 'metadata-release:installation:install'));
    const prepare = await screen.findByRole('button', { name: '保存并检查' });
    await waitFor(() => expect(prepare).toBeEnabled());
    await userEvent.click(prepare);

    await waitFor(() => expect(api.preflightInstallation).toHaveBeenCalledWith('701'));
    expect(api.saveEnvironmentBinding).not.toHaveBeenCalled();
    expect(dataSources.captureDataSourceConfigRevision).not.toHaveBeenCalled();
  });

  it('stops preparation when configuration capture fails', async () => {
    dataSources.listExchangeDataSources.mockResolvedValue({ items: [
      { id: '301', dataSourceCode: 'finance-db', metadataScope: 'APP', enabled: true, currentPublishedVersionId: '901' }
    ], total: 1, hasNext: false });
    dataSources.captureDataSourceConfigRevision.mockRejectedValue(new Error('目标连接配置不可用'));
    renderWithAuth(<EnvironmentBindingEditor installationId="701" requirements={requirements()} />,
      setupPermissions());
    const prepare = await screen.findByRole('button', { name: '保存并检查' });
    await waitFor(() => expect(prepare).toBeEnabled());
    await userEvent.click(prepare);

    expect(await screen.findByText('目标连接配置不可用')).toBeInTheDocument();
    expect(api.saveEnvironmentBinding).not.toHaveBeenCalled();
    expect(api.preflightInstallation).not.toHaveBeenCalled();
    expect(screen.getByRole('button', { name: '开始安装' })).toBeDisabled();
  });

  it('selects a target-local published platform source and fixes its configuration revision', async () => {
    dataSources.listExchangeDataSources.mockResolvedValue({ items: [
      { id: '301', dataSourceCode: 'finance-db', metadataScope: 'APP', enabled: true, currentPublishedVersionId: '901' },
      { id: '302', dataSourceCode: 'tenant-db', metadataScope: 'TENANT', enabled: true, currentPublishedVersionId: '902' }
    ], total: 2, hasNext: false });
    dataSources.captureDataSourceConfigRevision.mockResolvedValue({ revisionId: '9007199254740993' });
    const onFixed = vi.fn();
    renderWithAuth(<TargetDataSourcePicker onFixed={onFixed} />,
      permissions('data-exchange:data-source:read', 'data-exchange:data-source:update'));

    await userEvent.click(await screen.findByRole('button', { name: '选择 finance-db' }));
    await userEvent.click(screen.getByRole('button', { name: '固定当前配置' }));

    await waitFor(() => expect(onFixed).toHaveBeenCalledWith('901', '9007199254740993'));
    expect(dataSources.captureDataSourceConfigRevision).toHaveBeenCalledWith('901');
    expect(screen.queryByText('tenant-db')).not.toBeInTheDocument();
  });
  it('ignores a configuration capture after the selected target source changes', async () => {
    dataSources.listExchangeDataSources.mockResolvedValue({ items: [
      { id: '301', dataSourceCode: 'finance-db', metadataScope: 'APP', enabled: true, currentPublishedVersionId: '901' },
      { id: '302', dataSourceCode: 'warehouse-db', metadataScope: 'APP', enabled: true, currentPublishedVersionId: '902' }
    ], total: 2, hasNext: false });
    let resolveFirst!: (value: { revisionId: string }) => void;
    dataSources.captureDataSourceConfigRevision
      .mockReturnValueOnce(new Promise((resolve) => { resolveFirst = resolve; }))
      .mockResolvedValueOnce({ revisionId: '9902' });
    const onFixed = vi.fn();
    renderWithAuth(<TargetDataSourcePicker onFixed={onFixed} />,
      permissions('data-exchange:data-source:read', 'data-exchange:data-source:update'));

    await userEvent.click(await screen.findByRole('button', { name: '选择 finance-db' }));
    await userEvent.click(screen.getByRole('button', { name: '固定当前配置' }));
    await userEvent.click(screen.getByRole('button', { name: '选择 warehouse-db' }));
    resolveFirst({ revisionId: '9901' });
    await waitFor(() => expect(dataSources.captureDataSourceConfigRevision).toHaveBeenCalledTimes(1));
    expect(onFixed).not.toHaveBeenCalled();

    await userEvent.click(screen.getByRole('button', { name: '固定当前配置' }));
    await waitFor(() => expect(onFixed).toHaveBeenCalledWith('902', '9902'));
  });
  it('restores an existing typed target and submits its persisted CAS revision', async () => {
    const prior = { kind: 'EXCHANGE_DATA_SOURCE' as const, versionId: '901', configRevisionId: '7' };
    const next = { ...prior, configRevisionId: '8' };
    api.listEnvironmentBindings.mockResolvedValue([{ installationId: '701', newVariant: false, bindingId: '801', revision: '3', logicalKey: 'finance-db', value: prior, targetConfigRevision: '7', targetEvidenceDigest: 'a'.repeat(64), bindingDigest: 'd'.repeat(64) }]);
    api.listEnvironmentBindingCandidates.mockResolvedValue({ items: [{ value: next, label: '当前数据源配置', targetConfigRevision: '8' }], nextOffset: null });
    api.saveEnvironmentBinding.mockResolvedValue({ installationId: '701', newVariant: false, bindingId: '801', revision: '4', logicalKey: 'finance-db', value: next, targetConfigRevision: '8', targetEvidenceDigest: 'a'.repeat(64), bindingDigest: 'e'.repeat(64) });
    renderWithAuth(<EnvironmentBindingEditor installationId="701" />, permissions('metadata-release:binding:read', 'metadata-release:binding:write'));
    await screen.findByText(/当前绑定 · finance-db/);
    await userEvent.click(screen.getByRole('button', { name: '修改环境绑定' }));
    const candidate = await screen.findByRole('radio', { name: '当前数据源配置' });
    expect(candidate).not.toBeChecked();
    const save = screen.getByRole('button', { name: '保存绑定修订' });
    expect(save).toBeDisabled();
    expect(screen.getByText(/当前候选中没有已选资源/)).toBeVisible();
    await userEvent.click(save);
    expect(api.saveEnvironmentBinding).not.toHaveBeenCalled();
    await userEvent.click(candidate);
    expect(candidate).toBeChecked();
    expect(save).toBeEnabled();
    await userEvent.click(screen.getByRole('button', { name: '保存绑定修订' }));
    await waitFor(() => expect(api.saveEnvironmentBinding).toHaveBeenCalledWith('701', { logicalKey: 'finance-db', value: next, expectedRevision: '3' }));
  });
  it('opens the outstanding requirement first and restores each saved target when switching slots', async () => {
    const digest = 'f'.repeat(64);
    const executor = 'agent.capability.executor.' + digest;
    const permission = 'agent.capability.permission.0.' + digest;
    const permit = { kind: 'PERMISSION', owner: executorTarget.owner, code: 'document:template:read' };
    api.listEnvironmentBindings.mockResolvedValue([{ ...executorBinding('701'), logicalKey: executor }]);
    api.listEnvironmentBindingCandidates.mockImplementation(async (_: string, key: string) => ({
      items: [{ value: key === executor ? executorTarget : permit, label: key === executor ? '资料检索' : '读取文档', targetConfigRevision: '2' }],
      nextOffset: null
    }));
    renderWithAuth(<EnvironmentBindingEditor installationId="701" requirements={[
      { logicalKey: executor, kind: 'CODE_EXECUTOR' }, { logicalKey: permission, kind: 'PERMISSION' }
    ]} />, bindingPermissions());
    expect(await screen.findByText('当前绑定 · 本地执行器')).toBeVisible();
    await userEvent.click(screen.getByRole('button', { name: '修改环境绑定' }));
    const select = screen.getByRole('combobox');
    expect(await screen.findByRole('radio', { name: '读取文档' })).not.toBeChecked();
    await userEvent.click(screen.getByRole('radio', { name: '读取文档' }));
    fireEvent.mouseDown(select);
    expect(await screen.findByTitle(executor)).toHaveTextContent('本地执行器');
    fireEvent.click(await screen.findByTitle(executor));
    expect(await screen.findByRole('radio', { name: '资料检索' })).toBeChecked();
    fireEvent.mouseDown(select);
    fireEvent.click(await screen.findByTitle(permission));
    expect(await screen.findByRole('radio', { name: '读取文档' })).not.toBeChecked();
    await userEvent.click(screen.getByRole('radio', { name: '读取文档' }));
    await userEvent.click(screen.getByRole('button', { name: '取消' }));
    await userEvent.click(screen.getByRole('button', { name: '修改环境绑定' }));
    expect(await screen.findByRole('radio', { name: '读取文档' })).not.toBeChecked();
    expect(api.saveEnvironmentBinding).not.toHaveBeenCalled();
  });
  it('uses a qualified executor candidate without numeric ID inputs', async () => {
    api.saveEnvironmentBinding.mockResolvedValue(executorBinding('701'));
    renderWithAuth(<EnvironmentBindingEditor installationId="701" requirements={executorRequirements} />, bindingPermissions());
    await chooseExecutor();
    await userEvent.click(screen.getByRole('button', { name: '保存绑定修订' }));
    await waitFor(() => expect(api.saveEnvironmentBinding).toHaveBeenCalledWith('701', { logicalKey: 'executor', value: executorTarget, expectedRevision: '0' }));
    expect(screen.queryByLabelText('目标资源版本 ID')).not.toBeInTheDocument();
  });
  it('closes editing and discards the selected target when write access is withdrawn', async () => {
    const auth = bindingPermissions();
    const editor = <EnvironmentBindingEditor installationId="701" requirements={executorRequirements} />;
    const view = renderWithAuth(editor, auth);
    await chooseExecutor();
    expect(screen.getByRole('button', { name: '保存绑定修订' })).toBeEnabled();
    view.rerender(<PlatformConsoleAuthProvider auth={permissions('metadata-release:binding:read')}>
      {editor}
    </PlatformConsoleAuthProvider>);
    expect(screen.queryByRole('button', { name: '保存绑定修订' })).not.toBeInTheDocument();
    expect(screen.queryByRole('radio')).not.toBeInTheDocument();
    view.rerender(<PlatformConsoleAuthProvider auth={auth}>{editor}</PlatformConsoleAuthProvider>);
    expect(screen.queryByRole('button', { name: '保存绑定修订' })).not.toBeInTheDocument();
    expect(api.saveEnvironmentBinding).not.toHaveBeenCalled();
  });

  it.each([
    ['AGENT_RELEASE_TARGET_INVALID', 'Agent 版本未通过目标检查'],
    ['AI_PROMPT_TARGET_INVALID', '提示词版本未通过目标检查'],
    ['RELEASE_TARGET_MODEL_UNAVAILABLE', '目标模型不可用'],
    ['RELEASE_TARGET_MODEL_CHANGED', '目标模型配置已变化'],
    ['RELEASE_TARGET_SIGNING_CHANGED', '签署资源已修改'],
    ['RELEASE_TARGET_SIGNING_UNAVAILABLE', '签署资源已停用、授权已失效或不再满足要求']
  ])('explains blocked resource validation for %s without losing the original issue', async (code, message) => {
    const signing = code.startsWith('RELEASE_TARGET_SIGNING_');
    const logicalKey = signing ? 'signing.seal.0' : 'model';
    const result = preflight('BLOCKED', '5');
    result.validationReport.issues = [{ code, resourceKey: logicalKey, fieldPath: '$.payload' }];
    api.preflightInstallation.mockResolvedValue(result);
    renderWithAuth(<EnvironmentBindingEditor installationId="701" requirements={[{ logicalKey, kind: signing ? 'SIGNING_SEAL' : 'MODEL_PROFILE' }]} />, setupPermissions());
    await userEvent.click(await screen.findByRole('button', { name: '重新预检' }));
    expect(await screen.findByText(new RegExp(message))).toBeVisible();
    expect(screen.getByRole('button', { name: '开始安装' })).toBeDisabled();
    await userEvent.click(screen.getByText('查看检查详情'));
    expect(screen.getByText(new RegExp(code))).toBeVisible();
    expect(api.installRelease).not.toHaveBeenCalled();
  });

  it('discards a successful preflight after losing permission to install', async () => {
    const auth = permissions('metadata-release:installation:read', 'metadata-release:installation:install');
    api.preflightInstallation.mockResolvedValue(preflight('READY_TO_INSTALL', '4'));
    const editor = <EnvironmentBindingEditor installationId="701" requirements={[]} />;
    const view = renderWithAuth(editor, auth);
    await userEvent.click(screen.getByRole('button', { name: '保存并检查' }));
    await waitFor(() => expect(screen.getByRole('button', { name: '开始安装' })).toBeEnabled());
    view.rerender(<PlatformConsoleAuthProvider auth={permissions('metadata-release:installation:read')}>
      {editor}
    </PlatformConsoleAuthProvider>);
    expect(screen.queryByRole('button', { name: '开始安装' })).not.toBeInTheDocument();
    view.rerender(<PlatformConsoleAuthProvider auth={auth}>{editor}</PlatformConsoleAuthProvider>);
    expect(screen.getByRole('button', { name: '开始安装' })).toBeDisabled();
    expect(api.installRelease).not.toHaveBeenCalled();
  });

  it('replaces the selected typed target when the operator chooses another resource', async () => {
    const alternative = { ...executorTarget, code: 'alternative-executor' };
    api.listEnvironmentBindingCandidates.mockResolvedValue({ items: [{ value: executorTarget, label: '当前执行器', targetConfigRevision: 'b'.repeat(64) }, { value: alternative, label: '备选执行器', targetConfigRevision: 'c'.repeat(64) }], nextOffset: null });
    api.saveEnvironmentBinding.mockResolvedValue({ ...executorBinding('701'), value: alternative });
    renderWithAuth(<EnvironmentBindingEditor installationId="701" requirements={executorRequirements} />, bindingPermissions());
    await chooseExecutor();
    await userEvent.click(screen.getByRole('radio', { name: '备选执行器' }));
    expect(screen.getByRole('radio', { name: '当前执行器' })).not.toBeChecked();
    await userEvent.click(screen.getByRole('button', { name: '保存绑定修订' }));
    await waitFor(() => expect(api.saveEnvironmentBinding).toHaveBeenCalledWith('701', { logicalKey: 'executor', value: alternative, expectedRevision: '0' }));
  });
  it('pauses installation and preflight during binding edits and resumes the checked plan on cancel', async () => {
    api.preflightInstallation.mockResolvedValue(preflight('READY_TO_INSTALL', '4'));
    api.listEnvironmentBindings.mockResolvedValue([executorBinding('701')]);
    renderWithAuth(<EnvironmentBindingEditor installationId="701" requirements={executorRequirements} />, setupPermissions());
    const check = screen.getByRole('button', { name: '重新预检' });
    const install = screen.getByRole('button', { name: '开始安装' });
    const edit = screen.getByRole('button', { name: '修改环境绑定' });
    await userEvent.click(check);
    expect(await screen.findByText('检查通过，可以安装')).toBeVisible();
    await userEvent.click(edit);
    expect(await screen.findByRole('radio', { name: '当前执行器' })).toBeChecked();
    expect(check).toBeDisabled();
    expect(install).toBeDisabled();
    expect(screen.queryByText('检查通过，可以安装')).not.toBeInTheDocument();
    expect(screen.getByText('请先保存或取消本次绑定修改。')).toBeVisible();
    await userEvent.click(check);
    expect(api.preflightInstallation).toHaveBeenCalledTimes(1);
    await userEvent.click(screen.getByRole('button', { name: '取消' }));
    expect(screen.getByRole('button', { name: '修改环境绑定' })).toHaveFocus();
    expect(install).toBeEnabled();
    expect(check).toBeEnabled();
    expect(screen.getByText('检查通过，可以安装')).toBeVisible();
    expect(api.saveEnvironmentBinding).not.toHaveBeenCalled();
  });

  it('preserves a slow binding read across preflight before editing the saved revision', async () => {
    const read = deferred<ReturnType<typeof executorBinding>[]>();
    api.listEnvironmentBindings.mockReturnValue(read.promise);
    api.preflightInstallation.mockResolvedValue(preflight('READY_TO_INSTALL', '4'));
    api.saveEnvironmentBinding.mockResolvedValue(executorBinding('701'));
    renderWithAuth(<EnvironmentBindingEditor installationId="701" requirements={executorRequirements} />, setupPermissions());
    const edit = screen.getByRole('button', { name: '修改环境绑定' });
    expect(edit).toBeDisabled();
    await userEvent.click(screen.getByRole('button', { name: '重新预检' }));
    expect(await screen.findByText('检查通过，可以安装')).toBeVisible();
    read.resolve([executorBinding('701')]);
    await waitFor(() => expect(edit).toBeEnabled());
    await userEvent.click(edit);
    expect(await screen.findByRole('radio', { name: '当前执行器' })).toBeChecked();
    await userEvent.click(screen.getByRole('button', { name: '保存绑定修订' }));
    await waitFor(() => expect(api.saveEnvironmentBinding).toHaveBeenCalledWith('701', {
      logicalKey: 'executor', value: executorTarget, expectedRevision: '1'
    }));
  });

  it('does not offer an empty binding editor or an unusable install action on reopening a checked package', async () => {
    renderWithAuth(<EnvironmentBindingEditor installationId="701" requirements={[]}
      installation={{ installationId: '701', bundleId: '703', state: 'READY_TO_INSTALL', planRevision: '4',
        planDigest: 'a'.repeat(64), bindingSetDigest: 'b'.repeat(64), contentDigest: 'c'.repeat(64), versionNo: '5' }} />,
    setupPermissions());
    await waitFor(() => expect(screen.getByRole('button', { name: '保存并检查' })).toBeEnabled());
    expect(screen.queryByText('高级设置')).not.toBeInTheDocument();
    expect(screen.queryByText('检查通过，可以安装')).not.toBeInTheDocument();
    expect(screen.getByText('请重新检查依赖后再安装。')).toBeVisible();
    expect(screen.getByRole('button', { name: '开始安装' })).toBeDisabled();
  });

  it('requires a fresh preflight after editing a typed target binding', async () => {
    api.preflightInstallation.mockResolvedValue(preflight('READY_TO_INSTALL', '4'));
    api.saveEnvironmentBinding.mockResolvedValue(executorBinding('701'));
    renderWithAuth(<EnvironmentBindingEditor installationId="701" requirements={executorRequirements} />, permissions('metadata-release:installation:install', 'metadata-release:binding:read', 'metadata-release:binding:write'));
    await userEvent.click(screen.getByRole('button', { name: '重新预检' }));
    await screen.findAllByText('可安装');
    await chooseExecutor();
    await userEvent.click(screen.getByRole('button', { name: '保存绑定修订' }));
    await screen.findByText('环境绑定已变更，请重新预检');
    expect(screen.getByRole('button', { name: '开始安装' })).toBeDisabled();
    expect(api.installRelease).not.toHaveBeenCalled();
  });
  it('opens the new installation variant after a typed binding changes', async () => {
    const onInstallationVariant = vi.fn();
    api.saveEnvironmentBinding.mockResolvedValue({ ...executorBinding('702'), newVariant: true });
    renderWithAuth(<EnvironmentBindingEditor installationId="701" requirements={executorRequirements} onInstallationVariant={onInstallationVariant} />, bindingPermissions());
    await chooseExecutor();
    await userEvent.click(screen.getByRole('button', { name: '保存绑定修订' }));
    await waitFor(() => expect(onInstallationVariant).toHaveBeenCalledWith('702'));
  });

  it('does not attach a newly created variant binding to the old installation without a navigation callback', async () => {
    api.saveEnvironmentBinding.mockResolvedValue({ ...executorBinding('702'), newVariant: true });
    renderWithAuth(<EnvironmentBindingEditor installationId="701" requirements={executorRequirements} />, bindingPermissions());
    await chooseExecutor();
    await userEvent.click(screen.getByRole('button', { name: '保存绑定修订' }));
    expect(await screen.findByText('已创建新的安装记录 702，请返回发布列表继续配置。')).toBeInTheDocument();
    expect(screen.queryByText('当前绑定 · executor')).not.toBeInTheDocument();
  });

  it('does not load binding candidates when target-read permission is missing', async () => {
    renderWithAuth(<EnvironmentBindingEditor installationId="701" requirements={executorRequirements} />, permissions('metadata-release:binding:write'));
    expect(screen.getByRole('button', { name: '修改环境绑定' })).toBeDisabled();
    expect(screen.getByText('缺少环境绑定读取权限，无法选择目标资源。')).toBeInTheDocument();
    expect(api.listEnvironmentBindingCandidates).not.toHaveBeenCalled();
  });

  it('ignores a late preflight response after switching installations', async () => {
    const first = deferred<ReturnType<typeof preflight>>();
    api.preflightInstallation.mockImplementation((id: string) => id === '701' ? first.promise : Promise.resolve(preflight('BINDING_REQUIRED', '8')));
    const auth = permissions('metadata-release:installation:install');
    const view = renderWithAuth(<EnvironmentBindingEditor installationId="701" />, auth);
    await userEvent.click(screen.getByRole('button', { name: '重新预检' }));
    view.rerender(<PlatformConsoleAuthProvider auth={auth}><EnvironmentBindingEditor installationId="702" /></PlatformConsoleAuthProvider>);
    await userEvent.click(screen.getByRole('button', { name: '重新预检' }));
    expect(await screen.findByText('需要配置环境依赖')).toBeInTheDocument();

    first.resolve(preflight('READY_TO_INSTALL', '4'));
    await waitFor(() => expect(screen.queryByText('可安装')).not.toBeInTheDocument());
    expect(screen.getByText('需要配置环境依赖')).toBeInTheDocument();
  });

  it('ignores an installation submission response after switching installations', async () => {
    const submitted = deferred<void>();
    api.installRelease.mockReturnValue(submitted.promise);
    api.preflightInstallation.mockResolvedValue(preflight('READY_TO_INSTALL', '4'));
    const onInstallSubmitted = vi.fn();
    const auth = permissions('metadata-release:installation:install');
    const view = renderWithAuth(<EnvironmentBindingEditor installationId="701" requirements={[]} onInstallSubmitted={onInstallSubmitted} />, auth);
    await waitFor(() => expect(screen.getByRole('button', { name: '保存并检查' })).toBeEnabled());
    await userEvent.click(screen.getByRole('button', { name: '保存并检查' }));
    await waitFor(() => expect(screen.getByRole('button', { name: '开始安装' })).toBeEnabled());
    await userEvent.click(screen.getByRole('button', { name: '开始安装' }));
    view.rerender(<PlatformConsoleAuthProvider auth={auth}><EnvironmentBindingEditor installationId="702" requirements={[]} onInstallSubmitted={onInstallSubmitted} /></PlatformConsoleAuthProvider>);
    submitted.resolve();
    await waitFor(() => expect(api.installRelease).toHaveBeenCalledWith('701', '4'));
    expect(onInstallSubmitted).not.toHaveBeenCalled();
    expect(screen.queryByText('安装中')).not.toBeInTheDocument();
  });

});

function requirements() {
  return [{ logicalKey: 'finance-db', kind: 'EXCHANGE_DATA_SOURCE', sourceResourceCode: 'finance-db' }];
}

function setupPermissions() {
  return permissions('metadata-release:binding:read', 'metadata-release:binding:write',
    'metadata-release:installation:install', 'data-exchange:data-source:read', 'data-exchange:data-source:update');
}

function preflight(state: 'READY_TO_INSTALL' | 'BINDING_REQUIRED' | 'BLOCKED', planRevision: string) {
  return {
    state, planRevision, planDigest: 'p'.repeat(64),
    validationReport: { issues: state === 'BINDING_REQUIRED' ? [{ code: 'BINDING_REQUIRED', resourceKey: 'finance-db', fieldPath: 'environmentRequirements' }] : [], evidenceDigest: 'e'.repeat(64) }
  };
}

function permissions(...values: string[]): PlatformConsoleAuthState {
  return {
    me: releaseTestUser(values), sessionVersion: 'session', availableTenants: [], permissionsSet: new Set(values), rolesSet: new Set(),
    logout: vi.fn(), isInitializing: false, isSwitchingTenant: false, isAuthenticated: true,
    loadAvailableTenants: async () => [], switchTenant: async () => undefined, refreshMe: async () => null
  };
}

function renderWithAuth(node: React.ReactNode, auth: PlatformConsoleAuthState) {
  return render(<PlatformConsoleAuthProvider auth={auth}>{node}</PlatformConsoleAuthProvider>);
}

function deferred<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((done) => { resolve = done; });
  return { promise, resolve };
}
