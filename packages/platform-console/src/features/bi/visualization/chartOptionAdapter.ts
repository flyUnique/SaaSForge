import type { BiChartData, BiChartSeries, BiChartType } from '../../../entities/bi/visualizationTypes';

export type EChartsChartType = Extract<BiChartType, 'LINE' | 'AREA' | 'BAR' | 'STACKED_BAR' | 'PIE' | 'DONUT'>;

export type BiChartDisplayConfig = {
  title?: string;
  showTitle?: boolean;
  legend?: boolean;
  xAxisName?: string;
  yAxisName?: string;
  fitContainer?: boolean;
};

export type BiEChartsOption = {
  title?: { text: string; show?: boolean; top?: number };
  tooltip: { trigger: 'axis' | 'item' };
  legend?: { show: boolean; bottom?: number };
  grid?: { left: number; right: number; top: number; bottom: number; outerBoundsMode: 'same' };
  aria: { enabled: true };
  xAxis?: { type: 'category'; data: string[]; name?: string; axisLabel?: { hideOverlap: true } };
  yAxis?: { type: 'value'; name?: string; axisLabel?: { hideOverlap: true } };
  series: Array<Record<string, unknown>>;
};

export function buildEChartsOption(
  chartType: EChartsChartType,
  data: BiChartData,
  display: BiChartDisplayConfig = {}
): BiEChartsOption {
  const title = cleanText(display.title);
  const showTitle = Boolean(title) && display.showTitle !== false;
  const categories = data.categories ?? [];
  const series = data.series ?? [];
  const optionBase = {
    ...(title ? { title: { text: title, ...(showTitle ? {} : { show: false }), ...(display.fitContainer ? { top: 0 } : {}) } } : {}),
    tooltip: { trigger: chartType === 'PIE' || chartType === 'DONUT' ? 'item' as const : 'axis' as const },
    legend: { show: display.legend !== false, ...(display.fitContainer ? { bottom: 0 } : {}) },
    aria: { enabled: true as const },
    series: [] as Array<Record<string, unknown>>
  };

  if (chartType === 'PIE' || chartType === 'DONUT') {
    const firstSeries = series[0];
    return {
      ...optionBase,
      series: [{
        type: 'pie',
        ...(display.fitContainer ? { top: showTitle ? 28 : 0, bottom: display.legend !== false ? 24 : 0 } : {}),
        radius: chartType === 'DONUT' ? ['50%', '70%'] : '70%',
        data: categories.map((category, index) => ({
          name: category,
          value: scalarToChartValue(firstSeries?.values[index])
        }))
      }]
    };
  }

  const lineOrBar = chartType === 'LINE' || chartType === 'AREA' ? 'line' : 'bar';
  return {
    ...optionBase,
    ...(display.fitContainer ? {
      grid: { left: 8, right: 8, top: showTitle ? 32 : 8, bottom: display.legend !== false ? 28 : 8, outerBoundsMode: 'same' as const }
    } : {}),
    xAxis: {
      type: 'category',
      data: categories,
      ...(display.fitContainer ? { axisLabel: { hideOverlap: true as const } } : {}),
      ...(display.xAxisName ? { name: cleanText(display.xAxisName) } : {})
    },
    yAxis: {
      type: 'value',
      ...(display.fitContainer ? { axisLabel: { hideOverlap: true as const } } : {}),
      ...(display.yAxisName ? { name: cleanText(display.yAxisName) } : {})
    },
    series: series.map((item) => seriesOption(chartType, lineOrBar, item))
  };
}

function seriesOption(chartType: EChartsChartType, type: 'line' | 'bar', series: BiChartSeries): Record<string, unknown> {
  return {
    type,
    name: series.name,
    data: series.values.map(scalarToChartValue),
    ...(chartType === 'AREA' ? { areaStyle: {} } : {}),
    ...(chartType === 'STACKED_BAR' ? { stack: 'total' } : {})
  };
}

function scalarToChartValue(value: unknown): string | number | boolean | null {
  if (typeof value === 'string' || typeof value === 'number' || typeof value === 'boolean' || value === null) {
    return value;
  }
  return null;
}

function cleanText(value: string | undefined): string | undefined {
  const trimmed = value?.trim();
  if (!trimmed) {
    return undefined;
  }
  return trimmed.slice(0, 120);
}
