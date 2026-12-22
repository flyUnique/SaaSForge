import { useEffect, useRef, useState } from 'react';
import { cancelAgentRun } from '../../shared/api/agentApi';
import { getAuthSessionVersion } from '../../shared/api/authSessionStorage';
import { createIdempotencyKey } from './createIdempotencyKey';

export function useAgentConversationCancellation(threadId: string | undefined, onCancelled: () => Promise<void>) {
  const attempt = useRef<{ runId: string; key: string; busy: boolean }>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();

  useEffect(() => {
    setBusy(false);
    setError(undefined);
    return () => { attempt.current = undefined; };
  }, [threadId]);

  async function cancel(runId: string) {
    if (!threadId || attempt.current?.busy) return;
    const current = attempt.current?.runId === runId ? attempt.current
      : { runId, key: createIdempotencyKey('agent-cancel'), busy: false };
    const session = getAuthSessionVersion();
    const isCurrent = () => attempt.current === current && getAuthSessionVersion() === session;
    attempt.current = current;
    current.busy = true;
    setBusy(true);
    setError(undefined);
    try {
      await cancelAgentRun(runId, current.key);
      if (!isCurrent()) return;
      try {
        await onCancelled();
      } catch {
        if (isCurrent()) setError('取消请求已提交，但刷新失败。可稍后刷新。');
      }
    } catch (caught) {
      if (isCurrent()) setError(caught instanceof Error ? caught.message : '取消失败');
    } finally {
      current.busy = false;
      if (isCurrent()) setBusy(false);
    }
  }

  return { cancel, busy, error, isBusy: () => attempt.current?.busy === true };
}
