import { useEffect, useState } from 'react';
import type { ImAvailability } from '../../entities/im/catalog';
import type { ImCursorQuery } from '../../entities/im/requests';
import { imApi } from '../../shared/api/im/imApi';
import { useImControlScope } from './useImControlScope';

export function useImManagementList<Row extends { id: string }>(
  permission: 'canManageBindings' | 'canManageChannels',
  request: (query: ImCursorQuery, signal: AbortSignal) => Promise<Row[]>
) {
  const scope = useImControlScope();
  const [availability, setAvailability] = useState<ImAvailability>();
  const [rows, setRows] = useState<Row[]>([]);
  const [more, setMore] = useState<boolean>();

  function load(reset = false) {
    const after = reset ? '0' : rows.at(-1)?.id ?? '0';
    return scope.run(signal => request({ after, limit: 20 }, signal), next => {
      setRows(current => reset ? next : [...current, ...next]);
      setMore(next.length > 0);
    });
  }

  function checkAvailability() {
    return scope.run(signal => imApi.availability(signal), result => {
      setAvailability(result);
      if (result.enabled && result[permission]) void load(true);
    });
  }

  useEffect(() => {
    void checkAvailability();
    // The parent remounts this workbench for every session and principal change.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  return { scope, availability, checkAvailability, rows, setRows, load, more };
}
