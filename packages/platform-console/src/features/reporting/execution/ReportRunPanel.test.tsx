import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { ReportDefinitionPayload } from '../../../entities/reporting/definitionTypes';
import type { ReportExecutionView } from '../../../entities/reporting/executionTypes';
import { ApiError } from '../../../shared/api/httpClient';
import { reportingApi } from '../../../shared/api/reportingApi';
import { ReportRunPanel } from './ReportRunPanel';

describe('ReportRunPanel', () => {
  afterEach(() => { cleanup(); vi.useRealTimers(); vi.restoreAllMocks(); });

  it('focuses a missing field, submits from the keyboard and flags changed parameters without rerunning', async () => {
    const submit = vi.spyOn(reportingApi, 'submitExecution').mockResolvedValue(execution('SUCCEEDED', true));
    render(<ReportRunPanel reportCode="test" definition={{ ...definition(), parameters: [
      { parameterKey: 'query', valueType: 'TEXT', required: false },
      { parameterKey: 'region', valueType: 'TEXT', required: true },
      { parameterKey: 'site', valueType: 'TEXT', required: true }
    ] }} lockedParameterKeys={['site']} initialParameters={{ site: { type: 'TEXT', value: '上海' } }} />);
    const field = screen.getByRole('textbox', { name: 'region' });
    fireEvent.click(screen.getByRole('button', { name: '运行报表' }));
    expect(field).toHaveFocus();
    fireEvent.change(field, { target: { value: '华东' } });
    fireEvent.keyDown(field, { key: 'Enter', keyCode: 13 });
    await screen.findByText('执行成功');
    fireEvent.change(field, { target: { value: '华南' } });
    expect(screen.getByText(/当前结果仍为上次运行的快照/)).toBeVisible();
    const restore = screen.getByRole('button', { name: '恢复提交参数' });
    restore.focus();
    fireEvent.click(restore);
    expect(field).toHaveFocus();
    expect(field).toHaveValue('华东');
    expect(screen.queryByText(/当前结果仍为上次运行的快照/)).toBeNull();
    const reset = screen.getByRole('button', { name: '重置参数' });
    reset.focus();
    fireEvent.click(reset);
    expect(field).toHaveFocus();
    expect(field).toHaveValue('');
    expect(screen.getByLabelText('site')).toHaveValue('上海');
    expect(screen.getByLabelText('site')).toBeDisabled();
    expect(submit).toHaveBeenCalledOnce();
  });

  it.each(['NUMBER', 'BOOLEAN'] as const)('rejects an empty required %s instead of silently supplying a value', async (valueType) => {
    const submit = vi.spyOn(reportingApi, 'submitExecution').mockResolvedValue(execution('SUCCEEDED', true));
    render(<ReportRunPanel reportCode="test" definition={{ ...definition(), parameters: [{ parameterKey: 'required', valueType, required: true }] }} />);
    fireEvent.click(screen.getByRole('button', { name: '运行报表' }));
    await act(async () => {});
    expect(submit).not.toHaveBeenCalled();
    expect(screen.getByText(/请输入.*required|请选择.*required/)).toBeInTheDocument();
  });

  it.each([403, 404])('stops automatically after a definitive %i status error', async (status) => {
    vi.useFakeTimers();
    vi.spyOn(reportingApi, 'submitExecution').mockResolvedValue(execution('QUEUED', false));
    const read = vi.spyOn(reportingApi, 'getExecution').mockRejectedValue(new ApiError(status === 403 ? 'permission' : 'server', 'unavailable', status));
    render(<ReportRunPanel reportCode="test" definition={{ ...definition(), parameters: [] }} pollIntervalMs={10} />);
    fireEvent.click(screen.getByRole('button', { name: '运行报表' }));
    await act(async () => {});
    await act(async () => { await vi.advanceTimersByTimeAsync(10); });
    await act(async () => { await vi.advanceTimersByTimeAsync(60000); });
    expect(read).toHaveBeenCalledOnce();
    expect(screen.getByText(status === 403 ? /无权查看执行状态/ : /执行记录不存在/)).toBeInTheDocument();
  });

  it('submits without polling or offering cancellation when only run is available', async () => {
    vi.useFakeTimers();
    vi.spyOn(reportingApi, 'submitExecution').mockResolvedValue(execution('QUEUED', false));
    const read = vi.spyOn(reportingApi, 'getExecution');
    render(<ReportRunPanel reportCode="test" definition={{ ...definition(), parameters: [] }} canReadExecution={false} canCancelExecution={false} pollIntervalMs={10} />);
    fireEvent.click(screen.getByRole('button', { name: '运行报表' }));
    await act(async () => {});
    await act(async () => { await vi.advanceTimersByTimeAsync(60000); });
    expect(read).not.toHaveBeenCalled();
    expect(screen.getByText(/已提交.*无权查看执行状态/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '取消执行' })).not.toBeInTheDocument();
  });

  it('discards an in-flight status response if the viewer loses read access', async () => {
    vi.useFakeTimers();
    const opened = vi.fn();
    let finish!: (value: ReportExecutionView) => void;
    vi.spyOn(reportingApi, 'submitExecution').mockResolvedValue(execution('QUEUED', false));
    const read = vi.spyOn(reportingApi, 'getExecution').mockImplementation(() => new Promise<ReportExecutionView>(resolve => { finish = resolve; }));
    const props = { reportCode: 'test', definition: { ...definition(), parameters: [] }, onSnapshotAvailable: opened, pollIntervalMs: 10 };
    const view = render(<ReportRunPanel {...props} canReadExecution canCancelExecution={false} />);
    fireEvent.click(screen.getByRole('button', { name: '运行报表' }));
    await act(async () => {});
    await act(async () => { await vi.advanceTimersByTimeAsync(10); });
    view.rerender(<ReportRunPanel {...props} canReadExecution={false} canCancelExecution={false} />);
    await act(async () => { finish(execution('SUCCEEDED', true)); });
    await act(async () => { await vi.advanceTimersByTimeAsync(60000); });
    expect(read).toHaveBeenCalledOnce();
    expect(opened).not.toHaveBeenCalled();
    expect(screen.getByText(/无权查看执行状态/)).toBeVisible();
  });

  it('bounds transient failures and retries status without another submission', async () => {
    vi.useFakeTimers();
    const submit = vi.spyOn(reportingApi, 'submitExecution').mockResolvedValue(execution('QUEUED', false));
    const read = vi.spyOn(reportingApi, 'getExecution').mockRejectedValue(new ApiError('server', 'busy', 503));
    render(<ReportRunPanel reportCode="test" definition={{ ...definition(), parameters: [] }} pollIntervalMs={10} />);
    fireEvent.click(screen.getByRole('button', { name: '运行报表' }));
    await act(async () => {});
    for (const ms of [10, 20, 40, 60000]) {
      await act(async () => { await vi.advanceTimersByTimeAsync(ms); });
    }
    expect(read).toHaveBeenCalledTimes(3);
    read.mockResolvedValueOnce(execution('SUCCEEDED', true));
    const retry = screen.getByRole('button', { name: '重试查询' });
    retry.focus();
    fireEvent.click(retry);
    expect(screen.getByRole('button', { name: '运行报表' })).toHaveFocus();
    await act(async () => { await vi.advanceTimersByTimeAsync(10); });
    expect(screen.getByText('执行成功')).toBeInTheDocument();
    expect(submit).toHaveBeenCalledOnce();
  });

  it('uses a different key for two intentional runs within one second', async () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    vi.setSystemTime(new Date('2026-09-05T00:00:00Z'));
    const submit = vi.spyOn(reportingApi, 'submitExecution').mockResolvedValue(execution('SUCCEEDED', true));
    render(<ReportRunPanel reportCode="test" definition={{ ...definition(), parameters: [] }} />);
    fireEvent.click(screen.getByRole('button', { name: '运行报表' }));
    await act(async () => {});
    fireEvent.click(screen.getByRole('button', { name: '运行报表' }));
    await act(async () => {});
    expect(submit).toHaveBeenCalledTimes(2);
    expect(submit.mock.calls[0][1].idempotencyKey).not.toBe(submit.mock.calls[1][1].idempotencyKey);
  });

  it('ignores a late poll from an earlier run after a new run succeeds', async () => {
    vi.useFakeTimers();
    let finishOldPoll!: (value: ReturnType<typeof execution>) => void;
    vi.spyOn(reportingApi, 'submitExecution').mockResolvedValueOnce(execution('QUEUED', false))
      .mockResolvedValueOnce({ ...execution('SUCCEEDED', true), id: '302', snapshotId: '402' });
    vi.spyOn(reportingApi, 'getExecution').mockImplementationOnce(() => new Promise<ReportExecutionView>((resolve) => { finishOldPoll = resolve; }));
    const opened = vi.fn();
    render(<ReportRunPanel reportCode="test" definition={{ ...definition(), parameters: [] }} onSnapshotAvailable={opened} pollIntervalMs={10} />);
    fireEvent.click(screen.getByRole('button', { name: '运行报表' }));
    await act(async () => {});
    await act(async () => { await vi.advanceTimersByTimeAsync(10); });
    fireEvent.click(screen.getByRole('button', { name: '运行报表' }));
    await act(async () => {});
    await act(async () => { finishOldPoll(execution('SUCCEEDED', true)); });
    expect(opened.mock.calls).toEqual([['402']]);
  });

  it('submits typed parameters with a random idempotency key and opens an available snapshot', async () => {
    const user = userEvent.setup();
    const onSnapshotAvailable = vi.fn();
    vi.spyOn(reportingApi, 'submitExecution').mockResolvedValue(execution('QUEUED', false));
    vi.spyOn(reportingApi, 'getExecution').mockResolvedValue(execution('SUCCEEDED', true));

    render(<ReportRunPanel reportCode="monthly-sales" reportVersionId="201" definition={definition()} onSnapshotAvailable={onSnapshotAvailable} pollIntervalMs={1} />);
    await user.type(screen.getByLabelText('截止日期'), '2026-08-22');
    await user.click(screen.getByRole('button', { name: '运行报表' }));

    await waitFor(() => expect(reportingApi.submitExecution).toHaveBeenCalledWith('monthly-sales', expect.objectContaining({
      parameters: { cutoff: { type: 'DATE', value: '2026-08-22' } }, idempotencyKey: expect.stringMatching(/^report-monthly-sales-[a-f0-9-]{32,36}$/)
    })));
    expect(vi.mocked(reportingApi.submitExecution).mock.calls[0][1]).not.toHaveProperty('reportVersionId');
    await waitFor(() => expect(onSnapshotAvailable).toHaveBeenCalledWith('401'));
  });

  it('offers cancellation while execution is queued', async () => {
    const user = userEvent.setup();
    vi.spyOn(reportingApi, 'submitExecution').mockResolvedValue(execution('QUEUED', false));
    vi.spyOn(reportingApi, 'cancelExecution').mockResolvedValue(execution('CANCELLED', false));

    render(<ReportRunPanel reportCode="monthly-sales" reportVersionId="201" definition={definition()} pollIntervalMs={60000} />);
    fireEvent.change(screen.getByLabelText('截止日期'), { target: { value: '2026-08-22' } });
    fireEvent.keyDown(screen.getByLabelText('截止日期'), { key: 'Enter', keyCode: 13, which: 13 });
    await user.click(screen.getByRole('button', { name: '运行报表' }));
    await user.click(await screen.findByRole('button', { name: '取消执行' }));

    expect(reportingApi.cancelExecution).toHaveBeenCalledWith('301');
    await waitFor(() => expect(screen.getByRole('button', { name: '运行报表' })).toHaveFocus());
  });

  it('notifies a snapshot once even when its parent rerenders the callback', async () => {
    const user = userEvent.setup();
    const notified = vi.fn();
    vi.spyOn(reportingApi, 'submitExecution').mockResolvedValue(execution('SUCCEEDED', true));

    function SnapshotOwner() {
      const [revision, setRevision] = useState(0);
      return <ReportRunPanel reportCode="monthly-sales" reportVersionId="201" definition={definition()} onSnapshotAvailable={(snapshotId) => {
        notified(snapshotId);
        if (revision === 0) setRevision(1);
      }} />;
    }

    render(<SnapshotOwner />);
    fireEvent.change(screen.getByLabelText('截止日期'), { target: { value: '2026-08-22' } });
    fireEvent.keyDown(screen.getByLabelText('截止日期'), { key: 'Enter', keyCode: 13, which: 13 });
    await user.click(screen.getByRole('button', { name: '运行报表' }));

    await waitFor(() => expect(notified).toHaveBeenCalledTimes(1));
  });

  it('continues polling after a transient execution-status failure', async () => {
    vi.useFakeTimers();
    const onSnapshotAvailable = vi.fn();
    vi.spyOn(reportingApi, 'submitExecution').mockResolvedValue(execution('QUEUED', false));
    vi.spyOn(reportingApi, 'getExecution')
      .mockRejectedValueOnce(new Error('temporary network failure'))
      .mockResolvedValueOnce(execution('SUCCEEDED', true));

    render(<ReportRunPanel reportCode="monthly-sales" reportVersionId="201" definition={definition()} onSnapshotAvailable={onSnapshotAvailable} pollIntervalMs={10} />);
    fireEvent.change(screen.getByLabelText('截止日期'), { target: { value: '2026-08-22' } });
    fireEvent.keyDown(screen.getByLabelText('截止日期'), { key: 'Enter', keyCode: 13, which: 13 });
    fireEvent.click(screen.getByRole('button', { name: '运行报表' }));
    await act(async () => {});
    await act(async () => { await vi.advanceTimersByTimeAsync(10); });
    await act(async () => { await vi.advanceTimersByTimeAsync(20); });

    expect(reportingApi.getExecution).toHaveBeenCalledTimes(2);
    expect(onSnapshotAvailable).toHaveBeenCalledWith('401');
    vi.useRealTimers();
  });

  it('offers xlsx pdf png and browser print commands', async () => {
    const user = userEvent.setup();
    const onExport = vi.fn();
    const onPrint = vi.fn();

    render(<ReportRunPanel reportCode="monthly-sales" definition={definition()} snapshotId="401" onExport={onExport} onPrint={onPrint} />);

    await user.click(screen.getByRole('button', { name: 'PDF' }));
    await user.click(screen.getByRole('button', { name: 'PNG' }));
    await user.click(screen.getByRole('button', { name: '打印' }));

    expect(onExport).toHaveBeenCalledWith('PDF');
    expect(onExport).toHaveBeenCalledWith('PNG');
    expect(onPrint).toHaveBeenCalledTimes(1);
  });

  it('retries an uncertain submission with its original key and body after parameters are edited', async () => {
    const submit = vi.spyOn(reportingApi, 'submitExecution').mockRejectedValueOnce(new Error('network interrupted')).mockResolvedValueOnce(execution('SUCCEEDED', true));
    render(<ReportRunPanel reportCode="test" definition={{ ...definition(), parameters: [{ parameterKey: 'amount', valueType: 'NUMBER', required: true }] }} initialParameters={{ amount: { type: 'NUMBER', value: 5 } }} />);
    fireEvent.click(screen.getByRole('button', { name: '运行报表' }));
    await screen.findByText('network interrupted');
    fireEvent.change(screen.getByLabelText('amount'), { target: { value: '9' } });
    const retry = screen.getByRole('button', { name: '重试原请求' });
    retry.focus();
    fireEvent.click(retry);
    await screen.findByText('执行成功');
    expect(screen.getByRole('button', { name: '运行报表' })).toHaveFocus();
    expect(submit.mock.calls[1]).toEqual(submit.mock.calls[0]);
    expect(submit.mock.calls[1][1].parameters).toEqual({ amount: { type: 'NUMBER', value: 5 } });
  });

  it('uses injected transport, locks business parameters and exposes failed execution details and elapsed time', async () => {
    const gateway = { submitExecution: vi.fn().mockResolvedValue({ ...execution('SUCCEEDED', false), status: 'FAILED', errorMessage: '预算超限', startedAt: '2026-09-05T00:00:00Z', finishedAt: '2026-09-05T00:00:02Z' }), getExecution: vi.fn(), cancelExecution: vi.fn() };
    const onExecutionChange = vi.fn();
    render(<ReportRunPanel reportCode="test" definition={{ ...definition(), parameters: [{ parameterKey: 'customer', valueType: 'TEXT', required: true }] }} initialParameters={{ customer: { type: 'TEXT', value: '123' } }} lockedParameterKeys={['customer']} gateway={gateway} onExecutionChange={onExecutionChange} />);
    expect(screen.getByLabelText('customer')).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: '运行报表' }));
    expect(await screen.findByText('预算超限')).toBeInTheDocument();
    expect(screen.getByText('耗时 2.0 秒')).toBeInTheDocument();
    expect(onExecutionChange).toHaveBeenLastCalledWith(expect.objectContaining({ status: 'FAILED' }));
    expect(gateway.submitExecution.mock.calls[0][1].parameters).toEqual({ customer: { type: 'TEXT', value: '123' } });
  });

  it('leaves focus in the edited field when a cancellation finishes later', async () => {
    let finish!: (next: ReportExecutionView) => void;
    const gateway = {
      submitExecution: vi.fn().mockResolvedValue(execution('QUEUED', false)),
      cancelExecution: vi.fn().mockImplementation(() => new Promise<ReportExecutionView>(resolve => { finish = resolve; }))
    };
    const user = userEvent.setup();
    render(<ReportRunPanel reportCode="test" gateway={gateway} definition={{ ...definition(),
      parameters: [{ parameterKey: 'area', valueType: 'TEXT', required: false }]
    }} />);
    await user.click(screen.getByRole('button', { name: '运行报表' }));
    await user.click(await screen.findByRole('button', { name: '取消执行' }));
    const input = screen.getByLabelText('area');
    await user.type(input, '华南');
    await act(async () => { finish(execution('CANCELLED', false)); });
    expect(screen.getByText('已取消')).toBeVisible();
    expect(input).toHaveFocus();
    expect(input).toHaveValue('华南');
  });

  it('does not resurrect a cancelled execution when an earlier poll finishes', async () => {
    vi.useFakeTimers();
    let finishPoll!: (value: ReturnType<typeof execution>) => void;
    vi.spyOn(reportingApi, 'submitExecution').mockResolvedValue(execution('QUEUED', false));
    vi.spyOn(reportingApi, 'getExecution').mockImplementation(() => new Promise<ReportExecutionView>((resolve) => { finishPoll = resolve; }));
    vi.spyOn(reportingApi, 'cancelExecution').mockResolvedValue(execution('CANCELLED', false));
    const opened = vi.fn();
    render(<ReportRunPanel reportCode="test" definition={{ ...definition(), parameters: [] }} onSnapshotAvailable={opened} pollIntervalMs={10} />);
    fireEvent.click(screen.getByRole('button', { name: '运行报表' }));
    await act(async () => { await vi.advanceTimersByTimeAsync(10); });
    await act(async () => { await vi.advanceTimersByTimeAsync(10); });
    fireEvent.click(screen.getByRole('button', { name: '取消执行' }));
    await act(async () => {});
    await act(async () => { finishPoll(execution('SUCCEEDED', true)); });
    expect(screen.getByText('已取消')).toBeInTheDocument();
    expect(opened).not.toHaveBeenCalled();
  });
});

function definition(): ReportDefinitionPayload {
  return { schemaVersion: 1, title: '销售报表', parameters: [{ parameterKey: 'cutoff', valueType: 'DATE', required: true }], datasets: [], workbook: { sheets: [] }, resultSlots: [], presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererContractVersion: null, rendererConfig: null }, zoneId: 'Asia/Shanghai', locale: 'zh-CN' };
}

function execution(status: 'QUEUED' | 'SUCCEEDED' | 'CANCELLED', snapshotAvailable: boolean) {
  return { id: '301', reportDefinitionId: '101', reportVersionId: '201', asyncJobId: 'job-1', triggerType: 'API' as const, status, submittedAt: '2026-08-22T00:00:00Z', snapshotId: snapshotAvailable ? '401' : null, snapshotAvailable, versionNo: '1' };
}
