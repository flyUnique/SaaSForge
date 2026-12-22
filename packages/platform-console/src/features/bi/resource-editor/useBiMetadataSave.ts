import { useCallback, useMemo, useRef } from 'react';
import type { BiMetadataPayload } from '../../../entities/bi/catalogTypes';

type Metadata = { name: string; description?: string; versionNo: string };

/** Keeps the root CAS independent of the draft CAS across a partially completed save. */
export function useBiMetadataSave(
  read: (id: string) => Promise<Metadata>,
  update: (id: string, payload: BiMetadataPayload) => Promise<void>
) {
  const saved = useRef<{ id: string; value: Metadata }>();

  const initialize = useCallback((id: string, value: Metadata) => {
    saved.current = { id, value };
  }, []);

  const save = useCallback(async (id: string, desired: { name: string; description?: string }, isCurrent: () => boolean) => {
    const snapshot = saved.current?.id === id ? saved.current.value : await read(id);
    if (!isCurrent()) return undefined;
    initialize(id, snapshot);
    if (snapshot.name !== desired.name || (snapshot.description ?? '') !== (desired.description ?? '')) {
      await update(id, { ...desired, expectedVersionNo: snapshot.versionNo });
      if (!isCurrent()) return undefined;
      // Every native metadata PUT advances version_no by one; do not refresh past another writer's CAS.
      initialize(id, { ...desired, versionNo: (BigInt(snapshot.versionNo) + 1n).toString() });
    }
    return saved.current?.value.versionNo;
  }, [read, update, initialize]);

  const versionNo = useCallback(() => saved.current?.value.versionNo, []);
  const advance = useCallback((id: string) => {
    if (saved.current?.id !== id) throw new Error('请重新加载资源元数据');
    saved.current.value = { ...saved.current.value, versionNo: (BigInt(saved.current.value.versionNo) + 1n).toString() };
    return saved.current.value.versionNo;
  }, []);
  return useMemo(() => ({ initialize, save, versionNo, advance }), [initialize, save, versionNo, advance]);
}
