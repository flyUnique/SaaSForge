import { ResponsiveTable } from '../../../shared/ui/DataTableShell/ResponsiveTable';
import { Alert, Empty, Space, Statistic, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import type { CSSProperties, Ref } from 'react';

import type { BiScalar } from '../../../entities/bi/commonTypes';
import type { BiWidgetResult } from '../../../entities/bi/dashboardTypes';
import type { BiChartColumn, BiChartData, BiChartMetricValue, BiChartStyle, BiChartType } from '../../../entities/bi/visualizationTypes';
import { lazyPage } from '../../../shared/design/lazyPage';
import type { EChartsChartType } from './chartOptionAdapter';
import { buildEChartsOption } from './chartOptionAdapter';
import type { EChartsChartHandle, EChartsChartProps } from './EChartsChart';
import './visualization.css';

type BiChartRendererProps = {
  chartType: BiChartType;
  widget: BiWidgetResult;
  title?: string;
  style?: BiChartStyle;
  echartsRef?: Ref<EChartsChartHandle>;
  fitContainer?: boolean;
  onDataClick?: (params: unknown) => void;
};

// Keep the engine out of the console entry point and dashboards with only tables or metrics.
const LazyChart = /* @__PURE__ */ lazyPage<EChartsChartProps & { chartRef?: Ref<EChartsChartHandle> }>(
  () => import('./EChartsChart').then(({ EChartsChart }) => ({
    default: ({ chartRef, ...props }) => <EChartsChart ref={chartRef} {...props} />
  })),
  '正在加载图表…'
);

const echartsTypes: BiChartType[] = ['LINE', 'AREA', 'BAR', 'STACKED_BAR', 'PIE', 'DONUT'];

export function BiChartRenderer({ chartType, widget, title, style, echartsRef, fitContainer, onDataClick }: BiChartRendererProps) {
  if (widget.status === 'WAITING_INPUT') {
    return <Alert type="info" showIcon message={widget.message ?? '等待筛选条件'} />;
  }
  if (widget.status === 'ERROR') {
    return <Alert type="error" showIcon message={widget.errorCode ?? 'BI_WIDGET_ERROR'} description={widget.message} />;
  }
  if (widget.status === 'EMPTY' || !widget.data) {
    return <Empty description="暂无数据" />;
  }
  if (presentation(style) === 'metric-card-grid') {
    return <MetricCardGrid widget={widget} style={style} />;
  }
  if (presentation(style) === 'funnel-steps') {
    return <FunnelSteps widget={widget} style={style} />;
  }
  if (chartType === 'KPI') {
    return <KpiChart widget={widget} title={title} />;
  }
  if (chartType === 'TABLE') {
    return <TableChart widget={widget} />;
  }
  if (echartsTypes.includes(chartType)) {
    const option = buildEChartsOption(chartType as EChartsChartType, widget.data ?? {}, {
      title,
      showTitle: !fitContainer,
      legend: true,
      fitContainer
    });
    return (
      <LazyChart
        chartRef={echartsRef}
        ariaLabel={title ?? widget.widgetKey}
        option={option}
        onDataClick={onDataClick}
      />
    );
  }
  return <Alert type="warning" showIcon message="不支持的图表类型" />;
}

function MetricCardGrid({ widget, style }: Pick<BiChartRendererProps, 'widget' | 'style'>) {
  const rows = widget.data?.rows ?? [];
  const columns = widget.data?.columns ?? [];
  const labelColumn = styleText(style, 'labelColumn') ?? columns[0]?.key;
  const valueColumn = styleText(style, 'valueColumn') ?? columns[1]?.key;
  const unitByLabel = styleStringMap(style, 'unitByLabel');
  const hintByLabel = styleStringMap(style, 'hintByLabel');

  if (rows.length === 0) {
    return <Empty description="暂无指标数据" />;
  }

  return (
    <section className="bi-metric-card-grid">
      <ChartDescription style={style} />
      <div
        className="bi-metric-card-grid-list"
        style={{ '--bi-metric-card-columns': String(stylePositiveInteger(style, 'columns') ?? 3) } as CSSProperties}
      >
        {rows.map((row, index) => {
          const label = labelColumn ? scalarText(row[labelColumn]) : `指标 ${index + 1}`;
          const value = scalarText(valueColumn ? row[valueColumn] : undefined);
          const unit = unitByLabel[label];
          const hint = hintByLabel[label];
          return (
            <article className="bi-metric-card" key={`${label}-${index}`}>
              <Typography.Text type="secondary" className="bi-metric-card-label">{label}</Typography.Text>
              <Typography.Text className="bi-metric-card-value">{unit ? `${value} ${unit}` : value}</Typography.Text>
              {hint && <Typography.Text type="secondary" className="bi-metric-card-hint">{hint}</Typography.Text>}
            </article>
          );
        })}
      </div>
      <ChartSource style={style} />
    </section>
  );
}

function FunnelSteps({ widget, style }: Pick<BiChartRendererProps, 'widget' | 'style'>) {
  const categories = widget.data?.categories ?? [];
  const series = widget.data?.series?.[0];
  const unit = styleText(style, 'unit');
  const hintByCategory = styleStringMap(style, 'hintByCategory');

  if (categories.length === 0 || !series) {
    return <Empty description="暂无漏斗数据" />;
  }

  return (
    <section className="bi-funnel-steps">
      <ChartDescription style={style} />
      <div className="bi-funnel-step-list">
        {categories.map((category, index) => {
          const value = series.values[index] ?? null;
          return (
            <article className="bi-funnel-step" key={`${category}-${index}`}>
              <Typography.Text className="bi-funnel-step-value">
                {unit ? `${scalarText(value)} ${unit}` : scalarText(value)}
              </Typography.Text>
              <Typography.Text type="secondary" className="bi-funnel-step-label">{category}</Typography.Text>
              <Typography.Text className="bi-funnel-step-rate">
                {hintByCategory[category] ?? conversionRate(series.values[index - 1], value)}
              </Typography.Text>
            </article>
          );
        })}
      </div>
      <ChartSource style={style} />
    </section>
  );
}

function ChartDescription({ style }: { style?: BiChartStyle }) {
  const description = styleText(style, 'description');
  if (!description) {
    return null;
  }
  return <Typography.Paragraph type="secondary" className="bi-chart-description">{description}</Typography.Paragraph>;
}

function ChartSource({ style }: { style?: BiChartStyle }) {
  const sourceLabel = styleText(style, 'sourceLabel');
  if (!sourceLabel) {
    return null;
  }
  return <Typography.Text type="secondary" className="bi-chart-source">{sourceLabel}</Typography.Text>;
}

function KpiChart({ widget, title }: Pick<BiChartRendererProps, 'widget' | 'title'>) {
  const metric = firstMetric(widget.data?.metrics);
  return (
    <Space direction="vertical" className="bi-kpi-chart">
      <Statistic title={title ?? metric?.label ?? metric?.key ?? '指标'} value={String(metric?.value ?? '')} />
    </Space>
  );
}

function TableChart({ widget }: Pick<BiChartRendererProps, 'widget'>) {
  const rows = (widget.data?.rows ?? []).map((row, index) => ({ ...row, __rowKey: String(index) }));
  const columns: ColumnsType<Record<string, BiScalar>> = (widget.data?.columns ?? []).map((column) => {
    const key = columnKey(column);
    return {
      title: columnLabel(column),
      dataIndex: key,
      key,
      render: (value: BiScalar) => <Typography.Text>{value === null ? '' : String(value)}</Typography.Text>
    };
  });
  return <ResponsiveTable size="small" rowKey="__rowKey" columns={columns} dataSource={rows} pagination={false} scroll={{ x: 'max-content' }} />;
}

function firstMetric(metrics?: BiChartData['metrics']): BiChartMetricValue | undefined {
  if (!metrics) {
    return undefined;
  }
  const [key, value] = Object.entries(metrics)[0] ?? [];
  return key ? { key, label: key, value } : undefined;
}

function columnKey(column: BiChartColumn): string {
  return column.key;
}

function columnLabel(column: BiChartColumn): string {
  return column.label;
}

function presentation(style?: BiChartStyle): string | undefined {
  return styleText(style, 'presentation');
}

function styleText(style: BiChartStyle | undefined, key: string): string | undefined {
  const value = style?.[key];
  return typeof value === 'string' && value.trim() ? value.trim() : undefined;
}

function stylePositiveInteger(style: BiChartStyle | undefined, key: string): number | undefined {
  const value = style?.[key];
  return typeof value === 'number' && Number.isInteger(value) && value > 0 ? value : undefined;
}

function styleStringMap(style: BiChartStyle | undefined, key: string): Record<string, string> {
  const value = style?.[key];
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    return {};
  }
  return Object.fromEntries(
    Object.entries(value).filter((entry): entry is [string, string] => typeof entry[1] === 'string')
  );
}

function scalarText(value: BiScalar | undefined): string {
  if (value === undefined || value === null) {
    return '--';
  }
  if (typeof value === 'number') {
    return Number.isInteger(value) ? value.toLocaleString('en-US') : value.toLocaleString('en-US', { maximumFractionDigits: 2 });
  }
  return String(value);
}

function conversionRate(previous: BiScalar | undefined, current: BiScalar | undefined): string {
  if (previous === undefined) {
    return '链路起点';
  }
  if (typeof previous !== 'number' || typeof current !== 'number' || previous <= 0) {
    return '--';
  }
  return `${((current / previous) * 100).toFixed(1)}%`;
}
