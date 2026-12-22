import { useEffect, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { useCredentialSelectionAccess } from '../credentials/useCredentialSelectionAccess';
import { hasAllDataScopes } from '../permissions/dataScopeUtils';
import { usePermission } from '../permissions/usePermission';

/** Selecting an existing reference and storing materials from QR enrollment have separate grants. */
export function useImCredentialAccess() {
  const { me, rolesSet, isSwitchingTenant } = useAuth();
  const { canRead, canSelect, identity } = useCredentialSelectionAccess('tenant');
  const store = usePermission(['credential:record:write', 'credential:binding:write', 'credential:material:use'], 'all');
  const scopes = !isSwitchingTenant && !!me && hasAllDataScopes(
    ['credential:record', 'credential:binding', 'credential:material'], me.dataScopes, rolesSet
  );
  return { identity, canRead, canBind: canSelect && scopes, canEnroll: store && scopes };
}

export function useImProviderCredentialDraft() {
  const { canBind, canEnroll } = useImCredentialAccess();
  const [selected, setSelected] = useState<Record<string, string>>({});
  useEffect(() => {
    if (!canBind) setSelected({});
  }, [canBind]);

  return {
    canBind,
    canEnroll,
    credentialIds: canBind ? selected : {},
    clearCredentials: () => setSelected({}),
    selectCredential(key: string, id: string) {
      if (canBind) setSelected(current => ({ ...current, [key]: id }));
    }
  };
}
