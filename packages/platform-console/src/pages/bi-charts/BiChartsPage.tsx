import { useBiWorkspaceNavigation, useBiWorkspaceOwner } from '../../features/bi/workspace/useBiWorkspaceNavigation';
import { BiEditorModal as Modal } from '../../features/bi/workspace/BiEditorModal';
import { useBiLifecyclePermissions } from '../../features/bi/resource-editor/useBiLifecyclePermissions';
import { MetadataVersionsAction } from '../../features/metadata-change/MetadataVersionsAction';
import { Button, Space, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useRef, useState } from 'react';

import type { BiChartSummary } from '../../entities/bi/visualizationTypes';
import { ChartEditor } from '../../features/bi/chart-editor/ChartEditor';
import { BiResourceActionErrorAlert, useBiResourceActionFeedback } from '../../features/bi/resource-center/BiResourceActionFeedback';
import { BiResourceDetailDrawer } from '../../features/bi/resource-center/BiResourceDetailDrawer';
import { BiResourceTable } from '../../features/bi/resource-center/BiResourceTable';
import { AnalyticsPageHeader } from '../../features/bi/workspace/AnalyticsPageHeader';
import { AnalyticsResourceState } from '../../features/bi/workspace/AnalyticsResourceState';
import { PermissionGate } from '../../features/permissions/PermissionGate';
import { createChartDraft, listCharts } from '../../shared/api/biApi';

type ChartEditorModalState = {
  title: string;
};

export function BiChartsPage() {
  const owner = useBiWorkspaceOwner();
  return <BiChartsPageContent key={owner} />;
}

function BiChartsPageContent() {
  const workspace = useBiWorkspaceNavigation('/platform/bi/charts');
  const [savedVersionId, setSavedVersionId] = useState<string>();
  const permissions = useBiLifecyclePermissions('chart');
  const [detail, setDetail] = useState<BiChartSummary>();
  const [editorModal, setEditorModal] = useState<ChartEditorModalState>();
  const reloadList = useRef<() => Promise<void>>(null);
  const draftAction = useBiResourceActionFeedback();

  async function editDraft(item: BiChartSummary) {
    if (!permissions.canWrite) return;
    await draftAction.runAction(`chart:${item.chartId}`, async () => {
      const isCurrent = workspace.requests.begin('draft');
      const draft = await createChartDraft(item.chartId);
      if (!isCurrent()) return;
      setDetail(undefined);
      workspace.open(`/platform/bi/charts/${encodeURIComponent(draft.versionId)}`);
    }, '图表草稿打开失败');
  }

  function openNewChart() {
    setEditorModal({ title: '新增图表' });
  }

  function closeEditorModal() {
    setEditorModal(undefined);
  }

  function refreshChartList() {
    return reloadList.current?.();
  }

  return (
    <>
      <AnalyticsPageHeader
        title="图表"
        description="选择数据集、维度与指标，预览并发布可复用图表。"
        primaryAction={(
          <PermissionGate permissions={['bi:chart:write']} fallback="disabled">
            {(allowed) => <Button type="primary" disabled={!allowed} onClick={openNewChart}>新增图表</Button>}
          </PermissionGate>
        )}
      />
      <BiResourceTable
        recordLayout={{ title: 'chart', status: 'state' }}
        reloadRef={reloadList}
        title="图表"
        rowKey="chartId"
        columns={chartColumns(setDetail, editDraft, draftAction.runningKey, refreshChartList)}
        queryKey="chart"
        loadResources={listCharts}
        alert={(
          <BiResourceActionErrorAlert
            message={draftAction.error}
            onClose={draftAction.clearError}
          />
        )}
      />
      <BiResourceDetailDrawer
        resourceLabel="图表"
        resource={detail}
        open={Boolean(detail)}
        onClose={() => setDetail(undefined)}
      />
      <Modal
        title={editorModal?.title}
        open={Boolean(editorModal)}
        onCancel={closeEditorModal}
        afterClose={() => { if (savedVersionId) { workspace.open(`/platform/bi/charts/${encodeURIComponent(savedVersionId)}`); setSavedVersionId(undefined); } }}
        footer={null}
        width="min(720px, calc(100vw - 24px))"
        destroyOnHidden
      >
        {editorModal && (
          <ChartEditor
            embedded
            permissions={permissions}
            onSaved={version => { setSavedVersionId(version.versionId); closeEditorModal(); }}
            onPublished={() => {
              refreshChartList();
              closeEditorModal();
            }}
          />
        )}
      </Modal>
    </>
  );
}

function chartColumns(
  showDetail: (item: BiChartSummary) => void,
  editDraft: (item: BiChartSummary) => Promise<void>,
  runningKey?: string,
  onPublished?: () => void
): ColumnsType<BiChartSummary> {
  return [
    {
      title: '图表',
      key: 'chart',
      render: (_, item) => (
        <Space direction="vertical" size={2}>
          <Typography.Text strong>{item.name}</Typography.Text>
          <Typography.Text type="secondary">{item.code}</Typography.Text>
        </Space>
      )
    },
    {
      title: '状态',
      key: 'state',
      width: 120,
      render: (_, item) => <AnalyticsResourceState enabled={item.enabled} publishedVersionId={item.currentPublishedVersionId} />
    },
    {
      title: '操作',
      key: 'actions',
      width: 180,
      render: (_, item) => (
        <Space>
            <MetadataVersionsAction identity={{ scope: 'APP', resourceType: 'BI_CHART', resourceKey: item.chartId }} onPublished={onPublished} />
          <Button type="link" size="small" onClick={() => showDetail(item)}>
            详情
          </Button>
          <PermissionGate permissions={['bi:chart:write']} fallback="disabled"><Button
            type="link"
            size="small"
            loading={runningKey === `chart:${item.chartId}`}
            disabled={Boolean(runningKey)}
            onClick={() => void editDraft(item)}
          >
            编辑草稿
          </Button></PermissionGate>
        </Space>
      )
    }
  ];
}
