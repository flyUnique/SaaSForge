import type { PlatformConsoleAuthState } from '../../types';

export function canReadGlobalCachePolicies({ me, rolesSet }: PlatformConsoleAuthState) {
  return me?.tenant.tenantType === 'ADMIN' && rolesSet.has('SUPER_ADMIN');
}
