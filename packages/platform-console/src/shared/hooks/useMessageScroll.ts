import { useCallback, useLayoutEffect, useRef, useState } from 'react';

type Anchor = { element: HTMLElement; top: number };

function visibleAnchor(node: HTMLElement): Anchor | undefined {
  const items = node.querySelectorAll<HTMLElement>('[data-message-id]');
  const start = node.getBoundingClientRect().top;
  // Messages form a single vertical column. Avoid forcing a layout read for every earlier row.
  let low = 0;
  let high = items.length;
  let result: Anchor | undefined;
  while (low < high) {
    const index = Math.floor((low + high) / 2);
    const element = items[index];
    const { top, bottom } = element.getBoundingClientRect();
    if (bottom <= start) low = index + 1;
    else {
      result = { element, top };
      high = index;
    }
  }
  return result;
}

/** Keep a visible message at the same pixel when earlier history or metadata changes its layout. */
export function useMessageScroll(loading: boolean, revision: unknown) {
  const timeline = useRef<HTMLElement>(null);
  const list = useRef<HTMLDivElement>(null);
  const followTail = useRef(true);
  const initialized = useRef(false);
  const anchor = useRef<Anchor>();
  const [atTail, setAtTail] = useState(true);
  const jumpToLatest = useCallback(() => {
    followTail.current = true; setAtTail(true); anchor.current = undefined;
    if (timeline.current) timeline.current.scrollTop = timeline.current.scrollHeight;
  }, []);
  const holdPosition = useCallback(() => {
    followTail.current = false; setAtTail(false);
    if (timeline.current) anchor.current = visibleAnchor(timeline.current);
  }, []);
  const onScroll = () => {
    const node = timeline.current;
    if (!node || !initialized.current) return;
    followTail.current = node.scrollHeight - node.scrollTop - node.clientHeight < 64;
    setAtTail(followTail.current);
    anchor.current = followTail.current ? undefined : visibleAnchor(node);
  };
  const align = useCallback(() => {
    const node = timeline.current;
    if (!node || !initialized.current) return;
    const saved = anchor.current;
    if (followTail.current || !saved || !node.contains(saved.element)) {
      jumpToLatest();
      return;
    }
    const top = saved.element.getBoundingClientRect().top;
    // A notice above the viewport must not scroll the retry control out of view.
    // Once older rows arrive the saved message is no longer first, so restore its pixel.
    if (node.scrollTop <= 0 && saved.element === node.querySelector('[data-message-id]')) {
      saved.top = top;
      return;
    }
    const offset = top - saved.top;
    if (Math.abs(offset) >= 0.5) node.scrollTop += offset;
  }, [jumpToLatest]);

  useLayoutEffect(() => {
    if (loading) {
      initialized.current = false; followTail.current = true; anchor.current = undefined; setAtTail(true);
      return;
    }
    initialized.current = true;
    align();
  }, [align, loading, revision]);

  useLayoutEffect(() => {
    if (loading || !timeline.current || !list.current || typeof ResizeObserver === 'undefined') return;
    // The renderer can mount messages or finish measuring their content after the parent commit.
    const observer = new ResizeObserver(align);
    observer.observe(timeline.current);
    observer.observe(list.current);
    return () => observer.disconnect();
  }, [align, loading]);
  return { timeline, list, atTail, onScroll, holdPosition, jumpToLatest };
}
