import { usePermission } from '../../features/permissions/usePermission';
import { useParams } from 'react-router-dom';

import { useReportReturn } from '../../features/reporting/management/useReportNavigation';
import { ReportDesigner } from '../../features/reporting/designer/ReportDesigner';

export function ReportDesignerPage() {
  const canWrite = usePermission(['report:definition:write']);
  const canPublish = usePermission(['report:definition:publish']);
  const canRun = usePermission(['report:execution:run', 'report:snapshot:view'], 'all');
  const { reportId, reportCode } = useParams<{ reportId?: string; reportCode?: string }>();
  const { back, draft, viewer } = useReportReturn();
  if (reportCode !== undefined) {
    return <ReportDesigner canWrite={canWrite} canPublish={canPublish}
      publishedReportCode={reportCode}
      readOnly
      onBack={back}
      onDraftCreated={version => draft(version.reportDefinitionId, true)}
      onOpenDraft={id => draft(id)}
    />;
  }
  if (reportId === undefined) return null;
  return <ReportDesigner canWrite={canWrite} canPublish={canPublish} reportId={reportId} onBack={back}
    onOpenViewer={canRun ? viewer : undefined} />;
}
