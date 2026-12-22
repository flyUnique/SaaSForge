import { useAuth } from '../auth/AuthProvider';
import { usePermission } from '../permissions/usePermission';
import { useReleaseScopes } from './useReleaseScopes';

export type ReleaseBundleAccess = ReturnType<typeof useReleaseBundleAccess>;

export function useReleaseBundleAccess() {
  const { me, sessionVersion, isSwitchingTenant } = useAuth();
  const appCode = me?.app?.appCode;
  const scopes = useReleaseScopes();
  const read = usePermission(['metadata-release:bundle:read']) && scopes.bundles;
  const write = usePermission(['metadata-release:bundle:write']);
  const targets = usePermission(['metadata-release:target:read']) && scopes.targets;
  const push = usePermission(['metadata-release:bundle:push']);
  const available = Boolean(appCode && !isSwitchingTenant && read);
  const owner = JSON.stringify([sessionVersion, me?.app?.appId, appCode, me?.tenant.tenantId,
    me?.principal.principalType, me?.principal.principalId, isSwitchingTenant, read]);
  const unavailable = isSwitchingTenant ? '正在切换租户…' : !appCode ? '当前会话缺少应用信息。'
    : !read ? '当前账号没有发布包查看权限。' : undefined;
  return {
    appCode, owner, unavailable, canCreate: available && write,
    canReadTargets: available && targets, canPush: available && targets && push
  };
}
