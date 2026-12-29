import { useEffect, useRef } from 'react';

import { focusDrawerResult } from '../../shared/utils/overlayFocus';

/** A retry replaces its own button. Return to the same picker only while the user is waiting there. */
export function useAgentPickerRetry(sourceId: string | undefined, settled: boolean, reload: () => void) {
  const field = useRef<HTMLDivElement>(null);
  const pending = useRef<string>();
  useEffect(() => {
    if (pending.current !== sourceId) pending.current = undefined;
    if (!pending.current || !settled) return;
    pending.current = undefined;
    focusDrawerResult(field.current?.querySelector<HTMLElement>(
      '[role="combobox"]:not(:disabled), button:not(:disabled)'
    ) ?? null);
  }, [sourceId, settled]);
  return {
    field,
    retry: () => {
      pending.current = sourceId;
      reload();
    }
  };
}
