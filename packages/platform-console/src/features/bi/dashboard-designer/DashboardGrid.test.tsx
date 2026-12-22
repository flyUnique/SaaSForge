import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { DashboardGrid } from './DashboardGrid';
vi.mock('react-grid-layout', () => ({ noCompactor: {}, verticalCompactor: {}, default: ({ onDragStop, onResizeStop }: { onDragStop?: () => void; onResizeStop?: () => void }) => <><button onClick={onDragStop}>拖动结束</button><button onClick={onResizeStop}>调整结束</button></> }));
afterEach(cleanup);
it('uses native grid gesture completion callbacks without marking initialization dirty', () => {
  const change=vi.fn();
  render(<DashboardGrid widgets={[]} canWrite onLayoutChange={vi.fn()} onSelectWidget={vi.fn()} onUserChange={change} />);
  expect(change).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('button',{name:'拖动结束'}));
  fireEvent.click(screen.getByRole('button',{name:'调整结束'}));
  expect(change).toHaveBeenCalledTimes(2);
});
