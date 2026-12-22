import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { BiWidgetResult } from '../../../entities/bi/dashboardTypes';
import { BiChartRenderer } from './BiChartRenderer';
import type { BiEChartsOption } from './chartOptionAdapter';

const chartModule = vi.hoisted(() => vi.fn());
vi.mock('./EChartsChart', () => {
  chartModule();
  return {
    EChartsChart: ({ ariaLabel, option }: { ariaLabel?: string; option: BiEChartsOption }) => (
      <div role="img" aria-label={ariaLabel} data-chart-title={option.title?.text}>
        {option.title?.show !== false && option.title?.text}
      </div>
    )
  };
});

const baseWidget: BiWidgetResult = {
  widgetKey: 'w1',
  status: 'SUCCESS',
  cacheHit: false,
  refreshedAt: '2026-08-18T10:00:00Z'
};

describe('BiChartRenderer', () => {
  afterEach(cleanup);

  it('renders KPI and TABLE without ECharts', () => {
    render(
      <>
        <BiChartRenderer
          chartType="KPI"
          widget={{ ...baseWidget, data: { metrics: { 'Total': 12 } } }}
        />
        <BiChartRenderer
          chartType="TABLE"
          widget={{
            ...baseWidget,
            widgetKey: 'table',
            data: {
              columns: [{ key: 'name', label: 'name', scalarType: 'STRING', role: 'TABLE_COLUMN' }],
              rows: [{ name: 'Platform Console' }]
            }
          }}
        />
      </>
    );

    expect(screen.getByText('Total')).toBeInTheDocument();
    expect(screen.getByText('12')).toBeInTheDocument();
    expect(screen.getByText('Platform Console')).toBeInTheDocument();
    expect(chartModule).not.toHaveBeenCalled();
  });

  it('renders widget states without throwing page-level errors', () => {
    render(
      <>
        <BiChartRenderer chartType="BAR" widget={{ ...baseWidget, status: 'WAITING_INPUT', message: '请选择日期' }} />
        <BiChartRenderer chartType="BAR" widget={{ ...baseWidget, widgetKey: 'e', status: 'ERROR', errorCode: 'BI_TIMEOUT' }} />
        <BiChartRenderer chartType="BAR" widget={{ ...baseWidget, widgetKey: 'empty', status: 'EMPTY' }} />
      </>
    );

    expect(screen.getByText('请选择日期')).toBeInTheDocument();
    expect(screen.getByText('BI_TIMEOUT')).toBeInTheDocument();
    expect(screen.getByText('暂无数据')).toBeInTheDocument();
  });

  it('uses the safe ECharts adapter for line/bar/pie families', async () => {
    render(
      <BiChartRenderer
        chartType="AREA"
        widget={{
          ...baseWidget,
          data: {
            categories: ['A'],
            series: [{ key: 'amount', name: 'Amount', values: [1] }]
          }
        }}
      />
    );

    expect(await screen.findByRole('img', { name: baseWidget.widgetKey })).toBeInTheDocument();
  });

  it('keeps the accessible name without duplicating the surrounding card heading inside fitted charts', async () => {
    const widget = { ...baseWidget, data: { categories: ['A'], series: [{ key: 'amount', name: 'Amount', values: [1] }] } };
    const view = render(<BiChartRenderer chartType="BAR" title="地区金额" widget={widget} fitContainer />);
    expect(await screen.findByRole('img', { name: '地区金额' })).toBeEmptyDOMElement();
    expect(screen.getByRole('img', { name: '地区金额' })).toHaveAttribute('data-chart-title', '地区金额');
    view.rerender(<BiChartRenderer chartType="BAR" title="地区金额" widget={widget} />);
    expect(screen.getByRole('img', { name: '地区金额' })).toHaveTextContent('地区金额');
  });

  it('renders table data as a configured metric card grid', () => {
    render(
      <BiChartRenderer
        chartType="TABLE"
        title="总览"
        style={{
          presentation: 'metric-card-grid',
          description: '渠道商、注册客户及客户下单三类核心经营结果',
          sourceLabel: '数据来源：小程序注册数据',
          labelColumn: 'metric',
          valueColumn: 'value',
          unitByLabel: {
            '当天新增注册': '人'
          },
          hintByLabel: {
            '当天新增注册': '较昨日 +2'
          }
        }}
        widget={{
          ...baseWidget,
          data: {
            columns: [
              { key: 'metric', label: '指标', scalarType: 'STRING', role: 'TABLE_COLUMN' },
              { key: 'value', label: '值', scalarType: 'DECIMAL', role: 'TABLE_COLUMN' }
            ],
            rows: [{ metric: '当天新增注册', value: 8 }]
          }
        }}
      />
    );

    expect(screen.getByText('渠道商、注册客户及客户下单三类核心经营结果')).toBeInTheDocument();
    expect(screen.getByText('当天新增注册')).toBeInTheDocument();
    expect(screen.getByText('8 人')).toBeInTheDocument();
    expect(screen.getByText('较昨日 +2')).toBeInTheDocument();
    expect(screen.getByText('数据来源：小程序注册数据')).toBeInTheDocument();
    expect(screen.queryByRole('table')).not.toBeInTheDocument();
  });

  it('renders category series data as configured funnel steps', () => {
    render(
      <BiChartRenderer
        chartType="BAR"
        title="成交与支付转化漏斗"
        style={{
          presentation: 'funnel-steps',
          description: '按去重用户统计，展示前后环节转化',
          sourceLabel: '数据来源：订单支付实时统计',
          unit: '人',
          hintByCategory: {
            活跃用户: '链路起点'
          }
        }}
        widget={{
          ...baseWidget,
          data: {
            categories: ['活跃用户', '开始下单', '支付成功'],
            series: [{ key: 'order', name: '订单阶段值', values: [186, 66, 8] }]
          }
        }}
      />
    );

    expect(screen.getByText('按去重用户统计，展示前后环节转化')).toBeInTheDocument();
    expect(screen.getByText('活跃用户')).toBeInTheDocument();
    expect(screen.getByText('186 人')).toBeInTheDocument();
    expect(screen.getByText('链路起点')).toBeInTheDocument();
    expect(screen.getByText('开始下单')).toBeInTheDocument();
    expect(screen.getByText('35.5%')).toBeInTheDocument();
    expect(screen.getByText('支付成功')).toBeInTheDocument();
    expect(screen.getByText('12.1%')).toBeInTheDocument();
    expect(screen.getByText('数据来源：订单支付实时统计')).toBeInTheDocument();
    expect(screen.queryByRole('img', { name: 'echarts' })).not.toBeInTheDocument();
  });
});
