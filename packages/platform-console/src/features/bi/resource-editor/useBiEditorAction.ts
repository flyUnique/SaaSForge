import { useEffect, useRef, useState } from 'react';
import { useSubmissionLock } from '../../../shared/hooks/useSubmissionLock';

/** One write/validation owner per editor, retaining the caller's domain version contract. */
export function useBiEditorAction(identity: string | undefined, setError: (error: string | undefined) => void) {
  const lock = useSubmissionLock();
  const generation = useRef(0);
  const [activeAction, setActiveAction] = useState<string>();
  useEffect(() => {
    generation.current += 1;
    return () => { generation.current += 1; };
  }, [identity]);

  function run(label: string, action: (isCurrent: () => boolean) => Promise<void>) {
    const owner = generation.current;
    return lock.run(async () => {
      const isCurrent = () => owner === generation.current;
      setActiveAction(label);
      setError(undefined);
      try {
        await action(isCurrent);
      } catch (caught) {
        if (isCurrent()) setError(`${label}失败，草稿已保留。${caught instanceof Error ? caught.message : '请稍后重试。'}`);
      } finally {
        setActiveAction(undefined);
      }
    });
  }

  return { run, pending: lock.pending, activeAction, isLocked: lock.isLocked };
}
