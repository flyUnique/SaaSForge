import { ArrowLeftOutlined } from '@ant-design/icons';
import { Button } from 'antd';
import { useEffect, useState } from 'react';
import { useParams } from 'react-router-dom';
import type { ReportSnapshotView } from '../../entities/reporting/snapshotTypes';
import { usePermission } from '../../features/permissions/usePermission';
import { ReportRuntime } from '../../features/reporting/runtime/ReportRuntime';
import { ReportShareDrawer } from '../../features/reporting/sharing/ReportShareDrawer';
import { useReportReturn } from '../../features/reporting/management/useReportNavigation';
import { reportViewerCommandPermissions } from '../../routePermissions';
import './ReportViewerPage.css';

export function ReportViewerPage() {
  const { reportCode, snapshotId } = useParams<{ reportCode?: string; snapshotId?: string }>();
  const { back } = useReportReturn();
  const canExport = usePermission([reportViewerCommandPermissions.export]);
  const canShare = usePermission([reportViewerCommandPermissions.share]);
  const canRun = usePermission([reportViewerCommandPermissions.rerun]);
  const readExecution = usePermission([reportViewerCommandPermissions.readExecution]);
  const cancelExecution = usePermission([reportViewerCommandPermissions.cancelExecution]);
  const [shareSnapshot, setShareSnapshot] = useState<ReportSnapshotView>();
  useEffect(() => { setShareSnapshot(undefined); }, [reportCode, snapshotId]);
  return <section className="report-viewer-page">
    <Button style={{ marginBottom: 16 }} icon={<ArrowLeftOutlined aria-hidden="true" />} onClick={back}>返回报表列表</Button>
    <ReportRuntime reportCode={reportCode} snapshotId={snapshotId} permissions={{ run: canRun, readExecution, cancelExecution, export: canExport }} onShare={canShare ? setShareSnapshot : undefined} onExecutionChange={() => setShareSnapshot(undefined)} />
    {canShare && shareSnapshot && <ReportShareDrawer snapshotId={shareSnapshot.id} viewType={shareSnapshot.presentation?.viewType ?? 'WORKBOOK'} onClose={() => setShareSnapshot(undefined)} />}
  </section>;
}
