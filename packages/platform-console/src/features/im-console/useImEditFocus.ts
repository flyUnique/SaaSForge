import { useRef } from 'react';
import { useOverlayFocusRestore } from '../../shared/hooks/useOverlayFocusRestore';

/** An inline editor replaces its opener. Restore the matching row's new button only. */
export function useImEditFocus(editing: string | undefined) {
  const buttons = useRef(new Map<string, HTMLButtonElement>());
  const find = () => editing ? buttons.current.get(editing) : undefined;
  useOverlayFocusRestore(Boolean(editing), find(), find);
  return (id: string) => (node: HTMLButtonElement | null) => {
    if (node) buttons.current.set(id, node);
    else buttons.current.delete(id);
  };
}
