import type { Input } from 'antd';
import { useLayoutEffect, useRef, type ElementRef } from 'react';

/** Only a repair within the same open conversation may move focus to its composer. */
export function useAgentRecoveryInput(scope: string | null | undefined, blocked: boolean) {
  const input = useRef<ElementRef<typeof Input.TextArea>>(null);
  const last = useRef({ scope, blocked });
  useLayoutEffect(() => {
    if (scope && last.current.scope === scope && last.current.blocked && !blocked) input.current?.focus();
    last.current = { scope, blocked };
  }, [scope, blocked]);
  return input;
}
