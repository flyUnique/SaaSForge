import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Checkbox, Form, Radio, Segmented } from 'antd';
import { expect, it } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { choiceGroupLabel } from './choiceGroupLabel';

it('focuses a checked option or the first enabled choice without toggling the group', async () => {
  const user = userEvent.setup();
  renderWithDesign(<Form initialValues={{ mode: 'parallel', formats: ['text'], scope: 'tenant' }}>
    <Form.Item {...choiceGroupLabel} name="mode" label="签署模式">
      <Radio.Group {...{ role: 'radiogroup' }} aria-label="签署模式"
        options={[{ value: 'sequential', label: '顺序签署' }, { value: 'parallel', label: '并行签署' }]} />
    </Form.Item>
    <Form.Item {...choiceGroupLabel} name="formats" label="输入能力">
      <Checkbox.Group {...{ role: 'group' }} aria-label="输入能力"
        options={[{ value: 'text', label: '文本', disabled: true }, { value: 'image', label: '图片' }]} />
    </Form.Item>
    <Form.Item {...choiceGroupLabel} name="scope" label="作用域">
      <Segmented aria-label="作用域" options={[{ value: 'app', label: '应用' }, { value: 'tenant', label: '租户' }]} />
    </Form.Item>
  </Form>);

  const title = screen.getByText('签署模式');
  expect(title).not.toHaveAttribute('for');
  await user.click(title);
  const parallel = screen.getByRole('radio', { name: '并行签署' });
  expect(parallel).toHaveFocus();
  expect(parallel).toBeChecked();
  await user.click(screen.getByText('顺序签署'));
  await user.click(title);
  expect(screen.getByRole('radio', { name: '顺序签署' })).toHaveFocus();
  expect(parallel).not.toBeChecked();

  await user.click(screen.getByText('输入能力'));
  const image = screen.getByRole('checkbox', { name: '图片' });
  expect(image).toHaveFocus();
  expect(image).not.toBeChecked();
  expect(screen.getByRole('checkbox', { name: '文本' })).toBeChecked();

  await user.click(screen.getByText('作用域'));
  expect(screen.getByRole('radio', { name: '租户' })).toHaveFocus();
  expect(screen.getByRole('radio', { name: '租户' })).toBeChecked();
});
