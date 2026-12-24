import { Alert, Button, Empty, Spin } from 'antd';
import { useMemo } from 'react';
import { Link, Navigate, useLoaderData, useParams, useRevalidator } from 'react-router-dom';

import { DashboardViewer } from '../../packages/platform-console/src/features/bi/dashboard-viewer/DashboardViewer';
import type { DashboardViewerApi } from '../../packages/platform-console/src/features/bi/dashboard-viewer/useDashboardViewer';
import {
  listPublishedDashboards,
  getSharedDashboard,
  querySharedDashboard
} from '../../packages/platform-console/src/shared/api/biApi';
import { ConsolePageHeader } from '../../packages/platform-console/src/shared/design/ConsolePageHeader';

export async function loadHome() {
  try {
    const published = await listPublishedDashboards();
    const selected =
      published.find((item) => item.isDefault) ??
      published.sort(
        (a, b) =>
          a.displayOrder - b.displayOrder ||
          a.title.localeCompare(b.title) ||
          a.dashboardCode.localeCompare(b.dashboardCode)
      )[0];
    return { code: selected?.dashboardCode };
  } catch {
    return { error: true };
  }
}

export function Home() {
  const { code, error } = useLoaderData() as Awaited<ReturnType<typeof loadHome>>;
  const { revalidate, state } = useRevalidator();
  if (code) return <Navigate to={'/dashboard/' + encodeURIComponent(code)} replace />;
  const retry = <Button onClick={revalidate}>重试</Button>;
  return (
    <>
      <ConsolePageHeader title="数据驾驶舱" />
      {state === 'loading' ? (
        <Spin />
      ) : error ? (
        <Alert type="error" message="看板列表加载失败" action={retry} />
      ) : (
        <Empty description="暂无已发布看板">
          {retry} <Link to="/platform/bi/dashboards">管理看板</Link>
        </Empty>
      )}
    </>
  );
}

export function Viewer() {
  const { dashboardCode = '' } = useParams();
  return <DashboardViewer key={dashboardCode} dashboardCode={dashboardCode} enableShare />;
}

export function SharedViewer() {
  const { shareToken = '' } = useParams();
  const api = useMemo<DashboardViewerApi>(
    () => ({
      loadDefinition: () => getSharedDashboard(shareToken),
      queryDashboard: (_, request) => querySharedDashboard(shareToken, request)
    }),
    [shareToken]
  );
  return (
    <main aria-label="共享看板" style={{ padding: 'clamp(12px, 2vw, 28px)' }}>
      <DashboardViewer dashboardCode={shareToken} api={api} />
    </main>
  );
}
