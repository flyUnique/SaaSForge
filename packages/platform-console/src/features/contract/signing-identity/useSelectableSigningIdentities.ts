import { useEffect, useMemo, useState } from 'react';

import type { ContractSigningIdentityCatalog } from '../../../entities/contract/types';
import { isoInstantBoundary } from '../../../shared/utils/isoInstant';
import { selectableSigningIdentities } from './selectableSigningIdentities';

export function useSelectableSigningIdentities(catalog: ContractSigningIdentityCatalog) {
  const [checkedAt, setCheckedAt] = useState(Date.now);
  const { choices, nextChange } = useMemo(() => {
    const now = Math.max(checkedAt, Date.now());
    let nextChange = Infinity;
    for (const row of catalog.authorizations) {
      if (row.authorizationStatus !== 'ACTIVE') continue;
      for (const value of [row.effectiveFrom, row.effectiveTo]) {
        if (!value) continue;
        const boundary = isoInstantBoundary(value);
        if (boundary > now && boundary < nextChange) nextChange = boundary;
      }
    }
    return { choices: selectableSigningIdentities(catalog, now), nextChange };
  }, [catalog, checkedAt]);

  useEffect(() => {
    if (!Number.isFinite(nextChange)) return;
    // A long grant can exceed the browser timer limit. Recheck the clock before advancing.
    let timer: number;
    function schedule() {
      const now = Date.now();
      if (now >= nextChange) setCheckedAt(now);
      else timer = window.setTimeout(schedule, Math.min(nextChange - now, 2_147_483_647));
    }
    schedule();
    return () => window.clearTimeout(timer);
  }, [nextChange]);

  return choices;
}
