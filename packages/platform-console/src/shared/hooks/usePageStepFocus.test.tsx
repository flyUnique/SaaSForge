import { fireEvent, render, screen } from '@testing-library/react';
import { expect, it } from 'vitest';
import { usePageStepFocus } from './usePageStepFocus';

function Pager({ loading = false, first = false, hidden = false }) {
  const { pager, rememberSize } = usePageStepFocus(loading);
  return <>
    <input aria-label="筛选" />
    <div {...pager} role="group" hidden={hidden}>
      <input role="combobox" aria-label="数量" disabled={loading} onChange={rememberSize} />
      <button disabled={first || loading}>上一页</button>
      <button disabled={loading}>下一页</button>
    </div>
  </>;
}

it('keeps focus within a busy pair and moves to the available control at a boundary', () => {
  const view = render(<Pager />);
  const back = screen.getByRole('button', { name: '上一页' });
  back.focus();
  fireEvent.click(back);
  view.rerender(<Pager loading first />);
  expect(screen.getByRole('group')).toHaveFocus();
  view.rerender(<Pager first />);
  expect(screen.getByRole('button', { name: '下一页' })).toHaveFocus();
});

it('does not steal focus from the filter or reactivate a hidden page', () => {
  const view = render(<Pager />);
  const next = screen.getByRole('button', { name: '下一页' });
  const search = screen.getByRole('textbox');
  next.focus();
  fireEvent.click(next);
  view.rerender(<Pager loading />);
  search.focus();
  view.rerender(<Pager />);
  expect(search).toHaveFocus();

  next.focus();
  fireEvent.click(next);
  view.rerender(<Pager loading />);
  view.rerender(<Pager hidden />);
  view.rerender(<Pager />);
  expect(next).not.toHaveFocus();
});

it('restores the size input instead of moving to a page button', () => {
  const view = render(<Pager />);
  const size = screen.getByRole('combobox');
  size.focus();
  fireEvent.change(size, { target: { value: '50' } });
  view.rerender(<Pager loading />);
  view.rerender(<Pager first />);
  expect(size).toHaveFocus();
});
