import { useCallback, useRef, useState } from 'react';

/** UI edits only. A late save must not clear changes made after its submitted revision. */
export function useBiDraftChanges() {
  const current = useRef(0);
  const definition = useRef(0);
  const [dirty, setDirty] = useState(false);
  const [definitionDirty, setDefinitionDirty] = useState(false);
  const markMetadataDirty = useCallback(() => { current.current += 1; setDirty(true); }, []);
  const markDirty = useCallback(() => { current.current += 1; definition.current += 1; setDirty(true); setDefinitionDirty(true); }, []);
  const revision = useCallback(() => current.current, []);
  const definitionRevision = useCallback(() => definition.current, []);
  const markDraftSaved = useCallback((saved: number) => { if (saved === definition.current) setDefinitionDirty(false); }, []);
  const markSaved = useCallback((saved: number) => { if (saved === current.current) { setDirty(false); setDefinitionDirty(false); } }, []);
  function track<Args extends unknown[], Result>(action: (...args: Args) => Result) {
    return (...args: Args) => { markDirty(); return action(...args); };
  }
  return { dirty, definitionDirty, markDirty, markMetadataDirty, revision, definitionRevision, markDraftSaved, markSaved, track };
}
