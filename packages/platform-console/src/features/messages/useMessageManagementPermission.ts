import { useAuth } from '../auth/AuthProvider';
import { hasAllDataScopes } from '../permissions/dataScopeUtils';
import { usePermission } from '../permissions/usePermission';

/** Message writes require both the API permission and its ALL data scope. */
export function useMessageManagementPermission() {
  const { me, rolesSet } = useAuth();
  return (
    usePermission(['notification:message:manage']) &&
    hasAllDataScopes(['notification:message'], me?.dataScopes ?? [], rolesSet)
  );
}
