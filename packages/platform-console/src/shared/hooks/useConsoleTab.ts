import { useState } from 'react';
import { useOutletContext } from 'react-router-dom';
import type { Location, NavigateFunction } from 'react-router-dom';

type TabLocation = Location & { navigate?: NavigateFunction };

// Only a committed router transition changes the active tab. Embedded views have no outlet.
export function useConsoleTab<T extends string>(allowed: readonly T[], fallback: T) {
  const location = useOutletContext<TabLocation | null>();
  const [selection, setSelection] = useState<{ entry?: string; tab: T }>();
  const params = new URLSearchParams(location?.search);
  const requested = selection && selection.entry === location?.key ? selection.tab : params.get('tab');
  const active = allowed.find(tab => tab === requested) ?? fallback;
  function select(tab: T) {
    if (tab === active || !allowed.includes(tab)) return;
    if (!location?.navigate) {
      setSelection({ entry: location?.key, tab });
      return;
    }
    params.set('tab', tab);
    void location.navigate({ pathname: location.pathname, search: params.toString(), hash: location.hash },
      { state: location.state, preventScrollReset: true });
  }
  return [active, select, Boolean(location?.navigate)] as const;
}
