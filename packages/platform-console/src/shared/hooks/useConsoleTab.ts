import { useState } from 'react';
import { useOutletContext } from 'react-router-dom';
import type { Location, NavigateFunction } from 'react-router-dom';

type TabLocation = Location & { navigate?: NavigateFunction };

export function useConsoleTab<T extends string>(allowed: readonly T[], fallback: T) {
  return useConsoleSelection('tab', allowed, fallback);
}

// A filter only selects a catalog. App and tenant identity still come from the authenticated session.
export function useConsoleMetadataScope() {
  return useConsoleSelection('metadataScope', ['APP', 'TENANT'] as const, 'TENANT');
}

// Only a committed transition changes the selection. Embedded views have no router outlet.
function useConsoleSelection<T extends string>(param: string, allowed: readonly T[], fallback: T) {
  const location = useOutletContext<TabLocation | null>();
  const [selection, setSelection] = useState<{ entry?: string; value: T }>();
  const params = new URLSearchParams(location?.search);
  const requested = selection && selection.entry === location?.key ? selection.value : params.get(param);
  const active = allowed.find(value => value === requested) ?? fallback;
  function select(value: T) {
    if (value === active || !allowed.includes(value)) return;
    if (!location?.navigate) {
      setSelection({ entry: location?.key, value });
      return;
    }
    params.set(param, value);
    void location.navigate({ pathname: location.pathname, search: params.toString(), hash: location.hash },
      { state: location.state, preventScrollReset: true });
  }
  return [active, select, Boolean(location?.navigate)] as const;
}
