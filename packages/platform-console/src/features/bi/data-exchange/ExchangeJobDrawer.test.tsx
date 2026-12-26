import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import * as api from '../../../shared/api/dataExchangeJobApi';
import { ExchangeJobDrawer } from './ExchangeJobDrawer';

vi.mock('../../../shared/api/dataExchangeJobApi');
vi.mock('../../permissions/usePermission', () => ({ usePermission: () => true }));
const job: api.ExchangeJob = { jobId: '9007199254740993', jobType: 'data_exchange_import', bizType: 'data_exchange_template_version',
  bizId: '51', status: 'WAITING_INPUT', progressPercent: 0, progressDescription: 'waiting for import source', statistics: {}, steps: [] };
beforeEach(() => { vi.resetAllMocks(); vi.mocked(api.getExchangeJob).mockResolvedValue(job); });

describe('exchange job interactions', () => {
  it('uploads against the real job binding and starts validation only when explicitly requested', async () => {
    const user = userEvent.setup();
    vi.mocked(api.uploadExchangeImportSource).mockResolvedValue();
    vi.mocked(api.startExchangeImportValidation).mockResolvedValue({ ...job, status: 'PENDING' });
    const { container } = render(<ExchangeJobDrawer jobId={job.jobId} onClose={vi.fn()} onChanged={vi.fn()} />);
    await screen.findByRole('button', { name: '选择导入源文件' });
    const file = new File(['workbook'], 'source.xlsx', { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' });
    await user.upload(container.ownerDocument.querySelector('input[type=file]') as HTMLInputElement, file);
    await user.click(screen.getByRole('button', { name: '上传导入源文件' }));
    expect(await screen.findByText('源文件已上传，可开始校验')).toBeInTheDocument();
    expect(api.uploadExchangeImportSource).toHaveBeenCalledWith(job.jobId, file, expect.any(AbortSignal));
    expect(api.startExchangeImportValidation).not.toHaveBeenCalled();
    await user.click(screen.getByRole('button', { name: '开始校验' }));
    expect(await screen.findByText('已提交校验任务')).toBeInTheDocument();
    expect(within(screen.getByRole('dialog')).queryByText('已提交校验任务')).not.toBeInTheDocument();
  });

  it('keeps reload separate from file validation and clears dirty state on removal', async () => {
    const user = userEvent.setup();
    const close = vi.fn();
    vi.mocked(api.getExchangeJob).mockRejectedValueOnce(new Error('加载任务失败'));
    render(<ExchangeJobDrawer jobId={job.jobId} onClose={close} onChanged={vi.fn()} />);
    await user.click(await screen.findByRole('button', { name: '重试加载' }));
    const upload = await screen.findByRole('button', { name: '上传导入源文件' });
    const source = () => document.querySelector('input[type=file]') as HTMLInputElement;
    await user.upload(source(), new File([], 'empty.xlsx'));
    expect(await screen.findByText(/文件不能为空/)).toBeVisible();
    expect(screen.queryByRole('button', { name: '重试加载' })).not.toBeInTheDocument();
    expect(upload).toBeDisabled();
    await user.upload(source(), new File(['new workbook'], 'orders.xlsx'));
    await waitFor(() => expect(upload).toBeEnabled());
    expect(screen.queryByText(/文件不能为空/)).not.toBeInTheDocument();
    await user.click(await screen.findByTitle(/remove file|删除文件/i));
    await waitFor(() => expect(upload).toBeDisabled());
    await user.click(screen.getByRole('button', { name: '关闭任务详情' }));
    expect(close).toHaveBeenCalledOnce();
  });

  it('requires explicit confirmation after completed validation and prevents source replacement', async () => {
    const user = userEvent.setup();
    const waiting = { ...job, progressDescription: 'waiting for import confirmation', steps: [
      { stepName: 'validate:template', status: 'SUCCEEDED', statistics: {} },
      { stepName: 'validate:rows', status: 'SUCCEEDED', statistics: {} }] } as api.ExchangeJob;
    vi.mocked(api.getExchangeJob).mockResolvedValue(waiting);
    vi.mocked(api.confirmExchangeImport).mockResolvedValue({ ...waiting, status: 'PENDING' });
    render(<ExchangeJobDrawer jobId={job.jobId} onClose={vi.fn()} onChanged={vi.fn()} />);
    await user.click(await screen.findByRole('button', { name: '确认执行导入' }));
    expect(api.confirmExchangeImport).not.toHaveBeenCalled();
    expect(screen.queryByRole('button', { name: '选择导入源文件' })).not.toBeInTheDocument();
    await user.click(await screen.findByRole('button', { name: /^取\s*消$/ }));
    expect(api.confirmExchangeImport).not.toHaveBeenCalled();
    await user.click(screen.getByRole('button', { name: '确认执行导入' }));
    await user.click(await screen.findByRole('button', { name: '确认导入' }));
    await waitFor(() => expect(api.confirmExchangeImport).toHaveBeenCalledTimes(1));
  });

  it.each(['confirm', 'cancel'] as const)('keeps the %s dialog pending and retryable until the actual request succeeds', async action => {
    const waiting: api.ExchangeJob = { ...job, progressDescription: 'waiting for import confirmation', steps: [
      { stepName: 'validate:template', status: 'SUCCEEDED', statistics: {} },
      { stepName: 'validate:rows', status: 'SUCCEEDED', statistics: {} }] };
    vi.mocked(api.getExchangeJob).mockResolvedValue(waiting);
    const request = action === 'confirm' ? api.confirmExchangeImport : api.cancelExchangeJob;
    let reject!: (reason: Error) => void;
    let finish!: (value: api.ExchangeJob) => void;
    vi.mocked(request).mockReturnValueOnce(new Promise((_resolve, fail) => { reject = fail; }))
      .mockReturnValueOnce(new Promise(resolve => { finish = resolve; }));
    const onClose = vi.fn();
    const changed = vi.fn();
    render(<ExchangeJobDrawer jobId={job.jobId} onClose={onClose} onChanged={changed} />);
    fireEvent.click(await screen.findByRole('button', { name: action === 'confirm' ? '确认执行导入' : '取消任务' }));
    const title = action === 'confirm' ? '确认执行导入？' : '取消交换任务？';
    const dialog = await screen.findByRole('dialog', { name: title });
    await waitFor(() => expect(dialog).toBeVisible());
    const submit = within(dialog).getByRole('button', { name: action === 'confirm' ? '确认导入' : '取消任务' });
    act(() => { fireEvent.click(submit); fireEvent.click(submit); });
    await waitFor(() => expect(request).toHaveBeenCalledTimes(1));
    expect(within(dialog).getByRole('button', { name: /^取\s*消$/ })).toBeDisabled();
    expect(screen.getByRole('button', { name: '关闭任务详情' })).toBeDisabled();
    fireEvent.keyDown(dialog, { key: 'Escape', keyCode: 27 });
    expect(dialog).toBeVisible();
    expect(onClose).not.toHaveBeenCalled();
    expect(changed).not.toHaveBeenCalled();

    await act(async () => { reject(new Error('request rejected')); });
    expect(await within(dialog).findByText('操作失败，请重试')).toBeInTheDocument();
    expect(dialog).toBeVisible();
    expect(changed).not.toHaveBeenCalled();
    expect(within(dialog).getByRole('button', { name: /^取\s*消$/ })).toBeEnabled();
    fireEvent.click(submit);
    await waitFor(() => expect(request).toHaveBeenCalledTimes(2));
    await act(async () => { finish({ ...waiting, status: action === 'confirm' ? 'PENDING' : 'CANCELLED' }); });
    await waitFor(() => expect(changed).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(screen.queryByRole('dialog', { name: title })).not.toBeInTheDocument());
  });

  it('shows Chinese lifecycle and known business result labels', async () => {
    vi.mocked(api.getExchangeJob).mockResolvedValue({ ...job, status: 'SUCCEEDED', statistics: { businessOutcome: 'EXPORTED' } });
    render(<ExchangeJobDrawer jobId={job.jobId} onClose={vi.fn()} onChanged={vi.fn()} />);
    expect(await screen.findByText('已完成')).toBeInTheDocument();
    expect(screen.getByText('已导出')).toBeInTheDocument();
  });

  it('does not show validation failure as business success even when the task lifecycle succeeded', async () => {
    vi.mocked(api.getExchangeJob).mockResolvedValue({ ...job, status: 'SUCCEEDED', progressPercent: 100,
      statistics: { businessOutcome: 'VALIDATION_FAILED', validRows: 0, errorCount: 1 } });
    render(<ExchangeJobDrawer jobId={job.jobId} onClose={vi.fn()} onChanged={vi.fn()} />);
    expect(await screen.findByText('导入校验失败，业务数据未提交。请下载错误报告并处理后重新发起导入。')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '确认执行导入' })).not.toBeInTheDocument();
  });

  it('refreshes the list when reloading observes a new outcome, without replaying an unchanged result', async () => {
    const changed = vi.fn();
    vi.mocked(api.getExchangeJob).mockResolvedValueOnce({ ...job, status: 'RUNNING' })
      .mockResolvedValue({ ...job, status: 'SUCCEEDED', progressPercent: 100, statistics: { businessOutcome: 'VALIDATION_FAILED' } });
    render(<ExchangeJobDrawer jobId={job.jobId} onClose={vi.fn()} onChanged={changed} />);
    expect(await screen.findByText('执行中')).toBeInTheDocument();
    expect(changed).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '刷新任务' }));
    expect(await screen.findByText('校验未通过')).toBeInTheDocument();
    expect(changed).toHaveBeenCalledTimes(1);
    fireEvent.click(screen.getByRole('button', { name: '刷新任务' }));
    await waitFor(() => expect(api.getExchangeJob).toHaveBeenCalledTimes(3));
    expect(changed).toHaveBeenCalledTimes(1);
  });

  it('does not apply a late mutation to a replacement drawer', async () => {
    let finish!: (value: api.ExchangeJob) => void;
    vi.mocked(api.getExchangeJob).mockResolvedValue({ ...job, status: 'FAILED' });
    vi.mocked(api.retryExchangeJob).mockReturnValue(new Promise(resolve => { finish = resolve; }));
    const changed = vi.fn();
    const view = render(<ExchangeJobDrawer key="old" jobId={job.jobId} onClose={vi.fn()} onChanged={changed} />);
    fireEvent.click(await screen.findByRole('button', { name: '重试任务' }));
    await waitFor(() => expect(api.retryExchangeJob).toHaveBeenCalledTimes(1));
    const next = { ...job, jobId: '9007199254740994' };
    vi.mocked(api.getExchangeJob).mockResolvedValue(next);
    view.rerender(<ExchangeJobDrawer key="new" jobId={next.jobId} onClose={vi.fn()} onChanged={changed} />);
    await screen.findByText(`交换任务 · ${next.jobId}`);
    await act(async () => { finish({ ...job, status: 'PENDING' }); });
    expect(changed).not.toHaveBeenCalled();
    expect(screen.getByText(`交换任务 · ${next.jobId}`)).toBeInTheDocument();
  });
});
