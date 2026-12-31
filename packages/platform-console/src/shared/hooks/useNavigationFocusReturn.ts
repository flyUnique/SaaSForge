import { useLayoutEffect, useRef, type FocusEvent, type RefObject } from 'react';

export const mobileNavigationQuery = '(max-width: 767px)';

/** A breakpoint can remove the focused menu (including its portal) without firing blur. */
export function useNavigationFocusReturn(
  trigger: RefObject<HTMLButtonElement>, layout: 'mobile' | 'collapsed' | 'expanded', owner?: string | null
) {
  const focused = useRef<{ control: HTMLElement; layout: typeof layout; owner?: string | null }>();

  useLayoutEffect(() => {
    const source = focused.current;
    if (!source) return;
    if (source.control.isConnected && source.owner === owner) {
      source.layout = layout;
      return;
    }
    focused.current = undefined;
    const doc = source.control.ownerDocument;
    if (source.layout !== layout && source.owner === owner && doc.activeElement === doc.body) {
      trigger.current?.focus({ preventScroll: true });
    }
  });

  function onFocusCapture(event: FocusEvent<HTMLElement>) {
    focused.current = { control: event.target, layout, owner };
  }

  function onBlurCapture(event: FocusEvent<HTMLElement>) {
    // The mobile stylesheet can hide the old header or sidebar before React
    // receives the media-query change. Keep its source until the new layout.
    if (!event.relatedTarget && window.matchMedia(mobileNavigationQuery).matches !== (layout === 'mobile')) return;
    const source = focused.current;
    queueMicrotask(() => { if (focused.current === source) focused.current = undefined; });
  }

  return { onFocusCapture, onBlurCapture };
}
