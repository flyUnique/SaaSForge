import { useAuth } from '../auth/AuthProvider';
import { hasAllDataScopes } from '../permissions/dataScopeUtils';

/** Read and write operations share the ALL requirement of their own resource. */
export function useReleaseScopes() {
  const { me, rolesSet, isSwitchingTenant } = useAuth();
  const all = (resource: string) => Boolean(me?.app?.appCode && !isSwitchingTenant &&
    hasAllDataScopes([resource], me.dataScopes, rolesSet));
  return {
    bundles: all('metadata-release:bundle'),
    targets: all('metadata-release:target'),
    installations: all('metadata-release:installation'),
    bindings: all('metadata-release:binding'),
    applications: all('metadata-release:application'),
    routes: all('metadata:version-route'),
    tasks: all('async-task:job'),
    dataSources: all('data-exchange:data-source')
  };
}
