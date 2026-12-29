import { useState } from 'react';

/** Keep the outgoing title, fields and footer mounted until Ant finishes its close animation. */
export function useDialogTarget<T>() {
  const [state, setState] = useState<{ open: boolean; value: T }>();
  return {
    open: state?.open ?? false,
    value: state?.value,
    show: (value: T) => setState({ open: true, value }),
    close: () => setState(current => current && { ...current, open: false }),
    afterClose: () => setState(current => current?.open ? current : undefined)
  };
}
