import { ResponsiveTable } from '../../shared/ui/DataTableShell/ResponsiveTable';
import { metadataResourceIdentity } from '../../shared/api/metadataOwnerContract';
import { Typography } from 'antd';
import { Link, useOutletContext, type Location, type NavigateFunction } from 'react-router-dom';
import { getPlatformRoutePermission } from '../../routePermissions';
import type { ApplicationReceiptView } from '../../shared/api/metadataApplicationApi';
import { usePermissionRequirement } from '../permissions/usePermission';
import { applicationResourceLabels } from './applicationResourceLabels';
import { releaseResourceManagementPath, releaseResourceLabel } from './releaseResourceAdapters';

const pageSize = 10;

export function MetadataAppliedResources({ receipt }: { receipt: ApplicationReceiptView }) {
  const location = useOutletContext<(Location & { navigate: NavigateFunction }) | null>();
  const saved = location?.state?.appliedResourcePage;
  const page = saved?.applicationId === receipt.applicationId && Number.isSafeInteger(saved.page)
    && saved.page > 0 && saved.page <= Math.ceil(receipt.items.length / pageSize) ? saved.page : 1;
  const resources = receipt.items.map(({ nativeVersion, plan }) => ({
    ...nativeVersion.key, action: plan.action, installedVersionId: nativeVersion.versionId
  }));
  const label = applicationResourceLabels(resources);
  const rowKey = (row: typeof resources[number]) =>
    JSON.stringify([receipt.applicationId, metadataResourceIdentity(row), row.action, row.installedVersionId]);
  const pagination = location?.navigate ? {
    current: page,
    onChange: (next: number) => {
      void location.navigate({ pathname: location.pathname, search: location.search, hash: location.hash }, {
        replace: true, preventScrollReset: true,
        state: { ...location.state, appliedResourcePage: { applicationId: receipt.applicationId, page: next } }
      });
    }
  } : {};
  return <section aria-label="已应用资源">
    <Typography.Paragraph strong>已应用资源 · {resources.length} 项</Typography.Paragraph>
    <ResponsiveTable recordLayout={{ title: 'resourceCode', actions: ['action'] }} size="small" dataSource={resources} rowKey={rowKey}
      scroll={{ x: 600 }} pagination={{ ...pagination, pageSize, showSizeChanger: false, hideOnSinglePage: true }} columns={[
        { title: '资源类型', dataIndex: 'resourceType', width: 140, render: releaseResourceLabel },
        { title: '资源代码', dataIndex: 'resourceCode', ellipsis: true, render: (_, resource) => label(resource, false) },
        { title: '操作', key: 'action', width: 130, render: (_, resource) => {
          const path = releaseResourceManagementPath(resource.resourceType, resource.owner.scope);
          return path ? <ResourceManagementLink path={path} code={label(resource)} entryKey={rowKey(resource)}
            returnTo={location && location.pathname + location.search} /> : '暂无管理入口';
        } }
      ]} />
  </section>;
}

function ResourceManagementLink({ path, code, entryKey, returnTo }: {
  path: string; code: string; entryKey: string; returnTo: string | null;
}) {
  const allowed = usePermissionRequirement(getPlatformRoutePermission(path.split('?')[0]));
  if (!allowed) return <Typography.Text type="secondary">无查看权限</Typography.Text>;
  if (!returnTo) return <a href={path} aria-label={`管理 ${code}`}>管理资源</a>;
  return <Link to={path} aria-label={`管理 ${code}`} data-list-entry={path} data-list-entry-key={entryKey}
    state={{ returnTo, returnEntryKey: entryKey }}>管理资源</Link>;
}
