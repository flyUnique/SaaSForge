import { useMemo } from 'react';
import { useMessageScroll } from '../../shared/hooks/useMessageScroll';

export function useImTimelineScroll(loading: boolean, content: unknown, members: unknown, historyLoading: boolean, contextVisible = false) {
  const revision = useMemo(() => ({ content, members, historyLoading, contextVisible }),
    [content, members, historyLoading, contextVisible]);
  return useMessageScroll(loading, revision);
}
