import { cleanup, render } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { createRef } from 'react';

import type { EChartsChartHandle } from './EChartsChart';
import { EChartsChart } from './EChartsChart';

const chartInstance = vi.hoisted(() => ({
  setOption: vi.fn(),
  resize: vi.fn(),
  on: vi.fn(),
  off: vi.fn(),
  getDataURL: vi.fn(() => 'data:image/png;base64,chart'),
  dispose: vi.fn()
}));

const echartsCoreMock = vi.hoisted(() => ({
  init: vi.fn(() => chartInstance),
  use: vi.fn()
}));

vi.mock('echarts/core', () => echartsCoreMock);

describe('EChartsChart', () => {
  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });

  it('initializes, updates options, exposes PNG export, and disposes', () => {
    const ref = createRef<EChartsChartHandle>();
    const { rerender, unmount } = render(
      <EChartsChart ref={ref} ariaLabel="金额趋势" option={{ series: [{ type: 'line', data: [1] }] }} />
    );

    expect(echartsCoreMock.init).toHaveBeenCalledTimes(1);
    expect(chartInstance.setOption).toHaveBeenCalledWith({ series: [{ type: 'line', data: [1] }] }, true);
    expect(ref.current?.exportPng()).toBe('data:image/png;base64,chart');

    rerender(<EChartsChart ref={ref} ariaLabel="金额趋势" option={{ series: [{ type: 'bar', data: [2] }] }} />);
    expect(chartInstance.setOption).toHaveBeenLastCalledWith({ series: [{ type: 'bar', data: [2] }] }, true);

    unmount();
    expect(chartInstance.dispose).toHaveBeenCalledTimes(1);
  });

  it('binds and unbinds click handlers without leaking listeners', () => {
    const click = vi.fn();
    const { unmount } = render(
      <EChartsChart ariaLabel="可点击图表" option={{ series: [] }} onDataClick={click} />
    );

    expect(chartInstance.on).toHaveBeenCalledWith('click', click);
    unmount();
    expect(chartInstance.off).toHaveBeenCalledWith('click', click);
  });
});
