import { fireEvent, render, screen } from '@testing-library/react';
import { Button } from 'antd';
import { useState } from 'react';
import { expect, it, vi } from 'vitest';
import { useReorderButtons } from './useReorderButtons';

function List({ byIndex, disabled = false, onChange }: {
  byIndex: boolean;
  disabled?: boolean;
  onChange: (items: string[]) => void;
}) {
  const [items, setItems] = useState(['a', 'b', 'c']);
  const move = useReorderButtons(items, next => {
    onChange(next);
    setItems(next);
  }, disabled);
  return items.map((item, i) => (
    <div key={byIndex ? i : item}>
      <Button {...move(i, -1)}>上移 {item}</Button>
      <Button {...move(i, 1)}>下移 {item}</Button>
    </div>
  ));
}

it.each([false, true])('keeps the same item and direction even at the end, keyed by position: %s', byIndex => {
  const changed = vi.fn();
  const view = render(<List byIndex={byIndex} onChange={changed} />);
  const down = () => screen.getByRole('button', { name: '下移 a' });
  fireEvent.click(down());
  expect(changed).toHaveBeenLastCalledWith(['b', 'a', 'c']);
  expect(down()).toHaveFocus();
  fireEvent.click(down());
  expect(changed).toHaveBeenLastCalledWith(['b', 'c', 'a']);
  expect(down()).toHaveFocus();
  expect(down()).toHaveAttribute('aria-disabled', 'true');
  expect(down().tabIndex).toBe(-1);
  fireEvent.click(down());
  expect(changed).toHaveBeenCalledTimes(2);
  const up = () => screen.getByRole('button', { name: '上移 a' });
  fireEvent.click(up());
  expect(up()).toHaveFocus();
  expect(changed).toHaveBeenLastCalledWith(['b', 'a', 'c']);
  view.rerender(<List byIndex={byIndex} disabled onChange={changed} />);
  expect(up()).toBeDisabled();
  fireEvent.click(up());
  expect(changed).toHaveBeenCalledTimes(3);
});
