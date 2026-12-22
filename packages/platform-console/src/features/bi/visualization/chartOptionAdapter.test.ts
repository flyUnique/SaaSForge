import { describe, expect, it } from 'vitest';

import type { BiChartData } from '../../../entities/bi/visualizationTypes';
import { buildEChartsOption } from './chartOptionAdapter';

const data: BiChartData = {
  categories: ['HK', 'SG'],
  series: [
    { key: 'amount', name: 'Amount', values: [12, 8] }
  ]
};

describe('chartOptionAdapter', () => {
  it('maps whitelisted variants with fixed safe options', () => {
    expect(buildEChartsOption('AREA', data, { title: 'Area' }).series?.[0]).toMatchObject({
      type: 'line',
      areaStyle: {}
    });
    expect(buildEChartsOption('STACKED_BAR', data, { title: 'Stacked' }).series?.[0]).toMatchObject({
      type: 'bar',
      stack: 'total'
    });
    expect(buildEChartsOption('DONUT', data, { title: 'Donut' }).series?.[0]).toMatchObject({
      type: 'pie',
      radius: ['50%', '70%']
    });
  });

  it('does not merge arbitrary backend ECharts fields or formatter code', () => {
    const option = buildEChartsOption('BAR', data, {
      title: 'Test',
      formatter: '() => alert(1)',
      toolbox: { feature: { dataView: {} } }
    } as never);

    expect(option).not.toHaveProperty('toolbox');
    expect(JSON.stringify(option)).not.toContain('alert');
  });

  it('normalizes empty data without throwing arbitrary fields into the option', () => {
    expect(buildEChartsOption('LINE', {}, { title: 'Empty' })).toMatchObject({
      title: { text: 'Empty' },
      xAxis: { type: 'category', data: [] },
      yAxis: { type: 'value' },
      series: []
    });
  });
});
