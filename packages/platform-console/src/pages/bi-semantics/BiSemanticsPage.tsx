import { ConsoleTabs } from '../../shared/design/ConsoleTabs';
import { useBiWorkspaceNavigation, useBiWorkspaceOwner } from '../../features/bi/workspace/useBiWorkspaceNavigation';
import { useSearchParams } from 'react-router-dom';
import { BiEditorModal as Modal } from '../../features/bi/workspace/BiEditorModal';
import { useBiLifecyclePermissions } from '../../features/bi/resource-editor/useBiLifecyclePermissions';
import { MetadataVersionsAction } from '../../features/metadata-change/MetadataVersionsAction';
import { Button, Space, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useState } from 'react';

import type { BiDatasetVersion } from '../../entities/bi/catalogTypes';
import type {
  BiDimensionSummary,
  BiMetricSummary
} from '../../entities/bi/visualizationTypes';
import { createDimensionDraft, createMetricDraft, listDimensions, listMetrics } from '../../shared/api/biApi';
import { BiResourceActionErrorAlert, useBiResourceActionFeedback } from '../../features/bi/resource-center/BiResourceActionFeedback';
import { BiResourceDetailDrawer } from '../../features/bi/resource-center/BiResourceDetailDrawer';
import { BiResourceTable } from '../../features/bi/resource-center/BiResourceTable';
import { AnalyticsPageHeader } from '../../features/bi/workspace/AnalyticsPageHeader';
import { AnalyticsResourceState } from '../../features/bi/workspace/AnalyticsResourceState';
import { DimensionEditor } from '../../features/bi/semantic-editor/DimensionEditor';
import { MetricEditor } from '../../features/bi/semantic-editor/MetricEditor';
import { PermissionGate } from '../../features/permissions/PermissionGate';
import { SemanticDatasetVersionSelector } from './SemanticDatasetVersionSelector';

type SemanticEditorModalState = {
  kind: 'dimension' | 'metric';
  title: string;
  datasetVersion?: BiDatasetVersion;
};

export function BiSemanticsPage() {
  const owner = useBiWorkspaceOwner();
  return <BiSemanticsContent key={owner} />;
}

function BiSemanticsContent() {
  const workspace = useBiWorkspaceNavigation('/platform/bi/semantics');
  const [search, setSearch] = useSearchParams();
  const [saved, setSaved] = useState<{ kind: 'dimension' | 'metric'; versionId: string }>();
  const permissions = useBiLifecyclePermissions('semantic');
  const [dimensionDetail, setDimensionDetail] = useState<BiDimensionSummary>();
  const [metricDetail, setMetricDetail] = useState<BiMetricSummary>();
  const [editorModal, setEditorModal] = useState<SemanticEditorModalState>();
  const activeTab = search.get('tab') === 'metrics' ? 'metrics' : 'dimensions';
  function setActiveTab(tab: string) { const next = new URLSearchParams(search); next.set('tab', tab); setSearch(next, { replace: true }); }
  const [dimensionTableKey, setDimensionTableKey] = useState(0);
  const [metricTableKey, setMetricTableKey] = useState(0);
  const draftAction = useBiResourceActionFeedback();

  async function editDimensionDraft(item: BiDimensionSummary) {
    if (!permissions.canWrite) return;
    await draftAction.runAction(`dimension:${item.dimensionId}`, async () => {
      const isCurrent = workspace.requests.begin('draft');
      const draft = await createDimensionDraft(item.dimensionId);
      if (!isCurrent()) return;
      setDimensionDetail(undefined);
      workspace.open(`/platform/bi/semantics/dimensions/${encodeURIComponent(draft.versionId)}`);
    }, '维度草稿打开失败');
  }

  async function editMetricDraft(item: BiMetricSummary) {
    if (!permissions.canWrite) return;
    await draftAction.runAction(`metric:${item.metricId}`, async () => {
      const isCurrent = workspace.requests.begin('draft');
      const draft = await createMetricDraft(item.metricId);
      if (!isCurrent()) return;
      setMetricDetail(undefined);
      workspace.open(`/platform/bi/semantics/metrics/${encodeURIComponent(draft.versionId)}`);
    }, '指标草稿打开失败');
  }

  function openNewDimension() {
    setEditorModal({ kind: 'dimension', title: '新增维度' });
  }

  function openNewMetric() {
    setEditorModal({ kind: 'metric', title: '新增指标' });
  }

  function refreshActiveResource() {
    if (editorModal?.kind === 'dimension') {
      setDimensionTableKey((value) => value + 1);
    } else if (editorModal?.kind === 'metric') {
      setMetricTableKey((value) => value + 1);
    }
  }

  function closeEditorModal() {
    setEditorModal(undefined);
  }

  function updateEditorDatasetVersion(datasetVersion: BiDatasetVersion | undefined) {
    setEditorModal((current) => current ? { ...current, datasetVersion } : current);
  }

  return (
    <>
      <AnalyticsPageHeader
        title="指标语义"
        description="维护已发布数据集的维度与指标定义。"
        primaryAction={(
          <PermissionGate permissions={['bi:semantic:write']} fallback="disabled">
            {(allowed) => <Button type="primary" disabled={!allowed}
              onClick={activeTab === 'metrics' ? openNewMetric : openNewDimension}>
              {activeTab === 'metrics' ? '新增指标' : '新增维度'}
            </Button>}
          </PermissionGate>
        )}
      />
      <BiResourceActionErrorAlert
        message={draftAction.error}
        onClose={draftAction.clearError}
      />
      <ConsoleTabs tabListLabel="语义模型"
        activeKey={activeTab}
        onChange={setActiveTab}
        items={[
          {
            key: 'dimensions',
            label: '维度',
            children: (
              <BiResourceTable
                recordLayout={{ title: 'dimension', status: 'state' }}
                key={`dimensions-${dimensionTableKey}`}
                title="维度"
                rowKey="dimensionId"
                columns={dimensionColumns(setDimensionDetail, editDimensionDraft, draftAction.runningKey, () => setDimensionTableKey(value => value + 1))}
                queryKey="dimension"
                loadResources={listDimensions}
              />
            )
          },
          {
            key: 'metrics',
            label: '指标',
            children: (
              <BiResourceTable
                recordLayout={{ title: 'metric', status: 'state' }}
                key={`metrics-${metricTableKey}`}
                title="指标"
                rowKey="metricId"
                columns={metricColumns(setMetricDetail, editMetricDraft, draftAction.runningKey, () => setMetricTableKey(value => value + 1))}
                queryKey="metric"
                loadResources={listMetrics}
              />
            )
          }
        ]}
      />
      <BiResourceDetailDrawer
        resourceLabel="维度"
        resource={dimensionDetail}
        open={Boolean(dimensionDetail)}
        onClose={() => setDimensionDetail(undefined)}
      />
      <BiResourceDetailDrawer
        resourceLabel="指标"
        resource={metricDetail}
        open={Boolean(metricDetail)}
        onClose={() => setMetricDetail(undefined)}
      />
      <Modal
        title={editorModal?.title}
        open={Boolean(editorModal)}
        onCancel={closeEditorModal}
        afterClose={() => { if (saved) { workspace.open(`/platform/bi/semantics/${saved.kind === 'dimension' ? 'dimensions' : 'metrics'}/${encodeURIComponent(saved.versionId)}`); setSaved(undefined); } }}
        footer={null}
        width="min(720px, calc(100vw - 24px))"
        destroyOnHidden
      >
        {editorModal && (
          <SemanticEditorModalContent
            editor={editorModal}
            onDatasetVersionLoaded={updateEditorDatasetVersion}
            onSaved={versionId => { if (!editorModal) return; setSaved({ kind: editorModal.kind, versionId }); closeEditorModal(); }}
            onPublished={() => {
              refreshActiveResource();
              closeEditorModal();
            }}
          />
        )}
      </Modal>
    </>
  );
}

function SemanticEditorModalContent({
  editor,
  onDatasetVersionLoaded,
  onSaved,
  onPublished
}: {
  editor: SemanticEditorModalState;
  onDatasetVersionLoaded: (datasetVersion: BiDatasetVersion | undefined) => void;
  onSaved: (versionId: string) => void;
  onPublished: () => void;
}) {
  const permissions = useBiLifecyclePermissions('semantic');
  return (
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <SemanticDatasetVersionSelector
        onLoaded={onDatasetVersionLoaded}
      />
      {editor.kind === 'dimension' ? (
        <DimensionEditor
          embedded
          datasetVersion={editor.datasetVersion}
          permissions={permissions}
          onSaved={version => onSaved(version.versionId)}
          onPublished={onPublished}
        />
      ) : (
        <MetricEditor
          embedded
          datasetVersion={editor.datasetVersion}
          permissions={permissions}
          onSaved={version => onSaved(version.versionId)}
          onPublished={onPublished}
        />
      )}
    </Space>
  );
}

function dimensionColumns(
  showDetail: (item: BiDimensionSummary) => void,
  editDraft: (item: BiDimensionSummary) => Promise<void>,
  runningKey?: string,
  onPublished?: () => void
): ColumnsType<BiDimensionSummary> {
  return [
    {
      title: '维度',
      key: 'dimension',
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
          <MetadataVersionsAction identity={{ scope: 'APP', resourceType: 'BI_DIMENSION', resourceKey: item.dimensionId }} onPublished={onPublished} />
          <Button type="link" size="small" onClick={() => showDetail(item)}>
            详情
          </Button>
          <PermissionGate permissions={['bi:semantic:write']} fallback="disabled"><Button
            type="link"
            size="small"
            loading={runningKey === `dimension:${item.dimensionId}`}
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

function metricColumns(
  showDetail: (item: BiMetricSummary) => void,
  editDraft: (item: BiMetricSummary) => Promise<void>,
  runningKey?: string,
  onPublished?: () => void
): ColumnsType<BiMetricSummary> {
  return [
    {
      title: '指标',
      key: 'metric',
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
          <MetadataVersionsAction identity={{ scope: 'APP', resourceType: 'BI_METRIC', resourceKey: item.metricId }} onPublished={onPublished} />
          <Button type="link" size="small" onClick={() => showDetail(item)}>
            详情
          </Button>
          <PermissionGate permissions={['bi:semantic:write']} fallback="disabled"><Button
            type="link"
            size="small"
            loading={runningKey === `metric:${item.metricId}`}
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
