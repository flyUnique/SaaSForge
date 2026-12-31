import { useState } from 'react';
import { flushSync } from 'react-dom';

import type { ReportDefinitionSummary } from '../../../entities/reporting/definitionTypes';
import { ApiError } from '../../../shared/api/httpClient';
import { reportingApi } from '../../../shared/api/reportingApi';
import { useConfirmAction, useFeedback } from '../../../shared/design/useFeedback';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { MetadataVersionDrawer } from '../../metadata-change/MetadataVersionDrawer';
import { ReportPromotionDrawer } from '../../metadata-release/ReportPromotionDrawer';
import type { useReportNavigation } from '../management/useReportNavigation';
import { ReportCreateModal } from './ReportCreateModal';
import { ReportResourceActionErrorAlert, useReportResourceActionFeedback } from './ReportResourceActionFeedback';
import { ReportDetails } from './ReportResourceDetailDrawer';
import { ReportResourceTable } from './ReportResourceTable';
import { reportVersionPresentation } from './reportVersionPresentation';

type Props = {
  navigation: ReturnType<typeof useReportNavigation>;
  canReadExecutions: boolean;
  canViewSnapshots: boolean;
  canWrite: boolean;
  creating: boolean;
  closeCreate: () => void;
};

export function ReportResources({ navigation, canReadExecutions, canViewSnapshots, canWrite, creating, closeCreate }: Props) {
  const [detail, setDetail] = useState<ReportDefinitionSummary>();
  const [promoting, setPromoting] = useState<ReportDefinitionSummary>();
  const [history, setHistory] = useState<ReportDefinitionSummary>();
  const [refreshKey, setRefreshKey] = useState(0);
  const actions = useReportResourceActionFeedback();
  const confirm = useConfirmAction();
  const { message } = useFeedback();
  const requests = useRequestEpoch();
  const refresh = () => setRefreshKey(value => value + 1);

  async function archive(report: ReportDefinitionSummary) {
    const confirmed = await confirm({
      title: `归档“${report.name}”？`,
      content: '归档会停用本地报表定义，之后可从已归档列表重新启用。',
      danger: true, okText: '确认归档',
      onConfirm: async () => { await reportingApi.archiveReport(report.id, report.versionNo); },
      getErrorMessage: () => '归档失败，请确认报表状态后重试。'
    });
    if (confirmed) {
      refresh();
      void message.success('报表已归档');
    }
  }

  async function enable(report: ReportDefinitionSummary) {
    await actions.runAction(`enable:${report.id}`, async () => {
      const current = requests.begin('enable');
      try {
        await reportingApi.enableReport(report.id, report.versionNo);
      } catch (error) {
        if (!current()) return;
        if (error instanceof ApiError && error.code === 'REPORT_VALIDATION_FAILURE') {
          throw new Error('报表仍处于归档状态。请检查已发布版本依赖的数据集和指标是否可用，再重新启用。');
        }
        throw error;
      }
      if (!current()) return;
      refresh();
      void message.success('报表已启用');
    }, '报表启用失败');
  }

  return <>
    <ReportResourceTable {...navigation.resources} refreshKey={refreshKey} loadReports={reportingApi.listReports}
      onDetail={setDetail}
      onDesign={report => report.currentPublishedVersionId ? navigation.openPublished(report) : navigation.openDraft(report)}
      onDraft={canWrite ? navigation.openDraft : undefined}
      onViewer={navigation.openViewer}
      onExecutions={canReadExecutions ? report => navigation.records('executions', report.id) : undefined}
      onSnapshots={canViewSnapshots ? report => navigation.records('snapshots', report.id) : undefined}
      onSchedules={report => navigation.records('schedules', report.id)}
      onPromote={setPromoting} onVersions={setHistory} onArchive={archive} onEnable={enable}
      archiveRunningKey={actions.runningKey} enableRunningKey={actions.runningKey}
      alert={<ReportResourceActionErrorAlert message={actions.error} onClose={actions.clearError} />}
    />
    {detail && <ReportDetails key={detail.id} selected={detail} onClose={() => setDetail(undefined)}
      onEditDraft={canWrite ? navigation.openDraft : undefined} onViewPublishedDesign={navigation.openPublished} />}
    {history && <MetadataVersionDrawer open identity={{ scope: 'APP', resourceType: 'REPORT', resourceKey: history.code }}
      onClose={() => setHistory(undefined)} presentation={reportVersionPresentation} publicationEnabled onPublished={refresh} />}
    {promoting && <ReportPromotionDrawer open report={promoting} onClose={() => setPromoting(undefined)} />}
    {canWrite && creating && <ReportCreateModal open onCancel={closeCreate} onCreate={async payload => {
      const current = requests.begin('create');
      const report = await reportingApi.createReport(payload);
      if (current()) {
        // Unmount the saved editor's route blocker before opening its designer.
        flushSync(closeCreate);
        navigation.openDraft(report);
      }
    }} />}
  </>;
}
