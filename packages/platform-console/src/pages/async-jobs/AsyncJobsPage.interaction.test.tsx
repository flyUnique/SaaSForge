import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { MemoryRouter } from 'react-router-dom';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { PlatformConsoleAuthProvider } from '../../features/auth/AuthProvider';
import { ApiError } from '../../shared/api/httpClient';
import { listAsyncJobs, retryAsyncJob, cancelAsyncJob } from '../../shared/api/asyncJobApi';
import type { AsyncJobRecord, AsyncJobSummary } from '../../entities/async-job/types';
import { AsyncJobsPage } from './AsyncJobsPage';

vi.mock('../../shared/api/asyncJobApi', async () => ({ ...await vi.importActual<typeof import('../../shared/api/asyncJobApi')>('../../shared/api/asyncJobApi'), listAsyncJobs: vi.fn(), retryAsyncJob: vi.fn(), cancelAsyncJob: vi.fn() }));
const record: AsyncJobRecord & AsyncJobSummary = { canRetry: false, canCancel: true, id: '301', payload: {}, resultPayload: {}, jobId: '301', tenantId: '10', jobType: 'task', executionScope: 'APP', sourceAppId: '2', maxAttempts: 3, triggerMode: 'SCHEDULED', priority: 0, status: 'RUNNING', attempts: 1, progressPercent: 0, createdAt: '2026-10-01T00:00:00Z', updatedAt: '2026-10-01T00:00:00Z', versionNo: '1', steps: [] };
function setup() {
  vi.mocked(listAsyncJobs).mockImplementation(async query => ({ items: [record], total: 40, pageNo: query.pageNo, pageSize: query.pageSize, totalPages: 2, hasNext: query.pageNo === 1 }));
  renderWithDesign(<MemoryRouter><PlatformConsoleAuthProvider auth={{ me: null, sessionVersion: 'job-test', availableTenants: [], permissionsSet: new Set(['async-task:job:cancel', 'async-task:job:retry']), rolesSet: new Set(), logout: vi.fn(), isInitializing: false, isSwitchingTenant: false, isAuthenticated: true, loadAvailableTenants: async () => [], switchTenant: async () => undefined, refreshMe: async () => null }}><AsyncJobsPage /></PlatformConsoleAuthProvider></MemoryRouter>);
}

describe('job interaction lifecycle', () => {
  it('renders retryable load failure without an empty-success table', async () => {
    setup();
    await screen.findByText('301');
    vi.mocked(listAsyncJobs).mockRejectedValueOnce(new Error('503'));
    fireEvent.click(screen.getByRole('button', { name: /重\s*置/ }));
    await screen.findByText('任务列表加载失败');
    expect(screen.queryByText('暂无数据')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: /重\s*试/ })).toBeInTheDocument();
  });
  it('resets named filters and pagination to the first page', async () => {
    setup();
    await screen.findByText('301');
    fireEvent.click(screen.getByTitle('2'));
    await waitFor(() => expect(listAsyncJobs).toHaveBeenLastCalledWith(expect.objectContaining({ pageNo: 2 })));
    fireEvent.change(screen.getByRole('textbox', { name: '任务类型' }), { target: { value: 'filtered' } });
    fireEvent.click(screen.getByRole('button', { name: /查\s*询/ }));
    await waitFor(() => expect(listAsyncJobs).toHaveBeenLastCalledWith(expect.objectContaining({ pageNo: 1, jobType: 'filtered' })));
    fireEvent.click(screen.getByTitle('2'));
    await waitFor(() => expect(listAsyncJobs).toHaveBeenLastCalledWith(expect.objectContaining({ pageNo: 2 })));
    fireEvent.click(screen.getByRole('button', { name: /重\s*置/ }));
    await waitFor(() => expect(listAsyncJobs).toHaveBeenLastCalledWith({ pageNo: 1, pageSize: 20 }));
    expect(screen.getByRole('textbox', { name: '任务类型' })).toHaveValue('');
  });
  it('recovers the last nonempty page and keeps filters after a retry', async () => {
    let retried = false;
    const failure = { ...record, status: 'FAILED' as const, canCancel: false, canRetry: true };
    vi.mocked(listAsyncJobs).mockImplementationOnce(async query => ({
      ...query, items: [failure], total: 21, totalPages: 2, hasNext: true
    }));
    setup();
    await screen.findByText('301');
    vi.mocked(listAsyncJobs).mockImplementation(async query => ({
      ...query, items: query.pageNo === 2 && retried ? [] : [query.pageNo === 2 ? { ...failure, id: '302', jobId: '302' } : failure],
      total: retried ? 20 : 21, totalPages: retried ? 1 : 2, hasNext: query.pageNo === 1 && !retried
    }));
    vi.mocked(retryAsyncJob).mockImplementationOnce(async id => {
      retried = true;
      return { ...record, jobId: id, status: 'PENDING' };
    });
    fireEvent.change(screen.getByRole('textbox', { name: '任务类型' }), { target: { value: 'task' } });
    fireEvent.click(screen.getByRole('button', { name: /查\s*询/ }));
    await waitFor(() => expect(listAsyncJobs).toHaveBeenLastCalledWith(expect.objectContaining({ jobType: 'task' })));
    fireEvent.click(await screen.findByTitle('2'));
    await screen.findByText('302');
    const retry = screen.getByRole('button', { name: '重试' });
    retry.focus();
    fireEvent.click(retry);
    await waitFor(() => expect(retryAsyncJob).toHaveBeenCalledWith('302'));
    expect(await screen.findByText('301')).toBeVisible();
    expect(listAsyncJobs).toHaveBeenLastCalledWith({ pageNo: 1, pageSize: 20, jobType: 'task' });
    await waitFor(() => expect(screen.getByRole('region', { name: '异步任务' })).toHaveFocus());
  });

  it('reloads the visible query when an earlier retry completes after a search', async () => {
    let finish!: (value: AsyncJobRecord) => void;
    vi.mocked(listAsyncJobs).mockResolvedValueOnce({
      items: [{ ...record, status: 'FAILED', canRetry: true, canCancel: false }],
      total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false
    });
    vi.mocked(retryAsyncJob).mockReturnValueOnce(new Promise(resolve => { finish = resolve; }));
    setup();
    fireEvent.click(await screen.findByRole('button', { name: '重试' }));
    await waitFor(() => expect(retryAsyncJob).toHaveBeenCalledWith('301'));
    const field = screen.getByRole('textbox', { name: '任务类型' });
    fireEvent.change(field, { target: { value: 'active' } });
    fireEvent.click(screen.getByRole('button', { name: /查\s*询/ }));
    await waitFor(() => expect(listAsyncJobs).toHaveBeenLastCalledWith(expect.objectContaining({ jobType: 'active' })));
    field.focus();
    vi.mocked(listAsyncJobs).mockClear();
    finish(record);
    await waitFor(() => expect(listAsyncJobs).toHaveBeenCalled());
    expect(listAsyncJobs).toHaveBeenLastCalledWith({ pageNo: 1, pageSize: 20, jobType: 'active' });
    expect(field).toHaveFocus();
  });

  it('clears the applied filters from a no-match result', async () => {
    setup();
    await screen.findByText('301');
    vi.mocked(listAsyncJobs).mockResolvedValueOnce({ items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false });
    const type = screen.getByRole('textbox', { name: '任务类型' });
    fireEvent.change(type, { target: { value: 'filtered' } });
    fireEvent.click(screen.getByRole('button', { name: /查\s*询/ }));

    expect(await screen.findByText('没有符合筛选条件的记录')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '清除筛选' }));

    expect(await screen.findByText('301')).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: '任务类型' })).toHaveValue('');
    expect(listAsyncJobs).toHaveBeenLastCalledWith({ pageNo: 1, pageSize: 20 });
  });

  it.each(['RUNNING', 'CANCELLED'] as const)('uses the cancellation receipt and reloaded %s state', async status => {
    const receipt = { ...record, status, canCancel: false, cancellationRequestedAt: '2026-10-01T00:00:01Z', versionNo: '2' };
    vi.mocked(cancelAsyncJob).mockResolvedValueOnce(receipt);
    setup();
    fireEvent.click(await screen.findByRole('button', { name: '取消' }));
    vi.mocked(listAsyncJobs).mockResolvedValue({ items: [receipt], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
    fireEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: /确认取消/ }));
    expect(await screen.findByText(status === 'RUNNING' ? '已申请取消，等待任务停止' : '已取消任务')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: /重\s*置/ }));
    expect(await screen.findByText(status === 'RUNNING' ? '等待停止' : '已取消')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '取消' })).not.toBeInTheDocument();
    if (status === 'RUNNING') expect(screen.queryByText('已取消任务')).not.toBeInTheDocument();
    vi.mocked(cancelAsyncJob).mockClear();
  });

  it('keeps a cancellation receipt while the list still serves an older job version', async () => {
    vi.mocked(cancelAsyncJob).mockResolvedValueOnce({
      ...record, status: 'RUNNING', cancellationRequestedAt: '2026-10-01T00:00:01Z', versionNo: '2'
    });
    setup();
    fireEvent.click(await screen.findByRole('button', { name: '取消' }));
    const dialog = await screen.findByRole('dialog');
    fireEvent.click(within(dialog).getByRole('button', { name: '确认取消' }));
    await waitFor(() => expect(dialog).not.toBeInTheDocument());
    expect(await screen.findByText('等待停止')).toBeVisible();
    expect(screen.queryByRole('button', { name: '取消' })).not.toBeInTheDocument();
    vi.mocked(listAsyncJobs).mockResolvedValueOnce({
      items: [{ ...record, status: 'CANCELLED', canCancel: false, versionNo: '3' }],
      total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false
    });
    fireEvent.click(screen.getByRole('button', { name: '刷新' }));
    expect(await screen.findByText('已取消')).toBeVisible();
  });

  it('restores a previously requested cancellation from the server on first render', async () => {
    const waiting = { ...record, cancellationRequestedAt: '2026-10-01 08:10:00' };
    vi.mocked(listAsyncJobs).mockResolvedValueOnce({ items: [waiting], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
    setup();
    expect(await screen.findByText('等待停止')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '取消' })).not.toBeInTheDocument();
  });

  it('shows the final status and prevents resubmission when a task completes before cancellation', async () => {
    vi.mocked(cancelAsyncJob).mockRejectedValueOnce(new ApiError('validation', 'changed', 409));
    setup();
    fireEvent.click(await screen.findByRole('button', { name: '取消' }));
    vi.mocked(listAsyncJobs).mockResolvedValueOnce({ items: [{ ...record, status: 'SUCCEEDED', canCancel: false }], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
    const dialog = await screen.findByRole('dialog');
    const confirm = within(dialog).getByRole('button', { name: '确认取消' });
    fireEvent.click(confirm);
    expect(await within(dialog).findByText(/任务状态已变化/)).toBeInTheDocument();
    expect(confirm).toBeDisabled();
    expect(await screen.findByText('成功')).toBeInTheDocument();
    expect(screen.queryByText('已取消任务')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '取消' })).not.toBeInTheDocument();
    vi.mocked(cancelAsyncJob).mockClear();
  });

  it('keeps a rejected cancellation confirmation open and allows safe cancellation', async () => {
    vi.mocked(cancelAsyncJob).mockRejectedValue(new Error('unavailable'));
    setup();
    fireEvent.click(await screen.findByRole('button', { name: '取消' }));
    const dialog = await screen.findByRole('dialog');
    expect(cancelAsyncJob).not.toHaveBeenCalled();
    fireEvent.click(within(dialog).getByRole('button', { name: /确认取消/ }));
    await waitFor(() => expect(cancelAsyncJob).toHaveBeenCalledTimes(1));
    expect(await within(dialog).findByRole('alert')).toBeInTheDocument();
    fireEvent.click(within(dialog).getByRole('button', { name: /保留任务/ }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  });
});
