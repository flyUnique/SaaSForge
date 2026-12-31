import { Alert, Modal } from 'antd';
import { useParams, useSearchParams } from 'react-router-dom';
import { useState } from 'react';
import { useBiLifecyclePermissions } from '../../features/bi/resource-editor/useBiLifecyclePermissions';
import { BiEditorActivity } from '../../features/bi/workspace/BiEditorModal';
import { useBiWorkspaceNavigation, useBiWorkspaceOwner } from '../../features/bi/workspace/useBiWorkspaceNavigation';
import { ManagementWorkspace } from '../../shared/design/ManagementWorkspace';
import { MetricEditor } from '../../features/bi/semantic-editor/MetricEditor';
import type { BiDatasetVersion } from '../../entities/bi/catalogTypes';
import { SemanticDatasetVersionSelector } from './SemanticDatasetVersionSelector';

export function BiMetricEditorPage() {
  const owner = useBiWorkspaceOwner();
  const { metricId } = useParams();
  return <BiMetricEditorPageContent key={`${owner}:${metricId ?? ''}`} versionId={metricId === 'new' ? undefined : metricId} />;
}

function BiMetricEditorPageContent({ versionId }: { versionId?: string }) {
  const permissions = useBiLifecyclePermissions('semantic');
  const workspace = useBiWorkspaceNavigation('/platform/bi/semantics?tab=metrics');
  const [search] = useSearchParams();
  const [datasetVersion, setDatasetVersion] = useState<BiDatasetVersion>();
  if (!permissions.canRead) return <Alert type="warning" showIcon message="无权查看此 BI 资源" />;
  const editor = <BiEditorActivity.Provider value={workspace.reportActivity}>
    {!versionId && <SemanticDatasetVersionSelector initialDatasetVersionId={search.get('datasetVersionId') ?? undefined} onLoaded={setDatasetVersion} />}
    <MetricEditor embedded versionId={versionId} permissions={permissions} datasetVersion={datasetVersion}
      onSaved={version => { if (!versionId) workspace.deferSaved(`/platform/bi/semantics/metrics/${encodeURIComponent(version.versionId)}`); }} />
  </BiEditorActivity.Provider>;
  return <ManagementWorkspace title="指标编辑" description={versionId ? `版本 ID ${versionId}` : '新建资源'}
    onBack={() => void workspace.onBack()} backLabel="返回查询指标管理" backDisabled={workspace.activity.busy}>
    {versionId ? editor : <Modal open title="指标编辑" footer={null} width="min(720px, calc(100vw - 24px))"
      onCancel={() => void workspace.onBack()} closable={!workspace.activity.busy} maskClosable={!workspace.activity.busy} keyboard={!workspace.activity.busy}>{editor}</Modal>}
  </ManagementWorkspace>;
}
