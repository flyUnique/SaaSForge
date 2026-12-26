import { useEffect, useRef, useState } from 'react';
import type { ImAvailability } from '../../entities/im/catalog';
import type { ImCursorQuery } from '../../entities/im/requests';
import { imApi } from '../../shared/api/im/imApi';
import { imCursors, imFirstBy } from './imHelpers';
import { useImControlScope } from './useImControlScope';

export function useImManagementList<Row extends { id: string }>(
  permission: 'canManageBindings' | 'canManageChannels',
  request: (query: ImCursorQuery, signal: AbortSignal) => Promise<Row[]>
) {
  const scope = useImControlScope();
  const [availability, setAvailability] = useState<ImAvailability>();
  const [rows, setRows] = useState<Row[]>([]);
  const [more, setMore] = useState<boolean>();

  // Newly created rows are pinned at the top. Only a server page advances the cursor.
  const cursor = useRef('0');
  function load(reset = false) {
    const after = reset ? '0' : cursor.current;
    return scope.run(signal => request({ after, limit: 20 }, signal), next => {
      cursor.current = imCursors.ids(next, after);
      setRows(current => reset ? next : [...imFirstBy([...current, ...next], row => row.id).values()]);
      setMore(next.length > 0);
    });
  }

  function replaceRow(updated: Row) {
    setRows(current => current.map(row => row.id === updated.id ? updated : row));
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

  return { scope, availability, checkAvailability, rows, setRows, replaceRow, load, more };
}
