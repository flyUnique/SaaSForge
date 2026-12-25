import type { BiDatasetQueryResult } from '../../../packages/platform-console/src/entities/bi/catalogTypes';
import type { BiScalarPayload } from '../../../packages/platform-console/src/entities/bi/commonTypes';
import type {
  BiChartVersion,
  BiDimensionVersion,
  BiMetricVersion
} from '../../../packages/platform-console/src/entities/bi/visualizationTypes';
import { validateChartCompatibility } from '../../../packages/platform-console/src/features/bi/chart-editor/chartCompatibility';
import { metricEmptyValuePolicy } from '../../../packages/platform-console/src/features/bi/semantic-editor/semanticFormModel';
import { outputColumns, type BiIssue } from './biFixtures';
import type { Fields } from './runtime';

type Named<T> = T & { code: string; name: string };
type Row = BiDatasetQueryResult['rows'][number];

export function semanticIssues(kind: 'metric' | 'dimension', draft: Fields, dataset: Fields): BiIssue[] {
  const column = outputColumns(String(dataset.outputSchemaSnapshot)).find((item) => item.name === draft.sourceColumn);
  if (!column && (kind === 'dimension' || draft.aggregation !== 'COUNT_ROWS')) {
    return [{ code: 'BI_SEMANTIC_SOURCE_MISSING', message: '请选择数据集中的来源列', path: 'sourceColumn' }];
  }
  if (kind === 'dimension') {
    if (!column || column.type !== draft.valueType)
      return [{ code: 'BI_SEMANTIC_SOURCE_TYPE_MISMATCH', message: '维度值类型必须与来源列一致', path: 'valueType' }];
    if (
      draft.semanticType === 'TIME' &&
      (!['DATETIME', 'DATE'].includes(column.type) || !(draft.timeGranularities as string[])?.length)
    )
      return [{ code: 'BI_SEMANTIC_TIME_INVALID', message: '时间维度需要日期列和时间粒度', path: 'time' }];
    if (!(draft.filterOperators as string[])?.length)
      return [{ code: 'BI_SEMANTIC_FILTER_INVALID', message: '请至少选择一种筛选方式', path: 'filters' }];
    return [];
  }
  const { aggregation, resultType, emptyValuePolicy } = draft as BiMetricVersion;
  const count = aggregation.startsWith('COUNT');
  const expected = count ? 'INTEGER' : aggregation === 'AVG' ? 'DECIMAL' : column?.type;
  const numeric = column?.type === 'INTEGER' || column?.type === 'DECIMAL';
  if ((!count && !numeric) || expected !== resultType || emptyValuePolicy !== metricEmptyValuePolicy(aggregation))
    return [
      { code: 'BI_METRIC_AGGREGATION_INVALID', message: '聚合方式与来源列或结果类型不匹配', path: 'aggregation' }
    ];
  return [];
}

export function chartIssues(chart: BiChartVersion): BiIssue[] {
  return validateChartCompatibility(chart).map((message) => ({
    code: 'BI_CHART_BINDING_INVALID',
    message,
    path: 'bindings'
  }));
}

// Mock rows only contain integer quantities and whole-unit amounts.
function aggregate(metric: BiMetricVersion, records: Row[]) {
  if (metric.aggregation === 'COUNT_ROWS') return records.length;
  const values = records.map((row) => row.values[metric.sourceColumn!]?.value).filter((value) => value != null);
  if (metric.aggregation === 'COUNT') return values.length;
  if (metric.aggregation === 'COUNT_DISTINCT') return new Set(values).size;
  const numbers = values.map(Number);
  if (!numbers.length && metric.aggregation !== 'SUM') return null;
  if (metric.aggregation === 'MIN') return Math.min(...numbers);
  if (metric.aggregation === 'MAX') return Math.max(...numbers);
  const total = numbers.reduce((sum, value) => sum + value, 0);
  return metric.aggregation === 'AVG' ? total / numbers.length : total;
}

function metricCell(metric: BiMetricVersion, value: number | null): BiScalarPayload {
  if (value === null) return { type: 'NULL', value: null };
  return { type: metric.resultType, value: metric.resultType === 'INTEGER' ? String(value) : value };
}

export function shapeChart(
  chart: BiChartVersion,
  result: BiDatasetQueryResult,
  dimensions: Named<BiDimensionVersion>[],
  metrics: Named<BiMetricVersion>[]
) {
  const empty = { categories: [], series: [], rows: [], columns: [], metrics: {} };
  if (chart.chartType === 'KPI') {
    return {
      ...empty,
      metrics: Object.fromEntries(metrics.map((metric) => [metric.code, aggregate(metric, result.rows)]))
    };
  }
  const buckets = new Map<string, { keys: BiScalarPayload[]; records: Row[] }>();
  if (!dimensions.length) buckets.set('[]', { keys: [], records: [] });
  for (const row of result.rows) {
    const keys = dimensions.map((dimension, i) => {
      const cell = row.values[dimension.sourceColumn];
      if (chart.dimensions[i].timeGranularity === 'DAY' && cell.type === 'INSTANT')
        return {
          type: 'DATE' as const,
          value: new Intl.DateTimeFormat('sv-SE', { timeZone: dimension.analysisTimeZone }).format(
            new Date(String(cell.value))
          )
        };
      return cell;
    });
    const id = JSON.stringify(keys);
    const group = buckets.get(id) ?? { keys, records: [] };
    group.records.push(row);
    buckets.set(id, group);
  }
  const groups = Array.from(buckets.values(), ({ keys, records }) => ({
    keys,
    label: String(keys[0]?.value ?? 'All'),
    values: metrics.map((metric) => aggregate(metric, records))
  }));
  if (chart.chartType !== 'TABLE') groups.sort((a, b) => (a.label < b.label ? -1 : a.label > b.label ? 1 : 0));
  const shown = groups.slice(0, chart.topN);
  if (chart.chartType === 'TABLE') {
    return {
      ...empty,
      columns: [
        ...dimensions.map(({ code, name, valueType }, i) => ({
          key: code,
          label: name,
          scalarType: valueType === 'DATETIME' ? 'INSTANT' : valueType,
          role: chart.dimensions[i].role
        })),
        ...metrics.map(({ code, name, resultType }, i) => ({
          key: code,
          label: name,
          scalarType: resultType,
          role: chart.metrics[i].role
        }))
      ],
      rows: shown.map(({ keys, values }) =>
        Object.fromEntries([
          ...dimensions.map(({ code }, i) => [code, keys[i]]),
          ...metrics.map((metric, i) => [metric.code, metricCell(metric, values[i])])
        ])
      )
    };
  }
  return {
    ...empty,
    categories: shown.map((group) => group.label),
    series: shown.length
      ? metrics.map(({ code, name }, i) => ({ key: code, name, values: shown.map((group) => group.values[i]) }))
      : []
  };
}
