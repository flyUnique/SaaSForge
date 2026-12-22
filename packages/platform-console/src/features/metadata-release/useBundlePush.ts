import { useCallback, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { ApiError } from '../../shared/api/httpClient';
import { pushReleaseBundle, type PromotionReceipt } from '../../shared/api/metadataReleaseApi';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { releasePushIntent } from './releasePushIntent';

/** The session owns the operation. Only its active bundle and target can display a receipt. */
export function useBundlePush(
  bundleId: string | undefined,
  targetId: string | undefined,
  mode: 'wizard' | 'history',
  owner: string,
  onPushed?: (receipt: PromotionReceipt) => void
) {
  const submission = useSubmissionLock();
  const requests = useRequestEpoch();
  const keys = useRef(new Map<string, string>());
  const [receipt, setReceipt] = useState<PromotionReceipt>();
  const [error, setError] = useState<string>();
  const [recovered, setRecovered] = useState(false);
  const [issue, setIssue] = useState<{ cause: unknown }>();
  const intent = useMemo(() => bundleId && targetId
    ? releasePushIntent(owner, bundleId, targetId) : undefined, [owner, bundleId, targetId]);
  const restore = useCallback(() => {
    setIssue(undefined);
    setError(undefined);
    try {
      setRecovered(Boolean(intent?.read()));
    } catch (cause) {
      setRecovered(false);
      setIssue({ cause });
    }
  }, [intent]);

  useLayoutEffect(() => {
    keys.current.clear();
  }, [owner, bundleId]);

  useLayoutEffect(() => {
    setReceipt(undefined);
    restore();
    return () => requests.invalidate('push');
  }, [requests, restore]);

  // The loading button retains keyboard focus. The lock rejects repeated clicks synchronously.
  const canSubmit = Boolean(intent && !receipt && !issue);
  function push() {
    if (!canSubmit || !intent || !bundleId || !targetId || submission.isLocked()) return;
    const current = requests.begin('push');
    void submission.run(async () => {
      if (!current()) return;
      let key: string;
      try {
        key = intent.reserve(mode, keys.current.get(targetId));
      } catch (cause) {
        setIssue({ cause });
        setError('无法确认本标签页的推送记录，本次未发送。');
        return;
      }
      keys.current.set(targetId, key);
      setRecovered(false);
      setError(undefined);
      let result: PromotionReceipt;
      try {
        result = await pushReleaseBundle(bundleId, targetId, key);
      } catch (caught) {
        if (current()) setError(caught instanceof ApiError && caught.kind === 'network'
          ? '网络异常，暂时无法确认目标是否接收。再次推送会沿用原请求。'
          : caught instanceof Error ? caught.message : '推送失败，可使用原请求重试');
        return;
      }
      if (!current()) return;
      try {
        intent.acknowledge(key);
      } catch {
        setError('目标已接收，但本标签页未能清除推送记录。请以当前安装编号为准。');
      }
      setReceipt(result);
      onPushed?.(result);
    });
  }
  return { push, receipt, error, canSubmit, recovered, issue, restore,
    pending: submission.pending, isLocked: submission.isLocked };
}
