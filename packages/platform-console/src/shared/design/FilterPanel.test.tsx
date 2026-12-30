import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Button, Form, Input } from 'antd';
import { useState } from 'react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { FilterPanel } from './FilterPanel';

afterEach(() => { vi.restoreAllMocks(); });

it('retains the same form and unsent input across viewport changes and collapse', async () => {
  let mobile = false;
  const listeners = new Set<() => void>();
  const native = window.matchMedia;
  vi.spyOn(window, 'matchMedia').mockImplementation(query => query === '(max-width: 767px)' ? {
    ...native(query), get matches() { return mobile; },
    addEventListener: (_event: string, listener: () => void) => { listeners.add(listener); },
    removeEventListener: (_event: string, listener: () => void) => { listeners.delete(listener); }
  } as unknown as MediaQueryList : native(query));
  renderWithDesign(<FilterPanel><Input aria-label="关键字" /></FilterPanel>);
  const input = screen.getByRole('textbox', { name: '关键字' });
  fireEvent.change(input, { target: { value: '未提交条件' } });
  act(() => { mobile = true; listeners.forEach(listener => listener()); });
  const toggle = screen.getByRole('button', { name: '筛选条件' });
  expect(toggle).toHaveAttribute('aria-expanded', 'false');
  await userEvent.click(toggle);
  expect(toggle).toHaveAccessibleName('筛选条件');
  expect(screen.getByRole('textbox', { name: '关键字' })).toBe(input);
  expect(input).toHaveValue('未提交条件');
  await userEvent.type(input, ' 内容');
  expect(toggle).toHaveAttribute('aria-expanded', 'true');
  await userEvent.tab({ shift: true });
  expect(toggle).toHaveFocus();
  await userEvent.keyboard(' ');
  expect(toggle).toHaveAttribute('aria-expanded', 'false');
  expect(input).not.toBeVisible();
  await userEvent.keyboard('{Enter}');
  expect(toggle).toHaveAttribute('aria-expanded', 'true');
  expect(input).toHaveValue('未提交条件 内容');
  await userEvent.click(toggle);
  act(() => { mobile = false; listeners.forEach(listener => listener()); });
  expect(screen.getByRole('textbox', { name: '关键字' })).toBe(input);
  expect(input).toHaveValue('未提交条件 内容');
});

function SearchForm() {
  const [form] = Form.useForm<{ keyword: string }>();
  const [keyword, setKeyword] = useState<string>();
  return <FilterPanel
    applied={{ 关键词: keyword ? true : undefined }}
    onClear={() => { form.resetFields(); setKeyword(undefined); }}
  >
    <Form form={form} onFinish={values => setKeyword(values.keyword)}>
      <Form.Item name="keyword" label="收件人" rules={[{ required: true, message: '请输入收件人' }]}>
        <Input />
      </Form.Item>
      <Button htmlType="submit" aria-label="查询">查询</Button>
    </Form>
  </FilterPanel>;
}

it('keeps invalid or unsent mobile drafts open, then restores focus without echoing sensitive input', async () => {
  const native = window.matchMedia;
  vi.spyOn(window, 'matchMedia').mockImplementation(query =>
    query === '(max-width: 767px)' ? { ...native(query), matches: true } : native(query));
  const user = userEvent.setup();
  renderWithDesign(<SearchForm />);
  const toggle = screen.getByRole('button', { name: '筛选条件' });
  await user.click(toggle);
  await user.click(screen.getByRole('button', { name: '查询' }));
  expect(await screen.findByText('请输入收件人')).toBeVisible();
  expect(toggle).toHaveAttribute('aria-expanded', 'true');
  const input = screen.getByRole('textbox', { name: /收件人/ });
  await user.type(input, 'private@example.test');
  expect(screen.queryByRole('group', { name: '生效中的筛选条件' })).not.toBeInTheDocument();
  await user.keyboard('{Enter}');
  const summary = await screen.findByRole('group', { name: '生效中的筛选条件' });
  expect(summary).toHaveTextContent('关键词');
  expect(summary).not.toHaveTextContent('private@example.test');
  await waitFor(() => expect(toggle).toHaveAttribute('aria-expanded', 'false'));
  expect(toggle).toHaveFocus();
  await user.click(screen.getByRole('button', { name: '清空条件' }));
  expect(toggle).toHaveFocus();
  expect(summary).not.toBeInTheDocument();
  await user.click(toggle);
  expect(screen.getByRole('textbox', { name: /收件人/ })).toHaveValue('');
});

it('only exposes committed conditions and keeps the clear action locked while busy', async () => {
  const clear = vi.fn();
  renderWithDesign(<FilterPanel applied={{ 范围: '当前应用', 状态: undefined, 名称: '' }} onClear={clear} disabled>
    <Input aria-label="名称" />
  </FilterPanel>);
  const summary = screen.getByRole('group', { name: '生效中的筛选条件' });
  expect(summary).toHaveTextContent('范围 当前应用');
  expect(summary).not.toHaveTextContent('状态');
  expect(summary).not.toHaveTextContent('名称');
  await userEvent.click(screen.getByRole('button', { name: '清空条件' }));
  expect(clear).not.toHaveBeenCalled();
});
