import { ResponsiveTable } from '../../shared/ui/DataTableShell/ResponsiveTable';
import { metadataResourceIdentity } from '../../shared/api/metadataOwnerContract';
import { Typography } from 'antd';
import { Link, useOutletContext, type Location, type NavigateFunction } from 'react-router-dom';
import { getPlatformRoutePermission } from '../../routePermissions';
import type { ApplicationReceiptView } from '../../shared/api/metadataApplicationApi';
import { useAuth } from '../auth/AuthProvider';
import { canReadGlobalCachePolicies } from '../permissions/cachePolicyAccess';
import { canReadAgentResource } from '../permissions/agentResourceAccess';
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
          return path ? <ResourceManagementLink type={resource.resourceType} scope={resource.owner.scope} path={path} code={label(resource)} entryKey={rowKey(resource)}
            returnTo={location && location.pathname + location.search} /> : '暂无管理入口';
        } }
      ]} />
  </section>;
}

// The parent routes admit readers of any tab. A release link must be usable on its exact tab.
const catalogPermissions: Readonly<Record<string, string>> = {
  EXCHANGE_DATA_SOURCE: 'data-exchange:data-source:read',
  EXCHANGE_QUERY_VERSION: 'data-exchange:query:read',
  EXCHANGE_TEMPLATE: 'data-exchange:template:read',
  CONTRACT_TEMPLATE: 'contract:template:read'
};

const agentCatalogs: Readonly<Record<string, string>> = {
  AGENT_RELEASE: 'agent:definition', AGENT_SKILL_RELEASE: 'agent:skill',
  AGENT_CAPABILITY: 'agent:capability', AGENT_POLICY: 'agent:policy'
};

type ManagementLinkProps = {
  type: string; scope: string; path: string; code: string; entryKey: string; returnTo: string | null;
};

function ResourceManagementLink(props: ManagementLinkProps) {
  const permission = catalogPermissions[props.type];
  const allowed = usePermissionRequirement(permission ? { permissions: [permission], mode: 'all' }
    : getPlatformRoutePermission(props.path.split('?')[0]));
  if (!allowed) return <Typography.Text type="secondary">无查看权限</Typography.Text>;
  if (props.type === 'CACHE_POLICY' && props.scope === 'GLOBAL') return <GlobalCacheLink {...props} />;
  const resource = agentCatalogs[props.type];
  return resource ? <AgentManagementLink {...props} resource={resource} /> : <ManagementLink {...props} />;
}

function GlobalCacheLink(props: ManagementLinkProps) {
  return canReadGlobalCachePolicies(useAuth())
    ? <ManagementLink {...props} /> : <Typography.Text type="secondary">无查看权限</Typography.Text>;
}

function AgentManagementLink({ resource, ...props }: ManagementLinkProps & { resource: string }) {
  const auth = useAuth();
  return canReadAgentResource(auth, resource)
    ? <ManagementLink {...props} /> : <Typography.Text type="secondary">无查看权限</Typography.Text>;
}

function ManagementLink({ path, code, entryKey, returnTo }: ManagementLinkProps) {
  if (!returnTo) return <a href={path} aria-label={`管理 ${code}`}>管理资源</a>;
  return <Link to={path} aria-label={`管理 ${code}`} data-list-entry={path} data-list-entry-key={entryKey}
    state={{ returnTo, returnEntryKey: entryKey }}>管理资源</Link>;
}
