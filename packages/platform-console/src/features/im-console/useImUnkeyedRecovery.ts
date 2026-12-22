import { useEffect } from 'react';
import type { Parser } from '../../shared/api/wire';
import { clearImControl, rememberImControl } from './imControlRecovery';
import { useImControlRecovery } from './useImControlRecovery';
import { watchImLocalDrafts } from './imOutbox';
import { imError } from './imUi';

/** A query can find usable matching state; it cannot prove acceptance of a write without a receipt key. */
export function useImUnkeyedRecovery<T>(name: string, parse: Parser<T>) {
  const { snapshot, issue, update, reload } = useImControlRecovery(name, parse);
  const error = issue ? imError(issue.cause) : '';
  useEffect(() => { watchImLocalDrafts(); }, []);
  function begin(value: T) { if (issue) throw new Error(error); rememberImControl(name, value); update(value); }
  function clear() { clearImControl(name); update(); }
  return { snapshot, begin, clear, issue, error, reload };
}
