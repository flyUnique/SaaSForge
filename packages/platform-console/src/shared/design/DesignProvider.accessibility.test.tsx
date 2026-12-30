import { fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Button, Form, Select } from 'antd';
import { expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';

it.each([undefined, 'multiple'] as const)('applies required semantics to the actual %s combobox only', async mode => {
  const user = userEvent.setup();
  renderWithDesign(<Form>
    <Form.Item name="app" label="应用" rules={[{ required: true, message: '请选择应用' }]}>
      <Select mode={mode} options={[{ value: 'one', label: '控制台' }]} style={{ width: 220 }} />
    </Form.Item>
    <Button htmlType="submit" aria-label="保存">保存</Button>
  </Form>);
  const control = screen.getByRole('combobox', { name: /应用/ });
  expect(control).toHaveAttribute('aria-required', 'true');
  expect(control.closest('.ant-select')).not.toHaveAttribute('aria-required');
  await user.click(screen.getByRole('button', { name: '保存' }));
  expect(await screen.findByText('请选择应用')).toBeVisible();
  expect(control).toHaveAttribute('aria-invalid', 'true');
  await user.click(control);
  await user.click(await screen.findByText('控制台'));
  await waitFor(() => expect(control).not.toHaveAttribute('aria-invalid', 'true'));
  expect(control).toHaveAttribute('aria-required', 'true');
});

it('lets a fresh Backspace remove the last tag immediately after Enter and a delimited paste', () => {
  const changed = vi.fn();
  renderWithDesign(<Select mode="tags" open={false} tokenSeparators={[',', '，']} aria-label="标签" onChange={changed} />);
  const input = screen.getByRole('combobox', { name: '标签' });
  fireEvent.change(input, { target: { value: '保留' } });
  fireEvent.keyDown(input, { key: 'Enter', which: 13, keyCode: 13 });
  fireEvent.keyUp(input, { key: 'Enter', which: 13, keyCode: 13 });
  fireEvent.change(input, { target: { value: '甲，乙,' } });
  expect(changed.mock.lastCall?.[0]).toEqual(['保留', '甲', '乙']);
  expect(input).toHaveValue('');
  fireEvent.keyDown(input, { key: 'Backspace', keyCode: 8 });
  expect(changed.mock.lastCall?.[0]).toEqual(['保留', '甲']);
});

it('does not remove tags during IME composition or when holding Backspace after erasing text', () => {
  const changed = vi.fn();
  renderWithDesign(<Select mode="tags" open={false} aria-label="标签" defaultValue={['保留']} onChange={changed} />);
  const input = screen.getByRole('combobox', { name: '标签' });
  fireEvent.keyDown(input, { key: 'Backspace', keyCode: 8, isComposing: true });
  fireEvent.keyDown(input, { key: 'Backspace', keyCode: 229 });
  expect(changed).not.toHaveBeenCalled();
  fireEvent.change(input, { target: { value: '删' } });
  fireEvent.keyDown(input, { key: 'Backspace', keyCode: 8 });
  fireEvent.change(input, { target: { value: '' } });
  fireEvent.keyDown(input, { key: 'Backspace', keyCode: 8, repeat: true });
  expect(changed).not.toHaveBeenCalled();
  fireEvent.keyUp(input, { key: 'Backspace', keyCode: 8 });
  fireEvent.keyDown(input, { key: 'Backspace', keyCode: 8 });
  expect(changed.mock.lastCall?.[0]).toEqual([]);
});
