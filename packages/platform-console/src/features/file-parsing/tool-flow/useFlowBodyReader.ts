import { type MouseEvent, useId, useRef, useState } from 'react';
import { revealDiagnostic } from '../diagnostics/revealDiagnostic';

/** Explicit close returns to the exact reader. A parent refresh, page change
 * or replacement body clears the selection without moving focus back. */
export function useFlowBodyReader<T>() {
  const [body, setBody] = useState<T>();
  const opener = useRef<HTMLElement>();
  const id = useId();
  function readButton(value: T) {
    const expanded = body === value;
    return {
      'aria-expanded': expanded,
      'aria-controls': expanded ? id : undefined,
      onClick(event: MouseEvent<HTMLElement>) {
        opener.current = event.currentTarget;
        if (expanded)
          revealDiagnostic(
            event.currentTarget.ownerDocument.getElementById(id + '-title')
          );
        else setBody(value);
      }
    };
  }
  function onClose() {
    revealDiagnostic(opener.current ?? null);
    setBody(undefined);
  }
  return { body, setBody, readButton, panel: { id, onClose } };
}
