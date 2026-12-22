import { act, cleanup, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { ReportSnapshotList } from './ReportSnapshotList';

describe('ReportSnapshotList', () => {
  afterEach(cleanup);
  it('keeps a read failure visible and retries without showing a false empty state', async () => {
    const user = userEvent.setup();
    const load = vi.fn().mockRejectedValueOnce(new Error('快照接口错误')).mockResolvedValue(emptyResult());
    render(<ReportSnapshotList loadSnapshots={load} />);
    expect(await screen.findByRole('alert')).toHaveTextContent('快照接口错误');
    expect(screen.queryByText('暂无快照记录')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /重\s*试/ }));
    expect(await screen.findByText('暂无快照记录')).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(load).toHaveBeenCalledTimes(2);
  });

  it('keeps the current loader failure when an older owner resolves', async () => {
    let resolveOld!: (page: ReturnType<typeof emptyResult>) => void;
    const oldLoad = vi.fn(() => new Promise<ReturnType<typeof emptyResult>>((resolve) => { resolveOld = resolve; }));
    const currentLoad = vi.fn().mockRejectedValue(new Error('当前读取失败'));
    const view = render(<ReportSnapshotList loadSnapshots={oldLoad} />);
    view.rerender(<ReportSnapshotList loadSnapshots={currentLoad} />);
    expect(await screen.findByRole('alert')).toHaveTextContent('当前读取失败');
    await act(async () => resolveOld(emptyResult()));
    expect(screen.getByRole('alert')).toHaveTextContent('当前读取失败');
    expect(screen.queryByText('暂无快照记录')).not.toBeInTheDocument();
  });

  it('retains report directory failure and retries that directory independently', async () => {
    const user = userEvent.setup();
    const loadOptions = vi.fn().mockRejectedValueOnce(new Error('报表目录接口错误')).mockResolvedValue(emptyResult());
    render(<ReportSnapshotList loadSnapshots={vi.fn().mockResolvedValue(emptyResult())} loadReportOptions={loadOptions} />);
    expect(await screen.findByRole('alert')).toHaveTextContent('报表目录接口错误');
    await user.click(screen.getByRole('button', { name: '重试报表目录' }));
    await waitFor(() => expect(loadOptions).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(screen.queryByRole('alert')).not.toBeInTheDocument());
  });

  it('retains a version directory error and retries the selected string report ID', async () => {
    const user = userEvent.setup();
    const versions = vi.fn().mockRejectedValueOnce(new Error('版本目录接口错误')).mockResolvedValue(emptyResult());
    render(<ReportSnapshotList loadSnapshots={vi.fn().mockResolvedValue(emptyResult())} loadReportOptions={vi.fn().mockResolvedValue({ ...emptyResult(), items: [{ id: '9007199254740993', code: 'one', name: '目标报表', enabled: true, versionNo: '1', createdAt: '', updatedAt: '' }] })} loadVersionOptions={versions} />);
    await user.click(screen.getByLabelText('报表'));
    await user.click(await screen.findByText('目标报表', { selector: '.ant-select-item-option-content' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('版本目录接口错误');
    await user.click(screen.getByRole('button', { name: '重试版本目录' }));
    await waitFor(() => expect(versions).toHaveBeenCalledTimes(2));
    expect(versions).toHaveBeenLastCalledWith('9007199254740993', { pageNo: 1, pageSize: 100 });
    await waitFor(() => expect(screen.queryByRole('alert')).not.toBeInTheDocument());
  });

  it('clears version loading and ignores an old error when the report is cleared', async () => {
    const user = userEvent.setup();
    let reject!: (error: Error) => void;
    const versions = vi.fn(() => new Promise<ReturnType<typeof emptyResult>>((_, rejectPromise) => { reject = rejectPromise; }));
    render(<ReportSnapshotList loadSnapshots={vi.fn().mockResolvedValue(emptyResult())} loadReportOptions={vi.fn().mockResolvedValue({ ...emptyResult(), items: [{ id: '9007199254740993', code: 'one', name: '目标报表', enabled: true, versionNo: '1', createdAt: '', updatedAt: '' }] })} loadVersionOptions={versions} />);
    const report = screen.getByLabelText('报表');
    await user.click(report);
    await user.click(await screen.findByText('目标报表', { selector: '.ant-select-item-option-content' }));
    await waitFor(() => expect(versions).toHaveBeenCalledOnce());
    await user.click(report.closest('.ant-select')!.querySelector('.ant-select-clear')!);
    expect(screen.getByLabelText('版本')).toBeDisabled();
    expect(screen.getByLabelText('版本').closest('.ant-select')).not.toHaveClass('ant-select-loading');
    await act(async () => reject(new Error('已清除报表的旧请求失败')));
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('loads a paged snapshot list', async () => {
    render(<ReportSnapshotList loadSnapshots={vi.fn().mockResolvedValue({
      items: [{ id: '401', executionId: '300', reportDefinitionId: '100', reportVersionId: '201', shared: false, createdAt: '2026-08-23T01:00:00Z', exports: [] }],
      total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false
    })} />);

    expect((await screen.findAllByText('快照 ID')).length).toBeGreaterThan(0);
    expect(screen.getByText('401')).toBeInTheDocument();
  });

  it('opens snapshot result from the snapshot record row', async () => {
    const user = userEvent.setup();
    const onViewResult = vi.fn();
    render(<ReportSnapshotList
      loadSnapshots={vi.fn().mockResolvedValue({
        items: [{
          id: '401',
          executionId: '300',
          reportDefinitionId: '100',
          reportCode: 'monthly-sales',
          reportName: '月度销售报表',
          reportVersionId: '201',
          reportRevisionNo: 2,
          reportVersionStatus: 'PUBLISHED',
          shared: false,
          createdAt: '2026-08-23T01:00:00Z',
          exports: []
        }],
        total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false
      })}
      onViewResult={onViewResult}
    />);

    await user.click(await screen.findByRole('button', { name: '查看结果' }));

    expect(onViewResult).toHaveBeenCalledWith(expect.objectContaining({
      id: '401',
      reportVersionId: '201'
    }));
  });

  it('passes snapshot filters to the list query', async () => {
    const user = userEvent.setup();
    const loadSnapshots = vi.fn().mockResolvedValue({
      items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false
    });
    const loadReportOptions = vi.fn().mockResolvedValue({
      items: [{ id: '100', code: 'monthly-sales', name: '月度销售报表', enabled: true, versionNo: '1', createdAt: '2026-08-23T00:00:00Z', updatedAt: '2026-08-23T00:00:00Z' }],
      total: 1, pageNo: 1, pageSize: 100, totalPages: 1, hasNext: false
    });
    const loadVersionOptions = vi.fn().mockResolvedValue({
      items: [{ id: '201', reportDefinitionId: '100', revisionNo: 2, status: 'PUBLISHED', versionNo: '1', definitionContentDigest: 'abc', validation: null, createdAt: '2026-08-23T00:00:00Z', updatedAt: '2026-08-23T00:00:00Z' }],
      total: 1, pageNo: 1, pageSize: 100, totalPages: 1, hasNext: false
    });
    const view = render(
      <ReportSnapshotList
        loadSnapshots={loadSnapshots}
        loadReportOptions={loadReportOptions}
        loadVersionOptions={loadVersionOptions}
      />
    );

    await user.click(await view.findByLabelText('报表'));
    await user.click(await screen.findByText('月度销售报表'));
    await waitFor(() => expect(loadVersionOptions).toHaveBeenCalledWith('100', expect.objectContaining({ pageNo: 1, pageSize: 100 })));
    await user.click(view.getByLabelText('版本'));
    await user.click(await screen.findByText('版本 2（已发布）'));
    await user.click(view.getByRole('button', { name: /筛\s*选/ }));

    await waitFor(() => expect(loadSnapshots).toHaveBeenLastCalledWith(expect.objectContaining({
      pageNo: 1, pageSize: 20, reportDefinitionId: '100', reportVersionId: '201'
    })));
    expect(loadReportOptions).toHaveBeenCalledWith(expect.objectContaining({ pageNo: 1, pageSize: 100 }));
  });

  it('shows business friendly snapshot detail instead of raw json', async () => {
    const user = userEvent.setup();
    render(<ReportSnapshotList loadSnapshots={vi.fn().mockResolvedValue({
      items: [{
        id: '401',
        executionId: '300',
        reportDefinitionId: '100',
        reportCode: 'monthly-sales',
        reportName: '月度销售报表',
        reportVersionId: '201',
        reportRevisionNo: 2,
        reportVersionStatus: 'PUBLISHED',
        shared: true,
        createdAt: '2026-08-23T01:00:00Z',
        exports: [{ id: '801', format: 'XLSX', status: 'SUCCEEDED', createdAt: '2026-08-23T01:01:00Z', finishedAt: '2026-08-23T01:02:00Z' }]
      }],
      total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false
    })} />);

    await user.click(await screen.findByRole('button', { name: '详情' }));

    expect(screen.getByText('快照详情')).toBeInTheDocument();
    const detail = within(screen.getByRole('dialog'));
    expect(detail.getByText('月度销售报表')).toBeInTheDocument();
    expect(detail.getByText('版本 2（已发布）')).toBeInTheDocument();
    expect(detail.getByText('已共享')).toBeInTheDocument();
    expect(detail.getByText('XLSX / 已完成')).toBeInTheDocument();
    expect(screen.queryByText(/"reportDefinitionId"/)).not.toBeInTheDocument();
  });
});

function emptyResult() { return { items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false }; }
