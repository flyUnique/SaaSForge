import { useCallback, useEffect, useRef, useState } from 'react';

import { listInstalledResources } from '../../shared/api/installedResourceApi';
import type { InstalledResourceStatus, InstalledResourceType } from '../../shared/api/installedResourceApi';

/** One request per list page; stale requests cannot overwrite the current page. */
export function useInstalledResources(resourceType: InstalledResourceType) {
  const [statuses, setStatuses] = useState<Record<string, InstalledResourceStatus>>({});
  const [error, setError] = useState(false);
  const sequence = useRef(0);
  useEffect(() => () => { sequence.current += 1; }, []);

  const load = useCallback(async (ids: string[]) => {
    const request = ++sequence.current;
    setError(false);
    try {
      const rows = await listInstalledResources(resourceType, ids);
      if (sequence.current === request) setStatuses(Object.fromEntries(rows.map((row) => [row.resourceId, row])));
    } catch {
      if (sequence.current === request) {
        setStatuses({});
        setError(true);
      }
    }
  }, [resourceType]);

  return { statuses, error, load };
}
