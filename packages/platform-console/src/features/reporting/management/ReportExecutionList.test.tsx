import { act, cleanup, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { ReportExecutionList } from './ReportExecutionList';

describe('ReportExecutionList', () => {
  afterEach(cleanup);
  it('keeps a read failure visible and retries without showing a false empty state', async () => {
    const user = userEvent.setup();
    const load = vi.fn().mockRejectedValueOnce(new Error('执行接口错误')).mockResolvedValue(emptyResult());
    render(<ReportExecutionList loadExecutions={load} />);
    expect(await screen.findByRole('alert')).toHaveTextContent('执行接口错误');
    expect(screen.queryByText('暂无执行记录')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /重\s*试/ }));
    expect(await screen.findByText('暂无执行记录')).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(load).toHaveBeenCalledTimes(2);
  });

  it('keeps the current loader failure when an older owner resolves', async () => {
    let resolveOld!: (page: ReturnType<typeof emptyResult>) => void;
    const oldLoad = vi.fn(() => new Promise<ReturnType<typeof emptyResult>>((resolve) => { resolveOld = resolve; }));
    const currentLoad = vi.fn().mockRejectedValue(new Error('当前读取失败'));
    const view = render(<ReportExecutionList loadExecutions={oldLoad} />);
    view.rerender(<ReportExecutionList loadExecutions={currentLoad} />);
    expect(await screen.findByRole('alert')).toHaveTextContent('当前读取失败');
    await act(async () => resolveOld(emptyResult()));
    expect(screen.getByRole('alert')).toHaveTextContent('当前读取失败');
    expect(screen.queryByText('暂无执行记录')).not.toBeInTheDocument();
  });

  it('retains report directory failure and retries that directory independently', async () => {
    const user = userEvent.setup();
    const loadOptions = vi.fn().mockRejectedValueOnce(new Error('报表目录接口错误')).mockResolvedValue(emptyResult());
    render(<ReportExecutionList loadExecutions={vi.fn().mockResolvedValue(emptyResult())} loadReportOptions={loadOptions} />);
    expect(await screen.findByRole('alert')).toHaveTextContent('报表目录接口错误');
    await user.click(screen.getByRole('button', { name: '重试报表目录' }));
    await waitFor(() => expect(loadOptions).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(screen.queryByRole('alert')).not.toBeInTheDocument());
  });

  it('retains a requester directory error and retries the latest keyword', async () => {
    const user = userEvent.setup();
    const loadOptions = vi.fn().mockResolvedValueOnce([]).mockRejectedValueOnce(new Error('请求人目录接口错误')).mockResolvedValue([]);
    render(<ReportExecutionList loadExecutions={vi.fn().mockResolvedValue(emptyResult())} loadRequesterOptions={loadOptions} />);
    await waitFor(() => expect(loadOptions).toHaveBeenCalledOnce());
    await user.type(screen.getByLabelText('请求人'), '张');
    expect(await screen.findByRole('alert')).toHaveTextContent('请求人目录接口错误');
    await user.click(screen.getByRole('button', { name: '重试请求人目录' }));
    await waitFor(() => expect(loadOptions).toHaveBeenCalledTimes(3));
    expect(loadOptions).toHaveBeenLastCalledWith({ keyword: '张' });
    await waitFor(() => expect(screen.queryByRole('alert')).not.toBeInTheDocument());
  });

  it('ignores an old requester failure after a newer keyword result', async () => {
    const user = userEvent.setup();
    let reject!: (error: Error) => void;
    const loadOptions = vi.fn((query: { keyword?: string }) => query.keyword
      ? Promise.resolve([{ requesterId: '9007199254740993', displayName: '张三' }])
      : new Promise<{ requesterId: string; displayName: string }[]>((_, rejectPromise) => { reject = rejectPromise; }));
    render(<ReportExecutionList loadExecutions={vi.fn().mockResolvedValue(emptyResult())} loadRequesterOptions={loadOptions} />);
    await user.type(screen.getByLabelText('请求人'), '张');
    expect(await screen.findByText('张三', { selector: '.ant-select-item-option-content' })).toBeInTheDocument();
    await act(async () => reject(new Error('旧关键字失败')));
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(screen.getByText('张三', { selector: '.ant-select-item-option-content' })).toBeInTheDocument();
  });

  it('loads a paged execution list', async () => {
    render(<ReportExecutionList loadExecutions={vi.fn().mockResolvedValue({
      items: [{ id: '501', reportDefinitionId: '100', reportVersionId: '201', asyncJobId: '700', requestedBy: '1001', triggerType: 'API', status: 'SUCCEEDED', errorCode: null, errorMessage: null, submittedAt: '2026-08-23T01:00:00Z', startedAt: null, finishedAt: null, snapshotId: '401', versionNo: '0' }],
      total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false
    })} />);

    expect((await screen.findAllByText('执行 ID')).length).toBeGreaterThan(0);
    expect(await screen.findByText('501')).toBeInTheDocument();
  });

  it('passes execution filters to the list query', async () => {
    const user = userEvent.setup();
    const loadExecutions = vi.fn().mockResolvedValue({
      items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false
    });
    const loadReportOptions = vi.fn().mockResolvedValue({
      items: [{ id: '100', code: 'monthly-sales', name: '月度销售报表', enabled: true, versionNo: '1', createdAt: '2026-08-23T00:00:00Z', updatedAt: '2026-08-23T00:00:00Z' }],
      total: 1, pageNo: 1, pageSize: 100, totalPages: 1, hasNext: false
    });
    const loadRequesterOptions = vi.fn().mockResolvedValue([
      { requesterId: '1001', username: 'zhangsan', displayName: '张三' }
    ]);
    const view = render(
      <ReportExecutionList
        loadExecutions={loadExecutions}
        loadReportOptions={loadReportOptions}
        loadRequesterOptions={loadRequesterOptions}
      />
    );

    await user.click(await view.findByLabelText('报表'));
    await user.click(await screen.findByText('月度销售报表'));
    await user.click(view.getByLabelText('请求人'));
    await user.click(await screen.findByText('张三'));
    await user.type(view.getByLabelText('追踪 ID'), 'trace-1');
    await user.click(view.getByRole('button', { name: /筛\s*选/ }));

    await waitFor(() => expect(loadExecutions).toHaveBeenLastCalledWith(expect.objectContaining({
      pageNo: 1, pageSize: 20, reportDefinitionId: '100', requesterId: '1001', traceId: 'trace-1'
    })));
    expect(loadReportOptions).toHaveBeenCalledWith(expect.objectContaining({ pageNo: 1, pageSize: 100 }));
    expect(loadRequesterOptions).toHaveBeenCalled();
  });

  it('shows business friendly execution detail instead of raw json', async () => {
    const user = userEvent.setup();
    render(<ReportExecutionList loadExecutions={vi.fn().mockResolvedValue({
      items: [{
        id: '501',
        reportDefinitionId: '100',
        reportCode: 'monthly-sales',
        reportName: '月度销售报表',
        reportVersionId: '201',
        asyncJobId: '700',
        requestedBy: '1001',
        requesterUsername: 'zhangsan',
        requesterDisplayName: '张三',
        triggerType: 'API',
        status: 'FAILED',
        errorCode: 'REPORT_DATASET_FAILED',
        errorMessage: '数据集读取失败',
        submittedAt: '2026-08-23T01:00:00Z',
        startedAt: '2026-08-23T01:00:01Z',
        finishedAt: '2026-08-23T01:00:02Z',
        snapshotId: null,
        versionNo: '0'
      }],
      total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false
    })} />);

    await user.click(await screen.findByRole('button', { name: '详情' }));

    expect(screen.getByText('执行详情')).toBeInTheDocument();
    const detail = within(screen.getByRole('dialog'));
    expect(detail.getByText('月度销售报表')).toBeInTheDocument();
    expect(detail.getByText('页面/API 提交')).toBeInTheDocument();
    expect(detail.getByText('执行失败')).toBeInTheDocument();
    expect(detail.getByText('数据集读取失败')).toBeInTheDocument();
    expect(screen.queryByText(/"reportDefinitionId"/)).not.toBeInTheDocument();
  });
});

function emptyResult() { return { items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false }; }
