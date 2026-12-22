import { MemoryRouter } from 'react-router-dom';
import { renderWithDesign as render } from '../../test-support/renderWithDesign';
vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => ({ me: { app: { appId: '2' }, tenant: { tenantId: '9', tenantType: 'ADMIN' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const }, sessionVersion: 'test-session', rolesSet: new Set(['SUPER_ADMIN']), permissionsSet: new Set<string>(), isAuthenticated: true }) }));
import * as installedApi from '../../shared/api/installedResourceApi';
import { act, cleanup, screen} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import type { ReactNode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { ApiError } from '../../shared/api/httpClient';
import * as biApi from '../../shared/api/biApi';
import { BiDatasetsPage } from './BiDatasetsPage';

const permission = vi.hoisted(() => ({ allowed: true }));

vi.mock('../../features/permissions/PermissionGate', () => ({
  PermissionGate: ({ children }: { children: ReactNode | ((allowed: boolean) => ReactNode) }) => (
    <>{typeof children === 'function' ? children(permission.allowed) : permission.allowed ? children : null}</>
  )
}));

describe('BiDatasetsPage', () => {
  beforeEach(() => { vi.spyOn(installedApi, 'listInstalledResources').mockResolvedValue([]); });

  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
    permission.allowed = true;
  });

  it('labels an installed dependency without asking to publish and enable it locally', async () => {
    vi.spyOn(biApi, 'listDatasets').mockResolvedValue({
      items: [{ datasetId: '101', code: 'sales', name: '安装数据集', enabled: false, versionNo: '0' }],
      total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false
    });
    vi.mocked(installedApi.listInstalledResources).mockResolvedValue([{
      resourceId: '101', installationId: '901', installationState: 'READY', managed: false
    }]);
    render(<MemoryRouter><BiDatasetsPage /></MemoryRouter>);
    expect(await screen.findByText('已安装·随报表使用')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '启用' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '编辑本地草稿' })).toBeInTheDocument();
    expect(installedApi.listInstalledResources).toHaveBeenCalledWith('BI_DATASET_VERSION', ['101']);
  });

  it('does not replace the current page installation state with an older refresh', async () => {
    const user = userEvent.setup();
    const page = (datasetId: string) => ({
      items: [{ datasetId, code: datasetId, name: `数据集 ${datasetId}`, enabled: false, versionNo: '0' }],
      total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false
    });
    let resolveOld: (value: ReturnType<typeof page>) => void = () => undefined;
    const oldPage = new Promise<ReturnType<typeof page>>((resolve) => { resolveOld = resolve; });
    vi.spyOn(biApi, 'listDatasets').mockResolvedValueOnce(page('101')).mockReturnValueOnce(oldPage)
      .mockResolvedValueOnce(page('103'));
    vi.mocked(installedApi.listInstalledResources).mockImplementation(async (_, ids) => ids.map((resourceId) => ({
      resourceId, installationId: '901', installationState: 'READY', managed: false
    })));
    render(<MemoryRouter><BiDatasetsPage /></MemoryRouter>);
    await screen.findByText('数据集 101');
    await user.click(screen.getByRole('button', { name: '刷新' }));
    await user.click(screen.getByRole('button', { name: '刷新' }));
    await screen.findByText('数据集 103');
    await act(async () => { resolveOld(page('102')); });
    expect(screen.getByText('数据集 103')).toBeInTheDocument();
    expect(screen.getByText('已安装·随报表使用')).toBeInTheDocument();
  });

  it('explains dependency drift when enabling a dataset fails', async () => {
    const user = userEvent.setup();
    vi.spyOn(biApi, 'listDatasets').mockResolvedValue({
      items: [{
        datasetId: '101',
        code: 'sales_dataset',
        name: '销售数据集',
        enabled: false,
        currentPublishedVersionId: '201',
        versionNo: '3'
      }],
      total: 1,
      pageNo: 1,
      pageSize: 20,
      totalPages: 1,
      hasNext: false
    });
    vi.spyOn(biApi, 'enableDataset').mockRejectedValue(new ApiError(
      'validation',
      'Governed Query dependency changed',
      409,
      'BI_DEPENDENCY_CHANGED'
    ));

    render(<MemoryRouter><BiDatasetsPage /></MemoryRouter>);

    await screen.findByText('销售数据集');
    await user.click(screen.getByRole('button', { name: '启用' }));
    await user.click(await screen.findByRole('button', { name: '确定启用' }));

    expect(await screen.findByText(/数据集依赖的查询或数据源已变化/)).toBeInTheDocument();
    expect(screen.queryByText('BI_DEPENDENCY_CHANGED')).not.toBeInTheDocument();
    expect(screen.queryByText('Governed Query dependency changed')).not.toBeInTheDocument();
  });

  it('disables enabling when a dataset has no published version', async () => {
    const user = userEvent.setup();
    vi.spyOn(biApi, 'listDatasets').mockResolvedValue({
      items: [{
        datasetId: '101',
        code: 'sales_dataset',
        name: '销售数据集',
        enabled: false,
        versionNo: '0'
      }],
      total: 1,
      pageNo: 1,
      pageSize: 20,
      totalPages: 1,
      hasNext: false
    });
    vi.spyOn(biApi, 'enableDataset').mockResolvedValue(undefined);

    render(<MemoryRouter><BiDatasetsPage /></MemoryRouter>);

    await screen.findByText('销售数据集');
    const enableButton = screen.getByRole('button', { name: '启用' });

    expect(enableButton).toBeDisabled();

    await user.hover(enableButton.parentElement ?? enableButton);

    expect(await screen.findByText('没有已发布版本，先发布数据集版本后再启用。')).toBeInTheDocument();
    expect(biApi.enableDataset).not.toHaveBeenCalled();
  });

  it('shows the current published version without exposing the resource version as a business version', async () => {
    vi.spyOn(biApi, 'listDatasets').mockResolvedValue({
      items: [{
        datasetId: '101',
        code: 'sales_dataset',
        name: '销售数据集',
        enabled: true,
        currentPublishedVersionId: '201',
        versionNo: '9'
      }],
      total: 1,
      pageNo: 1,
      pageSize: 20,
      totalPages: 1,
      hasNext: false
    });

    render(<MemoryRouter><BiDatasetsPage /></MemoryRouter>);

    await screen.findByText('销售数据集');

    expect(screen.getByRole('columnheader', { name: '当前发布版本' })).toBeInTheDocument();
    expect(screen.getByText('已发布')).toBeInTheDocument();
    expect(screen.getByText('版本 ID 201')).toBeInTheDocument();
    expect(screen.queryByText('9')).not.toBeInTheDocument();
  });

  it('labels version filtering as version records and filters by version existence', async () => {
    const user = userEvent.setup();
    const listDatasets = vi.spyOn(biApi, 'listDatasets').mockResolvedValue({
      items: [],
      total: 0,
      pageNo: 1,
      pageSize: 20,
      totalPages: 0,
      hasNext: false
    });

    render(<MemoryRouter><BiDatasetsPage /></MemoryRouter>);

    await screen.findByText('暂无数据集定义');

    const versionRecordFilter = screen.getByRole('combobox', { name: '版本记录' });

    await user.click(versionRecordFilter);
    await user.click(await screen.findByText('有已发布版本', { selector: '.ant-select-item-option-content' }));
    await user.click(screen.getByRole('button', { name: /查\s*询/ }));

    expect(listDatasets).toHaveBeenLastCalledWith(expect.objectContaining({
      versionStatus: 'PUBLISHED'
    }));
  });

  it('shows one create action without a next-step guide for an empty dataset list', async () => {
    vi.spyOn(biApi, 'listDatasets').mockResolvedValue({
      items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false
    });

    render(<MemoryRouter><BiDatasetsPage /></MemoryRouter>);

    await screen.findByText('暂无数据集定义');
    expect(screen.queryByRole('link', { name: '先配置数据接入' })).not.toBeInTheDocument();
    expect(screen.queryByText(/下一步/)).not.toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: '新增数据集' })).toHaveLength(1);
  });

  it('keeps the primary create action disabled without dataset write permission', async () => {
    permission.allowed = false;
    vi.spyOn(biApi, 'listDatasets').mockResolvedValue({
      items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false
    });

    render(<MemoryRouter><BiDatasetsPage /></MemoryRouter>);

    await screen.findByText('暂无数据集定义');
    expect(screen.getByRole('button', { name: '新增数据集' })).toBeDisabled();
  });
});
