import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { DataRetentionPage } from './DataRetentionPage';
import * as api from '../../shared/api/dataRetentionApi';
import type { RetentionHold, RetentionTarget } from '../../shared/api/dataRetentionApi';
import type { PageResult } from '../../shared/api/pageTypes';
import { ApiError } from '../../shared/api/httpClient';

const auth = vi.hoisted(() => ({ tenantId: '1', sessionVersion: 'session-1', permissions: new Set<string>() }));
vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => ({ me: { tenant: { tenantId: auth.tenantId, tenantName: 'Current tenant' }, app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const }, sessionVersion: auth.sessionVersion, isAuthenticated: true, permissionsSet: auth.permissions, rolesSet: new Set() }) }));
vi.mock('../../shared/api/dataRetentionApi', () => ({ listRetentionTargets: vi.fn(), listRetentionTargetCatalog: vi.fn(), listRetentionHolds: vi.fn(), startRetentionRun: vi.fn(), createRetentionHold: vi.fn(), releaseRetentionHold: vi.fn() }));
const target: RetentionTarget = { targetCode: 'registered-target', resourceScope: 'APP', holdsSupported:true, stages: [{ targetCode: 'delete-terminal', order: 10, action: 'DELETE', defaultAge: 'P90D', minimumAge: 'P30D', recordDeadline: false }] };
const hold: RetentionHold = { id: '9007199254740993', appId: '2', tenantId: '1', targetCode: target.targetCode, reason: 'Legal review', status: 'ACTIVE', createdBy: '10', createdAt: '2026-10-02T00:00:00Z', versionNo: '0' };
function page<T>(items: T[], total = 1): PageResult<T> { return { items, total, pageNo: 1, pageSize: 20, totalPages: Math.ceil(total / 20), hasNext: total > 20 }; }
function targetRow() { return within(screen.getByRole('region', { name: '保留目标' })).getByRole('row', { name: /registered-target/ }); }
describe('data retention interactions', () => {
  beforeEach(() => {
    vi.resetAllMocks(); auth.tenantId = '1'; auth.sessionVersion = 'session-1';
    auth.permissions = new Set(['maintenance:data-retention:read', 'maintenance:data-retention:execute', 'maintenance:data-retention:hold', 'async-task:job:read']);
    vi.mocked(api.listRetentionTargets).mockResolvedValue(page([target]));
    vi.mocked(api.listRetentionTargetCatalog).mockResolvedValue([target]);
    vi.mocked(api.listRetentionHolds).mockResolvedValue(page([hold]));
    vi.mocked(api.startRetentionRun).mockResolvedValue({ jobId: '9007199254740995' });
    vi.mocked(api.createRetentionHold).mockResolvedValue(hold);
    vi.mocked(api.releaseRetentionHold).mockResolvedValue({ ...hold, status: 'RELEASED' });
  });
  it('keeps long hold reasons and actions visible with related fields grouped on a laptop', async () => {
    const measure = vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockReturnValue({ width: 1014 } as DOMRect);
    const reason = 'Long_hold_reason_with_identifiers_'.repeat(3);
    vi.mocked(api.listRetentionHolds).mockResolvedValue(page([{ ...hold, reason, resourceId: '823' }]));
    try {
      renderWithDesign(<DataRetentionPage />);
      const list = within(await screen.findByRole('region', { name: '法律保留' }));
      const expand = await list.findByRole('button', { name: '展开全部列' });
      expect(list.getAllByRole('columnheader')).toHaveLength(6);
      const resource = list.getByRole('cell', { name: /registered-target/ });
      expect(resource).toHaveTextContent(hold.id);
      expect(resource).toHaveTextContent('823');
      expect(list.getByText(reason)).toBeVisible();
      expect(list.getByRole('button', { name: '释放保留' })).toBeEnabled();
      fireEvent.click(expand);
      expect(list.getAllByRole('columnheader')).toHaveLength(11);
      expect(list.getByRole('cell', { name: hold.id })).toBeVisible();
      expect(list.getByRole('button', { name: '释放保留' })).toBeEnabled();
      expect(api.listRetentionHolds).toHaveBeenCalledTimes(1);
    } finally {
      measure.mockRestore();
    }
  });

  it('does not offer a legal hold for destructible credential secrets', async () => {
    const secret={...target,targetCode:'credential-secret',holdsSupported:false};
    vi.mocked(api.listRetentionTargets).mockResolvedValue(page([secret]));
    vi.mocked(api.listRetentionTargetCatalog).mockResolvedValue([secret]);
    renderWithDesign(<DataRetentionPage/>);
    const row=await screen.findByRole('row',{name:/credential-secret/});
    expect(within(row).queryByRole('button',{name:'创建法律保留'})).not.toBeInTheDocument();
    expect(within(row).getByText('不支持法律保留')).toBeInTheDocument();
  });
  it('shows the registered scope for each retention target', async () => {
    const cases = [
      [target.targetCode, 'APP', '按应用隔离'],
      ['tenant-retention', 'TENANT', '按租户处理'],
      ['credential-app-secret-material', 'PLATFORM', '平台级处理'],
      ['credential-platform-secret-material', 'PLATFORM', '平台级处理'],
    ] as const;
    const targets = cases.map(([targetCode, resourceScope]) => ({
      ...target, targetCode, resourceScope, holdsSupported: resourceScope !== 'PLATFORM',
    }));
    vi.mocked(api.listRetentionTargets).mockResolvedValue(page(targets, targets.length));
    vi.mocked(api.listRetentionTargetCatalog).mockResolvedValue(targets);
    renderWithDesign(<DataRetentionPage />);

    const table = within(await screen.findByRole('region', { name: '保留目标' }));
    for (const [targetCode, , label] of cases) {
      const row = await table.findByRole('row', { name: new RegExp(targetCode) });
      expect(within(row).getByRole('cell', { name: label })).toBeVisible();
    }
  });
  it('confirms a platform retention run for the exact shared target', async () => {
    const shared: RetentionTarget = {
      ...target,
      targetCode: 'credential-platform-secret-material',
      resourceScope: 'PLATFORM',
      holdsSupported: false,
    };
    vi.mocked(api.listRetentionTargets).mockResolvedValue(page([shared]));
    vi.mocked(api.listRetentionTargetCatalog).mockResolvedValue([shared]);
    renderWithDesign(<DataRetentionPage />);

    const row = await screen.findByRole('row', { name: /credential-platform-secret-material/ });
    fireEvent.click(within(row).getByRole('button', { name: '实际执行' }));
    const confirm = await screen.findByRole('button', { name: '确认实际执行' });
    await waitFor(() => expect(screen.getByText(/按平台级范围处理资源/)).toBeVisible());
    expect(screen.queryByText(/覆盖平台所管理的多个租户/)).not.toBeInTheDocument();
    fireEvent.click(confirm);
    await waitFor(() => expect(api.startRetentionRun).toHaveBeenCalledWith({
      dryRun: false,
      targetCodes: [shared.targetCode],
    }));
  });
  it('shows successful and failed deletion stages under one selectable resource with a single hold action', async () => {
    const combined: RetentionTarget = { targetCode: 'async-job', resourceScope: 'APP', holdsSupported:true, stages: [
      { targetCode: 'async-job', order: 900, action: 'DELETE', defaultAge: 'P90D', minimumAge: 'P1D', recordDeadline: false },
      { targetCode: 'async-job-failed', order: 901, action: 'DELETE', defaultAge: 'P180D', minimumAge: 'P1D', recordDeadline: false },
    ] };
    vi.mocked(api.listRetentionTargets).mockResolvedValue(page([combined]));
    vi.mocked(api.listRetentionTargetCatalog).mockResolvedValue([combined]);
    renderWithDesign(<DataRetentionPage />);
    const resource = await screen.findByRole('row', { name: /async-job/ });
    expect(within(resource).getByText('成功或取消任务记录')).toBeVisible();
    expect(within(resource).getByText('失败或超时任务记录')).toBeVisible();
    expect(within(resource).getAllByText('删除或回收')).toHaveLength(2);
    expect(within(resource).queryByText(/正文|擦除|脱敏/)).not.toBeInTheDocument();
    expect(screen.getByText(/保留锁不延长验证码等凭据的有效期，也不阻止正常业务销毁秘密/)).toBeVisible();
    expect(within(resource).getAllByRole('button', { name: '创建法律保留' })).toHaveLength(1);
    fireEvent.click(within(resource).getByRole('button', { name: '模拟运行' }));
    fireEvent.click(await screen.findByRole('button', { name: '确认模拟运行' }));
    await waitFor(() => expect(api.startRetentionRun).toHaveBeenCalledWith({ dryRun: true, targetCodes: ['async-job'] }));
  });
  it('paginates targets and holds independently using the trusted tenant', async () => {
    vi.mocked(api.listRetentionTargets).mockResolvedValue(page([target], 25));
    vi.mocked(api.listRetentionHolds).mockResolvedValue(page([hold], 25));
    renderWithDesign(<DataRetentionPage />);
    const targets = await screen.findByRole('region', { name: '保留目标' });
    await waitFor(() => expect(within(targets).getByTitle('2')).toBeVisible());
    fireEvent.click(within(targets).getByTitle('2'));
    await waitFor(() => expect(api.listRetentionTargets).toHaveBeenLastCalledWith({ pageNo: 2, pageSize: 20 }));
    fireEvent.click(within(screen.getByRole('region', { name: '法律保留' })).getByTitle('2'));
    await waitFor(() => expect(api.listRetentionHolds).toHaveBeenLastCalledWith({ tenantId: '1', pageNo: 2, pageSize: 20 }));
    expect(screen.queryByRole('textbox', { name: '租户 ID' })).not.toBeInTheDocument();
  });
  it.each([['模拟运行', '确认模拟运行', true], ['实际执行', '确认实际执行', false]] as const)('confirms %s and shows only submission with a task link', async (action, confirm, dryRun) => {
    renderWithDesign(<DataRetentionPage />);
    await screen.findByText('90 天');
    fireEvent.click(within(targetRow()).getByRole('button', { name: action }));
    expect(api.startRetentionRun).not.toHaveBeenCalled();
    const button = await screen.findByRole('button', { name: confirm });
    expect(screen.getByText(/覆盖平台所管理的多个租户/)).toBeInTheDocument();
    expect(screen.getByText(dryRun ? /不执行删除。/ : /按服务端保留策略执行删除，/)).toBeInTheDocument();
    expect(screen.queryByText(/删除或脱敏/)).not.toBeInTheDocument();
    fireEvent.click(button); fireEvent.click(button);
    await waitFor(() => expect(api.startRetentionRun).toHaveBeenCalledTimes(1));
    expect(api.startRetentionRun).toHaveBeenCalledWith({ dryRun, targetCodes: [target.targetCode] });
    expect(await screen.findByText(/任务已提交：9007199254740995/)).toBeVisible();
    expect(screen.getByRole('link', { name: '查看任务中心' })).toHaveAttribute('href', '/platform/async-jobs?jobId=9007199254740995');
    expect(screen.queryByText('清理成功')).not.toBeInTheDocument();
  });
  it('rejects out-of-range and blank-looking resource IDs before confirming a hold', async () => {
    renderWithDesign(<DataRetentionPage />);
    await screen.findByText('90 天');
    fireEvent.click(within(targetRow()).getByRole('button', { name: '创建法律保留' }));
    fireEvent.change(screen.getByLabelText('保留原因'), { target: { value: 'Legal review' } });
    const resource = screen.getByLabelText('资源 ID（可选）');
    for (const value of ['9223372036854775808', ' ', '0']) {
      fireEvent.change(resource, { target: { value } });
      fireEvent.click(screen.getByRole('button', { name: '提交法律保留' }));
      expect(await screen.findByText('请输入有效的资源 ID')).toBeVisible();
      expect(screen.queryByRole('button', { name: '确认创建保留' })).toBeNull();
    }
    expect(api.createRetentionHold).not.toHaveBeenCalled();
    fireEvent.change(resource, { target: { value: '9223372036854775807' } });
    fireEvent.click(screen.getByRole('button', { name: '提交法律保留' }));
    fireEvent.click(await screen.findByRole('button', { name: '确认创建保留' }));
    await waitFor(() => expect(api.createRetentionHold).toHaveBeenCalledWith(expect.objectContaining({ resourceId: '9223372036854775807' })));
  });
  it('returns to the previous page when the last filtered hold on page two is released', async () => {
    let released = false;
    vi.mocked(api.listRetentionHolds).mockImplementation(async ({ pageNo }) => {
      const row = { ...hold, id: '101', reason: 'First page' };
      const rows = pageNo === 1 ? [row] : released ? [] : [hold];
      return { ...page(rows, released ? 20 : 21), pageNo, hasNext: pageNo === 1 && !released };
    });
    vi.mocked(api.releaseRetentionHold).mockImplementation(async () => {
      released = true;
      return { ...hold, status: 'RELEASED' as const };
    });
    renderWithDesign(<DataRetentionPage />);
    const status = screen.getByRole('combobox', { name: '保留状态' });
    fireEvent.mouseDown(status);
    fireEvent.click(await screen.findByText('未释放（含到期）', { selector: '.ant-select-item-option-content' }));
    fireEvent.click(screen.getByRole('button', { name: '查询保留' }));
    await waitFor(() => expect(api.listRetentionHolds).toHaveBeenLastCalledWith(expect.objectContaining({ pageNo: 1, status: 'ACTIVE' })));
    const list = within(screen.getByRole('region', { name: '法律保留' }));
    fireEvent.click(await list.findByTitle('2'));
    await list.findByText('Legal review');
    fireEvent.click(list.getByRole('button', { name: '释放保留' }));
    fireEvent.click(await screen.findByRole('button', { name: '确认释放' }));
    expect(await list.findByText('First page')).toBeVisible();
    expect(api.listRetentionHolds).toHaveBeenLastCalledWith(expect.objectContaining({ tenantId: '1', pageNo: 1, status: 'ACTIVE' }));
    expect(api.releaseRetentionHold).toHaveBeenCalledTimes(1);
  });
  it('creates a legal hold for the trusted tenant only after explicit confirmation', async () => {
    renderWithDesign(<DataRetentionPage />); await screen.findByText('90 天');
    fireEvent.click(within(targetRow()).getByRole('button', { name: '创建法律保留' }));
    fireEvent.change(screen.getByLabelText('保留原因'), { target: { value: 'Legal review' } });
    fireEvent.change(screen.getByLabelText('资源 ID（可选）'), { target: { value: '9007199254740995' } });
    fireEvent.click(screen.getByRole('button', { name: '提交法律保留' }));
    expect(api.createRetentionHold).not.toHaveBeenCalled();
    fireEvent.click(await screen.findByRole('button', { name: '确认创建保留' }));
    await waitFor(() => expect(api.createRetentionHold).toHaveBeenCalledWith({ tenantId: '1', targetCode: target.targetCode, resourceId: '9007199254740995', reason: 'Legal review', holdUntil: undefined }));
    expect(await screen.findByText('法律保留已创建')).toBeVisible();
    expect(screen.getByText('法律保留已创建').closest('.ant-message')).not.toBeNull();
  });
  it('explains release consequences and does not release on cancellation', async () => {
    renderWithDesign(<DataRetentionPage />);
    fireEvent.click(await screen.findByRole('button', { name: '释放保留' }));
    await waitFor(() => expect(screen.getByText(/数据可能在后续任务中被删除。/)).toBeVisible());
    expect(screen.queryByText(/删除或脱敏/)).not.toBeInTheDocument();
    fireEvent.click(await screen.findByRole('button', { name: '保留不变' }));
    expect(api.releaseRetentionHold).not.toHaveBeenCalled();
    await waitFor(() => expect(screen.getByRole('button', { name: '释放保留' })).toBeEnabled());
    fireEvent.click(screen.getByRole('button', { name: '释放保留' }));
    fireEvent.click(await screen.findByRole('button', { name: '确认释放' }));
    await waitFor(() => expect(api.releaseRetentionHold).toHaveBeenCalledWith(hold.id));
  });
  it('hides all write controls from a read-only user', async () => {
    auth.permissions = new Set(['maintenance:data-retention:read']);
    renderWithDesign(<DataRetentionPage />); await screen.findByText('90 天');
    expect(screen.queryByRole('button', { name: '实际执行' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '模拟运行' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '创建法律保留' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '释放保留' })).not.toBeInTheDocument();
  });
  it('ignores an old hold query after a newer filter and rejects cross-tenant responses', async () => {
    let resolve!: (value: PageResult<RetentionHold>) => void;
    vi.mocked(api.listRetentionHolds).mockImplementationOnce(() => new Promise<PageResult<RetentionHold>>(result => { resolve = result; })).mockResolvedValueOnce(page([{ ...hold, reason: 'latest' }]));
    renderWithDesign(<DataRetentionPage />);
    await waitFor(() => expect(screen.getByLabelText('筛选目标代码')).toBeEnabled());
    const select = screen.getByLabelText('筛选目标代码');
    fireEvent.mouseDown(select); fireEvent.change(select, { target: { value: 'registered-target' } });
    fireEvent.click(await screen.findByText('registered-target', { selector: '.ant-select-item-option-content' }));
    fireEvent.click(screen.getByRole('button', { name: '查询保留' }));
    expect(await screen.findByText('latest')).toBeVisible();
    await act(async () => { resolve(page([hold])); });
    expect(screen.queryByText('Legal review')).not.toBeInTheDocument();
    vi.mocked(api.listRetentionHolds).mockResolvedValueOnce(page([{ ...hold, tenantId: '2', reason: 'other tenant' }]));
    fireEvent.click(screen.getByRole('button', { name: '刷新保留' }));
    expect(await screen.findByText('法律保留加载失败')).toBeVisible();
    expect(screen.queryByText('other tenant')).not.toBeInTheDocument();
  });
  it('does not replay a run when submission outcome is unknown', async () => {
    vi.mocked(api.startRetentionRun).mockRejectedValue(new Error('network disconnected'));
    renderWithDesign(<DataRetentionPage />); await screen.findByText('90 天');
    fireEvent.click(within(targetRow()).getByRole('button', { name: '实际执行' }));
    fireEvent.click(await screen.findByRole('button', { name: '确认实际执行' }));
    expect(await screen.findByText(/提交结果未知/)).toBeVisible();
    await waitFor(() => expect(within(targetRow()).getByRole('button', { name: '实际执行' })).toBeDisabled());
    expect(api.startRetentionRun).toHaveBeenCalledTimes(1);
  });
  it('keeps hold input and explains an unknown creation inside the editor without replaying', async () => {
    vi.mocked(api.createRetentionHold).mockRejectedValue(new Error('network disconnected'));
    renderWithDesign(<DataRetentionPage />); await screen.findByText('90 天');
    fireEvent.click(within(targetRow()).getByRole('button', { name: '创建法律保留' }));
    fireEvent.change(screen.getByLabelText('保留原因'), { target: { value: 'Legal evidence' } });
    fireEvent.click(screen.getByRole('button', { name: '提交法律保留' }));
    fireEvent.click(await screen.findByRole('button', { name: '确认创建保留' }));
    expect(await screen.findByText(/保留提交结果未知，输入已保留/)).toBeInTheDocument();
    expect(screen.getByLabelText('保留原因')).toHaveValue('Legal evidence');
    await waitFor(() => expect(screen.getByText('提交法律保留').closest('button')).toBeDisabled());
    expect(api.createRetentionHold).toHaveBeenCalledTimes(1);
  });
  it('retains explicit confirmation and allows manual retry after a definitive validation rejection', async () => {
    vi.mocked(api.startRetentionRun).mockRejectedValueOnce(new ApiError('validation', 'Policy rejected', 422)).mockResolvedValueOnce({ jobId: '5001' });
    renderWithDesign(<DataRetentionPage />); await screen.findByText('90 天');
    fireEvent.click(within(targetRow()).getByRole('button', { name: '模拟运行' }));
    fireEvent.click(await screen.findByRole('button', { name: '确认模拟运行' }));
    expect(await screen.findByText('操作失败，请重试')).toBeInTheDocument();
    expect(api.startRetentionRun).toHaveBeenCalledTimes(1);
    await waitFor(() => expect(screen.getByRole('button', { name: '确认模拟运行' })).toBeEnabled());
    fireEvent.click(screen.getByRole('button', { name: '确认模拟运行' }));
    expect(await screen.findByText(/任务已提交：5001/)).toBeVisible();
    expect(api.startRetentionRun).toHaveBeenCalledTimes(2);
  });
  it('clears the prior hold reason after explicitly discarding the form', async () => {
    renderWithDesign(<DataRetentionPage />);
    await screen.findByText('90 天');
    const open = () => fireEvent.click(within(targetRow()).getByRole('button', { name: '创建法律保留' }));
    open();
    fireEvent.change(screen.getByLabelText('保留原因'), { target: { value: 'A discarded reason' } });
    fireEvent.click(await screen.findByRole('button', { name: /^取\s*消$/ }));
    fireEvent.click(await screen.findByRole('button', { name: '放弃修改' }));
    await waitFor(() => expect(screen.queryByLabelText('保留原因')).not.toBeInTheDocument());
    open();
    expect(screen.getByLabelText('保留原因')).toHaveValue('');
    expect(api.createRetentionHold).not.toHaveBeenCalled();
  });

  it('keeps dirty hold input when close is cancelled and blocks close during a pending write', async () => {
    let resolve!: (value: RetentionHold) => void;
    vi.mocked(api.createRetentionHold).mockImplementationOnce(() => new Promise<RetentionHold>(result => { resolve = result; }));
    renderWithDesign(<DataRetentionPage />); await screen.findByText('90 天');
    fireEvent.click(within(targetRow()).getByRole('button', { name: '创建法律保留' }));
    fireEvent.change(screen.getByLabelText('保留原因'), { target: { value: 'Unsaved legal reason' } });
    fireEvent.click(await screen.findByRole('button', { name: /^取\s*消$/ }));
    fireEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(screen.getByLabelText('保留原因')).toHaveValue('Unsaved legal reason');
    fireEvent.click(screen.getByRole('button', { name: '提交法律保留' }));
    fireEvent.click(await screen.findByRole('button', { name: '确认创建保留' }));
    await waitFor(() => expect(api.createRetentionHold).toHaveBeenCalledTimes(1));
    expect(screen.getByRole('button', { name: /^取\s*消$/ })).toBeDisabled();
    expect(screen.getByText('提交法律保留').closest('button')).toBeDisabled();
    await act(async () => { resolve(hold); });
    expect(await screen.findByText('法律保留已创建')).toBeVisible();
  });
  it('clears old tenant state and ignores a late write result after session change', async () => {
    let resolve!: (value: { jobId: string }) => void;
    vi.mocked(api.startRetentionRun).mockImplementationOnce(() => new Promise<{ jobId: string }>(result => { resolve = result; }));
    const view = renderWithDesign(<DataRetentionPage />); await screen.findByText('90 天');
    fireEvent.click(within(targetRow()).getByRole('button', { name: '模拟运行' }));
    fireEvent.click(await screen.findByRole('button', { name: '确认模拟运行' }));
    await waitFor(() => expect(api.startRetentionRun).toHaveBeenCalledTimes(1));
    auth.tenantId = '2'; auth.sessionVersion = 'session-2';
    vi.mocked(api.listRetentionHolds).mockResolvedValue(page([]));
    view.rerender(<DataRetentionPage />);
    await waitFor(() => expect(api.listRetentionHolds).toHaveBeenLastCalledWith({ tenantId: '2', pageNo: 1, pageSize: 20 }));
    await act(async () => { resolve({ jobId: 'late-old-job' }); });
    expect(screen.queryByText(/late-old-job/)).not.toBeInTheDocument();
    expect(screen.queryByText('Legal review')).not.toBeInTheDocument();
  });
  it('does not read or write without read permission', async () => {
    auth.permissions = new Set(); renderWithDesign(<DataRetentionPage />);
    expect(await screen.findByText('没有数据保留读取权限')).toBeVisible();
    expect(api.listRetentionTargets).not.toHaveBeenCalled(); expect(api.listRetentionHolds).not.toHaveBeenCalled();
  });
  it('retries a failed full target catalog, selects beyond the visible page, and resets applied filters', async () => {
    const catalog = Array.from({ length: 51 }, (_, index) => ({ ...target, targetCode: `catalog-${index + 1}` }));
    vi.mocked(api.listRetentionHolds).mockResolvedValue(page([hold], 25));
    vi.mocked(api.listRetentionTargetCatalog).mockRejectedValueOnce(new Error('catalog unavailable')).mockResolvedValueOnce(catalog);
    renderWithDesign(<DataRetentionPage />);
    expect(await screen.findByText('目标目录加载失败')).toBeInTheDocument();
    expect(screen.getByRole('combobox', { name: '筛选目标代码' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: '重试目标目录' }));
    await waitFor(() => expect(screen.getByRole('combobox', { name: '筛选目标代码' })).toBeEnabled());
    const select = screen.getByRole('combobox', { name: '筛选目标代码' });
    fireEvent.mouseDown(select); fireEvent.change(select, { target: { value: 'catalog-51' } });
    fireEvent.click(await screen.findByText('catalog-51', { selector: '.ant-select-item-option-content' }));
    fireEvent.click(screen.getByRole('button', { name: '查询保留' }));
    await waitFor(() => expect(api.listRetentionHolds).toHaveBeenLastCalledWith({ tenantId: '1', targetCode: 'catalog-51', status: undefined, pageNo: 1, pageSize: 20 }));
    fireEvent.click(within(screen.getByRole('region', { name: '法律保留' })).getByTitle('2'));
    await waitFor(() => expect(api.listRetentionHolds).toHaveBeenLastCalledWith({ tenantId: '1', targetCode: 'catalog-51', status: undefined, pageNo: 2, pageSize: 20 }));
    fireEvent.click(screen.getByRole('button', { name: /^重\s*置$/ }));
    await waitFor(() => expect(api.listRetentionHolds).toHaveBeenLastCalledWith({ tenantId: '1', pageNo: 1, pageSize: 20 }));
    expect(screen.getByRole('combobox', { name: '筛选目标代码' })).toHaveValue('');
    expect(screen.queryByText('catalog-51', { selector: '.ant-select-selection-item' })).not.toBeInTheDocument();
    expect(api.listRetentionTargetCatalog).toHaveBeenCalledTimes(2);
  });
  it('displays hold action times from the server date-time contract', async () => {
    vi.mocked(api.listRetentionHolds).mockResolvedValue(page([{ ...hold, status: 'RELEASED',
      createdAt: '2026-10-16 13:50:59', releasedAt: '2026-10-16 14:01:02', releasedBy: '10' }]));
    renderWithDesign(<DataRetentionPage />);
    expect(await screen.findByText('2026-10-16 13:50:59')).toBeInTheDocument();
    expect(screen.getByText('2026-10-16 14:01:02')).toBeInTheDocument();
  });
  it('keeps an expired confirmation out of the write path and lets the user edit the deadline', async () => {
    renderWithDesign(<DataRetentionPage />);
    await screen.findByText('90 天');
    fireEvent.click(within(targetRow()).getByRole('button', { name: '创建法律保留' }));
    const input = screen.getByLabelText('保留至（可选）');
    fireEvent.change(screen.getByLabelText('保留原因'), { target: { value: '复核待归档记录' } });
    fireEvent.change(input, { target: { value: '2099-01-02 03:04:05' } });
    fireEvent.keyDown(input, { key: 'Enter', code: 'Enter' });
    fireEvent.blur(input);
    fireEvent.click(screen.getByRole('button', { name: '提交法律保留' }));
    const confirm = await screen.findByRole('button', { name: '确认创建保留' });
    const clock = vi.spyOn(Date, 'now').mockReturnValue(new Date('2099-01-02T03:04:05').getTime());
    try {
      fireEvent.click(confirm);
      expect(await screen.findByText('保留时间已过，请返回修改')).toBeInTheDocument();
      expect(confirm).toBeDisabled();
      expect(api.createRetentionHold).not.toHaveBeenCalled();
      fireEvent.click(screen.getByRole('button', { name: '继续编辑' }));
      await waitFor(() => expect(screen.getByLabelText('保留原因')).toHaveValue('复核待归档记录'));
      expect(input).toHaveValue('2099-01-02 03:04:05');
    } finally { clock.mockRestore(); }
  });
  it('uses the standard date-time picker, displays local dates and sends only an ISO instant', async () => {
    vi.mocked(api.listRetentionHolds).mockResolvedValue(page([{ ...hold, holdUntil: '2099-01-02T03:04:05Z', releasedAt: '2026-10-02T01:02:03Z', releasedBy: '10' }]));
    renderWithDesign(<DataRetentionPage />);
    await screen.findByText('90 天');
    expect(screen.queryByText('2099-01-02T03:04:05Z')).not.toBeInTheDocument();
    expect(screen.queryByText('2026-10-02T00:00:00Z')).not.toBeInTheDocument();
    fireEvent.click(within(targetRow()).getByRole('button', { name: '创建法律保留' }));
    const input = screen.getByLabelText('保留至（可选）');
    expect(input).toHaveProperty('type', 'text');
    fireEvent.change(screen.getByLabelText('保留原因'), { target: { value: 'Date evidence' } });
    fireEvent.change(input, { target: { value: '2099-01-02 03:04:05' } });
    fireEvent.keyDown(input, { key: 'Enter', code: 'Enter' }); fireEvent.blur(input);
    fireEvent.click(screen.getByRole('button', { name: '提交法律保留' }));
    const confirm = await screen.findByRole('button', { name: '确认创建保留' });
    expect(screen.getByText(/保留至 2099-01-02 03:04:05/)).toBeInTheDocument();
    fireEvent.click(confirm);
    await waitFor(() => expect(api.createRetentionHold).toHaveBeenCalledWith(expect.objectContaining({ holdUntil: new Date('2099-01-02T03:04:05').toISOString() })));
  });
});
