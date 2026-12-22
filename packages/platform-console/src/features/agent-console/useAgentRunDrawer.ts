import { useRef, useState } from 'react';

import { useDrawerFocusReturn } from '../../shared/hooks/useDrawerFocusReturn';

/** Closing returns to the exact trigger. Switching to a conversation leaves focus to the new drawer. */
export function useAgentRunDrawer() {
  const [runId, setRunId] = useState<string>();
  const { captureOpener, returnFocusTo } = useDrawerFocusReturn(Boolean(runId));
  const restore = useRef(false);

  function open(id: string, opener: HTMLElement) {
    captureOpener(opener);
    restore.current = false;
    setRunId(id);
  }

  function close() {
    restore.current = true;
    setRunId(undefined);
  }

  return {
    open,
    closeForConversation: () => setRunId(undefined),
    drawer: { runId, onClose: close, returnFocusTo: () => restore.current ? returnFocusTo() : undefined }
  };
}
