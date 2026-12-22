import { act, fireEvent, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Input } from 'antd';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { NavigationMenu, useConsoleNavigation } from './ConsoleNavigation';

afterEach(() => { vi.useRealTimers(); });

it('preloads the intended visible menu route without navigating', () => {
  vi.useFakeTimers();
  const preload = vi.fn();
  const navigate = vi.fn();
  function Menu() {
    return <NavigationMenu mode="inline" navigation={useConsoleNavigation('控制台')} onPreload={preload} onClick={navigate}
      items={[{ type: 'group', label: '运行', children: [
        { key: '/tasks', label: '任务中心' },
        { key: '/audit', label: '审计日志' },
        { key: '/disabled', label: '禁用页面', disabled: true }
      ] }]} />;
  }
  renderWithDesign(<MemoryRouter future={{ v7_startTransition: true, v7_relativeSplatPath: true }}><Menu /></MemoryRouter>);
  expect(preload).not.toHaveBeenCalled();

  const tasks = screen.getByRole('menuitem', { name: '任务中心' });
  fireEvent.mouseEnter(tasks);
  fireEvent.mouseLeave(tasks);
  act(() => vi.advanceTimersByTime(100));
  expect(preload).not.toHaveBeenCalled();

  fireEvent.mouseEnter(tasks);
  act(() => vi.advanceTimersByTime(100));
  expect(preload).toHaveBeenCalledOnce();
  expect(preload).toHaveBeenCalledWith('/tasks');

  fireEvent.focus(screen.getByRole('menuitem', { name: '审计日志' }));
  expect(preload).toHaveBeenLastCalledWith('/audit');
  fireEvent.mouseEnter(screen.getByRole('menuitem', { name: '禁用页面' }));
  act(() => vi.advanceTimersByTime(100));
  expect(preload).toHaveBeenCalledTimes(2);
  expect(navigate).not.toHaveBeenCalled();

  fireEvent.click(tasks);
  expect(preload).toHaveBeenLastCalledWith('/tasks');
  expect(navigate).toHaveBeenCalledOnce();
});

it('matches an authorized task name, preserves the target route and dismisses the search', () => {
  const navigate = vi.fn();
  function Menu() {
    return <NavigationMenu navigation={useConsoleNavigation('任务中心')} mode="inline" onClick={navigate}
      items={[{ key: '/tasks', label: '任务中心' }]}
      shortcuts={[{ path: '/tasks', label: '任务中心 · 异步任务' }, { path: '/security', label: '账号安全 · API Key' }]} />;
  }
  renderWithDesign(<MemoryRouter><Menu /></MemoryRouter>);
  const search = screen.getByRole('textbox', { name: '搜索导航' });
  expect(screen.queryByText(/API Key/)).not.toBeInTheDocument();
  fireEvent.change(search, { target: { value: '异步任务' } });
  expect(screen.getByRole('menuitem', { name: /异步任务/ })).toBeVisible();
  fireEvent.change(search, { target: { value: '  aPiKEY' } });
  fireEvent.click(screen.getByRole('menuitem', { name: /API Key/ }));
  expect(navigate).toHaveBeenCalledWith(expect.objectContaining({ key: '/security' }));
  expect(search).toHaveValue('');
  expect(screen.getByRole('menuitem', { name: '任务中心' })).toBeVisible();
});

function renderSearch() {
  const navigate = vi.fn();
  const preload = vi.fn();
  function Shell() {
    const navigation = useConsoleNavigation('权限管理');
    return <>
      <NavigationMenu mode="inline" navigation={navigation} onPreload={preload} onClick={navigate}
        items={[{ type: 'group', label: '工作区', children: [
          { key: '/tasks', label: '任务中心' }, { key: '/jobs', label: '定时任务' },
          { key: '/admin', label: '其他任务', disabled: true }
        ] }]}
        shortcuts={[{ path: '/users?tab=roles', label: '员工和角色 · 角色管理' }]} />
      <main tabIndex={-1} ref={navigation.contentRef}>
        <Input aria-label="编辑字段" />
      </main>
    </>;
  }
  renderWithDesign(<MemoryRouter><Shell /></MemoryRouter>);
  return { user: userEvent.setup(), navigate, preload, search: screen.getByRole('textbox', { name: '搜索导航' }) };
}

it('uses arrows and Escape with the authorized results, without accidentally opening a disabled or ambiguous match', async () => {
  const { user, search, navigate } = renderSearch();
  await user.type(search, '任务');
  expect(screen.getByRole('status')).toHaveTextContent('2 个结果');
  expect(screen.queryByText('其他任务')).toBeNull();
  await user.keyboard('{Enter}');
  expect(navigate).not.toHaveBeenCalled();
  expect(screen.getByRole('menuitem', { name: '任务中心' })).toHaveFocus();
  await user.keyboard('{Escape}');
  expect(search).toHaveFocus();
  expect(search).toHaveValue('任务');
  await user.keyboard('{ArrowUp}');
  const last = screen.getByRole('menuitem', { name: '定时任务' });
  expect(last).toHaveFocus();
  fireEvent.keyDown(last, { key: 'Enter', keyCode: 13 });
  expect(navigate).toHaveBeenCalledWith(expect.objectContaining({ key: '/jobs' }));
  expect(screen.getByRole('main')).toHaveFocus();
  expect(search).toHaveValue('');
});

it('opens a unique shortcut with its query string and skips Enter during Chinese input', async () => {
  const { user, search, navigate, preload } = renderSearch();
  await user.type(search, '角色');
  expect(screen.getByRole('status')).toHaveTextContent('1 个结果');
  fireEvent.keyDown(search, { key: 'Enter', keyCode: 229, isComposing: true });
  fireEvent.keyDown(search, { key: 'Enter', repeat: true });
  expect(navigate).not.toHaveBeenCalled();
  await user.keyboard('{Enter}');
  expect(navigate).toHaveBeenCalledTimes(1);
  expect(navigate).toHaveBeenCalledWith(expect.objectContaining({ key: '/users?tab=roles' }));
  expect(preload).toHaveBeenLastCalledWith('/users');
  expect(search).toHaveValue('');
});

it('takes the desktop shortcut only outside editors, clears with Escape and restores the shortcut origin', async () => {
  const { user, search } = renderSearch();
  const editor = screen.getByRole('textbox', { name: '编辑字段' });
  await user.click(editor);
  await user.keyboard('{Control>}k{/Control}');
  expect(editor).toHaveFocus();
  const main = screen.getByRole('main');
  main.focus();
  await user.keyboard('{Meta>}k{/Meta}');
  expect(search).toHaveFocus();
  await user.keyboard('not-found{Enter}');
  expect(screen.getByRole('status')).toHaveTextContent('未找到匹配的页面');
  await user.keyboard('{Escape}');
  expect(search).toHaveValue('');
  await user.keyboard('{Escape}');
  expect(main).toHaveFocus();
});
