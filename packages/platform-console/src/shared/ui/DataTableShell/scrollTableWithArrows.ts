import type { KeyboardEvent } from 'react';

/** Some engines do not scroll a focused overflow region with horizontal arrow keys. */
export function scrollTableWithArrows(event: KeyboardEvent<HTMLElement>, viewport = event.currentTarget) {
  if (event.target !== viewport || event.defaultPrevented || event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return;
  if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') return;
  const width = viewport.clientWidth;
  if (width && viewport.scrollWidth <= width) return;
  event.preventDefault();
  viewport.scrollLeft += (event.key === 'ArrowRight' ? 1 : -1) * Math.max(80, Math.round(width / 2));
}
