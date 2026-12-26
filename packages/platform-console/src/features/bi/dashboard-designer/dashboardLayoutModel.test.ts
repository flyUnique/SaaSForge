import { expect, it } from 'vitest';
import { resolveWidgetCollisions } from './dashboardLayoutModel';

const first = { widgetKey: 'first', chartVersionId: '1', x: 0, y: 0, w: 6, h: 3, title: '销售' };
const second = { widgetKey: 'second', chartVersionId: '2', x: 6, y: 0, w: 6, h: 3, title: '库存' };

it('keeps intentional gaps and touching edges after an inspector change', () => {
  const widgets = [first, second, { ...first, widgetKey: 'last', y: 14 }];
  expect(resolveWidgetCollisions(widgets)).toBe(widgets);
});

it('resolves overlaps before saving without changing the input records or binding keys', () => {
  const moved = { ...second, x: 2 };
  const [top, bottom] = resolveWidgetCollisions([first, moved]);
  expect(top).toEqual(first);
  expect(bottom).toEqual({ ...moved, y: first.h });
  expect(moved.y).toBe(0);
});
