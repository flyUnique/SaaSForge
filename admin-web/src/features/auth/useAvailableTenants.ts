import { useRequestEpoch } from '@saasforge/platform-console';
import { useCallback, useState } from 'react';

import { fetchAvailableTenants } from '../../shared/api/authApi';
import type { TenantContext } from '../../shared/api/authTypes';

export function useAvailableTenants() {
  const [availableTenants, setAvailableTenants] = useState<TenantContext[]>([]);
  const requests = useRequestEpoch();

  const clearAvailableTenants = useCallback(() => {
    requests.invalidate('tenants');
    setAvailableTenants([]);
  }, [requests]);

  const loadAvailableTenants = useCallback(async () => {
    const current = requests.begin('tenants');
    try {
      const tenants = await fetchAvailableTenants();
      if (current()) setAvailableTenants(tenants);
      return tenants;
    } catch (error) {
      // Drop stale choices after a failed refresh. The header owns retry and recovery.
      if (current()) setAvailableTenants([]);
      throw error;
    }
  }, [requests]);

  return { availableTenants, loadAvailableTenants, clearAvailableTenants };
}
