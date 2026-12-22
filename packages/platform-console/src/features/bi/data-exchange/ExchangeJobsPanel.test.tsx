import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { forwardRef, useImperativeHandle } from 'react';
import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import { clearAuthSession, replaceAuthSession } from '../../../shared/api/authSessionStorage';
import * as api from '../../../shared/api/dataExchangeJobApi';
import { ExchangeJobsPanel } from './ExchangeJobsPanel';

const controls = vi.hoisted(() => ({ valid: true, canWrite: true }));
vi.mock('../../../shared/api/dataExchangeJobApi');
vi.mock('../../permissions/usePermission', () => ({ usePermission: () => controls.canWrite }));
vi.mock('./ExchangeJobDrawer', () => ({ ExchangeJobDrawer: ({ jobId }: { jobId: string }) => <div>accepted {jobId}</div> }));
vi.mock('./ExchangeTemplatePicker', () => ({ ExchangeTemplatePicker: ({ onChange, disabled }: { onChange: (value: unknown) => void; disabled?: boolean }) =>
  <button disabled={disabled} onClick={() => onChange({ id: '51', currentPublishedVersionId: '9007199254740993' })}>选择真实模板</button> }));
vi.mock('../../../shared/ui/JsonEditor/JsonObjectEditor', () => ({ JsonObjectEditor: forwardRef(function JsonEditor(_props, ref) {
  useImperativeHandle(ref, () => ({ validate() { if (!controls.valid) throw new Error('参数格式无效'); return { limit: 2 }; } })); return null;
}) }));
const job: api.ExchangeJob = { jobId: '71', jobType: 'data_exchange_export', bizType: 'data_exchange_template_version', bizId: '51',
  status: 'PENDING', progressPercent: 0, statistics: {}, steps: [] };
beforeEach(() => { vi.resetAllMocks(); controls.valid = true; controls.canWrite = true;
  vi.mocked(api.listExchangeJobs).mockResolvedValue({ items: [], total: 0, pageNo: 1, pageSize: 20, hasNext: false, totalPages: 0 }); });

describe('exchange job acceptance', () => {
  it('locks duplicate submissions and replays the exact command after an uncertain response', async () => {
    let reject!: (reason: Error) => void;
    vi.mocked(api.createExchangeExportJob).mockReturnValueOnce(new Promise((_resolve, failure) => { reject = failure; })).mockResolvedValue(job);
    render(<ExchangeJobsPanel />);
    fireEvent.click(screen.getByRole('button', { name: '新增导出任务' }));
    fireEvent.click(screen.getByRole('button', { name: '选择真实模板' }));
    const create = screen.getByRole('button', { name: '创建交换任务' });
    act(() => { fireEvent.click(create); fireEvent.click(create); });
    await waitFor(() => expect(api.createExchangeExportJob).toHaveBeenCalledTimes(1));
    await act(async () => { reject(new Error('connection lost')); });
    expect(await screen.findByText(/尚未确认任务受理结果/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '新增导出任务' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '选择真实模板' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: '重试同一请求' }));
    expect(await screen.findByText('accepted 71')).toBeInTheDocument();
    const calls = vi.mocked(api.createExchangeExportJob).mock.calls;
    expect(calls[0][0]).toBe('9007199254740993'); expect(calls[0][3]).toBeTruthy(); expect(calls[1]).toEqual(calls[0]);
  });

  it('collapses an unknown submission to check the list and retries only the original request', async () => {
    vi.mocked(api.createExchangeExportJob).mockRejectedValueOnce(new Error('connection lost')).mockResolvedValue(job);
    render(<ExchangeJobsPanel />);
    fireEvent.click(screen.getByRole('button', { name: '新增导出任务' }));
    fireEvent.click(screen.getByRole('button', { name: '选择真实模板' }));
    fireEvent.click(screen.getByRole('button', { name: '创建交换任务' }));
    fireEvent.click(await screen.findByRole('button', { name: '收起并核对任务' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(api.createExchangeExportJob).toHaveBeenCalledTimes(1);
    expect(api.listExchangeJobs).toHaveBeenCalledTimes(2);
    fireEvent.click(screen.getByRole('button', { name: '返回待核对请求' }));
    fireEvent.click(await screen.findByRole('button', { name: '重试同一请求' }));
    expect(await screen.findByText('accepted 71')).toBeVisible();
    const calls = vi.mocked(api.createExchangeExportJob).mock.calls;
    expect(calls[1]).toEqual(calls[0]);
  });

  afterEach(() => { clearAuthSession(); });
  it('restores only the current session’s original command after a reload and never retries automatically', async () => {
    const session = { accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'test-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' };
    replaceAuthSession(session);
    vi.mocked(api.createExchangeExportJob).mockRejectedValue(new Error('connection lost'));
    const first = render(<ExchangeJobsPanel />);
    fireEvent.click(screen.getByRole('button', { name: '新增导出任务' }));
    fireEvent.click(screen.getByRole('button', { name: '选择真实模板' }));
    fireEvent.click(screen.getByRole('button', { name: '创建交换任务' }));
    await screen.findByRole('button', { name: '收起并核对任务' });
    first.unmount();
    const resumed = render(<ExchangeJobsPanel />);
    expect(api.createExchangeExportJob).toHaveBeenCalledTimes(1);
    fireEvent.click(screen.getByRole('button', { name: '返回待核对请求' }));
    fireEvent.click(await screen.findByRole('button', { name: '重试同一请求' }));
    await waitFor(() => expect(api.createExchangeExportJob).toHaveBeenCalledTimes(2));
    const calls = vi.mocked(api.createExchangeExportJob).mock.calls;
    expect(calls[1]).toEqual(calls[0]);
    resumed.unmount();
    replaceAuthSession({ ...session, sessionId: '9002' });
    render(<ExchangeJobsPanel />);
    expect(screen.queryByRole('button', { name: '返回待核对请求' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '新增导出任务' })).toBeEnabled();
  });

  it('allows correction of local validation errors before any request has been sent', async () => {
    controls.valid = false;
    render(<ExchangeJobsPanel />);
    fireEvent.click(screen.getByRole('button', { name: '新增导出任务' }));
    fireEvent.click(screen.getByRole('button', { name: '选择真实模板' }));
    fireEvent.click(screen.getByRole('button', { name: '创建交换任务' }));
    expect(await screen.findByText('参数格式无效')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '选择真实模板' })).toBeEnabled();
    expect(api.createExchangeExportJob).not.toHaveBeenCalled();
  });

  it('shows Chinese main status and outcomes while retaining unknown extension results', async () => {
    vi.mocked(api.listExchangeJobs).mockResolvedValue({ items: [
      { ...job, status: 'FAILED', statistics: { businessOutcome: 'VALIDATION_FAILED' } },
      { ...job, jobId: '72', status: 'SUCCEEDED', statistics: { businessOutcome: 'EXTENSION_RESULT' } }],
      total: 2, pageNo: 1, pageSize: 20, hasNext: false, totalPages: 1 });
    render(<ExchangeJobsPanel />);
    expect(await screen.findByText('执行失败')).toBeInTheDocument();
    expect(screen.getByText('校验未通过')).toBeInTheDocument();
    expect(screen.getByText('已完成')).toBeInTheDocument();
    expect(screen.getByText('EXTENSION_RESULT')).toBeInTheDocument();
  });

  it('shows history without exposing create controls to a reader', async () => {
    controls.canWrite = false;
    render(<ExchangeJobsPanel />);
    await waitFor(() => expect(api.listExchangeJobs).toHaveBeenCalled());
    expect(screen.queryByRole('button', { name: '新增导出任务' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '新增导入任务' })).not.toBeInTheDocument();
  });
});
