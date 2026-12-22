import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Button, Form, Select } from 'antd';
import { expect, it } from 'vitest';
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
