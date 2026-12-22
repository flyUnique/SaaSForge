import { ConsolePageHeader, useRequestEpoch } from '@saasforge/platform-console';
import { Alert, Button, Empty, Space, Spin } from 'antd';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';

import type { BiDashboardDefinition } from '@saasforge/platform-console';
import { usePermission } from '../../features/permissions/usePermission';
import { listPublishedDashboards } from '@saasforge/platform-console';

type PageState =
  | { status: 'loading' }
  | { status: 'error'; message: string }
  | { status: 'ready'; dashboards: BiDashboardDefinition[] };

export function DashboardPage() {
  const requests = useRequestEpoch();
  const navigate = useNavigate();
  const canManageDashboards = usePermission(['bi:dashboard:read']);
  const [state, setState] = useState<PageState>({ status: 'loading' });

  const loadDashboards = useCallback(async () => {
    const isCurrent = requests.begin('loadDashboards');
    setState({ status: 'loading' });
    try {
      const response = await listPublishedDashboards();
      if (!isCurrent()) return;
      setState({ status: 'ready', dashboards: response });
    } catch (error) {
      if (!isCurrent()) return;
      setState({ status: 'error', message: errorMessage(error) });
    }
  }, [requests, ]);

  useEffect(() => {
    void loadDashboards();
  }, [loadDashboards]);

  const defaultDashboard = useMemo(() => {
    if (state.status !== 'ready' || state.dashboards.length === 0) {
      return undefined;
    }
    return state.dashboards.find((dashboard) => dashboard.isDefault)
      ?? [...state.dashboards].sort((left, right) => (
        left.displayOrder - right.displayOrder
        || left.title.localeCompare(right.title)
        || left.dashboardCode.localeCompare(right.dashboardCode)
      ))[0];
  }, [state]);

  useEffect(() => {
    if (defaultDashboard) {
      navigate(`/dashboard/${encodeURIComponent(defaultDashboard.dashboardCode)}`, { replace: true });
    }
  }, [defaultDashboard, navigate]);

  return (
    <>
      <ConsolePageHeader title="数据驾驶舱" />
      {state.status === 'loading' ? (
        <div role="status" aria-live="polite"><Spin /> 正在加载看板…</div>
      ) : state.status === 'error' ? (
        <Alert
          type="error"
          showIcon
          message="看板列表加载失败"
          description={state.message}
          action={<Button aria-label="重试" onClick={loadDashboards}>重试</Button>}
        />
      ) : state.dashboards.length === 0 ? (
        <Empty description="暂无已发布看板">
          <Space wrap>
            <Button aria-label="重试" onClick={loadDashboards}>重试</Button>
            {canManageDashboards && <Link to="/platform/bi/dashboards">进入 BI 看板管理</Link>}
          </Space>
        </Empty>
      ) : (
        <div role="status" aria-live="polite"><Spin /> 正在打开看板…</div>
      )}
    </>
  );
}

function errorMessage(error: unknown) {
  if (error instanceof Error && error.message.trim() !== '') {
    return error.message;
  }
  return '请稍后重试，或联系管理员查看服务日志。';
}
