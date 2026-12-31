import { createContext, useContext, useLayoutEffect, type Dispatch, type SetStateAction } from 'react';

export const RowDrawerContext = createContext<Dispatch<SetStateAction<number>> | null>(null);

/** Only a drawer rendered by a cell needs to keep that cell mounted. */
export function useRowDrawer(open: boolean) {
  const setCount = useContext(RowDrawerContext);
  useLayoutEffect(() => {
    if (!open || !setCount) return;
    setCount(count => count + 1);
    return () => setCount(count => count - 1);
  }, [open, setCount]);
}
