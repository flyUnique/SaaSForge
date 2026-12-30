import { useEffect, useRef, type RefObject } from 'react';
import { useLocation, useNavigationType } from 'react-router-dom';

/** Restore the initiating link or button once the list route and its page of rows have loaded. */
export function useListReturnFocus(root: RefObject<HTMLElement>, session: string | null) {
  const location = useLocation();
  const navigation = useNavigationType();
  const previous = useRef({ location, session });
  useEffect(() => {
    const source = previous.current;
    previous.current = { location, session };
    if (session !== source.session || location.pathname === source.location.pathname) return;
    if (navigation !== 'POP' && location.state?.restoreListLink !== true) return;
    if (source.location.state?.returnTo !== location.pathname + location.search) return;

    const main = root.current;
    if (!main) return;
    const doc = main.ownerDocument;
    // A workspace can change its version in the URL without changing the originating row.
    const byPath = source.location.state?.returnByPath === true && Boolean(source.location.state.returnEntryKey);
    const destination = source.location.pathname + (byPath ? '' : source.location.search);
    // Several list entries can open the same management route.
    const entryKey = source.location.state?.returnEntryKey;
    const observer = new MutationObserver(findLink);
    const interactions = ['focusin', 'pointerdown', 'keydown', 'wheel'] as const;
    function stop() {
      observer.disconnect();
      for (const type of interactions) doc.removeEventListener(type, stop, true);
    }
    function findLink() {
      const links = main?.querySelectorAll<HTMLElement>('a[data-list-entry], button[data-list-entry]:enabled');
      if (!links?.length) return;
      stop();
      if (doc.activeElement !== main && doc.activeElement !== doc.body) return;
      const link = Array.from(links).find(item => item.dataset.listEntry === destination &&
        item.dataset.listEntryKey === entryKey && !item.closest('[hidden], [inert], [aria-hidden="true"]'));
      if (!link) return;
      link.focus({ preventScroll: true });
      link.scrollIntoView?.({ block: 'center', inline: 'nearest' });
    }

    observer.observe(main, { childList: true, subtree: true });
    for (const type of interactions) doc.addEventListener(type, stop, { capture: true, passive: true });
    findLink();
    return stop;
  }, [location, navigation, root, session]);
}
