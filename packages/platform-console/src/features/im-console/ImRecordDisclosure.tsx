import { Button } from 'antd';
import { useEffect, useId, useLayoutEffect, useRef, useState, type ReactNode, type Ref, type RefObject } from 'react';
import type { ImCursorQuery } from '../../entities/im/requests';
import { imDenied } from './imUi';
import { useImControlScope } from './useImControlScope';

export function ImRecordDisclosure({ label, title, triggerRef, children }: {
  label: string; title: string; triggerRef?: Ref<HTMLButtonElement>;
  children: ReactNode | ((close: () => void) => ReactNode);
}) {
  const [open, setOpen] = useState(false);
  const panelId = useId();
  return <>
    <Button ref={triggerRef} aria-expanded={open} aria-controls={open ? panelId : undefined} onClick={() => setOpen(!open)}>
      {open ? '关闭' + title : label}
    </Button>
    {open && <div id={panelId}>{typeof children === 'function' ? children(() => setOpen(false)) : children}</div>}
  </>;
}

/** Move to a read-only check after the submitting button disappears, unless the user moved elsewhere. */
export function useImCheckFocus(busy: boolean, fallback?: RefObject<HTMLElement>) {
  const requested = useRef(false);
  const pendingRef = useRef<HTMLSpanElement>(null);
  const checkRef = useRef<HTMLButtonElement>(null);
  useLayoutEffect(() => {
    if (!requested.current) return;
    // Keep the drawer's focus trap anchored while the original control is unmounted.
    const target = busy ? pendingRef.current : checkRef.current ?? fallback?.current;
    if (!busy) requested.current = false;
    if (!target || target.closest('[hidden], [inert], [aria-hidden="true"]')) return;
    const { activeElement, body } = target.ownerDocument;
    // The decision is disabled during the preflight read, before it leaves the DOM.
    const disabledHere = activeElement?.matches(':disabled')
      && activeElement.closest('[role="dialog"]') === target.closest('[role="dialog"]');
    if (activeElement === body || disabledHere) target.focus();
  });
  return { pendingRef, checkRef, requestFocus: () => { requested.current = true; } };
}

/** A mismatched response invalidates earlier pages too. Do not retry it from a stale cursor. */
export class ImRecordMismatch extends Error {}

/** Mount under the selected conversation and permission key. Closing discards the whole request scope. */
export function useImRecords<Row>(
  id: string,
  read: (id: string, query: ImCursorQuery, signal: AbortSignal) => Promise<Row[]>,
  cursor: (rows: Row[], previous: string) => string,
  onDenied?: () => void
) {
  return useImRecordPages((query, signal) => read(id, query, signal), cursor, onDenied);
}

export function useImRecordPages<Row>(
  read: (query: ImCursorQuery, signal: AbortSignal) => Promise<Row[]>,
  cursor: (rows: Row[], previous: string) => string,
  onDenied?: () => void
) {
  // The first render precedes the effect. Do not show an empty result or enable actions yet.
  const scope = useImControlScope(true);
  const [rows, setRows] = useState<Row[]>([]);
  const [more, setMore] = useState(false);
  const [retryPage, setRetryPage] = useState(false);
  function load(reset = false) {
    const after = reset ? '0' : cursor(rows, '0');
    return scope.run(signal => read({ after, limit: 20 }, signal), next => {
      setRows(previous => reset ? next : [...previous, ...next]);
      setMore(next.length > 0);
      setRetryPage(false);
    }, error => {
      if (imDenied(error)) onDenied?.();
      else if (error instanceof ImRecordMismatch) {
        setRows([]); setMore(false); setRetryPage(false);
      } else setRetryPage(!reset);
    });
  }
  useEffect(() => {
    void load(true);
    // The disclosure remounts for each opening and change of authority.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  return { scope, rows, more, load, setRows, retryPage };
}
