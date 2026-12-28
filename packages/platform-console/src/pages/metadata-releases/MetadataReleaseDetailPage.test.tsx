import { releaseTestUser } from '../../test-support/releaseDataScopes';
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { useState } from 'react';

import type { PlatformConsoleAuthState } from '../../types';
import { PlatformConsoleAuthProvider } from '../../features/auth/AuthProvider';
import { MetadataReleaseDetailPage } from './MetadataReleaseDetailPage';

const api = vi.hoisted(() => ({
  getInstallation: vi.fn(), getActivationContext: vi.fn(), installRelease: vi.fn()
}));
const taskApi = vi.hoisted(() => ({ listAsyncJobs: vi.fn(), getAsyncJob: vi.fn() }));
vi.mock('../../shared/api/asyncJobApi', () => taskApi);
vi.mock('../../shared/api/metadataReleaseApi', () => api);
vi.mock('../../features/metadata-release/EnvironmentBindingEditor', () => ({
  EnvironmentBindingEditor: () => <div>目标绑定和预检</div>
}));
vi.mock('../../features/metadata-release/ExchangeInstallationReviewPanel', () => ({
  ExchangeInstallationReviewPanel: ({ onContinueInstallation }: { onContinueInstallation?: () => Promise<void> }) =>
    onContinueInstallation && <button onClick={() => void onContinueInstallation()}>重新校验并继续安装</button>
}));
vi.mock('../../features/metadata-change/MetadataRoutingPanel', () => ({
  MetadataRoutingPanel: ({ identity, onChanged }: { identity: { resourceKey: string }; onChanged: () => void }) => {
    const [draft, setDraft] = useState('');
    return <div>版本路由 · {identity.resourceKey}<input aria-label="路由草稿" value={draft} onChange={(event) => setDraft(event.target.value)} />
      <button onClick={onChanged}>模拟暂停完成</button></div>;
  }
}));
vi.mock('../../features/metadata-release/MetadataApplicationPanel', () => ({
  MetadataApplicationPanel: ({ onChanged }: { onChanged: (operation: 'APPLY') => void }) => <button onClick={() => onChanged('APPLY')}>完成正式应用</button>
}));

afterEach(() => { cleanup(); vi.useRealTimers(); vi.resetAllMocks(); });

describe('MetadataReleaseDetailPage', () => {
  it.each(['permission', 'scope'])('makes no installation or task request without the installation read %s', async gap => {
    api.getInstallation.mockResolvedValue({ ...installation(), state: 'INSTALLING' });
    api.getActivationContext.mockResolvedValue(reportContext());
    taskApi.listAsyncJobs.mockResolvedValue({ items: [] });
    const grants = ['async-task:job:read'];
    if (gap === 'scope') grants.push('metadata-release:installation:read');
    renderPage(grants, gap === 'scope' ? ['metadata-release:installation'] : []);
    expect(api.getInstallation).not.toHaveBeenCalled();
    expect(api.getActivationContext).not.toHaveBeenCalled();
    expect(taskApi.listAsyncJobs).not.toHaveBeenCalled();
    expect(await screen.findByText(/没有安装记录查看权限/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '返回发布列表' })).toBeEnabled();
  });

  it('checks application and routing data scopes independently of installation access', async () => {
    api.getInstallation.mockResolvedValue(installation());
    api.getActivationContext.mockResolvedValue(reportContext());
    renderPage(['metadata-release:installation:read', 'metadata:version-route:read', 'metadata-release:application:read'],
      ['metadata:version-route', 'metadata-release:application']);
    await screen.findByRole('heading', { name: 'sales' });
    expect(screen.queryByRole('tab', { name: '正式应用' })).not.toBeInTheDocument();
    expect(screen.queryByRole('tab', { name: '验证与放量' })).not.toBeInTheDocument();
    expect(screen.getByRole('tab', { name: '安装详情' })).toBeInTheDocument();
  });

  it('stops showing the previous session and drops its late read on access changes', async () => {
    let finish!: (value: unknown) => void;
    api.getInstallation.mockResolvedValue(installation());
    api.getActivationContext.mockReturnValueOnce(new Promise(done => { finish = done; }))
      .mockResolvedValue(reportContext());
    const { auth, update } = renderPage();
    await waitFor(() => expect(api.getActivationContext).toHaveBeenCalledTimes(1));
    update({ ...auth, isSwitchingTenant: true });
    expect(api.getActivationContext.mock.calls[0][1].aborted).toBe(true);
    await act(async () => finish(reportContext()));
    expect(screen.queryByText('sales')).not.toBeInTheDocument();
    const me = { ...auth.me!, tenant: { ...auth.me!.tenant, tenantId: '8' },
      app: { ...auth.me!.app, appId: '12', appCode: 'second-target' } };
    update({ ...auth, me });
    await screen.findByRole('heading', { name: 'sales' });
    expect(api.getInstallation).toHaveBeenCalledTimes(2);
    expect(api.getActivationContext).toHaveBeenCalledTimes(2);
    update({ ...auth, me: { ...me, dataScopes: [] } });
    expect(screen.queryByText('sales')).not.toBeInTheDocument();
    expect(screen.getByText(/没有安装记录查看权限/)).toBeInTheDocument();
  });

  it('keeps a single slow refresh in flight and stops after the terminal response', async () => {
    vi.useFakeTimers();
    let finish!: (value: unknown) => void;
    const refresh = new Promise(done => { finish = done; });
    api.getInstallation.mockResolvedValueOnce({ ...installation(), state: 'INSTALLING' }).mockReturnValue(refresh);
    api.getActivationContext.mockResolvedValue(reportContext());
    taskApi.listAsyncJobs.mockResolvedValue({ items: [] });
    await act(async () => { renderPage(['metadata-release:installation:read', 'async-task:job:read'], ['async-task:job']); });
    await act(async () => { await vi.advanceTimersByTimeAsync(12000); });
    expect(api.getInstallation).toHaveBeenCalledTimes(2);
    expect(taskApi.listAsyncJobs).not.toHaveBeenCalled();
    await act(async () => finish(installation()));
    await act(async () => { await vi.advanceTimersByTimeAsync(9000); });
    expect(api.getInstallation).toHaveBeenCalledTimes(2);
  });

  it('retries each failed read without starting an installation or repeating a successful step', async () => {
    api.getInstallation.mockRejectedValueOnce(new Error('读取记录失败')).mockResolvedValue(installation());
    api.getActivationContext.mockRejectedValueOnce(new Error('读取资源失败')).mockResolvedValue(reportContext());
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('读取记录失败');
    expect(screen.queryByText('准备安装')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '重试读取安装记录' }));
    await screen.findByText('读取资源失败');
    await user.click(screen.getByRole('button', { name: '重试读取安装资源' }));
    await screen.findByLabelText('路由草稿');
    expect(screen.queryByText('读取资源失败')).not.toBeInTheDocument();
    for (const read of [api.getInstallation, api.getActivationContext]) {
      expect(read.mock.calls).toEqual([
        ['701', expect.any(AbortSignal)], ['701', expect.any(AbortSignal)]
      ]);
      expect(read.mock.calls[0][1].aborted).toBe(true);
      expect(read.mock.calls[1][1].aborted).toBe(false);
    }
    expect(api.installRelease).not.toHaveBeenCalled();
  });

  it('refreshes publication status after a route action without discarding edits', async () => {
    api.getInstallation.mockResolvedValue(installation());
    api.getActivationContext.mockResolvedValue({ ...reportContext(), installation: {
      ...installation(), publicationStatus: 'ROUTE_ACTIVE'
    } });
    renderPage();
    expect(await screen.findByText('路由已生效')).toBeVisible();
    await userEvent.type(screen.getByLabelText('路由草稿'), '保留修改');
    api.getActivationContext.mockResolvedValue({ ...reportContext(), installation: {
      ...installation(), publicationStatus: 'PAUSED'
    } });
    await userEvent.click(screen.getByRole('button', { name: '模拟暂停完成' }));
    expect(await screen.findByText('已停止放量')).toBeVisible();
    expect(screen.getByLabelText('路由草稿')).toHaveValue('保留修改');
  });

  it('shows the current publication stage in the header instead of only installation success', async () => {
    api.getInstallation.mockResolvedValue(installation());
    api.getActivationContext.mockResolvedValue({ ...reportContext(), installation: {
      ...installation(), publicationStatus: 'ROUTE_ACTIVE', pendingPublicationRevision: false
    } });
    renderPage();
    expect(await screen.findByText('路由已生效')).toBeVisible();
    expect(screen.queryByText('安装成功')).not.toBeInTheDocument();
    expect(screen.queryByText('已正式应用')).not.toBeInTheDocument();
  });

  it('separates route and formal application while preserving an unsaved route draft', async () => {
    api.getInstallation.mockResolvedValue(installation());
    api.getActivationContext.mockResolvedValue(reportContext());
    renderPage(['metadata-release:installation:read', 'metadata:version-route:read', 'metadata-release:application:read']);

    expect(await screen.findByRole('tab', { name: '验证与放量', selected: true })).toBeVisible();
    expect(screen.queryByRole('button', { name: '完成正式应用' })).not.toBeInTheDocument();
    await userEvent.type(screen.getByLabelText('路由草稿'), '只开放验收租户');
    await userEvent.click(screen.getByRole('tab', { name: '正式应用' }));
    expect(screen.getByRole('button', { name: '完成正式应用' })).toBeVisible();
    expect(screen.getByLabelText('路由草稿')).not.toBeVisible();
    await userEvent.click(screen.getByRole('tab', { name: '验证与放量' }));
    expect(screen.getByLabelText('路由草稿')).toHaveValue('只开放验收租户');
    expect(screen.getByLabelText('路由草稿')).toBeVisible();
  });

  it('lands on the result and removes route controls immediately after formal application', async () => {
    api.getInstallation.mockResolvedValue(installation());
    api.getActivationContext.mockResolvedValue(reportContext());
    renderPage(['metadata-release:installation:read', 'metadata:version-route:read', 'metadata-release:application:read']);
    await userEvent.click(await screen.findByRole('tab', { name: '正式应用' }));
    await userEvent.click(screen.getByRole('button', { name: '完成正式应用' }));

    const result = await screen.findByRole('tab', { name: /发布结果$/, selected: true });
    expect(result).toBeVisible();
    expect(result).toHaveFocus();
    expect(screen.queryByRole('tab', { name: '验证与放量' })).not.toBeInTheDocument();
    expect(screen.queryByLabelText('路由草稿')).not.toBeInTheDocument();
    expect(screen.getByText('本次发布已完成')).toBeVisible();
  });

  it('defaults non-report resources to formal application without a route tab', async () => {
    api.getInstallation.mockResolvedValue(installation());
    api.getActivationContext.mockResolvedValue({ ...reportContext(), routes: [],
      roots: [{ resourceType: 'BI_DATASET_VERSION', resourceCode: 'sales', originDomain: 'dev', version: 'v2' }] });
    renderPage(['metadata-release:installation:read', 'metadata-release:application:read']);

    expect(await screen.findByRole('tab', { name: '正式应用', selected: true })).toBeVisible();
    expect(screen.getByRole('button', { name: '完成正式应用' })).toBeVisible();
    expect(screen.queryByRole('tab', { name: '验证与放量' })).not.toBeInTheDocument();
  });

  it('keeps the publication result available for a completed cache policy without claiming a route occurred', async () => {
    api.getInstallation.mockResolvedValue(installation());
    api.getActivationContext.mockResolvedValue({ installation: {
      ...installation(), publicationStatus: 'FORMAL_APPLIED'
    }, releaseCompleted: true, routes: [],
    roots: [{ resourceType: 'CACHE_POLICY', resourceCode: 'metadata-runtime', originDomain: 'cache', version: 'v2' }] });
    renderPage(['metadata-release:installation:read', 'metadata-release:application:read']);

    expect(await screen.findByRole('tab', { name: '发布结果', selected: true })).toBeVisible();
    expect(screen.getByText('本次发布已完成')).toBeVisible();
    expect(screen.getByText(/可在发布结果中查看应用记录/)).toBeVisible();
    expect(screen.queryByText(/撤回入口/)).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '完成正式应用' })).toBeVisible();
    expect(screen.queryByRole('tab', { name: '验证与放量' })).not.toBeInTheDocument();
    expect(screen.queryByText(/灰度操作已结束/)).not.toBeInTheDocument();
  });

  it('keeps the revert entry in guidance only while a user can still revert an application', async () => {
    const applied = { ...installation(), publicationStatus: 'FORMAL_APPLIED' };
    api.getInstallation.mockResolvedValue(applied);
    api.getActivationContext.mockResolvedValue({ ...reportContext(), installation: applied, releaseCompleted: true });
    renderPage(['metadata-release:installation:read', 'metadata-release:application:read', 'metadata-release:application:revert']);
    expect(await screen.findByText(/应用记录和撤回入口位于发布结果/)).toBeVisible();
  });

  it.each([true, false])('does not direct users to revert again after withdrawal, read allowed %s', async (read) => {
    const reverted = { ...installation(), publicationStatus: 'FORMAL_REVERTED' };
    api.getInstallation.mockResolvedValue(reverted);
    api.getActivationContext.mockResolvedValue({ ...reportContext(), installation: reverted, releaseCompleted: true });
    renderPage(['metadata-release:installation:read', 'metadata-release:application:revert',
      ...(read ? ['metadata-release:application:read'] : [])]);
    expect(await screen.findByText('本次应用已撤回')).toBeVisible();
    expect(screen.queryByText(/撤回入口|本次发布已完成/)).not.toBeInTheDocument();
    if (read) expect(screen.getByText(/可在发布结果中查看撤回记录/)).toBeVisible();
    else expect(screen.queryByText(/发布结果/)).not.toBeInTheDocument();
    expect(screen.queryByRole('tab', { name: '验证与放量' })).not.toBeInTheDocument();
  });

  it('does not expose an application tab without its read permission', async () => {
    api.getInstallation.mockResolvedValue(installation());
    api.getActivationContext.mockResolvedValue(reportContext());
    renderPage();

    expect(await screen.findByRole('tab', { name: '验证与放量', selected: true })).toBeVisible();
    expect(screen.queryByRole('tab', { name: '正式应用' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '完成正式应用' })).not.toBeInTheDocument();
  });

  it('closes the installation after formal application even when the shared route is active again', async () => {
    api.getInstallation.mockResolvedValue(installation());
    api.getActivationContext.mockResolvedValue({ installation: installation(), releaseCompleted: true,
      roots: [{ resourceType: 'REPORT_VERSION', resourceCode: 'sales', originDomain: 'dev', version: 'v2' }],
      routes: routeChoices() });
    renderPage();

    expect(await screen.findByText('本次发布已完成')).toBeVisible();
    expect(screen.queryByText(/版本路由 ·/)).not.toBeInTheDocument();
    expect(screen.queryByText(/下一步：通过白名单/)).not.toBeInTheDocument();
  });
  it.each(['METADATA_RELEASE_STEP_FAILED', undefined])('shows a failed installation task and its available error (%s)', async (lastError) => {
    api.getInstallation.mockResolvedValue({ ...installation(), state: 'INSTALLING' });
    api.getActivationContext.mockResolvedValue({ roots: [], environmentRequirements: [], routes: [] });
    showTask(taskPage('4', lastError));
    renderPage(['metadata-release:installation:read', 'async-task:job:read']);

    expect(await screen.findByText('安装任务失败')).toBeInTheDocument();
    expect(screen.getByText(lastError ?? '该任务未记录错误原因，请按任务 ID 查看目标服务日志。')).toBeInTheDocument();
    expect(screen.queryByText('正在执行依赖安装')).not.toBeInTheDocument();
    expect(screen.getByText('2104213774460063745')).not.toBeVisible();
    await userEvent.click(screen.getByText('任务详情'));
    expect(screen.getByText('2104213774460063745')).toBeVisible();
    expect(taskApi.listAsyncJobs).toHaveBeenCalledWith({ pageNo: 1, pageSize: 1,
      jobType: 'METADATA_RELEASE_INSTALL', bizType: 'METADATA_RELEASE_INSTALLATION', bizId: '701' });
  });

  it('preserves focus and open task details only when refreshing the same job', async () => {
    api.getInstallation.mockResolvedValue({ ...installation(), state: 'INSTALLING' });
    api.getActivationContext.mockResolvedValue({ roots: [], environmentRequirements: [], routes: [] });
    const task = taskPage('4', 'FIRST_FAILURE');
    showTask(task);
    renderPage(['metadata-release:installation:read', 'async-task:job:read']);
    await userEvent.click(await screen.findByText('任务详情'));
    const refresh = screen.getByRole('button', { name: '刷新任务状态' });
    showTask({ ...task, items: [{ ...task.items[0], versionNo: '7', lastError: 'SECOND_FAILURE' }] });
    await userEvent.click(refresh);
    expect(await screen.findByText('SECOND_FAILURE')).toBeVisible();
    expect(refresh).toHaveFocus();
    expect(screen.getByText(task.items[0].jobId)).toBeVisible();

    showTask({ ...task, items: [{ ...task.items[0], jobId: '2104213774460063746' }] });
    await userEvent.click(refresh);
    expect(await screen.findByText('2104213774460063746')).not.toBeVisible();
    expect(screen.queryByText(task.items[0].jobId)).not.toBeInTheDocument();
  });

  it('does not present an old plan task as failure of the current installation plan', async () => {
    api.getInstallation.mockResolvedValue({ ...installation(), state: 'INSTALLING' });
    api.getActivationContext.mockResolvedValue({ roots: [], environmentRequirements: [], routes: [] });
    showTask(taskPage('3', 'OLD_PLAN_FAILED'));
    renderPage(['metadata-release:installation:read', 'async-task:job:read']);

    await waitFor(() => expect(taskApi.listAsyncJobs).toHaveBeenCalled());
    expect(screen.queryByText('安装任务失败')).not.toBeInTheDocument();
    expect(screen.queryByText('OLD_PLAN_FAILED')).not.toBeInTheDocument();
  });

  it('shows a first-step task failure even when the installation transaction has rolled back', async () => {
    api.getInstallation.mockResolvedValue({ ...installation(), state: 'READY_TO_INSTALL' });
    api.getActivationContext.mockResolvedValue({ roots: [], environmentRequirements: [], routes: [] });
    showTask(taskPage('4', 'FIRST_STEP_FAILED'));
    renderPage(['metadata-release:installation:read', 'async-task:job:read']);

    expect(await screen.findByText('安装任务失败')).toBeInTheDocument();
    expect(screen.getByText('FIRST_STEP_FAILED')).toBeInTheDocument();
  });

  it('refreshes the installation after a first-step failure is retried from the task center', async () => {
    vi.useFakeTimers();
    api.getInstallation.mockResolvedValue({ ...installation(), state: 'READY_TO_INSTALL' });
    api.getActivationContext.mockResolvedValue({ roots: [], environmentRequirements: [], routes: [] });
    const task = taskPage('4', 'FIRST_STEP_FAILED');
    showTask(task);
    await act(async () => renderPage(['metadata-release:installation:read', 'async-task:job:read']));
    expect(screen.getByText('安装任务失败')).toBeInTheDocument();

    await act(async () => { await vi.advanceTimersByTimeAsync(3000); });
    expect(taskApi.getAsyncJob).toHaveBeenCalledTimes(1);
    showTask({ ...task, items: [{ ...task.items[0], versionNo: '7', status: 'RUNNING', lastError: null }] });
    await act(async () => { await vi.advanceTimersByTimeAsync(3000); });
    expect(screen.getByText('安装任务执行中')).toBeInTheDocument();

    showTask({ ...task, items: [{ ...task.items[0], versionNo: '8', status: 'SUCCEEDED', lastError: null }] });
    api.getInstallation.mockResolvedValue(installation());
    await act(async () => { await vi.advanceTimersByTimeAsync(3000); });
    expect(screen.getByText('安装成功')).toBeInTheDocument();
    expect(screen.queryByText('安装任务失败')).not.toBeInTheDocument();
    const reads = api.getInstallation.mock.calls.length;
    await act(async () => { await vi.advanceTimersByTimeAsync(6000); });
    expect(api.getInstallation).toHaveBeenCalledTimes(reads);
  });

  it('does not request task details without task read permission', async () => {
    api.getInstallation.mockResolvedValue({ ...installation(), state: 'INSTALLING' });
    api.getActivationContext.mockResolvedValue({ roots: [], environmentRequirements: [], routes: [] });
    renderPage(['metadata-release:installation:read']);

    expect(await screen.findByText('目标绑定和预检')).toBeInTheDocument();
    expect(taskApi.listAsyncJobs).not.toHaveBeenCalled();
  });

  it.each(['READY', 'APPROVAL_REQUIRED', 'BLOCKED', 'FAILED', 'CHECK_REQUIRED', 'PREVIEW_REQUIRED'])('waits for the new installation result after review, including %s', async (nextState) => {
    vi.useFakeTimers();
    const current = { ...installation(), state: 'APPROVAL_REQUIRED' };
    api.getInstallation.mockResolvedValue(current);
    api.getActivationContext.mockResolvedValue(reportContext());
    api.installRelease.mockResolvedValue({ jobId: '901', installationId: '701', status: 'PENDING' });
    await act(async () => renderPage([
      'metadata-release:installation:read', 'metadata-release:installation:install', 'metadata:version-route:read'
    ]));

    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '重新校验并继续安装' })); });
    expect(api.installRelease).toHaveBeenCalledWith('701', '4', expect.any(String));
    await act(async () => { await vi.advanceTimersByTimeAsync(3000); });
    expect(screen.queryByRole('button', { name: '重新校验并继续安装' })).not.toBeInTheDocument();

    api.getInstallation.mockResolvedValue({ ...current, state: nextState, versionNo: '6' });
    await act(async () => { await vi.advanceTimersByTimeAsync(3000); });
    if (nextState === 'READY') expect(screen.getByRole('tab', { name: '验证与放量' })).toBeVisible();
    else if (nextState === 'BLOCKED' || nextState === 'FAILED') {
      expect(screen.getByText(nextState === 'BLOCKED' ? '已阻断' : '安装失败')).toBeVisible();
      expect(screen.queryByRole('button', { name: '重新校验并继续安装' })).not.toBeInTheDocument();
    } else {
      expect(screen.getByRole('button', { name: '重新校验并继续安装' })).toBeVisible();
      expect(screen.getByText(nextState === 'CHECK_REQUIRED' ? '等待目标校验' : nextState === 'PREVIEW_REQUIRED' ? '等待目标预览' : '等待独立审核')).toBeVisible();
    }
    const reads = api.getInstallation.mock.calls.length;
    await act(async () => { await vi.advanceTimersByTimeAsync(6000); });
    expect(api.getInstallation).toHaveBeenCalledTimes(reads);
    expect(taskApi.listAsyncJobs).not.toHaveBeenCalled();
  });
  it('identifies a pending installation before the operator configures dependencies', async () => {
    api.getInstallation.mockResolvedValue({ ...installation(), state: 'BINDING_REQUIRED' });
    api.getActivationContext.mockResolvedValue({
      installation: { ...installation(), state: 'BINDING_REQUIRED' },
      roots: [{ resourceType: 'BI_METRIC_VERSION', resourceCode: 'gross-margin', originDomain: 'bi', version: 'v3' }],
      routes: []
    });
    renderPage();

    expect(await screen.findByRole('heading', { name: 'gross-margin' })).toBeVisible();
    expect(screen.getByText('指标 · v3')).toBeVisible();
    expect(api.getActivationContext).toHaveBeenCalledWith('701', expect.any(AbortSignal));
    expect(screen.queryByText('安装就绪，尚未激活')).not.toBeInTheDocument();
  });

  it('keeps a non-report installation in the install flow without an activate control', async () => {
    api.getInstallation.mockResolvedValue(installation());
    api.getActivationContext.mockResolvedValue({
      installation: installation(),
      roots: [{ resourceType: 'BI_DATASET_VERSION', resourceCode: 'sales', originDomain: 'dev', version: 'v2' }],
      routes: []
    });
    renderPage();

    expect(await screen.findByText('目标绑定和预检')).toBeInTheDocument();
    await waitFor(() => expect(api.getActivationContext).toHaveBeenCalledWith('701', expect.any(AbortSignal)));
    expect(screen.queryByText(/版本路由 ·/)).not.toBeInTheDocument();
    expect(screen.queryByLabelText('灰度策略 ID')).not.toBeInTheDocument();
  });

  it('shows report choices from the ready installation without entering a route ID', async () => {
    api.getInstallation.mockResolvedValue(installation());
    api.getActivationContext.mockResolvedValue({
      installation: installation(),
      roots: [{ resourceType: 'REPORT_VERSION', resourceCode: 'sales', originDomain: 'dev', version: 'v2' }],
      routes: routeChoices()
    });
    renderPage();

    expect(await screen.findByText('版本路由 · sales')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'sales' })).toBeInTheDocument();
    expect(screen.getByText('目标绑定和预检')).not.toBeVisible();
    expect(screen.getByText(/通过白名单或灰度验证；验收后正式应用为本地稳定版本/)).toBeVisible();
    expect(screen.getByText('c'.repeat(64))).not.toBeVisible();
    await userEvent.click(screen.getByText('安装详情'));
    expect(screen.getByText('c'.repeat(64))).toBeVisible();
    expect(screen.queryByLabelText('灰度策略 ID')).not.toBeInTheDocument();
  });

  it('shows the report root without mislabeling it as a non-report when route read is unavailable', async () => {
    api.getInstallation.mockResolvedValue(installation());
    api.getActivationContext.mockResolvedValue({
      installation: installation(),
      roots: [{ resourceType: 'REPORT_VERSION', resourceCode: 'sales', originDomain: 'dev', version: 'v2' }],
      routes: []
    });
    renderPage(['metadata-release:installation:read']);

    expect(await screen.findByRole('heading', { name: 'sales' })).toBeVisible();
    expect(screen.getByText('查看报表灰度需要相应权限')).toBeInTheDocument();
    expect(screen.queryByText('该资源无需报表灰度策略')).not.toBeInTheDocument();
  });
});

function showTask(page: ReturnType<typeof taskPage>) {
  taskApi.getAsyncJob.mockResolvedValue(page.items[0]);
  taskApi.listAsyncJobs.mockResolvedValue({ ...page, items: page.items.map(item => ({
    ...item, payload: undefined, steps: undefined, resultPayload: undefined
  })) });
}

function taskPage(planRevision: string, lastError?: string | null) {
  return { items: [{ id: '2104213774460063745', jobId: '2104213774460063745', tenantId: '7',
    executionScope: 'APP', sourceAppId: '2', jobType: 'METADATA_RELEASE_INSTALL',
    bizType: 'METADATA_RELEASE_INSTALLATION', bizId: '701', payload: { planRevision },
    maxAttempts: 3, triggerMode: 'SCHEDULED', priority: 0, status: 'FAILED', attempts: 5,
    progressPercent: 0, progressDescription: '正在执行依赖安装', resultPayload: {}, lastError, createdAt: '2026-09-27T14:17:12Z',
    updatedAt: '2026-09-27T14:20:22Z', versionNo: '6', steps: [] }],
  pageNo: 1, pageSize: 1, total: 1, totalPages: 1, hasNext: false };
}

function installation() {
  return { installationId: '701', bundleId: '703', state: 'READY', planRevision: '4',
    planDigest: 'a'.repeat(64), bindingSetDigest: 'b'.repeat(64), contentDigest: 'c'.repeat(64), versionNo: '5' };
}

function routeChoices() { return [{identity:{scope:'APP',appId:'2',tenantId:null,resourceType:'REPORT_VERSION',resourceKey:'sales'},candidate:{origin:'NATIVE',version:'901',preparation:null}}]; }

function reportContext() {
  return { installation: installation(), environmentRequirements: [],
    roots: [{ resourceType: 'REPORT_VERSION', resourceCode: 'sales', originDomain: 'dev', version: 'v2' }],
    routes: routeChoices() };
}

function renderPage(permissions = ['metadata-release:installation:read', 'metadata:version-route:read'], omit: string[] = []) {
  const me = releaseTestUser(permissions);
  me.dataScopes = me.dataScopes.filter(scope => !omit.includes(scope.resourceCode));
  const auth: PlatformConsoleAuthState = {
    me, sessionVersion: 'session', availableTenants: [],
    permissionsSet: new Set(permissions),
    rolesSet: new Set(), logout: vi.fn(), isInitializing: false, isSwitchingTenant: false,
    isAuthenticated: true, loadAvailableTenants: async () => [],
    switchTenant: async () => undefined, refreshMe: async () => null
  };
  const content = (value: PlatformConsoleAuthState) => <PlatformConsoleAuthProvider auth={value}>
    <MemoryRouter initialEntries={['/platform/metadata-releases/installations/701']}>
      <Routes><Route path="/platform/metadata-releases/installations/:installationId"
        element={<MetadataReleaseDetailPage />} /></Routes>
    </MemoryRouter>
  </PlatformConsoleAuthProvider>;
  const view = render(content(auth));
  return { auth, update: (value: PlatformConsoleAuthState) => view.rerender(content(value)) };
}
