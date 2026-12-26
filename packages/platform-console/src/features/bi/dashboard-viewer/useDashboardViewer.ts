import { useCallback, useEffect, useMemo, useState } from 'react';

import type {
  BiDashboardDefinition,
  BiDashboardQueryRequest,
  BiDashboardQueryResult,
  BiFilterValue,
  BiWidgetResult
} from '../../../entities/bi/dashboardTypes';
import { getPublishedDashboard, queryPublishedDashboard } from '../../../shared/api/biApi';
import { ApiError } from '../../../shared/api/httpClient';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';

function unavailableShare(error: unknown) {
  return error instanceof ApiError && (error.code === 'BI_SHARE_UNAVAILABLE' || error.code === 'SHARE_LINK_UNAVAILABLE')
    ? '分享已失效或当前授权已变更，请重新创建分享。'
    : undefined;
}

export type DashboardViewerApi = {
  loadDefinition: (dashboardCode: string) => Promise<BiDashboardDefinition>;
  queryDashboard: (
    dashboardCode: string,
    request: BiDashboardQueryRequest
  ) => Promise<BiDashboardQueryResult>;
};

export type DashboardViewerState = {
  definition?: BiDashboardDefinition;
  filters: Record<string, BiFilterValue>;
  widgetsByKey: Map<string, BiWidgetResult>;
  loading: boolean;
  querying: boolean;
  error?: string;
  queryError?: string;
  lastCompletedAt?: string;
  refresh: (options?: { forceRefresh?: boolean }) => void;
  retryWidget: (widgetKey: string) => void;
  setFilterValue: (filterKey: string, value: BiFilterValue | undefined) => void;
  applyWidgetClick: (widgetKey: string, params: unknown) => void;
};

const publishedDashboardApi: DashboardViewerApi = {
  loadDefinition: getPublishedDashboard,
  queryDashboard: queryPublishedDashboard
};

export function useDashboardViewer(
  dashboardCode: string,
  api: DashboardViewerApi = publishedDashboardApi
): DashboardViewerState {
  const [definition, setDefinition] = useState<BiDashboardDefinition>();
  const [filters, setFilters] = useState<Record<string, BiFilterValue>>({});
  const [widgetsByKey, setWidgetsByKey] = useState<Map<string, BiWidgetResult>>(new Map());
  const [loading, setLoading] = useState(true);
  const [querying, setQuerying] = useState(false);
  const [error, setError] = useState<string>();
  const [queryError, setQueryError] = useState<string>();
  const [lastCompletedAt, setLastCompletedAt] = useState<string>();
  const requests = useRequestEpoch();
  const clearDashboard = useCallback(() => {
    setDefinition(undefined);
    setFilters({});
    setWidgetsByKey(new Map());
    setLastCompletedAt(undefined);
  }, []);

  const executeQuery = useCallback((
    nextDefinition: BiDashboardDefinition,
    nextFilters: Record<string, BiFilterValue>,
    options: { widgetKeys?: string[]; forceRefresh?: boolean } = {}
  ) => {
    const current = requests.begin('query');
    setQuerying(true);
    setQueryError(undefined);
    const request: BiDashboardQueryRequest = {
      expectedRevision: nextDefinition.revisionNo,
      filters: nextFilters,
      ...(options.widgetKeys?.length ? { widgetKeys: options.widgetKeys } : {}),
      ...(options.forceRefresh ? { forceRefresh: true } : {})
    };
    void api.queryDashboard(nextDefinition.dashboardCode, request)
      .then((result: BiDashboardQueryResult) => {
        if (!current()) {
          return;
        }
        setWidgetsByKey((previous) => {
          const next = options.widgetKeys?.length ? new Map(previous) : new Map<string, BiWidgetResult>();
          result.widgets.forEach((widget) => next.set(widget.widgetKey, widget));
          return next;
        });
        setLastCompletedAt(result.completedAt);
      })
      .catch((error: unknown) => {
        if (!current()) return;
        const message = unavailableShare(error);
        if (message) {
          clearDashboard();
          setError(message);
        } else {
          setQueryError('看板查询失败');
        }
      })
      .finally(() => {
        if (current()) {
          setQuerying(false);
        }
      });
  }, [api, clearDashboard, requests]);

  const loadDefinition = useCallback(async () => {
    const current = requests.begin('definition');
    requests.invalidate('query');
    setQuerying(false);
    clearDashboard();
    setLoading(true);
    setError(undefined);
    setQueryError(undefined);
    try {
      const nextDefinition = await api.loadDefinition(dashboardCode);
      if (!current()) return;
      const initialFilters = initialFilterValues(nextDefinition);
      setDefinition(nextDefinition);
      setFilters(initialFilters);
      executeQuery(nextDefinition, initialFilters);
    } catch (error) {
      if (current()) setError(unavailableShare(error) ?? '看板加载失败');
    } finally {
      if (current()) setLoading(false);
    }
  }, [api, clearDashboard, dashboardCode, executeQuery, requests]);

  useEffect(() => {
    void loadDefinition();
  }, [loadDefinition]);

  const refresh = useCallback((options: { forceRefresh?: boolean } = {}) => {
    if (!definition) {
      void loadDefinition();
      return;
    }
    executeQuery(definition, filters, options);
  }, [definition, executeQuery, filters, loadDefinition]);

  const retryWidget = useCallback((widgetKey: string) => {
    if (!definition) {
      return;
    }
    executeQuery(definition, filters, { widgetKeys: [widgetKey], forceRefresh: true });
  }, [definition, executeQuery, filters]);

  const setFilterValue = useCallback((filterKey: string, value: BiFilterValue | undefined) => {
    setFilters((previous) => {
      const next = { ...previous };
      if (value === undefined || Object.keys(value).length === 0) {
        delete next[filterKey];
      } else {
        next[filterKey] = value;
      }
      if (definition) {
        executeQuery(definition, next, { forceRefresh: true });
      }
      return next;
    });
  }, [definition, executeQuery]);

  const bindingsByWidget = useMemo(() => {
    const bindings = new Map<string, string>();
    definition?.filterBindings.forEach((binding) => {
      if (!bindings.has(binding.widgetKey)) {
        bindings.set(binding.widgetKey, binding.filterKey);
      }
    });
    return bindings;
  }, [definition?.filterBindings]);

  const applyWidgetClick = useCallback((widgetKey: string, params: unknown) => {
    const filterKey = bindingsByWidget.get(widgetKey);
    if (!filterKey) {
      return;
    }
    const value = clickValue(params);
    if (value !== undefined) {
      setFilterValue(filterKey, { value });
    }
  }, [bindingsByWidget, setFilterValue]);

  return {
    definition,
    filters,
    widgetsByKey,
    loading,
    querying,
    error,
    queryError,
    lastCompletedAt,
    refresh,
    retryWidget,
    setFilterValue,
    applyWidgetClick
  };
}

function initialFilterValues(definition: BiDashboardDefinition): Record<string, BiFilterValue> {
  return Object.fromEntries(
    definition.filters
      .filter((filter) => filter.defaultValue !== undefined)
      .map((filter) => [filter.filterKey, { value: filter.defaultValue }])
  );
}

function clickValue(params: unknown) {
  if (!params || typeof params !== 'object') {
    return undefined;
  }
  const raw = params as Record<string, unknown>;
  const candidate = raw.name ?? raw.value;
  if (typeof candidate === 'string' || typeof candidate === 'number' || typeof candidate === 'boolean') {
    return candidate;
  }
  return undefined;
}
