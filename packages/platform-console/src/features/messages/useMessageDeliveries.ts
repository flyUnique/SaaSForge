import { Form } from 'antd';
import { useMemo, useState } from 'react';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { usePaginationState } from '../../shared/hooks/usePaginationState';
import type { MessageDeliveryFilters } from './messageManagementTypes';
import {
  getMessageDelivery,
  listMessageDeliveries
} from '../../shared/api/notificationApi';
import type {
  MessageDelivery,
  MessageDeliveryStatus
} from '../../shared/api/notificationApi';
import { usePageRequest } from '../../shared/hooks/usePageRequest';

/** Owns Deliveries queries, editor state and explicit user mutations. */
export function useMessageDeliveries(active: boolean) {
  const requests = useRequestEpoch();
  const [deliveryForm] = Form.useForm<MessageDeliveryFilters>();
  const [deliveryFilters, setDeliveryFilters] =
    useState<MessageDeliveryFilters>({});
  const [deliveryDetailOpen, setDeliveryDetailOpen] = useState(false);
  const [deliveryDetailLoading, setDeliveryDetailLoading] = useState(false);
  const [deliveryDetailError, setDeliveryDetailError] = useState<string>();
  const [unapplied, setUnapplied] = useState(false);
  const [activeDelivery, setActiveDelivery] = useState<MessageDelivery | null>(
    null
  );
  const deliveryPagination = usePaginationState();

  const query = useMemo(() => ({
    ...deliveryPagination.pageQuery, ...deliveryFilters
  }), [deliveryPagination.pageQuery, deliveryFilters]);
  const {
    page: deliveryPage, loading: loadingDeliveries, error: deliveryListError, reload: loadDeliveries
  } = usePageRequest(active, listMessageDeliveries, query, '发送消息记录加载失败', deliveryPagination.setPage);

  const batchRetryStatus = batchDispatchStatus(deliveryFilters.status);
  const candidates = deliveryPage.items.filter(row => row.status === batchRetryStatus && canRetryDelivery(row));
  const batchDisabledReason = unapplied ? '筛选条件已修改，请先查询。'
    : !batchRetryStatus ? '请先查询失败或重试中的投递。'
    : loadingDeliveries ? '正在查询，请稍候。'
    : deliveryListError ? '请先重新加载投递记录。'
    : candidates.length === 0 ? '本页没有可重发的投递。HTTP 回调请在详情中核对。'
    : undefined;

  function handleDeliverySearch(values: MessageDeliveryFilters) {
    setUnapplied(false);
    setDeliveryFilters(normalizeDeliveryFilters(values));
    deliveryPagination.setPage(1);
  }

  function handleDeliveryReset() {
    setUnapplied(false);
    deliveryForm.resetFields();
    setDeliveryFilters({});
    deliveryPagination.setPage(1);
  }

  async function openDeliveryDetail(delivery: MessageDelivery) {
    const isCurrent = requests.begin('openDeliveryDetail');
    setActiveDelivery(delivery);
    setDeliveryDetailOpen(true);
    setDeliveryDetailError(undefined);
    setDeliveryDetailLoading(true);
    try {
      const detail = await getMessageDelivery(delivery.id);
      if (!isCurrent()) return;
      if (detail.id !== delivery.id) throw new Error('投递记录不匹配');
      setActiveDelivery(detail);
    } catch {
      if (!isCurrent()) return;
      setDeliveryDetailError('投递详情加载失败，请刷新后再操作。');
    } finally {
      if (isCurrent()) {
        setDeliveryDetailLoading(false);
      }
    }
  }

  function closeDeliveryDetail() {
    requests.invalidate('openDeliveryDetail');
    setDeliveryDetailOpen(false);
    setActiveDelivery(null);
  }

  return {
    deliveryListError,
    deliveryDetailError,
    candidates,
    batchDisabledReason,
    hasAppliedFilters: Object.keys(deliveryFilters).length > 0,
    markFiltersChanged: () => setUnapplied(true),
    deliveryFilters,
    deliveryForm,
    deliveryPage,
    loadingDeliveries,
    deliveryDetailOpen,
    deliveryDetailLoading,
    activeDelivery,
    deliveryPagination,
    loadDeliveries,
    handleDeliverySearch,
    handleDeliveryReset,
    openDeliveryDetail,
    closeDeliveryDetail
  };
}

export function canRetryDelivery(delivery: MessageDelivery) {
  return delivery.channel !== 'HTTP_CALLBACK' && Boolean(batchDispatchStatus(delivery.status));
}

function batchDispatchStatus(status?: MessageDeliveryStatus) {
  return status === 'FAILED' || status === 'RETRYING' ? status : undefined;
}

function normalizeDeliveryFilters(
  values: MessageDeliveryFilters
): MessageDeliveryFilters {
  const filters: MessageDeliveryFilters = {};
  const keyword = values.keyword?.trim();
  if (keyword) {
    filters.keyword = keyword;
  }
  if (values.channel) {
    filters.channel = values.channel;
  }
  if (values.messageType) {
    filters.messageType = values.messageType;
  }
  if (values.status) {
    filters.status = values.status;
  }
  return filters;
}
