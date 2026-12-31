import { useLayoutEffect, useState } from 'react';

/** Use the available content width, including after a sidebar or drawer resize. */
export function useNarrowContainer(breakpoint = 768, fullWidth = 0, paused = false) {
  const [element, ref] = useState<HTMLDivElement | null>(null);
  const [narrow, setNarrow] = useState(() => typeof window !== 'undefined' && window.innerWidth < breakpoint);
  const [constrained, setConstrained] = useState(false);
  useLayoutEffect(() => {
    if (!element || paused) return;
    const update = (width: number) => {
      setNarrow((width || window.innerWidth) < breakpoint);
      setConstrained(width > 0 && width < fullWidth);
    };
    const measure = () => update(element.getBoundingClientRect().width);
    measure();
    const observer = typeof ResizeObserver === 'undefined' ? undefined : new ResizeObserver(entries => {
      const width = entries[0]?.contentRect.width;
      if (width) update(width);
    });
    observer?.observe(element);
    window.addEventListener('resize', measure);
    return () => { observer?.disconnect(); window.removeEventListener('resize', measure); };
  }, [element, breakpoint, fullWidth, paused]);
  return { ref, narrow, constrained, element };
}
