import { expect, it } from 'vitest';
import { addWidget, resolveWidgetCollisions, widgetKeyIssue } from './dashboardLayoutModel';

const first = { widgetKey: 'first', chartVersionId: '1', x: 0, y: 0, w: 6, h: 3, title: '销售' };
const second = { widgetKey: 'second', chartVersionId: '2', x: 6, y: 0, w: 6, h: 3, title: '库存' };

it('rejects duplicate or excessive widget keys instead of silently shortening or rebinding them', () => {
  const widgets = [first, second];
  expect(widgetKeyIssue('first', widgets, 'first')).toBeUndefined();
  expect(widgetKeyIssue('first ', widgets, 'first')?.field).toBe('widgetKey');
  expect(widgetKeyIssue('second', widgets, 'first')?.field).toBe('widgetKey');
  expect(() => addWidget(widgets, { ...first, widgetKey: 'FIRST' })).toThrow('必须唯一');
  expect(() => addWidget(widgets, { ...first, widgetKey: 'a'.repeat(65) })).toThrow('64');
  expect(() => addWidget(widgets, { ...first, widgetKey: 'third', title: 'a'.repeat(121) })).toThrow('120');
  expect(addWidget(widgets, { ...first, widgetKey: 'A'.repeat(64), title: 'a'.repeat(120) })[2].widgetKey).toBe('a'.repeat(64));
  expect(widgets.map(widget => widget.widgetKey)).toEqual(['first', 'second']);
});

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
