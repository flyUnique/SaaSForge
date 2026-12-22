import { platformMenuItems } from './menu';
import { platformMenuPermissionRequirement } from './permissions';
import type { PermissionRequirement } from './types';

const platformMenuRoutePermissions = Object.fromEntries(platformMenuItems
  .flatMap(item => [item, ...(item.workspaceAreas ?? []).filter(area => area.path !== item.path)])
  .map(item => [item.path, platformMenuPermissionRequirement(item)]));

export const reportViewerCommandPermissions = {
  export: 'report:snapshot:export',
  share: 'report:snapshot:share',
  rerun: 'report:execution:run',
  readExecution: 'report:execution:read',
  cancelExecution: 'report:execution:cancel'
};

export const platformRoutePermissionMap: Record<string, PermissionRequirement> = {
  ...platformMenuRoutePermissions,
  '/platform/bi/datasets': { permissions: ['bi:dataset:read'], mode: 'all' },
  '/platform/bi/data-exchange': {
    permissions: ['data-exchange:data-source:read', 'data-exchange:query:read', 'data-exchange:template:read', 'data-exchange:job:read'],
    mode: 'any'
  },
  '/platform/bi/semantics': { permissions: ['bi:semantic:read'], mode: 'all' },
  '/platform/bi/charts': { permissions: ['bi:chart:read'], mode: 'all' },
  '/platform/bi/dashboards': { permissions: ['bi:dashboard:read'], mode: 'all' },
  '/platform/reports': { permissions: ['report:definition:read'], mode: 'all' },
  '/platform/metadata-releases': {
    permissions: [
      'metadata-release:bundle:read',
      'metadata-release:installation:read',
      'metadata:version-route:read'
    ],
    mode: 'any'
  },
  '/platform/document-templates': {
    permissions: ['document:template:read'],
    mode: 'all'
  }
};

export function getPlatformRoutePermission(path: string): PermissionRequirement | undefined {
  if (platformRoutePermissionMap[path]) {
    return platformRoutePermissionMap[path];
  }
  const dynamicPermission = dynamicPlatformRoutePermission(path);
  if (dynamicPermission) {
    return dynamicPermission;
  }
  if (path.startsWith('/platform/')) {
    return { permissions: [], mode: 'all' };
  }
  return undefined;
}

function dynamicPlatformRoutePermission(path: string): PermissionRequirement | undefined {
  if (/^\/platform\/agents\/[^/]+\/studio$/.test(path)) {
    return { permissions: ['agent:definition:read'], mode: 'all' };
  }
  if (/^\/platform\/file-parsing\/profiles\/[^/]+(?:\/editor)?$/.test(path)) {
    return { permissions: ['file-parsing:profile:read'], mode: 'all' };
  }
  const exchange = /^\/platform\/bi\/data-exchange\/(sources|queries|templates)\/[^/]+$/.exec(path);
  if (exchange) {
    const resource = ({ sources: 'data-source', queries: 'query', templates: 'template' } as Record<string, string>)[exchange[1]];
    return { permissions: [`data-exchange:${resource}:read`], mode: 'all' };
  }
  if (/^\/platform\/bi\/datasets\/[^/]+$/.test(path)) {
    return { permissions: ['bi:dataset:read'], mode: 'all' };
  }
  if (/^\/platform\/bi\/semantics\/(?:dimensions|metrics)\/[^/]+$/.test(path)) {
    return { permissions: ['bi:semantic:read'], mode: 'all' };
  }
  if (/^\/platform\/bi\/charts\/[^/]+$/.test(path)) {
    return { permissions: ['bi:chart:read'], mode: 'all' };
  }
  if (/^\/platform\/bi\/dashboards\/[^/]+\/designer$/.test(path)) {
    return { permissions: ['bi:dashboard:read'], mode: 'all' };
  }
  if (/^\/platform\/reports\/[^/]+\/designer$/.test(path)) {
    return { permissions: ['report:definition:read'], mode: 'all' };
  }
  if (/^\/platform\/metadata-releases\/installations\/[^/]+$/.test(path)) {
    return { permissions: ['metadata-release:installation:read'], mode: 'all' };
  }
  if (/^\/platform\/reports\/[^/]+\/published-designer$/.test(path)) {
    return { permissions: ['report:definition:read'], mode: 'all' };
  }
  if (/^\/platform\/reports\/snapshots\/[^/]+\/viewer$/.test(path)) {
    return { permissions: ['report:snapshot:view'], mode: 'all' };
  }
  if (/^\/platform\/reports\/[^/]+\/viewer$/.test(path)) {
    return { permissions: ['report:snapshot:view'], mode: 'all' };
  }
  if (/^\/platform\/workflow-runs\/[^/]+\/runtime$/.test(path)) {
    return { permissions: ['workflow:run:runtime-read'], mode: 'any' };
  }
  if (/^\/platform\/workflow-templates\/[^/]+\/versions\/[^/]+\/designer$/.test(path)) {
    return { permissions: ['workflow:template:edit', 'workflow:template:publish'], mode: 'any' };
  }
  return undefined;
}
