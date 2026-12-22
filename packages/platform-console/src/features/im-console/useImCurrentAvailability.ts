import { useEffect, useRef, useState } from 'react';
import type { ImAvailability } from '../../entities/im/catalog';
import { imApi } from '../../shared/api/im/imApi';
import { watchImAuthority } from './imAuthority';
import { imError } from './imUi';

/** Revalidate permission changes without deriving server expiry from formatted wall times. */
export function useImCurrentAvailability(initial: ImAvailability, onChanged: () => void) {
  const [value, setValue] = useState<ImAvailability | undefined>(initial); const [error, setError] = useState('');
  const change = useRef(onChanged); change.current = onChanged;
  const checkCurrent = useRef<() => Promise<void>>();
  useEffect(() => {
    let last: string | undefined = JSON.stringify(initial);
    const withdraw = () => { last = undefined; setValue(undefined); };
    const check = watchImAuthority({
      read: signal => imApi.availability(signal),
      timeoutMessage: '权限核验超时，请刷新状态',
      withdraw,
      fail: error => { withdraw(); setError(imError(error)); },
      accept: next => {
        const signature = JSON.stringify(next);
        if (last !== signature && next.enabled && next.canRead) change.current();
        last = signature;
        setValue(next);
        setError('');
      }
    });
    checkCurrent.current = check.refresh;
    return () => { checkCurrent.current = undefined; check.stop(); };
    // A new selected scope remounts this hook.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  return { value, error, refresh: () => { void checkCurrent.current?.(); } };
}
