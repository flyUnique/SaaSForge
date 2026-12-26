import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { DashboardGrid } from './DashboardGrid';

beforeEach(() => {
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
});
afterEach(() => { cleanup(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });

const widgets = [
  { widgetKey: 'first', chartVersionId: '601', x: 0, y: 1, w: 6, h: 2, title: 'First' },
  { widgetKey: 'second', chartVersionId: '602', x: 6, y: 5, w: 6, h: 3, title: 'Second' }
];

it.each([true, false])('renders native nondefault row height, gap and intentional blank rows without initial compaction (canWrite=%s)', async canWrite => {
  const changed = vi.fn();
  const { container, rerender } = render(<DashboardGrid widgets={widgets} layoutConfig={{ gridColumns: 12, rowHeight: 40, gridGap: 12 }} canWrite={canWrite} onLayoutChange={changed} onSelectWidget={vi.fn()} />);
  const [first, second] = container.querySelectorAll('.react-grid-item');
  await waitFor(() => expect(first).toHaveStyle({ transform: 'translate(0px,52px)', width: '474px', height: '92px' }));
  expect(second).toHaveStyle({ transform: 'translate(486px,260px)', width: '474px', height: '144px' });
  expect(changed).not.toHaveBeenCalled();
  rerender(<DashboardGrid widgets={widgets.map(widget => ({ ...widget, title: `${widget.title} renamed` }))} layoutConfig={{ gridColumns: 12, rowHeight: 40, gridGap: 12 }} canWrite={canWrite} onLayoutChange={changed} onSelectWidget={vi.fn()} />);
  expect(screen.getByText('First renamed')).toBeInTheDocument();
  expect(first).toHaveStyle({ transform: 'translate(0px,52px)' });
  expect(second).toHaveStyle({ transform: 'translate(486px,260px)' });
  expect(changed).not.toHaveBeenCalled();
});


it('keeps native resize collision avoidance and final layout writeback after preserving the initial gaps', async () => {
  const changed = vi.fn();
  const userChanged = vi.fn();
  const stacked = [widgets[0], { ...widgets[1], x: 0, y: 4, h: 2 }];
  const { container } = render(<DashboardGrid widgets={stacked} layoutConfig={{ gridColumns: 12, rowHeight: 40, gridGap: 12 }} canWrite onLayoutChange={changed} onUserChange={userChanged} onSelectWidget={vi.fn()} />);
  const first = container.querySelector('.react-grid-item')!;
  await waitFor(() => expect(first).toHaveStyle({ transform: 'translate(0px,52px)', height: '92px' }));
  const handle = first.querySelector('.react-resizable-handle')!;
  fireEvent.mouseDown(handle, { button: 0, clientX: 474, clientY: 144 });
  fireEvent.mouseMove(document, { buttons: 1, clientX: 474, clientY: 352 });
  fireEvent.mouseUp(document, { button: 0, clientX: 474, clientY: 352 });
  await waitFor(() => expect(userChanged).toHaveBeenCalledOnce());
  const final = changed.mock.calls[changed.mock.calls.length - 1][0] as Array<{ i: string; y: number; h: number }>;
  const resized = final.find(item => item.i === 'first')!;
  const following = final.find(item => item.i === 'second')!;
  expect(resized.h).toBeGreaterThan(2);
  expect(following.y).toBeGreaterThanOrEqual(resized.y + resized.h);
});


it('keeps native drag collision avoidance and writes the final nonoverlapping layout', async () => {
  const changed = vi.fn();
  const userChanged = vi.fn();
  const stacked = [widgets[0], { ...widgets[1], x: 0, y: 4, h: 2 }];
  const { container } = render(<DashboardGrid widgets={stacked} layoutConfig={{ gridColumns: 12, rowHeight: 40, gridGap: 12 }} canWrite onLayoutChange={changed} onUserChange={userChanged} onSelectWidget={vi.fn()} />);
  const first = container.querySelector('.react-grid-item') as HTMLElement;
  const grid = container.querySelector('.react-grid-layout') as HTMLElement;
  await waitFor(() => expect(first).toHaveStyle({ transform: 'translate(0px,52px)' }));
  Object.defineProperty(first, 'offsetParent', { configurable: true, value: grid });
  Object.defineProperty(grid, 'clientHeight', { configurable: true, value: 1200 });
  Object.defineProperty(grid, 'clientWidth', { configurable: true, value: 960 });
  Object.defineProperty(first, 'clientHeight', { configurable: true, value: 92 });
  vi.spyOn(grid, 'getBoundingClientRect').mockReturnValue({ x: 0, y: 0, left: 0, top: 0, width: 960, height: 1200, bottom: 1200, right: 960, toJSON: () => ({}) });
  vi.spyOn(first, 'getBoundingClientRect').mockReturnValue({ x: 0, y: 52, left: 0, top: 52, width: 474, height: 92, bottom: 144, right: 474, toJSON: () => ({}) });
  const handle = first.querySelector('.bi-widget-handle')!;
  fireEvent.mouseDown(handle, { button: 0, clientX: 10, clientY: 62 });
  fireEvent.mouseMove(document, { buttons: 1, clientX: 10, clientY: 270 });
  fireEvent.mouseMove(document, { buttons: 1, clientX: 10, clientY: 322 });
  fireEvent.mouseUp(document, { button: 0, clientX: 10, clientY: 322 });
  await waitFor(() => expect(userChanged).toHaveBeenCalledOnce());
  const final = changed.mock.calls[changed.mock.calls.length - 1][0] as Array<{ i: string; y: number; h: number }>;
  const moved = final.find(item => item.i === 'first')!;
  const following = final.find(item => item.i === 'second')!;
  expect(moved.y).not.toBe(stacked[0].y);
  expect(moved.y + moved.h <= following.y || following.y + following.h <= moved.y).toBe(true);
});

it('keeps preview cards out of the tab order while allowing selection in a read-only inspector', () => {
  const select = vi.fn();
  const { rerender } = render(<DashboardGrid widgets={widgets} canWrite={false} />);
  expect(screen.queryByRole('button')).not.toBeInTheDocument();
  expect(screen.getByText('First').closest('.bi-dashboard-widget')).not.toHaveAttribute('tabindex');
  rerender(<DashboardGrid widgets={widgets} canWrite={false} onSelectWidget={select} />);
  const first = screen.getByRole('button', { name: /First/ });
  fireEvent.keyDown(first, { key: 'Enter' });
  expect(select).toHaveBeenCalledWith('first');
});
