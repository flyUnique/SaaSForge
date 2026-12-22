import { init, use } from 'echarts/core';
import { SVGRenderer } from 'echarts/renderers';
import { afterEach, expect, it, vi } from 'vitest';
import { buildEChartsOption } from './chartOptionAdapter';
import { ensureEChartsRegistered } from './echartsRegistry';

afterEach(() => { vi.restoreAllMocks(); });

it('renders the adapter title and series through the real registered ECharts engine', () => {
  // SSR uses ECharts' native text measurement fallback; jsdom has no canvas context.
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(null);
  use([SVGRenderer]);
  ensureEChartsRegistered();
  const chart = init(null, undefined, { renderer: 'svg', ssr: true, width: 480, height: 320 });
  try {
    chart.setOption(buildEChartsOption('BAR', {
      categories: ['HK', 'SG'], series: [{ key: 'amount', name: 'Amount', values: [12, 8] }]
    }, { title: 'Revenue trend' }));
    const rendered = chart.renderToSVGString();
    expect(rendered).toContain('Revenue trend');
    expect(rendered).toContain('Amount');
    expect(rendered).toContain('HK');
  } finally {
    chart.dispose();
  }
});

it('keeps a short GRID chart plot, category, title and legend inside the resized native canvas', () => {
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(null);
  use([SVGRenderer]);
  ensureEChartsRegistered();
  // A native h=4 / rowHeight=32 / gap=8 card is 152px high. Its header and
  // body padding leave 94px for the chart, rather than the standalone 280px.
  const chart = init(null, undefined, { renderer: 'svg', ssr: true, width: 480, height: 94 });
  try {
    chart.setOption(buildEChartsOption('BAR', {
      categories: ['HK', 'SG'], series: [{ key: 'amount', name: 'Amount', values: [12, 8] }]
    }, { title: 'Revenue trend', fitContainer: true }));
    chart.renderToSVGString();
    const boundsForText = (text: string) => {
      const element = chart.getZr().storage.getDisplayList().find((entry) =>
        (entry as unknown as { style?: { text?: string } }).style?.text === text);
      expect(element).toBeDefined();
      const bounds = element!.getBoundingRect().clone();
      bounds.applyTransform(element!.getComputedTransform());
      return bounds;
    };
    const titleBounds = boundsForText('Revenue trend');
    const legendBounds = boundsForText('Amount');
    const categoryBounds = boundsForText('HK');
    const baseline = chart.convertToPixel({ gridIndex: 0 }, [0, 0]) as number[];
    const maximum = chart.convertToPixel({ gridIndex: 0 }, [0, 12]) as number[];
    expect(maximum[1]).toBeGreaterThanOrEqual(0);
    expect(baseline[1] - maximum[1]).toBeGreaterThan(10);
    expect(baseline[1]).toBeLessThan(94);
    expect(maximum[1]).toBeGreaterThan(titleBounds.y + titleBounds.height);
    expect(categoryBounds.y + categoryBounds.height).toBeLessThan(legendBounds.y);
    expect(legendBounds.y + legendBounds.height).toBeLessThanOrEqual(94);
    const rendered = chart.renderToSVGString();
    expect(rendered).toContain('Revenue trend');
    expect(rendered).toContain('Amount');
    expect(rendered).toContain('HK');

    chart.resize({ width: 300, height: 280 });
    const mobileBaseline = chart.convertToPixel({ gridIndex: 0 }, [0, 0]) as number[];
    const mobileMaximum = chart.convertToPixel({ gridIndex: 0 }, [0, 12]) as number[];
    expect(mobileBaseline[1] - mobileMaximum[1]).toBeGreaterThan(100);
  } finally {
    chart.dispose();
  }
});

it('keeps the rendered compact GRID value-axis tick labels readable without collisions', () => {
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(null);
  use([SVGRenderer]);
  ensureEChartsRegistered();
  const chart = init(null, undefined, { renderer: 'svg', ssr: true, width: 480, height: 95 });
  try {
    chart.setOption(buildEChartsOption('BAR', {
      categories: ['ui-real-row'], series: [{ key: 'amount', name: 'Amount', values: [125] }]
    }, { title: 'Revenue trend', fitContainer: true }));
    chart.renderToSVGString();
    const renderedTickBounds = () => chart.getZr().storage.getDisplayList()
      .filter((entry) => /^\d+$/.test((entry as unknown as { style?: { text?: string } }).style?.text ?? ''))
      .map((element) => {
        const bounds = element.getBoundingRect().clone();
        bounds.applyTransform(element.getComputedTransform());
        return bounds;
      }).sort((first, second) => first.y - second.y);
    const tickBounds = renderedTickBounds();
    expect(tickBounds.length).toBeGreaterThanOrEqual(1);
    for (let index = 1; index < tickBounds.length; index += 1) {
      expect(tickBounds[index].y).toBeGreaterThanOrEqual(tickBounds[index - 1].y + tickBounds[index - 1].height);
    }
    chart.resize({ height: 280 });
    chart.renderToSVGString();
    expect(renderedTickBounds().length).toBeGreaterThan(tickBounds.length);
  } finally {
    chart.dispose();
  }
});
