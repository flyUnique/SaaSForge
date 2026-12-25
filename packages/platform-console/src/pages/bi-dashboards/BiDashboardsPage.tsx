import { useBiWorkspaceNavigation, useBiWorkspaceOwner } from '../../features/bi/workspace/useBiWorkspaceNavigation';
import { BiEditorModal as Modal } from '../../features/bi/workspace/BiEditorModal';
import { useBiLifecyclePermissions } from '../../features/bi/resource-editor/useBiLifecyclePermissions';
import { MetadataVersionsAction } from '../../features/metadata-change/MetadataVersionsAction';
import { Button, Space, Tag, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useRef, useState } from 'react';

import type { BiDashboardSummary } from '../../entities/bi/dashboardTypes';
import { DashboardDesigner } from '../../features/bi/dashboard-designer/DashboardDesigner';
import { BiResourceActionErrorAlert, useBiResourceActionFeedback } from '../../features/bi/resource-center/BiResourceActionFeedback';
import { BiResourceDetailDrawer } from '../../features/bi/resource-center/BiResourceDetailDrawer';
import { BiResourceTable } from '../../features/bi/resource-center/BiResourceTable';
import { AnalyticsPageHeader } from '../../features/bi/workspace/AnalyticsPageHeader';
import { AnalyticsResourceState } from '../../features/bi/workspace/AnalyticsResourceState';
import { PermissionGate } from '../../features/permissions/PermissionGate';
import { createDashboardDraft, listDashboards } from '../../shared/api/biApi';

type DashboardDesignerModalState = {
  title: string;
};

export function BiDashboardsPage() {
  const owner = useBiWorkspaceOwner();
  return <BiDashboardsPageContent key={owner} />;
}

function BiDashboardsPageContent() {
  const workspace = useBiWorkspaceNavigation('/platform/bi/dashboards');
  const [savedVersionId, setSavedVersionId] = useState<string>();
  const permissions = useBiLifecyclePermissions('dashboard');
  const [detail, setDetail] = useState<BiDashboardSummary>();
  const [designerModal, setDesignerModal] = useState<DashboardDesignerModalState>();
  const reloadList = useRef<() => Promise<void>>(null);
  const draftAction = useBiResourceActionFeedback();

  async function designDraft(item: BiDashboardSummary) {
    if (!permissions.canWrite) return;
    await draftAction.runAction(`dashboard:${item.dashboardId}`, async () => {
      const isCurrent = workspace.requests.begin('draft');
      const draft = await createDashboardDraft(item.dashboardId);
      if (!isCurrent()) return;
      setDetail(undefined);
      workspace.open(`/platform/bi/dashboards/${encodeURIComponent(draft.versionId)}/designer`);
    }, 'Dashboard 草稿打开失败');
  }

  function openNewDashboard() {
    setDesignerModal({ title: '新增 Dashboard' });
  }

  function closeDesignerModal() {
    setDesignerModal(undefined);
  }

  function refreshDashboardList() {
    return reloadList.current?.();
  }

  return (
    <>
      <AnalyticsPageHeader
        title="看板"
        description="组合已发布图表和筛选器，设计面向业务的分析看板。"
        primaryAction={(
          <PermissionGate permissions={['bi:dashboard:write']} fallback="disabled">
            {(allowed) => <Button type="primary" disabled={!allowed} onClick={openNewDashboard}>新增看板</Button>}
          </PermissionGate>
        )}
      />
      <BiResourceTable
        recordLayout={{ title: 'dashboard', status: 'state' }}
        reloadRef={reloadList}
        title="看板"
        rowKey="dashboardId"
        columns={dashboardColumns(setDetail, designDraft, draftAction.runningKey, refreshDashboardList)}
        queryKey="dashboard"
        loadResources={listDashboards}
        alert={(
          <BiResourceActionErrorAlert
            message={draftAction.error}
            onClose={draftAction.clearError}
          />
        )}
      />
      <BiResourceDetailDrawer
        resourceLabel="Dashboard"
        resource={detail}
        open={Boolean(detail)}
        onClose={() => setDetail(undefined)}
        extraItems={[
          { key: 'isDefault', label: '默认导航', children: detail?.isDefault ? '是' : '否' },
          { key: 'displayOrder', label: '导航顺序', children: detail?.displayOrder ?? '无' }
        ]}
      />
      <Modal
        title={designerModal?.title}
        open={Boolean(designerModal)}
        onCancel={closeDesignerModal}
        afterClose={() => { if (savedVersionId) { workspace.open(`/platform/bi/dashboards/${encodeURIComponent(savedVersionId)}/designer`); setSavedVersionId(undefined); } }}
        footer={null}
        width="min(720px, calc(100vw - 24px))"
        destroyOnHidden
      >
        {designerModal && (
          <DashboardDesigner
            embedded
            permissions={permissions}
            onSaved={version => { setSavedVersionId(version.versionId); closeDesignerModal(); }}
            onPublished={() => {
              refreshDashboardList();
              closeDesignerModal();
            }}
          />
        )}
      </Modal>
    </>
  );
}

function dashboardColumns(
  showDetail: (item: BiDashboardSummary) => void,
  designDraft: (item: BiDashboardSummary) => Promise<void>,
  runningKey?: string,
  onPublished?: () => void
): ColumnsType<BiDashboardSummary> {
  return [
    {
      title: 'Dashboard',
      key: 'dashboard',
      render: (_, item) => (
        <Space direction="vertical" size={2}>
          <Typography.Text strong>{item.name}</Typography.Text>
          <Typography.Text type="secondary">{item.code}</Typography.Text>
        </Space>
      )
    },
    {
      title: '导航',
      key: 'navigation',
      width: 160,
      render: (_, item) => (
        <Space>
          {item.isDefault && <Tag color="blue">默认</Tag>}
          <Typography.Text type="secondary">顺序 {item.displayOrder}</Typography.Text>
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
            <MetadataVersionsAction identity={{ scope: 'APP', resourceType: 'BI_DASHBOARD', resourceKey: item.dashboardId }} onPublished={onPublished} />
          <Button type="link" size="small" onClick={() => showDetail(item)}>
            详情
          </Button>
          <PermissionGate permissions={['bi:dashboard:write']} fallback="disabled"><Button
            type="link"
            size="small"
            loading={runningKey === `dashboard:${item.dashboardId}`}
            disabled={Boolean(runningKey)}
            onClick={() => void designDraft(item)}
          >
            设计草稿
          </Button></PermissionGate>
        </Space>
      )
    }
  ];
}
