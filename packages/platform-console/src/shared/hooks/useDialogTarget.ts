import { useCallback, useState } from 'react';

/** Keep the outgoing title, fields and footer mounted until Ant finishes its close animation. */
export function useDialogTarget<T>() {
  const [state, setState] = useState<{ open: boolean; value: T }>();
  const close = useCallback(() => setState(current => current?.open ? { ...current, open: false } : current), []);
  return {
    open: state?.open ?? false,
    value: state?.value,
    show: (value: T) => setState({ open: true, value }),
    close,
    afterClose: () => setState(current => current?.open ? current : undefined)
  };
}
