import { ClockCircleOutlined, ReadOutlined, ReloadOutlined } from '@ant-design/icons';
import { Button, Result, Space, Spin, Tag } from 'antd';
import { useCallback, useEffect, useState } from 'react';
import { useParams } from 'react-router-dom';

import type { SharedReportSnapshotView } from '../../../entities/reporting/shareTypes';
import { reportingApi } from '../../../shared/api/reportingApi';
import { formatDateTime } from '../../../shared/utils/dateTime';
import { ReportSnapshotViewer } from '../viewer/ReportSnapshotViewer';
import './PublicReportSharePage.css';

export function PublicReportSharePage() {
  const { token = '' } = useParams();
  const [resource, setResource] = useState<{ token: string; snapshot?: SharedReportSnapshotView; error?: string }>();
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    let active = true;
    setResource(undefined);
    void reportingApi.getPublicShareForViewer(token).then((snapshot) => {
      if (active) setResource({ token, snapshot });
    }).catch(() => {
      if (active) setResource({ token, error: '共享报表不可用' });
    });
    return () => { active = false; };
  }, [token, attempt]);
  const loadTablePage = useCallback((key: string, page: number, size: number) => reportingApi.getPublicShareSlot(token, key, page, size), [token]);
  const loadRegionPage = useCallback((key: string, page: number, size: number) => reportingApi.getPublicShareRegion(token, key, page, size), [token]);
  if (resource?.token === token && resource.error) {
    return <main className="report-public-view" tabIndex={-1}>
      <div role="alert">
        <Result status="warning" title={<h1 style={{ margin: 0, font: 'inherit' }}>{resource.error}</h1>} subTitle="请检查链接是否完整有效，或稍后重试。"
          extra={<Button icon={<ReloadOutlined aria-hidden />} onClick={event => {
            if (event.detail === 0) event.currentTarget.closest('main')?.focus({ preventScroll: true });
            setAttempt(value => value + 1);
          }}>重试加载</Button>} />
      </div>
    </main>;
  }
  if (resource?.token !== token || !resource.snapshot) {
    return <main className="report-public-view" tabIndex={-1}>
      <header className="report-public-heading"><h1>共享报表</h1></header>
      <Space className="report-public-loading" role="status"><Spin />加载中</Space>
    </main>;
  }
  const snapshot = resource.snapshot;
  const workbook = snapshot.presentation?.viewType !== 'CUSTOM';
  return <main className="report-public-view" tabIndex={-1}>
    <header className="report-public-heading">
      {workbook && <h1>{snapshot.workbookProjection?.title || '共享报表'}</h1>}
      <Tag icon={<ReadOutlined aria-hidden />} bordered={false}>只读分享</Tag>
      <span><ClockCircleOutlined aria-hidden /> 执行于 {formatDateTime(snapshot.manifest.executedAt)}</span>
    </header>
    <ReportSnapshotViewer
      key={token}
      definition={snapshot.workbookProjection ?? undefined}
      snapshot={snapshot}
      commands={{ print: () => window.print() }}
      workbookOptions={{ showHeader: false, showMetadata: false }}
      allowWorkbookExport={false}
      loadTablePage={loadTablePage}
      loadRegionPage={loadRegionPage}
    />
  </main>;
}
