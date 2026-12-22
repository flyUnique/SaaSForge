import { useEffect, useRef } from 'react';

/** Restore once the list has loaded and the document can reach the saved offset. */
export function useListScrollRestore(scrollY: number | undefined, ready: boolean) {
  const restored = useRef(false);

  useEffect(() => {
    if (restored.current || scrollY === undefined || !Number.isFinite(scrollY) || scrollY < 0) return;
    let active = true;
    const cancel = () => {
      restored.current = true;
      observer.disconnect();
    };
    const restore = () => {
      if (!active || restored.current || !ready) return;
      const maximum = Math.max(document.documentElement.scrollHeight, document.body.scrollHeight) - window.innerHeight;
      if (maximum < scrollY) return;
      window.scrollTo(0, scrollY);
      cancel();
    };
    const observer = new ResizeObserver(restore);
    observer.observe(document.body);
    restore();
    window.addEventListener('wheel', cancel, { passive: true });
    window.addEventListener('touchstart', cancel, { passive: true });
    window.addEventListener('keydown', cancel);
    return () => {
      active = false;
      observer.disconnect();
      window.removeEventListener('wheel', cancel);
      window.removeEventListener('touchstart', cancel);
      window.removeEventListener('keydown', cancel);
    };
  }, [ready, scrollY]);
}
