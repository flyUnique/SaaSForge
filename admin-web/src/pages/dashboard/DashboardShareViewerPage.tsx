import { useMemo } from 'react';
import { Alert } from 'antd';
import { useDocumentTitle } from '../../shared/hooks/useDocumentTitle';
import { useParams } from 'react-router-dom';

import { DashboardViewer, useRecoveryFocus } from '@saasforge/platform-console';
import type { DashboardViewerApi } from '@saasforge/platform-console';
import { getSharedDashboard, querySharedDashboard } from '@saasforge/platform-console';

export function DashboardShareViewerPage() {
  useDocumentTitle('共享看板');
  const onContentClickCapture = useRecoveryFocus();
  const { shareToken } = useParams();

  const api = useMemo<DashboardViewerApi | undefined>(() => {
    if (!shareToken) {
      return undefined;
    }
    return {
      loadDefinition: () => getSharedDashboard(shareToken),
      queryDashboard: (_dashboardCode, request) => querySharedDashboard(shareToken, {
        filters: request.filters,
        widgetKeys: request.widgetKeys,
        forceRefresh: request.forceRefresh
      })
    };
  }, [shareToken]);

  if (!shareToken || !api) {
    return <main><h1>共享看板</h1><Alert type="error" showIcon message="缺少分享链接" /></main>;
  }

  return <main tabIndex={-1} onClickCapture={onContentClickCapture} aria-label="共享看板" style={{ padding: 'clamp(12px, 2vw, 28px)' }}>
    <DashboardViewer dashboardCode={shareToken} api={api} />
  </main>;
}
