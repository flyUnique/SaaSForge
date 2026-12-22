import { useState } from 'react';
import type { Parser } from '../../shared/api/wire';
import { recoverImControl } from './imControlRecovery';

type Recovered<T> = { snapshot?: T; issue?: { cause: unknown } };

/** Each mounted control owns one session-scoped key. Re-reading never executes its saved operation. */
export function useImControlRecovery<T>(name: string, parse: Parser<T>) {
  function read(): Recovered<T> {
    try { return { snapshot: recoverImControl(name, parse) }; }
    catch (cause) { return { issue: { cause } }; }
  }
  const [state, setState] = useState(read);
  return {
    ...state,
    reload: () => setState(read()),
    update: (snapshot?: T) => setState({ snapshot })
  };
}
