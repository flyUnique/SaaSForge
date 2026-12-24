import { useSearchParams } from 'react-router-dom';
import { Form } from 'antd';
import { useCallback, useEffect, useState } from 'react';

import type { AiInvocation, AiInvocationDebug } from '../../../entities/ai/types';
import { getAiInvocation, getAiInvocationDebug, listAiInvocations, type AiInvocationQuery } from '../../../shared/api/aiInvocationApi';
import type { PageResult } from '../../../shared/api/pageTypes';
import type { DateTimeRange } from '../../../shared/design/DateTimeRangeInput';
import { usePageFeedback } from '../../../shared/design/usePageFeedback';
import { useDrawerFocusReturn } from '../../../shared/hooks/useDrawerFocusReturn';
import { usePaginationState } from '../../../shared/hooks/usePaginationState';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { isInternalId } from '../../../shared/utils/internalId';

type AiInvocationFilters = Omit<AiInvocationQuery, 'pageNo' | 'pageSize'> & { invocationId?: string };
type AiInvocationFilterForm = Omit<AiInvocationFilters, 'createdFrom' | 'createdTo'> & {
  createdRange?: DateTimeRange;
};

const emptyPage: PageResult<AiInvocation> = {
  items: [],
  total: 0,
  pageNo: 1,
  pageSize: 20,
  totalPages: 0,
  hasNext: false
};

async function readDetail(invocationId: string) {
  if (!isInternalId(invocationId)) throw new Error('请输入有效的调用 ID');
  const [detail, debug] = await Promise.all([getAiInvocation(invocationId), getAiInvocationDebug(invocationId)]);
  if (detail.invocationId !== invocationId || debug.invocation.invocationId !== invocationId) {
    throw new Error('调用详情与当前记录不匹配，请刷新后重试。');
  }
  return {
    ...debug,
    invocation: {
      ...debug.invocation,
      result: detail.result, request: detail.request, requestStatus: detail.requestStatus
    }
  };
}

export function useAiInvocationDirectory() {
  const requests = useRequestEpoch();
  const { message, feedbackError, clearError } = usePageFeedback();
  const [form] = Form.useForm<AiInvocationFilterForm>();
  const [query, setQuery] = useSearchParams();
  const [filters, setFilters] = useState<AiInvocationFilters>(() => {
    const invocationId = query.get('invocationId')?.trim();
    return invocationId ? { invocationId } : {};
  });
  const pagination = usePaginationState();
  const [page, setPage] = useState(emptyPage);
  const [loading, setLoading] = useState(true);
  const [listError, setListError] = useState<string>();
  const [pendingDetail, setPendingDetail] = useState<string>();
  const [selected, setSelected] = useState<{ debug: AiInvocationDebug; fromRow: boolean }>();
  const focus = useDrawerFocusReturn(Boolean(selected));

  const closeDetail = useCallback(() => {
    requests.invalidate('openDetail');
    setPendingDetail(undefined);
    setSelected(undefined);
  }, [requests]);

  const reload = useCallback(async () => {
    const current = requests.begin('list');
    closeDetail();
    clearError();
    setLoading(true);
    setListError(undefined);
    try {
      if (filters.invocationId) {
        const debug = await readDetail(filters.invocationId);
        if (!current()) return;
        // Keep raw request and result data out of the summary row after the drawer is closed.
        const summary = { ...debug.invocation, request: undefined, result: undefined };
        setPage({ ...emptyPage, items: [summary], total: 1, totalPages: 1 });
        setSelected({ debug, fromRow: false });
      } else {
        const response = await listAiInvocations({ ...pagination.pageQuery, ...filters });
        if (current()) setPage(response);
      }
    } catch (error) {
      if (!current()) return;
      setPage({ ...emptyPage, ...pagination.pageQuery });
      setListError(resolveError(error, filters.invocationId ? '指定 AI 调用不存在或当前租户不可见' : 'AI 调用列表加载失败'));
    } finally {
      if (current()) setLoading(false);
    }
  }, [requests, clearError, closeDetail, filters, pagination.pageQuery]);

  useEffect(() => {
    if (filters.invocationId) form.setFieldValue('invocationId', filters.invocationId);
    void reload();
  }, [filters.invocationId, form, reload]);

  function handleSearch(values: AiInvocationFilterForm) {
    requests.invalidate('list');
    closeDetail();
    pagination.setPage(1);
    setFilters(normalizeFilters(values));
  }

  function handleReset() {
    if (query.has('invocationId')) {
      const next = new URLSearchParams(query);
      next.delete('invocationId');
      setQuery(next, { replace: true });
    }
    form.resetFields();
    handleSearch({});
  }

  async function openDetail(record: AiInvocation, trigger: HTMLElement) {
    const current = requests.begin('openDetail');
    clearError();
    focus.captureOpener(trigger);
    setPendingDetail(record.invocationId);
    try {
      const debug = await readDetail(record.invocationId);
      if (current()) setSelected({ debug, fromRow: true });
    } catch (error) {
      if (current()) message.error(resolveError(error, 'AI 调用详情加载失败'));
    } finally {
      if (current()) setPendingDetail(undefined);
    }
  }

  return {
    form, filters, page, loading, listError, feedbackError, pagination, reload, handleSearch, handleReset,
    pendingDetail, openDetail, closeDetail, selectedDebug: selected?.debug,
    returnFocusTo: selected?.fromRow ? focus.returnFocusTo : undefined
  };
}

function normalizeFilters(values: AiInvocationFilterForm): AiInvocationFilters {
  const { createdRange, ...raw } = values;
  const normalized = Object.fromEntries(Object.entries(raw)
    .map(([key, value]) => [key, typeof value === 'string' ? value.trim() : value])
    .filter(([, value]) => value !== undefined && value !== '')) as AiInvocationFilters;
  if (normalized.invocationId) return { invocationId: normalized.invocationId };
  if (createdRange?.[0]) normalized.createdFrom = createdRange[0].toISOString();
  if (createdRange?.[1]) normalized.createdTo = createdRange[1].toISOString();
  return normalized;
}

function resolveError(error: unknown, fallback: string) {
  return error instanceof Error && error.message ? error.message : fallback;
}
