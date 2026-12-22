import { act, renderHook, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { BiDashboardDefinition, BiDashboardQueryResult } from '../../../entities/bi/dashboardTypes';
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
