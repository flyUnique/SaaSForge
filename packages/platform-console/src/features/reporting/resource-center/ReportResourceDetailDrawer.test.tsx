vi.mock('../../permissions/PermissionGate', () => ({ PermissionGate: () => null }));

import * as installedApi from '../../../shared/api/installedResourceApi';
import { cleanup, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type { ReportDefinitionSummary } from '../../../entities/reporting/definitionTypes';
import type { ReportVersionSummary } from '../../../shared/api/reportingApi';
import { ReportResourceDetailDrawer } from './ReportResourceDetailDrawer';

describe('ReportResourceDetailDrawer', () => {
  beforeEach(() => { vi.spyOn(installedApi, 'listInstalledResources').mockResolvedValue([]); });
  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
  });

  it('explains sealed installed reports through route status instead of archived state', async () => {
    vi.mocked(installedApi.listInstalledResources).mockResolvedValue([{
      resourceId: '101', installationId: '901', installationState: 'READY', managed: true,
      routeStatus: 'PAUSED'
    }]);
    render(<ReportResourceDetailDrawer report={report({ enabled: false, currentPublishedVersionId: undefined })}
      versions={[]} open onClose={vi.fn()} />);
    expect(await screen.findByText('路由已暂停')).toBeInTheDocument();
    expect(screen.queryByText('已归档')).not.toBeInTheDocument();
  });

  it('opens the current published version design from the version list', async () => {
    const user = userEvent.setup();
    const onViewPublishedDesign = vi.fn();

    render(
      <ReportResourceDetailDrawer
        report={report()}
        versions={[
          version({ id: '201', revisionNo: 2, status: 'PUBLISHED' }),
          version({ id: '200', revisionNo: 1, status: 'ARCHIVED' })
        ]}
        open
        onClose={vi.fn()}
        onViewPublishedDesign={onViewPublishedDesign}
      />
    );

    expect(screen.getByText('已发布')).toBeInTheDocument();
    expect(screen.getByText('历史归档')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '查看设计' }));

    expect(onViewPublishedDesign).toHaveBeenCalledWith(report(), expect.objectContaining({
      id: '201',
      status: 'PUBLISHED'
    }));
  });

  it('keeps the revision history visible without design actions while archived', async () => {
    render(<ReportResourceDetailDrawer
      open
      report={report({ enabled: false, currentDraftVersionId: '202' })}
      versions={[
        version({ id: '202', revisionNo: 3, status: 'DRAFT' }),
        version({ id: '201', revisionNo: 2, status: 'PUBLISHED' })
      ]}
      onClose={vi.fn()} onEditDraft={vi.fn()} onViewPublishedDesign={vi.fn()}
    />);
    expect(await screen.findByText('版本 3')).toBeVisible();
    expect(screen.getByText('版本 2')).toBeVisible();
    expect(screen.queryByRole('button', { name: /查看设计|继续编辑/ })).not.toBeInTheDocument();
  });

  it('returns keyboard focus to the new page after the version pager disappears during loading', async () => {
    const user = userEvent.setup();
    const props = { report: report(), open: true, onClose: vi.fn() };
    const onChange = vi.fn();
    const { rerender } = render(<ReportResourceDetailDrawer {...props} versions={[version({ revisionNo: 21 })]}
      pagination={{ current: 1, total: 21, onChange }} />);
    const drawer = await screen.findByRole('dialog');
    const next = drawer.querySelector<HTMLElement>('.ant-pagination-next')!;
    next.focus();
    await user.keyboard('{Enter}');
    expect(onChange).toHaveBeenCalledWith(2, 20);
    rerender(<ReportResourceDetailDrawer {...props} loading versions={[]} />);
    expect(drawer.querySelector('.ant-pagination')).toBeNull();
    rerender(<ReportResourceDetailDrawer {...props} versions={[version({ revisionNo: 1 })]}
      pagination={{ current: 2, total: 21, onChange }} />);
    expect(drawer.querySelector('.ant-pagination-item-2')).toHaveFocus();
  });

  it('opens the current draft version from the version list for editing', async () => {
    const user = userEvent.setup();
    const onEditDraft = vi.fn();
    const currentReport = report({ currentDraftVersionId: '202' });

    render(
      <ReportResourceDetailDrawer
        report={currentReport}
        versions={[
          version({ id: '202', revisionNo: 3, status: 'DRAFT' }),
          version({ id: '201', revisionNo: 2, status: 'PUBLISHED' })
        ]}
        open
        onClose={vi.fn()}
        onEditDraft={onEditDraft}
      />
    );

    expect(screen.getByText('草稿')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '继续编辑' }));

    expect(onEditDraft).toHaveBeenCalledWith(currentReport, expect.objectContaining({
      id: '202',
      status: 'DRAFT'
    }));
  });
});

function report(overrides: Partial<ReportDefinitionSummary> = {}): ReportDefinitionSummary {
  return {
    id: '101',
    code: 'monthly-sales',
    name: '月度销售报表',
    enabled: true,
    currentPublishedVersionId: '201',
    versionNo: '3',
    createdAt: '2026-08-22T00:00:00Z',
    updatedAt: '2026-08-23T00:00:00Z',
    ...overrides
  };
}

function version(overrides: Partial<ReportVersionSummary>): ReportVersionSummary {
  return {
    id: '201',
    reportDefinitionId: '101',
    revisionNo: 2,
    status: 'PUBLISHED',
    versionNo: '7',
    ...overrides
  };
}
