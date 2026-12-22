import { init } from 'echarts/core';
import { forwardRef, useEffect, useImperativeHandle, useRef } from 'react';

import { ensureEChartsRegistered } from './echartsRegistry';
import './visualization.css';

export type EChartsChartHandle = {
  exportPng: () => string;
};

export type EChartsChartProps = {
  option: unknown;
  ariaLabel: string;
  onDataClick?: (params: unknown) => void;
};

type EChartsInstance = {
  setOption: (option: unknown, notMerge?: boolean) => void;
  resize: () => void;
  on: (eventName: 'click', handler: (params: unknown) => void) => void;
  off: (eventName: 'click', handler: (params: unknown) => void) => void;
  getDataURL: (options?: { type: 'png'; pixelRatio: number; backgroundColor: string }) => string;
  dispose: () => void;
};

export const EChartsChart = forwardRef<EChartsChartHandle, EChartsChartProps>(function EChartsChart(
  { option, ariaLabel, onDataClick },
  ref
) {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const chartRef = useRef<EChartsInstance | null>(null);

  useEffect(() => {
    if (!containerRef.current) {
      return undefined;
    }
    ensureEChartsRegistered();
    const chart = init(containerRef.current) as unknown as EChartsInstance;
    chartRef.current = chart;
    const observer = new ResizeObserver(() => chart.resize());
    observer.observe(containerRef.current);
    return () => {
      observer.disconnect();
      chart.dispose();
      chartRef.current = null;
    };
  }, []);

  useEffect(() => {
    chartRef.current?.setOption(option, true);
  }, [option]);

  useEffect(() => {
    if (!onDataClick) {
      return undefined;
    }
    const chart = chartRef.current;
    chart?.on('click', onDataClick);
    return () => {
      chart?.off('click', onDataClick);
    };
  }, [onDataClick]);

  useImperativeHandle(ref, () => ({
    exportPng: () => chartRef.current?.getDataURL({
      type: 'png',
      pixelRatio: 2,
      backgroundColor: '#ffffff'
    }) ?? ''
  }), []);

  return <div ref={containerRef} role="img" aria-label={ariaLabel} className="bi-echarts-chart" />;
});
