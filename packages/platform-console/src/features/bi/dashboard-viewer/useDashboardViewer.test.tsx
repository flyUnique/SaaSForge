import { act, renderHook, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { BiDashboardDefinition, BiDashboardQueryResult } from '../../../entities/bi/dashboardTypes';
import { ApiError } from '../../../shared/api/httpClient';
import { useDashboardViewer } from './useDashboardViewer';

const biApiMock = vi.hoisted(() => ({
  getPublishedDashboard: vi.fn(),
  queryPublishedDashboard: vi.fn()
}));

vi.mock('../../../shared/api/biApi', () => biApiMock);

describe('useDashboardViewer', () => {
  afterEach(() => {
    vi.clearAllMocks();
  });

  it('drops stale query responses behind the latest refresh', async () => {
    const slow = deferred<BiDashboardQueryResult>();
    const fast = deferred<BiDashboardQueryResult>();
    biApiMock.getPublishedDashboard.mockResolvedValue(definition());
    biApiMock.queryPublishedDashboard
      .mockReturnValueOnce(slow.promise)
      .mockReturnValueOnce(fast.promise);

    const { result } = renderHook(() => useDashboardViewer('SALES'));

    await waitFor(() => expect(result.current.definition?.dashboardCode).toBe('SALES'));
    act(() => result.current.refresh());

    await act(async () => {
      fast.resolve(queryResult({ message: 'fresh' }));
      await fast.promise;
    });
    expect(result.current.widgetsByKey.get('w1')?.message).toBe('fresh');

    await act(async () => {
      slow.resolve(queryResult({ message: 'stale' }));
      await slow.promise;
    });
    expect(result.current.widgetsByKey.get('w1')?.message).toBe('fresh');
  });

  it('normalizes declared click linkage into filters and ignores undeclared clicks', async () => {
    biApiMock.getPublishedDashboard.mockResolvedValue(definition({
      filters: [{
        filterKey: 'region',
        label: 'Region',
        valueType: 'STRING',
        operator: 'EQ',
        required: false
      }],
      filterBindings: [{
        filterKey: 'region',
        widgetKey: 'w1',
        chartVersionId: '501',
        dimensionVersionId: '601'
      }]
    }));
    biApiMock.queryPublishedDashboard.mockResolvedValue(queryResult());

    const { result } = renderHook(() => useDashboardViewer('SALES'));
    await waitFor(() => expect(result.current.definition).toBeTruthy());

    act(() => result.current.applyWidgetClick('unknown', { name: 'Kowloon' }));
    expect(result.current.filters).toEqual({});

    act(() => result.current.applyWidgetClick('w1', { name: 'HK' }));
    expect(result.current.filters).toEqual({ region: { value: 'HK' } });
  });

  it.each(['BI_SHARE_UNAVAILABLE', 'SHARE_LINK_UNAVAILABLE'])('clears an invalid share on %s and reloads the definition on retry', async (code) => {
    const api = {
      loadDefinition: vi.fn().mockResolvedValue(definition()),
      queryDashboard: vi.fn().mockResolvedValue(queryResult({ message: 'available' }))
    };
    const { result } = renderHook(() => useDashboardViewer('share', api));
    await waitFor(() => expect(result.current.widgetsByKey.size).toBe(1));
    api.queryDashboard.mockRejectedValueOnce(new ApiError('validation', 'Unavailable', 404, code));
    act(() => result.current.refresh());
    await waitFor(() => expect(result.current.error).toBe('分享已失效或当前授权已变更，请重新创建分享。'));
    expect(result.current.definition).toBeUndefined();
    expect(result.current.widgetsByKey.size).toBe(0);
    expect(result.current.lastCompletedAt).toBeUndefined();
    act(() => result.current.refresh());
    await waitFor(() => expect(result.current.widgetsByKey.size).toBe(1));
    expect(api.loadDefinition).toHaveBeenCalledTimes(2);
  });

  it('retains the current dashboard and filters after a transient refresh failure', async () => {
    const api = {
      loadDefinition: vi.fn().mockResolvedValue(definition()),
      queryDashboard: vi.fn().mockResolvedValue(queryResult({ message: 'available' }))
    };
    const { result } = renderHook(() => useDashboardViewer('share', api));
    await waitFor(() => expect(result.current.widgetsByKey.size).toBe(1));
    api.queryDashboard.mockRejectedValueOnce(new ApiError('network', 'Offline'));
    act(() => result.current.refresh());
    await waitFor(() => expect(result.current.queryError).toBe('看板查询失败'));
    expect(result.current.definition?.dashboardCode).toBe('SALES');
    expect(result.current.widgetsByKey.get('w1')?.message).toBe('available');
  });

  it('ignores the previous link when a new definition arrives first', async () => {
    const slow = deferred<BiDashboardDefinition>();
    const api = {
      loadDefinition: vi.fn().mockReturnValueOnce(slow.promise).mockResolvedValue(definition({ dashboardCode: 'NEXT' })),
      queryDashboard: vi.fn().mockResolvedValue(queryResult())
    };
    const { result, rerender } = renderHook((key) => useDashboardViewer(key, api), { initialProps: 'first' });
    rerender('second');
    await waitFor(() => expect(result.current.definition?.dashboardCode).toBe('NEXT'));
    await act(async () => {
      slow.resolve(definition());
      await slow.promise;
    });
    expect(result.current.definition?.dashboardCode).toBe('NEXT');
    expect(api.queryDashboard).toHaveBeenCalledTimes(1);
  });

  it('can use a public share-link transport without published dashboard auth APIs', async () => {
    const api = {
      loadDefinition: vi.fn().mockResolvedValue(definition({ dashboardCode: 'SHARED' })),
      queryDashboard: vi.fn().mockResolvedValue(queryResult({ message: 'shared' }))
    };

    const { result } = renderHook(() => useDashboardViewer('token-123', api));

    await waitFor(() => expect(result.current.widgetsByKey.get('w1')?.message).toBe('shared'));

    expect(api.loadDefinition).toHaveBeenCalledWith('token-123');
    expect(api.queryDashboard).toHaveBeenCalledWith(
      'SHARED',
      expect.objectContaining({ expectedRevision: 3, filters: {} })
    );
    expect(biApiMock.getPublishedDashboard).not.toHaveBeenCalled();
    expect(biApiMock.queryPublishedDashboard).not.toHaveBeenCalled();
  });
});

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((resolvePromise, rejectPromise) => {
    resolve = resolvePromise;
    reject = rejectPromise;
  });
  return { promise, resolve, reject };
}

function definition(overrides: Partial<BiDashboardDefinition> = {}): BiDashboardDefinition {
  return {
    dashboardId: '701',
    dashboardCode: 'SALES',
    dashboardName: 'Sales Dashboard',
    dashboardVersionId: '801',
    revisionNo: 3,
    title: 'Sales Dashboard',
    layout: { gridColumns: 12, rowHeight: 32, gridGap: 8 },
    widgets: [{
      widgetKey: 'w1',
      chartVersionId: '501',
      x: 0,
      y: 0,
      w: 6,
      h: 4,
      minW: 3,
      minH: 2,
      titleOverride: 'Revenue'
    }],
    filters: [],
    filterBindings: [],
    chartsByWidgetKey: {
      w1: {
        chartId: '401',
        chartVersionId: '501',
        chartCode: 'REVENUE',
        chartName: 'Revenue',
        chartType: 'KPI',
        style: {}
      }
    },
    isDefault: false,
    displayOrder: 10,
    ...overrides,
    renderer: overrides.renderer ?? {
      rendererType: 'GRID',
      rendererConfig: {}
    }
  };
}

function queryResult(widgetOverrides: Record<string, unknown> = {}): BiDashboardQueryResult {
  return {
    dashboardVersionId: '801',
    revisionNo: 3,
    requestedAt: '2026-08-18T10:00:00Z',
    completedAt: '2026-08-18T10:05:00Z',
    traceId: 'trace',
    widgets: [{
      widgetKey: 'w1',
      status: 'SUCCESS',
      data: { metrics: { 'Revenue': 12 } },
      cacheHit: false,
      refreshedAt: '2026-08-18T10:00:00Z',
      ...widgetOverrides
    }]
  };
}
