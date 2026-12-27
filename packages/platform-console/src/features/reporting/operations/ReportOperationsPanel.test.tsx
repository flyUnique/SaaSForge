import { cleanup, screen, waitFor, within } from '@testing-library/react';
import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type {
  ReportOperationsCacheStats,
  ReportOperationsOverview,
  ReportOperationsQuota,
  ReportOperationsTrends
} from '../../../entities/reporting/operationsTypes';
import { ReportOperationsPanel } from './ReportOperationsPanel';

describe('ReportOperationsPanel', () => {
  afterEach(cleanup);

  it('renders overview quotas trends storage and failures', async () => {
    render(panel());

    expect(await screen.findByText('INLINE')).toBeInTheDocument();
    expect(screen.getByText('活跃执行')).toBeInTheDocument();
    expect(screen.getByRole('progressbar', { name: '执行 · 租户配额' })).toHaveAttribute('aria-valuetext', '已使用 4，上限 4');
    expect(screen.getByText('缓存命中率')).toBeInTheDocument();
    expect(screen.getByText('REPORT_ACTIVE_EXECUTION_LIMIT_EXCEEDED')).toBeInTheDocument();
    expect(document.querySelectorAll('time[datetime="2026-08-23T09:00:00Z"]')).toHaveLength(2);
    expect(screen.getByText('月度销售报表')).toBeInTheDocument();
    expect(screen.getByText('版本 2（已发布）')).toBeInTheDocument();
    expect(screen.getByText('REPORT_BI_TIMEOUT')).toBeInTheDocument();
  });

  it('hides cache invalidation without write permission and shows it when allowed', async () => {
    const { rerender } = render(panel({ canInvalidate: false }));

    expect(await screen.findByText('活跃执行')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /清除缓存/ })).not.toBeInTheDocument();

    rerender(panel({ canInvalidate: true }));

    expect(await screen.findByLabelText('报表')).toBeInTheDocument();
    expect(screen.getByLabelText('版本')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /清除缓存/ })).toBeInTheDocument();
  });

  it('requires explicit app scope and confirmation to invalidate all versions', async () => {
    const user = userEvent.setup();
    const invalidateCache = vi.fn().mockResolvedValue({ hits: '0', misses: '0', puts: '0', invalidations: '1', degraded: '0', estimatedSize: '0', hitRate: 0 });
    render(panel({ canInvalidate: true, invalidateCache }));
    const clear = await screen.findByRole('button', { name: '清除缓存' });
    expect(clear).toBeDisabled();
    await user.click(screen.getByRole('radio', { name: '当前应用全部版本' }));
    await user.click(clear);
    expect(invalidateCache).not.toHaveBeenCalled();
    await user.click(await screen.findByRole('button', { name: '确认清除' }));
    await waitFor(() => expect(invalidateCache).toHaveBeenCalledWith({}));
    expect(clear).toBeDisabled();
    await waitFor(() => expect(screen.getByRole('combobox', { name: '报表' })).toHaveFocus());
  });

  it('retries only the failed panel and keeps the other readings and drilldown available', async () => {
    const user = userEvent.setup();
    const loadQuotas = vi.fn().mockRejectedValueOnce(new Error('暂时不可用')).mockResolvedValueOnce([]);
    const onFailures = vi.fn();
    render(panel({ loadQuotas, onFailures }));
    await user.click(await screen.findByRole('button', { name: '重试配额' }));
    expect(await screen.findByText('暂无配额记录')).toBeVisible();
    expect(screen.getByText('80.0%')).toBeVisible();
    await user.click(screen.getByRole('button', { name: '查看失败记录' }));
    expect(onFailures).toHaveBeenCalledWith('101');
    await user.click(within(screen.getByRole('region', { name: '近 24 小时趋势' })).getByText('导出'));
    expect(screen.getByRole('button', { name: /导出 2/ })).toHaveAttribute('aria-pressed', 'true');
    await user.click(screen.getByRole('button', { name: '查看数据表' }));
    expect(screen.getByText('2.0 KB')).toBeInTheDocument();
  });

  it('invalidates a specific report version and refreshes cache stats', async () => {
    const user = userEvent.setup();
    const invalidateCache = vi.fn().mockResolvedValue({
      hits: '9',
      misses: '1',
      puts: '4',
      invalidations: '2',
      degraded: '0',
      estimatedSize: '11',
      hitRate: 0.9
    });
    const loadReportOptions = vi.fn().mockResolvedValue({
      items: [{ id: '101', code: 'monthly-sales', name: '月度销售报表', enabled: true, versionNo: '1', createdAt: '2026-08-23T00:00:00Z', updatedAt: '2026-08-23T00:00:00Z' }],
      total: 1, pageNo: 1, pageSize: 100, totalPages: 1, hasNext: false
    });
    const loadVersionOptions = vi.fn().mockResolvedValue({
      items: [{ id: '202', reportDefinitionId: '101', revisionNo: 2, status: 'PUBLISHED', versionNo: '1', definitionContentDigest: 'abc', validation: null, createdAt: '2026-08-23T00:00:00Z', updatedAt: '2026-08-23T00:00:00Z' }],
      total: 1, pageNo: 1, pageSize: 100, totalPages: 1, hasNext: false
    });

    const view = render(panel({ canInvalidate: true, invalidateCache, loadReportOptions, loadVersionOptions }));

    await screen.findByText('活跃执行');
    await user.click(await screen.findByLabelText('报表'));
    const reportOptions = await screen.findAllByText('月度销售报表');
    await user.click(reportOptions[reportOptions.length - 1]);
    await waitFor(() => expect(loadVersionOptions).toHaveBeenCalledWith('101', expect.objectContaining({ pageNo: 1, pageSize: 100 })));
    await user.click(screen.getByLabelText('版本'));
    const versionOptions = await screen.findAllByText('版本 2（已发布）');
    await user.click(versionOptions[versionOptions.length - 1]);
    await user.click(screen.getByRole('button', { name: /清除缓存/ }));

    expect(invalidateCache).not.toHaveBeenCalled();
    await user.click(await screen.findByRole('button', { name: '确认清除' }));
    await waitFor(() => expect(invalidateCache).toHaveBeenCalledWith({ reportVersionId: '202' }));
    expect(await screen.findByText('缓存已失效')).toBeInTheDocument();
    expect(within(view.container).queryByText('缓存已失效')).not.toBeInTheDocument();
    expect(view.container.textContent).toContain('90.0%');
  });
});

function panel(overrides: Partial<React.ComponentProps<typeof ReportOperationsPanel>> = {}) {
  const overview: ReportOperationsOverview = {
    activeExecutions: '2',
    activeExports: '1',
    recentFailures: '3',
    cache: {
      hits: '8',
      misses: '2',
      puts: '4',
      invalidations: '1',
      degraded: '0',
      estimatedSize: '10',
      hitRate: 0.8
    },
    storage: [{ storageType: 'INLINE', snapshotCount: '4', payloadBytes: '1024', maxPayloadBytes: '512' }],
    failures: [{
      executionId: '501',
      reportDefinitionId: '101',
      reportCode: 'monthly-sales',
      reportName: '月度销售报表',
      reportVersionId: '202',
      reportRevisionNo: 2,
      reportVersionStatus: 'PUBLISHED',
      errorCode: 'REPORT_BI_TIMEOUT',
      submittedAt: '2026-08-23T08:59:00Z',
      finishedAt: '2026-08-23T09:00:00Z'
    }]
  };
  const quotas: ReportOperationsQuota[] = [{
    operation: 'EXECUTION',
    scope: 'TENANT',
    limit: '4',
    current: '4',
    allowed: false,
    reasonCode: 'REPORT_ACTIVE_EXECUTION_LIMIT_EXCEEDED'
  }];
  const trends: ReportOperationsTrends = {
    buckets: [{
      bucketStart: '2026-08-23T09:00:00Z',
      executions: '6',
      failedExecutions: '1',
      exports: '2',
      snapshots: '3',
      snapshotBytes: '2048'
    }]
  };
  const cache: ReportOperationsCacheStats = {
    hits: '8',
    misses: '2',
    puts: '4',
    invalidations: '1',
    degraded: '0',
    estimatedSize: '10',
    hitRate: 0.8
  };
  return (
    <ReportOperationsPanel
      loadOverview={overrides.loadOverview ?? vi.fn().mockResolvedValue(overview)}
      loadQuotas={overrides.loadQuotas ?? vi.fn().mockResolvedValue(quotas)}
      loadTrends={overrides.loadTrends ?? vi.fn().mockResolvedValue(trends)}
      invalidateCache={overrides.invalidateCache ?? vi.fn().mockResolvedValue(cache)}
      loadReportOptions={overrides.loadReportOptions}
      loadVersionOptions={overrides.loadVersionOptions}
      canInvalidate={overrides.canInvalidate}
      onFailures={overrides.onFailures}
    />
  );
}
