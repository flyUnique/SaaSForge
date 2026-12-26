import { Alert, Space } from 'antd';
import { useEffect, useRef, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { useMessageManagementPermission } from './useMessageManagementPermission';
import { ApiError } from '../../shared/api/httpClient';
import { dispatchSelectedDeliveries } from '../../shared/api/notificationApi';
import type { DeliveryDispatchItem, MessageDelivery } from '../../shared/api/notificationApi';
import { useConfirmAction } from '../../shared/design/useFeedback';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { channelLabel, deliveryStatusLabel, messageTypeLabel } from './messageCatalog';
import { canRetryDelivery } from './useMessageDeliveries';

const outcomeLabels = { DISPATCHED: '已受理', FAILED: '失败', SKIPPED: '跳过', UNKNOWN: '待核对' };

function RetryReceipt({ items }: { items: DeliveryDispatchItem[] }) {
  const counts = { DISPATCHED: 0, FAILED: 0, SKIPPED: 0, UNKNOWN: 0 };
  for (const item of items) counts[item.status]++;
  const issues = items.filter(item => item.status !== 'DISPATCHED');
  return <Alert type={issues.length ? 'warning' : 'success'} showIcon
    message={`已受理 ${counts.DISPATCHED} 条，失败 ${counts.FAILED} 条，跳过 ${counts.SKIPPED} 条，待核对 ${counts.UNKNOWN} 条`}
    description={issues.length > 0 && <div style={{ maxHeight: 160, overflow: 'auto' }}>
      {counts.UNKNOWN > 0 && <div>部分结果未确认，请先核对投递记录，避免重复发送。</div>}
      {issues.map(item => <div key={item.deliveryId}>投递 {item.deliveryId} · {outcomeLabels[item.status]}</div>)}
    </div>} />;
}

export function useDeliveryRetry({
  candidates, batchDisabledReason, activeDelivery, detailReady, loadDeliveries, openDeliveryDetail, active
}: {
  candidates: MessageDelivery[]; batchDisabledReason?: string; activeDelivery: MessageDelivery | null;
  detailReady: boolean; active: boolean;
  loadDeliveries: () => Promise<void>; openDeliveryDetail: (row: MessageDelivery) => Promise<void>;
}) {
  const { refreshMe, sessionVersion } = useAuth();
  const canManage = useMessageManagementPermission();
  const [revoked, setRevoked] = useState(false);
  const [receipt, setReceipt] = useState<{ items: DeliveryDispatchItem[]; detailId?: string }>();
  const batchResult = useRef<HTMLDivElement>(null);
  const confirm = useConfirmAction();
  const lock = useSubmissionLock();
  const owner = useRef<AbortController>();
  const allowed = active && canManage && !revoked;
  const selection = activeDelivery
    ? [activeDelivery.id, activeDelivery.versionNo, detailReady].join(':')
    : batchDisabledReason ?? candidates.map(row => `${row.id}:${row.versionNo}`).join(',');
  useEffect(() => {
    const controller = new AbortController();
    owner.current = controller;
    return () => controller.abort();
  }, [allowed, selection, sessionVersion]);

  function retry(single: boolean) {
    const signal = owner.current?.signal;
    if (!allowed || !signal || signal.aborted || lock.isLocked()) return;
    if (single ? !detailReady || !activeDelivery : batchDisabledReason || activeDelivery) return;
    const selected = single && activeDelivery ? [activeDelivery] : candidates;
    if (!selected.length || !selected.every(canRetryDelivery)) return;
    void confirm({
      title: single ? '确认重发这条通知？' : `确认重发本页 ${selected.length} 条通知？`,
      // The refreshed page may have no retryable rows left, disabling the original button.
      returnFocusTo: single ? undefined : () => batchResult.current,
      danger: true, okText: '确认重发', cancelText: '取消', signal, canRetry: () => false,
      content: <Space direction="vertical" style={{ width: '100%', overflowWrap: 'anywhere' }}>
        <span>仅重发以下投递，发送后无法撤回。</span>
        <ol style={{ margin: 0, paddingLeft: 20, maxHeight: '40vh', overflow: 'auto' }} tabIndex={0} aria-label="待重发投递">
          {selected.map(row => <li key={row.id}>
            {row.templateCode} · {messageTypeLabel(row.messageType)} · {channelLabel(row.channel)} · {deliveryStatusLabel(row.status)}
            <div>收件人 {row.recipientAddressMask || row.recipientId || '—'} · 投递 {row.id}</div>
          </li>)}
        </ol>
      </Space>,
      getErrorMessage: error => error instanceof ApiError && (error.status === 409 || error.status === 404)
          ? '投递状态或范围已变化，本次未发送。请刷新并重新确认。'
          : '发送结果尚未确认，请先核对投递状态，避免重复发送。',
      onConfirm: () => lock.run(async () => {
        if (signal.aborted) return;
        setReceipt(undefined);
        let reload = true;
        try {
          const { items } = await dispatchSelectedDeliveries(selected.map(({ id, versionNo }) => ({ deliveryId: id, versionNo })));
          if (signal.aborted) return;
          setReceipt({ items, detailId: single ? selected[0].id : undefined });
        } catch (error) {
          if (signal.aborted) return;
          if (error instanceof ApiError && error.status === 403) {
            reload = false;
            setRevoked(true);
            await refreshMe().catch(() => undefined);
            return;
          }
          throw error;
        } finally {
          if (reload && !signal.aborted) {
            await Promise.all([loadDeliveries(), single && openDeliveryDetail(selected[0])]);
          }
        }
      })
    });
  }

  const denied = revoked && <Alert type="warning" showIcon message="已无权重发通知，请核对当前权限。" />;
  const feedback = receipt && <RetryReceipt items={receipt.items} />;
  const listFeedback = revoked && !activeDelivery ? denied : receipt?.detailId ? null : feedback;
  return {
    allowed, pending: lock.pending, retry,
    listFeedback: listFeedback && <div ref={batchResult} role="group" aria-label="批量重发结果" tabIndex={-1}>
      {listFeedback}
    </div>,
    detailFeedback: revoked ? denied : activeDelivery && receipt?.detailId === activeDelivery.id ? feedback : null
  };
}
