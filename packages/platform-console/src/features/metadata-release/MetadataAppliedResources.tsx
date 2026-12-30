import { ResponsiveTable } from '../../shared/ui/DataTableShell/ResponsiveTable';
import { metadataResourceIdentity } from '../../shared/api/metadataOwnerContract';
import { Typography } from 'antd';
import { getPlatformRoutePermission } from '../../routePermissions';
import type { ApplicationReceiptView } from '../../shared/api/metadataApplicationApi';
import { usePermissionRequirement } from '../permissions/usePermission';
import { applicationResourceLabels } from './applicationResourceLabels';
import { releaseResourceManagementPath, releaseResourceLabel } from './releaseResourceAdapters';

export function MetadataAppliedResources({ receipt }: { receipt: ApplicationReceiptView }) {
  const resources = receipt.items.map(({ nativeVersion, plan }) => ({
    ...nativeVersion.key, action: plan.action, installedVersionId: nativeVersion.versionId
  }));
  const label = applicationResourceLabels(resources);
  return <section aria-label="已应用资源">
    <Typography.Paragraph strong>已应用资源 · {resources.length} 项</Typography.Paragraph>
    <ResponsiveTable recordLayout={{ title: 'resourceCode', actions: ['action'] }} size="small" dataSource={resources} rowKey={(row) => JSON.stringify([metadataResourceIdentity(row), row.action, row.installedVersionId])}
      scroll={{ x: 600 }} pagination={{ pageSize: 10, showSizeChanger: false, hideOnSinglePage: true }} columns={[
        { title: '资源类型', dataIndex: 'resourceType', width: 140, render: releaseResourceLabel },
        { title: '资源代码', dataIndex: 'resourceCode', ellipsis: true, render: (_, resource) => label(resource, false) },
        { title: '操作', key: 'action', width: 130, render: (_, resource) => {
          const path = releaseResourceManagementPath(resource.resourceType);
          return path ? <ResourceManagementLink path={path} code={label(resource)} /> : '暂无管理入口';
        } }
      ]} />
  </section>;
}

function ResourceManagementLink({ path, code }: { path: string; code: string }) {
  const allowed = usePermissionRequirement(getPlatformRoutePermission(path.split('?')[0]));
  return allowed ? <a href={path} aria-label={`管理 ${code}`}>管理资源</a> : <Typography.Text type="secondary">无查看权限</Typography.Text>;
}
