import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { expect, it, vi } from 'vitest';
import { ImAttachmentPicker } from './ImAttachmentPicker';

it('opens the named file picker and allows choosing the same file twice', async () => {
  const user = userEvent.setup();
  const onSelect = vi.fn();
  render(<ImAttachmentPicker label="添加回复附件" onSelect={onSelect} />);
  const input = screen.getByLabelText('添加回复附件');
  const clickInput = vi.spyOn(input, 'click');
  await user.click(screen.getByRole('button', { name: '添加回复附件' }));
  expect(clickInput).toHaveBeenCalledOnce();
  expect(input).toHaveAttribute('tabindex', '-1');

  const file = new File(['资料'], 'test.txt', { type: 'text/plain' });
  await user.upload(input, file);
  await user.upload(input, file);
  expect(onSelect.mock.calls).toEqual([[file], [file]]);
});

it('disables the visible trigger and the file input together', () => {
  render(<ImAttachmentPicker label="添加附件" disabled onSelect={vi.fn()} />);
  expect(screen.getByRole('button', { name: '添加附件' })).toBeDisabled();
  expect(screen.getByLabelText('添加附件')).toBeDisabled();
});
