import { createPath, parsePath } from 'react-router-dom';
import { goldenProfileEntryKeys } from './features/file-parsing/golden/goldenProfileEntry';
import {
  CREDENTIAL_WORKSPACE_PATH,
  MESSAGING_WORKSPACE_PATH,
  getPlatformMenuItemByPath,
  visibleCredentialWorkspaceTabs,
  visibleMessagingWorkspaceTabs
} from './menu';
import { getPlatformConsoleRouteAccess } from './routes';
import type { AuthMeResponse } from './shared/api/authTypes';

// Keep list filters and anchors. Drop object selections and the previous edit scope on a tenant switch.
const tenantSelections: Record<string, readonly string[]> = {
  '/platform/agents': ['thread', 'metadataScope'],
  '/platform/messages': ['metadataScope'],
  '/platform/async-jobs': ['jobId'],
  '/platform/sandboxes': ['sandboxId', 'operationId'],
  '/platform/ai/invocations': ['invocationId'],
  '/platform/workflow-runs': ['runId'],
  '/platform/file-parsing/debug': goldenProfileEntryKeys,
  '/platform/reports': [
    'executionReportDefinitionId', 'executionRequesterId', 'executionTraceId',
    'snapshotReportDefinitionId', 'snapshotReportVersionId', 'scheduleReportDefinitionId'
  ]
};

export function platformTenantSwitchPath(path: string, me: AuthMeResponse) {
  const { pathname, search, hash } = parsePath(path);
  const access = pathname && getPlatformConsoleRouteAccess(pathname);
  if (!access) return path;
  const item = getPlatformMenuItemByPath(access.permissionPath);
  if (!item) return path;

  if (item.path === CREDENTIAL_WORKSPACE_PATH) {
    const params = new URLSearchParams(search);
    const tab = params.get('tab');
    if (tab === null && !params.has('accountId')) return path;
    params.delete('accountId');
    if (tab !== null) {
      const visible = visibleCredentialWorkspaceTabs(
        new Set(me.permissionCodes), new Set(me.roleCodes), me.tenant.tenantType
      );
      if (visible.some(area => area.credentialTab === tab)) params.set('tab', tab);
      else params.delete('tab');
    }
    return createPath({ pathname, search: params.toString(), hash });
  }
  if (item.path === MESSAGING_WORKSPACE_PATH && access.permissionPath !== item.path) {
    const visible = visibleMessagingWorkspaceTabs(
      new Set(me.permissionCodes), new Set(me.roleCodes), me.tenant.tenantType
    );
    return visible.some(area => area.path === access.permissionPath) ? path : item.path;
  }

  if (access.permissionPath !== item.path) return item.path;
  const keys = tenantSelections[item.path];
  if (!keys || !search) return path;
  const params = new URLSearchParams(search);
  if (!keys.some(key => params.has(key))) return path;
  keys.forEach(key => params.delete(key));
  return createPath({ pathname, search: params.toString(), hash });
}
