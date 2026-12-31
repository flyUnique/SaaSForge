import { PublicRouteBase } from '../../../shared/hooks/usePublicRoute';
import { formatDateTime } from '../../../shared/utils/dateTime';
import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import { act, cleanup, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { registerDashboardRenderer } from '@saasforge/platform-console';
import { readFileSync } from 'node:fs';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { BiDashboardDefinition, BiDashboardQueryResult } from '../../../entities/bi/dashboardTypes';
import { DashboardViewer } from './DashboardViewer';

const dashboardViewerCss = readFileSync(
  `${process.cwd()}/../packages/platform-console/src/features/bi/dashboard-viewer/dashboardViewer.css`,
  'utf8'
);

const biApiMock = vi.hoisted(() => ({
  createDashboardShareLink: vi.fn(),
  getPublishedDashboard: vi.fn(),
  queryPublishedDashboard: vi.fn()
}));

vi.mock('../../../shared/api/biApi', () => biApiMock);
vi.mock('../visualization/BiChartRenderer', () => ({
  BiChartRenderer: ({
    widget,
    title,
    style
  }: {
    widget: { status: string; message?: string; errorCode?: string; data?: { metrics?: Record<string, unknown> } };
    title?: string;
    style?: Record<string, unknown>;
  }) => (
    <div>
      <span>{title}</span>
      <span>{String(style?.presentation ?? '')}</span>
      <span>{widget.status}</span>
      <span>{widget.message ?? widget.errorCode}</span>
      <span>{String(Object.values(widget.data?.metrics ?? {})[0] ?? '')}</span>
    </div>
  )
}));

describe('DashboardViewer', () => {
  it('keeps a mounted console share route separate from the default route', async () => {
    biApiMock.getPublishedDashboard.mockResolvedValue(definition());
    biApiMock.queryPublishedDashboard.mockResolvedValue(queryResult([]));
    biApiMock.createDashboardShareLink.mockResolvedValueOnce({ shareToken: 'local/path' }).mockResolvedValueOnce({ shareToken: 'standard' });
    const view = render(<PublicRouteBase.Provider value="/app/#">
      <DashboardViewer dashboardCode="SALES" enableShare shareCacheScope="same-owner" />
    </PublicRouteBase.Provider>);
    await userEvent.click(await screen.findByRole('button', { name: '分享预览' }));
    await screen.findByDisplayValue(`${window.location.origin}/app/#/share/bi/dashboard/local%2Fpath`);
    view.rerender(<DashboardViewer dashboardCode="SALES" enableShare shareCacheScope="same-owner" />);
    await userEvent.click(await screen.findByRole('button', { name: '分享预览' }));
    expect(await screen.findByDisplayValue(`${window.location.origin}/share/bi/dashboard/standard`)).toBeInTheDocument();
  });

  it('does not reuse a share URL after the authenticated owner changes', async () => {
    biApiMock.getPublishedDashboard.mockResolvedValue(definition());
    biApiMock.queryPublishedDashboard.mockResolvedValue(queryResult([]));
    biApiMock.createDashboardShareLink.mockResolvedValueOnce({ shareToken: 'owner-a' }).mockResolvedValueOnce({ shareToken: 'owner-b' });
    const view=render(<DashboardViewer dashboardCode="SALES" enableShare shareCacheScope="app-a:tenant-a:user-a" />);
    await userEvent.click(await screen.findByRole('button',{name:'分享预览'}));
    await screen.findByDisplayValue(`${window.location.origin}/share/bi/dashboard/owner-a`);
    view.rerender(<DashboardViewer dashboardCode="SALES" enableShare shareCacheScope="app-b:tenant-b:user-b" />);
    await userEvent.click(screen.getByRole('button',{name:'分享预览'}));
    await waitFor(()=>expect(biApiMock.createDashboardShareLink).toHaveBeenCalledTimes(2));
    expect(await screen.findByDisplayValue(`${window.location.origin}/share/bi/dashboard/owner-b`)).toBeInTheDocument();
  });

  it('drops an old owner share result before storing or displaying its URL', async () => {
    biApiMock.getPublishedDashboard.mockResolvedValue(definition());
    biApiMock.queryPublishedDashboard.mockResolvedValue(queryResult([]));
    let finish!: (value: {shareToken:string})=>void;
    biApiMock.createDashboardShareLink.mockImplementation(()=>new Promise(resolve=>{finish=resolve;}));
    const view=render(<DashboardViewer dashboardCode="SALES" enableShare shareCacheScope="a" />);
    await userEvent.click(await screen.findByRole('button',{name:'分享预览'}));
    expect(screen.getByRole('button', { name: '分享预览' })).toHaveAttribute('aria-busy', 'true');
    view.rerender(<DashboardViewer dashboardCode="SALES" enableShare shareCacheScope="b" />);
    await act(async()=>finish({shareToken:'old-owner-token'}));
    expect(screen.queryByDisplayValue(/old-owner-token/)).not.toBeInTheDocument();
    expect(screen.queryByRole('dialog',{name:'分享预览链接'})).not.toBeInTheDocument();
  });
  afterEach(() => {
    cleanup();
    document.body.classList.remove('bi-dashboard-printing');
    Object.defineProperty(navigator, 'clipboard', {
      configurable: true,
      value: undefined
    });
    vi.clearAllMocks();
    sessionStorage.clear();
  });

  it('keeps the refresh button identifiable while loading and as the spinner leaves', async () => {
    let finish!: (value: BiDashboardQueryResult) => void;
    biApiMock.getPublishedDashboard.mockResolvedValue(definition());
    biApiMock.queryPublishedDashboard
      .mockResolvedValueOnce(queryResult([]))
      .mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    render(<DashboardViewer dashboardCode="SALES" />);
    const refresh = await screen.findByRole('button', { name: '刷新' });
    await waitFor(() => expect(refresh).toBeEnabled());
    await userEvent.click(refresh);
    expect(refresh).toHaveAccessibleName('刷新');
    expect(refresh).toBeDisabled();
    expect(refresh).toHaveAttribute('aria-busy', 'true');
    await act(async () => finish(queryResult([])));
    expect(refresh).toBeEnabled();
    expect(refresh).toHaveAccessibleName('刷新');
    expect(refresh).toHaveAttribute('aria-busy', 'false');
  });

  it('isolates widget errors and retries only the failed widget', async () => {
    const user = userEvent.setup();
    biApiMock.getPublishedDashboard.mockResolvedValue(definition());
    biApiMock.queryPublishedDashboard
      .mockResolvedValueOnce(queryResult([
        widgetResult('w1', { status: 'ERROR', errorCode: 'BI_QUERY_TIMEOUT', message: 'timeout' }),
        widgetResult('w2', { status: 'SUCCESS', data: { metrics: { 'Orders': 8 } } })
      ]))
      .mockResolvedValueOnce(queryResult([
        widgetResult('w1', { status: 'SUCCESS', data: { metrics: { 'Revenue': 12 } } })
      ]));

    render(<DashboardViewer dashboardCode="SALES" />);

    expect(await screen.findByText('timeout')).toBeInTheDocument();
    expect(screen.getByText('8')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '重试 w1' }));

    await waitFor(() => expect(biApiMock.queryPublishedDashboard).toHaveBeenLastCalledWith(
      'SALES',
      expect.objectContaining({ expectedRevision: 3, widgetKeys: ['w1'] })
    ));
    expect(await screen.findByText('12')).toBeInTheDocument();
    expect(screen.getByText('8')).toBeInTheDocument();
  });

  it('shows a non-printing dashboard refresh time without csv or widget png controls', async () => {
    const user = userEvent.setup();
    const print = vi.spyOn(window, 'print').mockImplementation(() => undefined);
    biApiMock.getPublishedDashboard.mockResolvedValue(definition());
    biApiMock.queryPublishedDashboard.mockResolvedValue(queryResult([
      widgetResult('w1', {
        status: 'SUCCESS',
        cacheHit: true,
        refreshedAt: '2026-08-18T10:01:00Z',
        data: { metrics: { 'Revenue': 12 } }
      }),
      widgetResult('w2', { status: 'WAITING_INPUT', errorCode: 'BI_FILTER_REQUIRED', message: '请选择 Region' })
    ]));

    render(<DashboardViewer dashboardCode="SALES" />);

    expect(await screen.findByText(`刷新于 ${formatDateTime('2026-08-18T10:05:00Z')}`)).toHaveClass('bi-dashboard-refresh-time');
    expect(screen.getByText(`刷新于 ${formatDateTime('2026-08-18T10:05:00Z')}`)).toHaveClass('bi-print-hidden');
    expect(screen.queryByText('缓存命中')).not.toBeInTheDocument();
    expect(screen.queryByText('刷新于 2026-08-18T10:01:00Z')).not.toBeInTheDocument();
    expect(screen.getByText('请选择 Region')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '导出 CSV' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'PNG' })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '打印 / 保存 PDF' }));

    expect(print).toHaveBeenCalledTimes(1);
    expect(document.body).toHaveClass('bi-dashboard-printing');

    window.dispatchEvent(new Event('afterprint'));

    expect(document.body).not.toHaveClass('bi-dashboard-printing');
  });

  it('creates and copies a public dashboard share link from the authenticated viewer', async () => {
    const user = userEvent.setup();
    const writeText = vi.fn().mockResolvedValue(undefined);
    const open = vi.spyOn(window, 'open').mockImplementation(() => null);
    Object.defineProperty(navigator, 'clipboard', {
      configurable: true,
      value: { writeText }
    });
    biApiMock.getPublishedDashboard.mockResolvedValue(definition());
    biApiMock.queryPublishedDashboard.mockResolvedValue(queryResult([
      widgetResult('w1', { data: { metrics: { 'Revenue': 12 } } }),
      widgetResult('w2', { data: { metrics: { 'Orders': 8 } } })
    ]));
    biApiMock.createDashboardShareLink.mockResolvedValue({
      shareLinkId: '901',
      shareToken: 'token-123',
      scenario: 'BI_DASHBOARD_VIEW',
      resourceType: 'BI_DASHBOARD',
      resourceCode: 'SALES',
      resourceVersionId: '801',
      resourceRevision: 3
    });

    render(<DashboardViewer dashboardCode="SALES" enableShare shareCacheScope="fixture-owner" />);

    await user.click(await screen.findByRole('button', { name: '分享预览' }));

    const shareUrl = `${window.location.origin}/share/bi/dashboard/token-123`;
    await waitFor(() => expect(biApiMock.createDashboardShareLink).toHaveBeenCalledWith('SALES', {
      expectedRevision: 3
    }));
    expect(writeText).toHaveBeenCalledWith(shareUrl);
    expect(await screen.findByRole('dialog', { name: '分享预览链接' })).toBeInTheDocument();
    expect(await screen.findByText('链接已自动复制，你也可以复制或直接打开独立预览页面。')).toBeInTheDocument();
    expect(within(screen.getByRole('dialog')).queryByText('链接已自动复制，你也可以复制或直接打开独立预览页面。')).not.toBeInTheDocument();
    expect(screen.getByLabelText('分享链接')).toHaveValue(shareUrl);

    await user.click(screen.getByRole('button', { name: '复制链接' }));
    expect(writeText).toHaveBeenCalledTimes(2);
    expect(writeText).toHaveBeenLastCalledWith(shareUrl);

    await user.click(screen.getByRole('button', { name: '打开预览' }));
    expect(open).toHaveBeenCalledWith(shareUrl, '_blank', 'noopener,noreferrer');
  });

  it('reuses a recent share link for the same published dashboard revision', async () => {
    const user = userEvent.setup();
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, 'clipboard', {
      configurable: true,
      value: { writeText }
    });
    biApiMock.getPublishedDashboard.mockResolvedValue(definition());
    biApiMock.queryPublishedDashboard.mockResolvedValue(queryResult([
      widgetResult('w1', { data: { metrics: { 'Revenue': 12 } } }),
      widgetResult('w2', { data: { metrics: { 'Orders': 8 } } })
    ]));
    biApiMock.createDashboardShareLink.mockResolvedValue({
      shareLinkId: '901',
      shareToken: 'token-123',
      scenario: 'BI_DASHBOARD_VIEW',
      resourceType: 'BI_DASHBOARD',
      resourceCode: 'SALES',
      resourceVersionId: '801',
      resourceRevision: 3
    });

    render(<DashboardViewer dashboardCode="SALES" enableShare shareCacheScope="fixture-owner" />);

    await user.click(await screen.findByRole('button', { name: '分享预览' }));
    await user.click((await screen.findAllByRole('button', { name: /关\s*闭/ })).at(-1)!);
    await user.click(screen.getByRole('button', { name: '分享预览' }));

    const shareUrl = `${window.location.origin}/share/bi/dashboard/token-123`;
    expect(biApiMock.createDashboardShareLink).toHaveBeenCalledTimes(1);
    expect(writeText).toHaveBeenCalledTimes(2);
    expect(writeText).toHaveBeenLastCalledWith(shareUrl);
    expect(await screen.findByRole('dialog', { name: '分享预览链接' })).toBeInTheDocument();
    expect(await screen.findByText('已复用最近生成的分享链接，并复制到剪贴板。')).toBeInTheDocument();
    expect(screen.getByLabelText('分享链接')).toHaveValue(shareUrl);
  });

  it('does not show share controls on embedded public viewers', async () => {
    biApiMock.getPublishedDashboard.mockResolvedValue(definition());
    biApiMock.queryPublishedDashboard.mockResolvedValue(queryResult([
      widgetResult('w1', { data: { metrics: { 'Revenue': 12 } } }),
      widgetResult('w2', { data: { metrics: { 'Orders': 8 } } })
    ]));

    render(<DashboardViewer dashboardCode="SALES" />);

    expect(await screen.findByText('Sales Dashboard')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '分享预览' })).not.toBeInTheDocument();
  });

  it('scopes print CSS to the dashboard viewer instead of the whole app shell', () => {
    expect(dashboardViewerCss).toContain('@media print');
    expect(dashboardViewerCss).toContain('margin: 0;');
    expect(dashboardViewerCss).toContain('body.bi-dashboard-printing *');
    expect(dashboardViewerCss).toContain('body.bi-dashboard-printing .bi-dashboard-viewer');
    expect(dashboardViewerCss).toContain('position: absolute');
    expect(dashboardViewerCss).toContain('padding: 12mm !important;');
  });

  it('passes chart style config to the generic chart renderer', async () => {
    biApiMock.getPublishedDashboard.mockResolvedValue(definition({
      chartsByWidgetKey: {
        w1: {
          chartId: '401',
          chartVersionId: '501',
          chartCode: 'REVENUE',
          chartName: 'Revenue',
          chartType: 'TABLE',
          style: { presentation: 'metric-card-grid' }
        },
        w2: {
          chartId: '402',
          chartVersionId: '502',
          chartCode: 'ORDERS',
          chartName: 'Orders',
          chartType: 'BAR',
          style: { presentation: 'funnel-steps' }
        }
      }
    }));
    biApiMock.queryPublishedDashboard.mockResolvedValue(queryResult([
      widgetResult('w1', { data: { rows: [] } }),
      widgetResult('w2', { data: { categories: [], series: [] } })
    ]));

    render(<DashboardViewer dashboardCode="SALES" />);

    expect(await screen.findByText('metric-card-grid')).toBeInTheDocument();
    expect(screen.getByText('funnel-steps')).toBeInTheDocument();
  });

  it('uses a renderer registered through the shared package public entry with data slots', async () => {
    const unregister = registerDashboardRenderer({
      rendererKey: 'TEST_CUSTOM_REPORT',
      contractVersion: 'v1',
      label: '测试自定义报表',
      dataSlots: [{ slotKey: 'primaryMetric', label: '核心指标', required: true }],
      render: ({ rendererOptions, slotsByKey }) => {
        const metrics = slotsByKey.get('primaryMetric')?.result?.data?.metrics;
      const value = Object.values(metrics ?? {})[0];
      return (
        <section aria-label="custom dashboard renderer">
            <h2>{String(rendererOptions.heading)}</h2>
          <span>{String(value ?? '')}</span>
        </section>
      );
      }
    });
    biApiMock.getPublishedDashboard.mockResolvedValue(definition({
      renderer: {
        rendererType: 'CUSTOM',
        rendererKey: 'TEST_CUSTOM_REPORT',
        rendererConfig: {
          slots: { primaryMetric: 'w1' },
          options: { heading: '自定义日报' }
        }
      }
    }));
    biApiMock.queryPublishedDashboard.mockResolvedValue(queryResult([
      widgetResult('w1', { data: { metrics: { 'Revenue': 12 } } }),
      widgetResult('w2', { data: { metrics: { 'Orders': 8 } } })
    ]));

    try {
      render(<DashboardViewer dashboardCode="SALES" />);

      expect(await screen.findByRole('region', { name: 'custom dashboard renderer' })).toBeInTheDocument();
      expect(screen.getByText('自定义日报')).toBeInTheDocument();
      expect(screen.getByText('12')).toBeInTheDocument();
      expect(screen.queryByText('Orders')).not.toBeInTheDocument();
    } finally {
      unregister();
    }
  });


});

function definition(overrides: Partial<BiDashboardDefinition> = {}): BiDashboardDefinition {
  return {
    dashboardId: '701',
    dashboardCode: 'SALES',
    dashboardName: 'Sales Dashboard',
    dashboardVersionId: '801',
    revisionNo: 3,
    title: 'Sales Dashboard',
    layout: { gridColumns: 12, rowHeight: 32, gridGap: 8 },
    widgets: [
      {
        widgetKey: 'w1',
        chartVersionId: '501',
        x: 0,
        y: 0,
        w: 6,
        h: 4,
        minW: 3,
        minH: 2,
        titleOverride: 'Revenue'
      },
      {
        widgetKey: 'w2',
        chartVersionId: '502',
        x: 6,
        y: 0,
        w: 6,
        h: 4,
        minW: 3,
        minH: 2,
        titleOverride: 'Orders'
      }
    ],
    filters: [],
    filterBindings: [],
    chartsByWidgetKey: {
      w1: {
        chartId: '401',
        chartVersionId: '501',
        chartCode: 'REVENUE',
        chartName: 'Revenue',
        chartType: 'KPI',
        style: {}
      },
      w2: {
        chartId: '402',
        chartVersionId: '502',
        chartCode: 'ORDERS',
        chartName: 'Orders',
        chartType: 'KPI',
        style: {}
      }
    },
    isDefault: false,
    displayOrder: 10,
    ...overrides,
    renderer: overrides.renderer ?? {
      rendererType: 'GRID',
      rendererConfig: {}
    }
  };
}

function queryResult(widgets: BiDashboardQueryResult['widgets']): BiDashboardQueryResult {
  return {
    dashboardVersionId: '801',
    revisionNo: 3,
    widgets,
    requestedAt: '2026-08-18T10:00:00Z',
    completedAt: '2026-08-18T10:05:00Z',
    traceId: 'trace-bi'
  };
}

function widgetResult(widgetKey: string, overrides: Partial<BiDashboardQueryResult['widgets'][number]>) {
  return {
    widgetKey,
    status: 'SUCCESS' as const,
    data: { metrics: { 'Default': 1 } },
    cacheHit: false,
    refreshedAt: '2026-08-18T10:00:00Z',
    ...overrides
  };
}
