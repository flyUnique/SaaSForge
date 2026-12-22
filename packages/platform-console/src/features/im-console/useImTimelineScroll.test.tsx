import { act, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { useImTimelineScroll } from './useImTimelineScroll';

// Model a real scrolling viewport: each message occupies 100px, viewport 200px.
// The hook operates on DOM geometry, independently of message sequence arithmetic.
const top = new WeakMap<HTMLElement, number>();
const members: string[] = [];
function Harness({ ids, loading = false }: { ids: number[]; loading?: boolean }) {
  const scroll = useImTimelineScroll(loading, ids, members, false);
  return <><section aria-label="timeline" ref={scroll.timeline} onScroll={scroll.onScroll}>
    <div ref={scroll.list}>{ids.map(id => <article key={id} data-message-id={id}>{id}</article>)}</div>
  </section><button onClick={scroll.jumpToLatest}>latest</button></>;
}
beforeEach(() => {
  vi.spyOn(HTMLElement.prototype, 'clientHeight', 'get').mockReturnValue(200);
  vi.spyOn(HTMLElement.prototype, 'scrollHeight', 'get').mockImplementation(function (this: HTMLElement) { return this.querySelectorAll('article').length * 100; });
  vi.spyOn(HTMLElement.prototype, 'scrollTop', 'get').mockImplementation(function (this: HTMLElement) { return top.get(this) ?? 0; });
  vi.spyOn(HTMLElement.prototype, 'scrollTop', 'set').mockImplementation(function (this: HTMLElement, value) { top.set(this, Math.max(0, Math.min(value, this.scrollHeight - this.clientHeight))); });
  vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(function (this: HTMLElement) {
    const parent = this.parentElement;
    const y = this.matches('[data-message-id]') && parent ? 100 + [...parent.children].indexOf(this) * 100 - parent.parentElement!.scrollTop : 100;
    return { top: y, bottom: y + 100, left: 0, right: 100, width: 100, height: 100, x: 0, y, toJSON: () => ({}) };
  });
});
afterEach(() => { vi.restoreAllMocks(); vi.unstubAllGlobals(); });
const range = (from: number, to: number) => Array.from({ length: to - from + 1 }, (_, i) => from + i);
it('follows late runtime content and preserves the actual reading position on resize', () => {
  const observe = vi.fn();
  const disconnect = vi.fn();
  let resized!: () => void;
  vi.stubGlobal('ResizeObserver', class {
    constructor(callback: () => void) { resized = callback; }
    observe = observe;
    disconnect = disconnect;
  });
  const view = render(<Harness ids={[]} />);
  const node = screen.getByRole('region', { name: 'timeline' });
  const list = node.firstElementChild!;
  expect(observe).toHaveBeenCalledWith(list);
  expect(observe).toHaveBeenCalledWith(node);
  function article(id: number) {
    const el = document.createElement('article');
    el.dataset.messageId = String(id);
    return el;
  }
  list.append(...range(11, 30).map(article));
  act(() => resized());
  expect(node.scrollTop).toBe(1800);
  node.scrollTop = 430;
  fireEvent.scroll(node);
  list.prepend(...range(1, 10).map(article));
  act(() => resized());
  expect(node.scrollTop).toBe(1430);
  list.append(article(31));
  act(() => resized());
  expect(node.scrollTop).toBe(1430);
  view.unmount();
  expect(disconnect).toHaveBeenCalled();
});

it('does not measure every message on a streaming update or a long manual scroll', () => {
  const rect = vi.mocked(HTMLElement.prototype.getBoundingClientRect);
  const view = render(<Harness ids={range(1, 512)} />);
  const node = screen.getByRole('region', { name: 'timeline' });
  rect.mockClear();
  view.rerender(<Harness ids={range(1, 513)} />);
  expect(rect).not.toHaveBeenCalled();
  node.scrollTop = 43735;
  fireEvent.scroll(node);
  expect(rect.mock.calls.length).toBeLessThanOrEqual(12);
  rect.mockClear();
  view.rerender(<Harness ids={range(1, 514)} />);
  expect(node.scrollTop).toBe(43735);
  expect(rect.mock.calls.length).toBeLessThanOrEqual(2);
});
it('paints the latest window at the bottom and follows new replies there', () => {
  const view = render(<Harness ids={range(11, 30)} />);
  const node = screen.getByRole('region', { name: 'timeline' });
  expect(node.scrollTop).toBe(1800);
  view.rerender(<Harness ids={range(11, 31)} />);
  expect(node.scrollTop).toBe(1900);
});
it('keeps a visible message at the same pixel across older prepends and live appends', () => {
  const view = render(<Harness ids={range(11, 30)} />);
  const node = screen.getByRole('region', { name: 'timeline' });
  node.scrollTop = 400; fireEvent.scroll(node);
  const anchor = screen.getByText('15'); const y = anchor.getBoundingClientRect().top;
  view.rerender(<Harness ids={range(1, 31)} />);
  expect(node.scrollTop).toBe(1400);
  expect(anchor.getBoundingClientRect().top).toBe(y);
  view.rerender(<Harness ids={range(1, 32)} />);
  expect(node.scrollTop).toBe(1400);
  fireEvent.click(screen.getByRole('button', { name: 'latest' }));
  expect(node.scrollTop).toBe(3000);
});
it('initializes position only when the first loaded messages are ready', () => {
  const view = render(<Harness ids={[]} loading />);
  view.rerender(<Harness ids={range(51, 70)} />);
  expect(screen.getByRole('region', { name: 'timeline' }).scrollTop).toBe(1800);
});

it('returns to the newest message after reauthorization replaces a scrolled history window', () => {
  const view = render(<Harness ids={range(1, 40)} />);
  const node = screen.getByRole('region', { name: 'timeline' });
  node.scrollTop = 500; fireEvent.scroll(node);
  view.rerender(<Harness ids={[]} loading />);
  view.rerender(<Harness ids={range(51, 70)} />);
  expect(node.scrollTop).toBe(1800);
});
