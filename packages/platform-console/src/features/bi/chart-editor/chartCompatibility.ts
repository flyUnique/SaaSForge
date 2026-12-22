import type {
  BiChartDimensionBinding,
  BiChartMetricBinding,
  BiChartType
} from '../../../entities/bi/visualizationTypes';

export type ChartCompatibilityInput = {
  chartType: BiChartType;
  dimensions: BiChartDimensionBinding[];
  metrics: BiChartMetricBinding[];
};

export function chartBindingsForType({ chartType, dimensions, metrics }: ChartCompatibilityInput): ChartCompatibilityInput {
  return {
    chartType,
    dimensions: dimensions.map((binding, index) => ({
      ...binding,
      role: chartType === 'TABLE' ? 'TABLE_COLUMN'
        : binding.role !== 'TABLE_COLUMN' ? binding.role : index === 0 ? 'CATEGORY' : 'SERIES'
    })),
    metrics: metrics.map(binding => ({ ...binding, role: chartType === 'TABLE' ? 'TABLE_COLUMN' : 'VALUE' }))
  };
}

export function validateChartCompatibility(input: ChartCompatibilityInput): string[] {
  if (input.chartType === 'KPI') {
    return input.dimensions.length === 0 && input.metrics.length === 1
      ? []
      : ['KPI 只能绑定一个指标且不能绑定维度'];
  }
  if (input.chartType === 'TABLE') {
    const columns = input.dimensions.length + input.metrics.length;
    if (!columns) return ['TABLE 至少绑定一个维度或指标'];
    return columns > 64 ? ['TABLE 最多绑定 64 列'] : [];
  }
  if (input.chartType === 'PIE' || input.chartType === 'DONUT') {
    return input.dimensions.length === 1 && input.dimensions[0].role === 'CATEGORY' && input.metrics.length === 1
      ? [] : ['饼图和环形图只能绑定一个分类维度和一个数值指标'];
  }
  const issues: string[] = [];
  if (input.dimensions.filter((binding) => binding.role === 'CATEGORY').length !== 1) {
    issues.push('请选择一个分类维度');
  }
  if (input.dimensions.filter(binding => binding.role === 'SERIES').length > 1) {
    issues.push('最多选择一个系列维度');
  }
  if (!input.metrics.some((binding) => binding.role === 'VALUE')) {
    issues.push('至少选择一个数值指标');
  }
  return issues;
}
