import { useLayoutEffect, useRef } from 'react';

// Keep the selected button visible within its list. Do not move keyboard focus
// or the surrounding document when the user operates the adjacent pane.
export function useGoldenSelection(
  page: number,
  selection?: string,
  filter?: string
) {
  const list = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    const container = list.current;
    if (!container) return;
    const active = container.querySelector<HTMLElement>(
      '[aria-pressed="true"]'
    );
    if (!active) {
      container.scrollTop = 0;
      return;
    }
    // Portaled drawers and the responsive sidebar can be mounted before they are visible.
    const reveal = () => {
      if (!container.clientHeight) return;
      const top = active.offsetTop;
      const bottom = top + active.offsetHeight;
      if (
        top < container.scrollTop ||
        bottom > container.scrollTop + container.clientHeight
      ) {
        container.scrollTop = Math.max(
          0,
          top - Math.max(0, (container.clientHeight - active.offsetHeight) / 2)
        );
      }
    };
    reveal();
    if (typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(reveal);
    observer.observe(container);
    return () => observer.disconnect();
  }, [page, selection, filter]);

  return list;
}
