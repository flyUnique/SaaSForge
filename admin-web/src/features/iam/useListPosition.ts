import { useLayoutEffect, useRef } from 'react';

/** The list stays mounted behind its detail panel. Switching tabs must not move focus back into it. */
export function useListPosition(detailOpen: boolean, active = true) {
  const saved = useRef<{ trigger: HTMLElement; scroller: Element; top: number }>();

  useLayoutEffect(() => {
    const position = saved.current;
    if (!position) return;
    if (!active) {
      saved.current = undefined;
    } else if (detailOpen) {
      position.scroller.scrollTop = 0;
    } else {
      saved.current = undefined;
      if (position.trigger.isConnected) position.trigger.focus({ preventScroll: true });
      position.scroller.scrollTop = position.top;
    }
  }, [active, detailOpen]);

  return (trigger: HTMLElement) => {
    const scroller = document.scrollingElement ?? document.documentElement;
    saved.current = { trigger, scroller, top: scroller.scrollTop };
  };
}
