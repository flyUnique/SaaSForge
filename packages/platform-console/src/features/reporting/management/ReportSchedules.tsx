import { useCallback, useState } from 'react';

import type { ReportScheduleView } from '../../../entities/reporting/scheduleTypes';
import { reportingApi } from '../../../shared/api/reportingApi';
import { useFeedback } from '../../../shared/design/useFeedback';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { usePermission } from '../../permissions/usePermission';
import { ReportScheduleDrawer } from './ReportScheduleDrawer';
import { ReportScheduleList } from './ReportScheduleList';
import type { useReportNavigation } from './useReportNavigation';

export function ReportSchedules({ navigation, canViewSnapshots }: {
  navigation: ReturnType<typeof useReportNavigation>;
  canViewSnapshots: boolean;
}) {
  const [editor, setEditor] = useState<{ reportId?: string; schedule?: ReportScheduleView }>();
  const [refreshKey, setRefreshKey] = useState(0);
  const requests = useRequestEpoch();
  const { message } = useFeedback();
  const canRun = usePermission(['report:execution:run']);
  const loadParameters = useCallback(async (id: string, versionId?: string) => {
    if (versionId) return reportingApi.getVersion(id, versionId);
    if (!canRun) return;
    const report = await reportingApi.getReport(id);
    if (report.id !== id) throw new Error('报表与所选计划不一致');
    return (await reportingApi.getRuntimeDefinitionByCode(report.code)).version;
  }, [canRun]);

  return <>
    <ReportScheduleList {...navigation.schedules} refreshKey={refreshKey}
      loadSchedules={reportingApi.listReportSchedules} loadReportOptions={reportingApi.listReports}
      enableSchedule={reportingApi.enableReportSchedule} disableSchedule={reportingApi.disableReportSchedule}
      triggerSchedule={reportingApi.triggerReportSchedule}
      onCreate={reportId => setEditor({ reportId })} onEdit={schedule => setEditor({ schedule })}
      onExecutions={id => navigation.records('executions', id)}
      onViewResult={canViewSnapshots ? navigation.openSnapshot : undefined} />
    {editor && <ReportScheduleDrawer open schedule={editor.schedule} reportDefinitionId={editor.reportId}
      loadReportOptions={reportingApi.listReports} loadVersionOptions={reportingApi.listVersions} loadParameters={loadParameters}
      onClose={() => setEditor(undefined)} onSubmit={async (reportId, payload) => {
        const current = requests.begin('save');
        if (editor.schedule) await reportingApi.updateReportSchedule(reportId, editor.schedule.id, payload);
        else await reportingApi.createReportSchedule(reportId, payload);
        if (!current()) return;
        void message.success(editor.schedule ? '计划已更新' : '计划已创建');
        setRefreshKey(value => value + 1);
      }} />}
  </>;
}
