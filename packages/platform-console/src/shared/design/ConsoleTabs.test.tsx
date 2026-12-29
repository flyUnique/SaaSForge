import { cleanup, fireEvent, screen, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { ConsoleTabs } from './ConsoleTabs';

afterEach(cleanup);

it('preserves a press on a natively scrolled tab until click, then focuses and selects it once', () => {
  const onChange = vi.fn();
  renderWithDesign(<ConsoleTabs tabListLabel="解析详情" onChange={onChange}
    items={[{ key: 'a', label: '结果' }, { key: 'b', label: <span>执行与恢复</span> }]} />);
  const list = screen.getByRole('tablist', { name: '解析详情' });
  const tab = within(list).getByRole('tab', { name: '执行与恢复' });
  const label = within(tab).getByText('执行与恢复');
  const wrapper = list.parentElement!;
  wrapper.scrollLeft = 108;
  expect(fireEvent.mouseDown(label, { button: 0 })).toBe(false);
  expect(tab).not.toHaveFocus();
  expect(wrapper.scrollLeft).toBe(108);
  expect(onChange).not.toHaveBeenCalled();
  fireEvent.mouseUp(label, { button: 0 });
  fireEvent.click(label, { detail: 1 });
  expect(tab).toHaveFocus();
  expect(onChange).toHaveBeenCalledTimes(1);
  expect(onChange).toHaveBeenCalledWith('b');
  expect(tab).toHaveAttribute('aria-selected', 'true');
});

it('leaves ordinary mouse presses, secondary buttons and a cancelled drag alone', () => {
  const onChange = vi.fn();
  renderWithDesign(<ConsoleTabs tabListLabel="解析详情" onChange={onChange}
    items={[{ key: 'a', label: '结果' }, { key: 'b', label: '执行' }, { key: 'c', label: '锁定', disabled: true }]} />);
  const list = screen.getByRole('tablist', { name: '解析详情' });
  const tab = within(list).getByRole('tab', { name: '执行' });
  expect(fireEvent.mouseDown(tab, { button: 0 })).toBe(true);
  list.parentElement!.scrollLeft = 70;
  expect(fireEvent.mouseDown(tab, { button: 2 })).toBe(true);
  expect(fireEvent.mouseDown(within(list).getByRole('tab', { name: '锁定' }), { button: 0 })).toBe(true);
  expect(fireEvent.mouseDown(tab, { button: 0 })).toBe(false);
  fireEvent.mouseUp(list);
  fireEvent.click(list, { detail: 1 });
  expect(tab).not.toHaveFocus();
  expect(onChange).not.toHaveBeenCalled();
  expect(tab).toHaveAttribute('aria-selected', 'false');
});

it('keeps menu and toolbar buttons outside the named tab list while preserving selection', () => {
  const onChange = vi.fn();
  const { container } = renderWithDesign(<ConsoleTabs tabListLabel="资源分类" onChange={onChange}
    tabBarExtraContent={<button>新增</button>}
    items={[{ key: 'a', label: '目录' }, { key: 'b', label: '版本' }]} />);
  const list = screen.getByRole('tablist', { name: '资源分类' });
  expect(list).toHaveAttribute('aria-orientation', 'horizontal');
  expect(within(list).getAllByRole('tab')).toHaveLength(2);
  expect(list).not.toContainElement(screen.getByRole('button', { name: '新增' }));
  expect(list).not.toContainElement(container.querySelector('.ant-tabs-nav-operations'));
  fireEvent.click(within(list).getByRole('tab', { name: '版本' }));
  expect(onChange).toHaveBeenCalledWith('b');
  expect(within(list).getByRole('tab', { name: '版本' })).toHaveAttribute('aria-selected', 'true');
});

it('moves focus on a controlled switch only when requested, leaving other updates alone', () => {
  const renderTabs = (activeKey: string, focusOnActiveChange?: boolean) => (
    <ConsoleTabs tabListLabel="诊断" activeKey={activeKey} focusOnActiveChange={focusOnActiveChange}
      items={[{ key: 'a', label: '字段' }, { key: 'b', label: '规则' }]} />
  );
  const { rerender } = renderWithDesign(renderTabs('a', true));
  const fields = screen.getByRole('tab', { name: '字段' });
  const rules = screen.getByRole('tab', { name: '规则' });
  expect(fields).not.toHaveFocus();
  rerender(renderTabs('b'));
  expect(rules).not.toHaveFocus();
  rerender(renderTabs('b', true));
  expect(rules).not.toHaveFocus();
  rerender(renderTabs('a', true));
  expect(fields).toHaveFocus();
});

it('updates position metadata when the tab set changes, including disabled and nested labels', () => {
  const items = [{ key: 'a', label: '概览', disabled: true }, { key: 'b', label: <span>用户</span> }];
  const { rerender } = renderWithDesign(<ConsoleTabs tabListLabel="角色" items={items} />);
  const tab = screen.getByRole('tab', { name: '用户' });
  expect(tab).toHaveAttribute('aria-posinset', '2');
  expect(tab).toHaveAttribute('aria-setsize', '2');
  rerender(<ConsoleTabs tabListLabel="角色" items={items.slice(1)} />);
  expect(tab).toHaveAttribute('aria-posinset', '1');
  expect(tab).toHaveAttribute('aria-setsize', '1');
});
