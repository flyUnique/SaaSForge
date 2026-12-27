import { Alert, Modal } from 'antd';
import { useParams } from 'react-router-dom';
import { useBiLifecyclePermissions } from '../../features/bi/resource-editor/useBiLifecyclePermissions';
import { BiEditorActivity } from '../../features/bi/workspace/BiEditorModal';
import { useBiWorkspaceNavigation, useBiWorkspaceOwner } from '../../features/bi/workspace/useBiWorkspaceNavigation';
import { ManagementWorkspace } from '../../shared/design/ManagementWorkspace';
import { DashboardDesigner } from '../../features/bi/dashboard-designer/DashboardDesigner';

export function BiDashboardDesignerPage() {
  const owner = useBiWorkspaceOwner();
  const { dashboardId } = useParams();
  return <BiDashboardDesignerPageContent key={`${owner}:${dashboardId ?? ''}`} versionId={dashboardId === 'new' ? undefined : dashboardId} />;
}

function BiDashboardDesignerPageContent({ versionId }: { versionId?: string }) {
  const permissions = useBiLifecyclePermissions('dashboard');
  const workspace = useBiWorkspaceNavigation('/platform/bi/dashboards');
  if (!permissions.canRead) return <Alert type="warning" showIcon message="无权查看此 BI 资源" />;
  const editor = <BiEditorActivity.Provider value={workspace.reportActivity}>
    <DashboardDesigner embedded versionId={versionId} permissions={permissions}
      onSaved={version => { if (!versionId) workspace.deferSaved(`/platform/bi/dashboards/${encodeURIComponent(version.versionId)}/designer`); }} />
  </BiEditorActivity.Provider>;
  return <ManagementWorkspace title="Dashboard 设计器" description={versionId ? `版本 ID ${versionId}` : '新建资源'}
    onBack={() => void workspace.onBack()} backLabel="返回看板列表" backDisabled={workspace.activity.busy}>
    {versionId ? editor : <Modal open title="Dashboard 设计器" footer={null} width="min(720px, calc(100vw - 24px))"
      onCancel={() => void workspace.onBack()} closable={!workspace.activity.busy} maskClosable={!workspace.activity.busy} keyboard={!workspace.activity.busy}>{editor}</Modal>}
  </ManagementWorkspace>;
}
