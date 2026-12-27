import { Alert, Modal } from 'antd';
import { useParams } from 'react-router-dom';
import { useBiLifecyclePermissions } from '../../features/bi/resource-editor/useBiLifecyclePermissions';
import { BiEditorActivity } from '../../features/bi/workspace/BiEditorModal';
import { useBiWorkspaceNavigation, useBiWorkspaceOwner } from '../../features/bi/workspace/useBiWorkspaceNavigation';
import { ManagementWorkspace } from '../../shared/design/ManagementWorkspace';
import { DatasetEditor } from '../../features/bi/dataset-editor/DatasetEditor';

export function BiDatasetEditorPage() {
  const owner = useBiWorkspaceOwner();
  const { datasetId } = useParams();
  return <BiDatasetEditorPageContent key={`${owner}:${datasetId ?? ''}`} versionId={datasetId === 'new' ? undefined : datasetId} />;
}

function BiDatasetEditorPageContent({ versionId }: { versionId?: string }) {
  const permissions = useBiLifecyclePermissions('dataset');
  const workspace = useBiWorkspaceNavigation('/platform/bi/datasets');
  if (!permissions.canRead) return <Alert type="warning" showIcon message="无权查看此 BI 资源" />;
  const editor = <BiEditorActivity.Provider value={workspace.reportActivity}>
    <DatasetEditor embedded versionId={versionId} permissions={permissions}
      onSaved={version => { if (!versionId) workspace.deferSaved(`/platform/bi/datasets/${encodeURIComponent(version.versionId)}`); }} />
  </BiEditorActivity.Provider>;
  return <ManagementWorkspace title="数据集编辑" description={versionId ? `版本 ID ${versionId}` : '新建资源'}
    onBack={() => void workspace.onBack()} backLabel="返回数据集列表" backDisabled={workspace.activity.busy}>
    {versionId ? editor : <Modal open title="数据集编辑" footer={null} width="min(720px, calc(100vw - 24px))"
      onCancel={() => void workspace.onBack()} closable={!workspace.activity.busy} maskClosable={!workspace.activity.busy} keyboard={!workspace.activity.busy}>{editor}</Modal>}
  </ManagementWorkspace>;
}
