import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App } from 'antd';
import type { PropsWithChildren } from 'react';
import { describe, expect, it, vi } from 'vitest';

import type { ReportDefinitionSummary } from '../../../entities/reporting/definitionTypes';
import type { ReportExecutionView } from '../../../entities/reporting/executionTypes';
import type { ReportScheduleView } from '../../../entities/reporting/scheduleTypes';
import { ReportScheduleList } from './ReportScheduleList';

vi.mock('../../permissions/PermissionGate', () => ({
  PermissionGate: ({ children }: PropsWithChildren) => <>{children}</>
}));

describe('ReportScheduleList', () => {
  it('loads all schedules by default and filters by report on demand', async () => {
    const user = userEvent.setup();
    const loadSchedules = vi.fn().mockResolvedValue({
      items: [schedule()],
      total: 1,
      pageNo: 1,
      pageSize: 20,
      totalPages: 1,
      hasNext: false
    });

    render(
      <App>
        <ReportScheduleList
          loadSchedules={loadSchedules}
          loadReportOptions={vi.fn().mockResolvedValue(reportOptions())}
          enableSchedule={vi.fn()}
          disableSchedule={vi.fn()}
          triggerSchedule={vi.fn()}
          onCreate={vi.fn()}
          onEdit={vi.fn()}
        />
      </App>
    );

    expect(await screen.findByText('Daily sales')).toBeInTheDocument();
    expect(loadSchedules).toHaveBeenCalledWith({ pageNo: 1, pageSize: 20 });

    await user.click(screen.getByRole('combobox', { name: '报表' }));
    await user.click((await screen.findAllByText('月度销售报表')).at(-1)!);
    await user.click(screen.getByRole('button', { name: /筛\s*选/ }));

    await waitFor(() => expect(loadSchedules).toHaveBeenLastCalledWith({
      pageNo: 1,
      pageSize: 20,
      reportDefinitionId: '101'
    }));
  });

  it('loads schedules and exposes edit, status, and manual-trigger commands', async () => {
    const user = userEvent.setup();
    const loadSchedules = vi.fn().mockResolvedValue({
      items: [schedule()],
      total: 1,
      pageNo: 1,
      pageSize: 20,
      totalPages: 1,
      hasNext: false
    });
    const disableSchedule = vi.fn().mockResolvedValue({ ...schedule(), status: 'DISABLED' });
    const triggerSchedule = vi.fn().mockResolvedValue(execution());
    const onEdit = vi.fn();

    render(
      <App>
      <ReportScheduleList
        loadSchedules={loadSchedules}
        loadReportOptions={vi.fn().mockResolvedValue(reportOptions())}
        enableSchedule={vi.fn()}
        disableSchedule={disableSchedule}
        triggerSchedule={triggerSchedule}
        onCreate={vi.fn()}
        onEdit={onEdit}
      />
      </App>
    );

    expect(await screen.findByText('Daily sales')).toBeInTheDocument();
    expect(screen.getAllByText('0 0 9 * * *').length).toBeGreaterThan(0);
    expect(loadSchedules).toHaveBeenCalledWith({ pageNo: 1, pageSize: 20 });

    const row = screen.getAllByRole('row', { name: /Daily sales/ }).at(-1)!;

    await user.click(within(row).getByRole('button', { name: '编辑' }));
    expect(onEdit).toHaveBeenCalledWith(expect.objectContaining({ id: '901' }));

    await user.click(within(row).getByRole('button', { name: '停用' }));
    await waitFor(() => expect(disableSchedule).toHaveBeenCalledWith('101', '901'));

    await user.click(within(row).getByRole('button', { name: '立即运行' }));
    expect(triggerSchedule).not.toHaveBeenCalled();
    await user.click(await screen.findByRole('button', { name: '确认运行' }));
    await waitFor(() => expect(triggerSchedule).toHaveBeenCalledWith('101', '901'));
  });
});

function schedule(): ReportScheduleView {
  return {
    id: '901',
    scheduledTaskScheduleId: '801',
    reportDefinitionId: '101',
    reportCode: 'monthly-sales',
    reportVersionId: null,
    scheduleName: 'Daily sales',
    cronExpression: '0 0 9 * * *',
    timezone: 'Asia/Shanghai',
    parameters: {},
    notificationPolicy: {},
    sharePolicy: {},
    status: 'ENABLED',
    lastExecutionId: '701',
    lastSnapshotId: null,
    lastTriggerAt: '2026-08-23T01:00:00Z',
    nextTriggerAt: '2026-08-24T01:00:00Z',
    createdAt: '2026-08-22T01:00:00Z',
    updatedAt: '2026-08-23T01:00:00Z',
    versionNo: '3'
  };
}

function execution(): ReportExecutionView {
  return {
    id: '701',
    reportDefinitionId: '101',
    reportVersionId: '201',
    asyncJobId: '7001',
    triggerType: 'SCHEDULED',
    status: 'QUEUED',
    errorCode: null,
    errorMessage: null,
    submittedAt: '2026-08-23T01:00:00Z',
    startedAt: null,
    finishedAt: null,
    snapshotId: null,
    snapshotAvailable: false,
      versionNo: '0'
  };
}

function reportOptions() {
  return {
    items: [report()],
    total: 1,
    pageNo: 1,
    pageSize: 100,
    totalPages: 1,
    hasNext: false
  };
}

function report(): ReportDefinitionSummary {
  return {
    id: '101',
    code: 'monthly-sales',
    name: '月度销售报表',
    enabled: true,
    versionNo: '0',
    createdAt: '2026-08-23T01:00:00Z',
    updatedAt: '2026-08-23T01:00:00Z'
  };
}
