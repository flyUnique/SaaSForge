import { fireEvent, render, screen } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import { ConsolePagination } from './ConsolePagination';

it('consumes the native Enter for page steps without swallowing the Ant change or quick-jump input', () => {
  const change = vi.fn();
  const { container } = render(<ConsolePagination current={1} pageSize={20} total={45} showQuickJumper onChange={change} />);
  const step = screen.getByText('2').closest('li')!;
  step.focus();
  const enter = { key: 'Enter', keyCode: 13 };
  expect(fireEvent.keyDown(step, enter)).toBe(false);
  expect(change).toHaveBeenCalledTimes(1);
  expect(change).toHaveBeenCalledWith(2, 20);
  expect(fireEvent.keyDown(step, { key: 'Tab' })).toBe(true);
  const jump = container.querySelector('.ant-pagination-options-quick-jumper input')!;
  expect(fireEvent.keyDown(jump, enter)).toBe(true);
  expect(change).toHaveBeenCalledTimes(1);
});
