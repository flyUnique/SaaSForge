import { ActionPopconfirm } from '../../shared/design/ActionPopconfirm';
import { useBiWorkspaceNavigation, useBiWorkspaceOwner } from '../../features/bi/workspace/useBiWorkspaceNavigation';
import { BiEditorModal as Modal } from '../../features/bi/workspace/BiEditorModal';
import { useBiLifecyclePermissions } from '../../features/bi/resource-editor/useBiLifecyclePermissions';
import { useFeedback } from '../../shared/design/useFeedback';
import { MetadataVersionsAction } from '../../features/metadata-change/MetadataVersionsAction';
import { Alert, Button, Space, Tag, Tooltip, Typography} from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useRef, useState } from 'react';

import type { BiDatasetListQuery } from '../../entities/bi/catalogTypes';
import { InstalledResourceState } from '../../features/installed-resources/InstalledResourceState';
import { useInstalledResources } from '../../features/installed-resources/useInstalledResources';
import type { BiDatasetSummary } from '../../entities/bi/catalogTypes';
import { createDatasetDraft, disableDataset, enableDataset, listDatasets } from '../../shared/api/biApi';
import { DatasetEditor } from '../../features/bi/dataset-editor/DatasetEditor';
import { PermissionGate } from '../../features/permissions/PermissionGate';
import { BiResourceActionErrorAlert, useBiResourceActionFeedback } from '../../features/bi/resource-center/BiResourceActionFeedback';
import { BiResourceDetailDrawer } from '../../features/bi/resource-center/BiResourceDetailDrawer';
import { BiResourceTable } from '../../features/bi/resource-center/BiResourceTable';
import { AnalyticsPageHeader } from '../../features/bi/workspace/AnalyticsPageHeader';

type DatasetEditorModalState = {
  title: string;
};

export function BiDatasetsPage() {
  const owner = useBiWorkspaceOwner();
  return <BiDatasetsPageContent key={owner} />;
}

function BiDatasetsPageContent() {
  const workspace = useBiWorkspaceNavigation('/platform/bi/datasets');
  const [savedVersionId, setSavedVersionId] = useState<string>();
  const permissions = useBiLifecyclePermissions('dataset');
  const { message } = useFeedback();
  const [detail, setDetail] = useState<BiDatasetSummary>();
  const [editorModal, setEditorModal] = useState<DatasetEditorModalState>();
  const reloadList = useRef<() => Promise<void>>(null);
  const draftAction = useBiResourceActionFeedback();
  const { statuses: installed, error: installationError, load: loadInstalled } = useInstalledResources('BI_DATASET_VERSION');
  const datasetRequestSequence = useRef(0);
  const loadDatasets = useCallback(async (query: BiDatasetListQuery) => {
    const request = ++datasetRequestSequence.current;
    const page = await listDatasets(query);
    if (request === datasetRequestSequence.current) {
      await loadInstalled(page.items.map((item) => item.datasetId));
    }
    return page;
  }, [loadInstalled]);

  async function toggleEnabled(item: BiDatasetSummary) {
    await draftAction.runAction(`dataset-toggle:${item.datasetId}`, async () => {
      if (item.enabled) {
        await disableDataset(item.datasetId, item.versionNo);
        message.success('数据集已停用');
      } else {
        await enableDataset(item.datasetId, item.versionNo);
        message.success('数据集已启用');
      }
      await refreshDatasetList();
    }, `数据集${item.enabled ? '停用' : '启用'}失败`);
  }

  async function editDraft(item: BiDatasetSummary) {
    if (!permissions.canWrite) return;
    await draftAction.runAction(`dataset:${item.datasetId}`, async () => {
      const isCurrent = workspace.requests.begin('draft');
      const draft = await createDatasetDraft(item.datasetId);
      if (!isCurrent()) return;
      setDetail(undefined);
      workspace.open(`/platform/bi/datasets/${encodeURIComponent(draft.versionId)}`);
    }, '数据集草稿打开失败');
  }

  function openNewDataset() {
    setEditorModal({ title: '新增数据集' });
  }

  function closeEditorModal() {
    setEditorModal(undefined);
  }

  function refreshDatasetList() {
    return reloadList.current?.();
  }

  const columns: ColumnsType<BiDatasetSummary> = [
    {
      title: '数据集',
      key: 'dataset',
      render: (_, item) => (
        <Space direction="vertical" size={2}>
          <Typography.Text strong>{item.name}</Typography.Text>
          <Typography.Text type="secondary">{item.code}</Typography.Text>
          {item.description && <Typography.Text type="secondary">{item.description}</Typography.Text>}
        </Space>
      )
    },
    {
      title: '启用状态',
      dataIndex: 'enabled',
      width: 120,
      render: (enabled: boolean, item) => (
        <Space direction="vertical" size={2}>
          {installed[item.datasetId] && <InstalledResourceState status={installed[item.datasetId]} />}
          {(!installed[item.datasetId] || enabled || item.currentPublishedVersionId)
            && <Tag color={enabled ? 'green' : 'default'}>{installed[item.datasetId] ? '本地：' : ''}{enabled ? '已启用' : '已停用'}</Tag>}
        </Space>
      )
    },
    {
      title: '当前发布版本',
      dataIndex: 'currentPublishedVersionId',
      width: 180,
      render: (versionId: string | undefined, item) => versionId ? (
        <Space direction="vertical" size={2}>
          <Tag color="blue">已发布</Tag>
          <Typography.Text type="secondary">{`版本 ID ${versionId}`}</Typography.Text>
        </Space>
      ) : (
        <Tag>{installed[item.datasetId] ? '无本地发布版本' : '未发布'}</Tag>
      )
    },
    {
      title: '操作',
      key: 'actions',
      width: 280,
      render: (_, item) => {
        const enableWithoutPublishedVersion = !item.enabled && !item.currentPublishedVersionId;
        const toggleButton = (
          <Button
            type="link"
            size="small"
            danger={item.enabled}
            loading={draftAction.runningKey === `dataset-toggle:${item.datasetId}`}
            disabled={Boolean(draftAction.runningKey) || enableWithoutPublishedVersion}
          >
            {item.enabled ? '停用' : '启用'}
          </Button>
        );
        return (
          <Space>
            <MetadataVersionsAction identity={{ scope: 'APP', resourceType: 'BI_DATASET', resourceKey: item.datasetId }} onPublished={refreshDatasetList} />
            <Button type="link" size="small" onClick={() => setDetail(item)}>
              详情
            </Button>
            <PermissionGate permissions={['bi:dataset:write']} fallback="disabled"><Button
              type="link"
              size="small"
              loading={draftAction.runningKey === `dataset:${item.datasetId}`}
              disabled={Boolean(draftAction.runningKey)}
              onClick={() => void editDraft(item)}
            >
              {installed[item.datasetId] ? '编辑本地草稿' : '编辑草稿'}
            </Button></PermissionGate>
            {(!installed[item.datasetId] || item.currentPublishedVersionId || item.enabled) && <PermissionGate permissions={['bi:dataset:publish']}>
              {enableWithoutPublishedVersion ? (
                <Tooltip title="没有已发布版本，先发布数据集版本后再启用。">
                  <span>{toggleButton}</span>
                </Tooltip>
              ) : (
                <ActionPopconfirm
                  title={`确认${item.enabled ? '停用' : '启用'}该数据集？`}
                  okText={`确定${item.enabled ? '停用' : '启用'}`}
                  cancelText="取消"
                  onConfirm={() => toggleEnabled(item)}
                >
                  {toggleButton}
                </ActionPopconfirm>
              )}
            </PermissionGate>}
          </Space>
        );
      }
    }
  ];

  return (
    <>
      <AnalyticsPageHeader
        title="数据集"
        description="基于已发布查询整理可复用数据，完成绑定、校验后在本环境发布。"
        primaryAction={(
          <PermissionGate permissions={['bi:dataset:write']} fallback="disabled">
            {(allowed) => <Button type="primary" disabled={!allowed} onClick={openNewDataset}>新增数据集</Button>}
          </PermissionGate>
        )}
      />
      <BiResourceTable
        recordLayout={{ title: 'dataset', status: 'enabled' }}
        reloadRef={reloadList}
        title="数据集定义"
        rowKey="datasetId"
        columns={columns}
        queryKey="dataset"
        loadResources={loadDatasets}
        alert={(
          <Space direction="vertical" style={{ width: '100%' }}>
            <BiResourceActionErrorAlert message={draftAction.error} onClose={draftAction.clearError} />
            {installationError && <Alert type="warning" showIcon message="安装状态加载失败，当前仅显示本地状态" />}
          </Space>
        )}
      />
      <BiResourceDetailDrawer
        resourceLabel="数据集"
        resource={detail}
        open={Boolean(detail)}
        onClose={() => setDetail(undefined)}
        extraItems={detail && installed[detail.datasetId] ? [{ key: 'installation', label: '安装状态',
          children: <InstalledResourceState status={installed[detail.datasetId]} /> }] : []}
      />
      <Modal
        title={editorModal?.title}
        open={Boolean(editorModal)}
        onCancel={closeEditorModal}
        afterClose={() => { if (savedVersionId) { workspace.open(`/platform/bi/datasets/${encodeURIComponent(savedVersionId)}`); setSavedVersionId(undefined); } }}
        footer={null}
        width="min(720px, calc(100vw - 24px))"
        destroyOnHidden
      >
        {editorModal && (
          <DatasetEditor
            embedded
            permissions={permissions}
            onSaved={version => { setSavedVersionId(version.versionId); closeEditorModal(); }}
            onPublished={() => {
              refreshDatasetList();
              closeEditorModal();
            }}
          />
        )}
      </Modal>
    </>
  );
}
