import { useCallback, useState } from 'react';

type DialogState<T> = { phase: 'open' | 'closing' | 'handoff'; value: T };

/** Keep the outgoing title, fields and footer mounted until Ant finishes its close animation. */
export function useDialogTarget<T = void>() {
  const [state, setState] = useState<DialogState<T>>();
  const finish = useCallback((phase: 'closing' | 'handoff') => {
    setState(current => current?.phase === 'open' ? { ...current, phase } : current);
  }, []);
  return {
    open: state?.phase === 'open',
    value: state?.value,
    show: (value: T) => setState({ phase: 'open', value }),
    close: useCallback(() => finish('closing'), [finish]),
    // Remember who owns focus even if the next dialog closes before this one finishes leaving.
    handoff: useCallback(() => finish('handoff'), [finish]),
    focusTriggerAfterClose: state?.phase !== 'handoff',
    afterClose: () => setState(current => current?.phase === 'open' ? current : undefined)
  };
}
