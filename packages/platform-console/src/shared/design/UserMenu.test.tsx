import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { reloadWithTenantMenuFocus, takeTenantMenuFocus } from '../utils/tenantSwitchFocus';
import { UserMenu } from './UserMenu';

afterEach(() => { vi.restoreAllMocks(); });

it('consumes focus only once and discards a request from a different session or a failed reload', () => {
  reloadWithTenantMenuFocus('first', vi.fn());
  expect(takeTenantMenuFocus('another')).toBe(false);
  expect(takeTenantMenuFocus('first')).toBe(false);
  expect(() => reloadWithTenantMenuFocus('second', () => { throw new Error('reload failed'); })).toThrow('reload failed');
  expect(takeTenantMenuFocus('second')).toBe(false);
  reloadWithTenantMenuFocus('third', vi.fn());
  expect(takeTenantMenuFocus('third')).toBe(true);
  expect(takeTenantMenuFocus('third')).toBe(false);
});

it('still reloads when the browser denies storage for the focus request', () => {
  const write = vi.spyOn(window.sessionStorage, 'setItem').mockImplementation(() => { throw new Error('unavailable'); });
  const reload = vi.fn();
  reloadWithTenantMenuFocus('new', reload);
  expect(write).toHaveBeenCalledOnce();
  expect(reload).toHaveBeenCalledOnce();
  expect(takeTenantMenuFocus('new')).toBe(false);
});

it('does not steal focus if the user starts editing before the new directory arrives after reload', () => {
  const tenants = ['1', '2'].map(tenantId => ({
    tenantId, tenantCode: 'org-' + tenantId, tenantName: '组织 ' + tenantId,
    tenantType: 'ORGANIZATION' as const, tenantVersion: '0'
  }));
  const view = (loaded: boolean) => <>
    <UserMenu label="用户" sessionKey="new" items={[]} onSelect={vi.fn()}
      tenantSelection={{ currentTenantId: '2', pending: false, onSelect: vi.fn(), tenants: loaded ? tenants : [] }} />
    <input aria-label="搜索模型" />
  </>;
  reloadWithTenantMenuFocus('new', vi.fn());
  const { rerender } = renderWithDesign(view(false));
  const search = screen.getByRole('textbox', { name: '搜索模型' });
  search.focus();
  rerender(view(true));
  expect(screen.getByRole('combobox', { name: '当前租户' })).not.toHaveFocus();
  expect(search).toHaveFocus();
  expect(takeTenantMenuFocus('new')).toBe(false);
});

it.each(['same', 'session', 'moved', 'blurred'])('restores only the current user action on a breakpoint change (%s)', async flow => {
  const renderMenu = (compact: boolean) => <>
    <button type="button">其他操作</button>
    <UserMenu compact={compact} label="用户" sessionKey={compact && flow === 'session' ? 'next' : 'original'}
      items={[{ key: 'profile', label: '账户' }]} onSelect={vi.fn()} />
  </>;
  const { rerender } = renderWithDesign(renderMenu(false));
  const trigger = screen.getByRole('button', { name: '用户' });
  const other = screen.getByRole('button', { name: '其他操作' });
  trigger.focus();
  if (flow === 'moved') other.focus();
  if (flow === 'blurred') {
    trigger.blur();
    await Promise.resolve();
  }
  rerender(renderMenu(true));
  const replacement = screen.getByRole('button', { name: '打开用户菜单：用户' });
  if (flow === 'same') expect(replacement).toHaveFocus();
  else expect(replacement).not.toHaveFocus();
  if (flow === 'moved') expect(other).toHaveFocus();
});

it('opens at the last action with ArrowUp, uses standard Menu navigation and restores focus on Escape', async () => {
  // rc-menu excludes nodes without layout; jsdom has no physical boxes.
  vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockReturnValue({ width: 160, height: 32, top: 0, left: 0, right: 160, bottom: 32, x: 0, y: 0, toJSON: () => ({}) });
  const select = vi.fn();
  renderWithDesign(<UserMenu label="当前用户" items={[{ key: 'security', label: '账号安全' }, { key: 'password', label: '修改密码' }]} onSelect={select} />);
  const trigger = screen.getByRole('button', { name: '当前用户' });
  trigger.focus();
  await userEvent.keyboard('{ArrowUp}');
  const last = await screen.findByRole('menuitem', { name: '修改密码' });
  await waitFor(() => expect(last).toHaveFocus());
  fireEvent.keyDown(last, { key: 'Home', keyCode: 36, which: 36 });
  const first = screen.getByRole('menuitem', { name: '账号安全' });
  await waitFor(() => expect(first).toHaveFocus());
  await userEvent.keyboard('{Escape}');
  await waitFor(() => expect(screen.queryByRole('menuitem', { name: '修改密码' })).not.toBeInTheDocument());
  expect(trigger).toHaveFocus();
  expect(select).not.toHaveBeenCalled();
});

it('executes a selected menu action once and closes the portal menu', async () => {
  const select = vi.fn();
  renderWithDesign(<UserMenu label="当前用户" items={[{ key: 'security', label: '账号安全' }]} onSelect={select} />);
  await userEvent.click(screen.getByRole('button', { name: '当前用户' }));
  await userEvent.click(await screen.findByRole('menuitem', { name: '账号安全' }));
  expect(select).toHaveBeenCalledOnce();
  expect(select).toHaveBeenCalledWith('security');
  await waitFor(() => expect(screen.queryByRole('menuitem', { name: '账号安全' })).not.toBeInTheDocument());
});

it('keeps the complete user name accessible from a compact trigger and exposes its actions', async () => {
  const select = vi.fn();
  const name = '跨应用管理和服务运营团队的长姓名';
  renderWithDesign(<UserMenu compact label={name} items={[{ key: 'logout', label: '退出' }]} onSelect={select} />);
  const trigger = screen.getByRole('button', { name: `打开用户菜单：${name}` });
  expect(trigger).not.toHaveTextContent(name);
  await userEvent.click(trigger);
  expect(screen.getByText(name)).toBeInTheDocument();
  await userEvent.click(screen.getByRole('menuitem', { name: '退出' }));
  expect(select).toHaveBeenCalledWith('logout');
});

it('searches a large tenant catalog by code without losing precision-safe selection IDs', async () => {
  const selectTenant = vi.fn();
  const tenants = Array.from({ length: 300 }, (_, index) => ({
    tenantId: `9007199254740993${index}`, tenantCode: `workspace-${index}`, tenantName: `组织工作空间 ${index}`,
    tenantType: 'ORGANIZATION' as const, tenantVersion: '0'
  }));
  renderWithDesign(<UserMenu compact label="当前用户" items={[]} onSelect={vi.fn()}
    tenantSelection={{ tenants, currentTenantId: tenants[0].tenantId, pending: false, onSelect: selectTenant }} />);
  await userEvent.click(screen.getByRole('button', { name: /打开用户菜单/ }));
  await userEvent.click(screen.getByRole('menuitem', { name: '切换租户' }));
  const dialog = screen.getByRole('dialog', { name: '切换租户' });
  const search = within(dialog).getByRole('combobox', { name: '当前租户' });
  await userEvent.type(search, 'workspace-299');
  await userEvent.click(await screen.findByText('组织工作空间 299'));
  expect(selectTenant).toHaveBeenCalledOnce();
  expect(selectTenant).toHaveBeenCalledWith('9007199254740993299');
});

it('locks tenant overlay closure while pending and closes it on a session change', async () => {
  const tenantSelection = { tenants: [
    { tenantId: '1', tenantCode: 'admin', tenantName: '管理租户', tenantType: 'ADMIN' as const, tenantVersion: '0' },
    { tenantId: '2', tenantCode: 'org', tenantName: '组织租户', tenantType: 'ORGANIZATION' as const, tenantVersion: '0' }
  ], currentTenantId: '1', pending: false, onSelect: vi.fn() };
  const { rerender } = renderWithDesign(<UserMenu compact sessionKey="session-1" label="当前用户" items={[]} onSelect={vi.fn()} tenantSelection={tenantSelection} />);
  const trigger = screen.getByRole('button', { name: /打开用户菜单/ });
  await userEvent.click(trigger);
  await userEvent.click(screen.getByRole('menuitem', { name: '切换租户' }));
  await waitFor(() => expect(screen.queryByRole('menu', { name: '用户操作', hidden: true })).not.toBeInTheDocument());
  rerender(<UserMenu compact sessionKey="session-1" label="当前用户" items={[]} onSelect={vi.fn()} tenantSelection={{ ...tenantSelection, pending: true }} />);
  const dialog = screen.getByRole('dialog', { name: '切换租户' });
  expect(within(dialog).getByRole('combobox', { name: '当前租户' })).toBeDisabled();
  expect(within(dialog).getByRole('button', { name: '关闭' })).toBeDisabled();
  fireEvent.keyDown(dialog, { key: 'Escape', keyCode: 27, which: 27 });
  expect(dialog).toBeInTheDocument();
  rerender(<UserMenu sessionKey="session-1" label="当前用户" items={[]} onSelect={vi.fn()} tenantSelection={{ ...tenantSelection, pending: true }} />);
  expect(screen.getByRole('dialog', { name: '切换租户' })).toBe(dialog);
  rerender(<UserMenu compact sessionKey="session-2" label="当前用户" items={[]} onSelect={vi.fn()} tenantSelection={{ ...tenantSelection, pending: false }} />);
  await waitFor(() => expect(screen.queryByRole('dialog', { name: '切换租户' })).not.toBeInTheDocument());
});

it.each([false, true])('returns focus to the selector if the tenant was not changed (compact %s)', async compact => {
  const tenants = [
    { tenantId: '1', tenantCode: 'admin', tenantName: '管理租户', tenantType: 'ADMIN' as const, tenantVersion: '0' },
    { tenantId: '2', tenantCode: 'sales', tenantName: '业务租户', tenantType: 'ORGANIZATION' as const, tenantVersion: '0' }
  ];
  const menu = (pending: boolean) => <UserMenu compact={compact} label="当前用户" sessionKey="session-1"
    items={[]} onSelect={vi.fn()} tenantSelection={{ tenants, currentTenantId: '1', pending, onSelect: vi.fn() }} />;
  const { rerender } = renderWithDesign(menu(false));
  if (compact) {
    await userEvent.click(screen.getByRole('button', { name: /打开用户菜单/ }));
    await userEvent.click(screen.getByRole('menuitem', { name: '切换租户' }));
  }
  const selector = await screen.findByRole('combobox', { name: '当前租户' });
  selector.focus();
  await waitFor(() => expect(selector).toHaveFocus());
  rerender(menu(true));
  // During switching the progress dialog takes keyboard focus.
  const progress = document.createElement('button');
  document.body.appendChild(progress);
  progress.focus();
  expect(selector).not.toHaveFocus();
  progress.remove();
  rerender(menu(false));
  await waitFor(() => expect(selector).toHaveFocus());
});

it('returns keyboard focus from the tenant selector to its compact trigger', async () => {
  renderWithDesign(<UserMenu compact label="当前用户" items={[]} onSelect={vi.fn()}
    tenantSelection={{ tenants: [
      { tenantId: '1', tenantCode: 'admin', tenantName: '管理租户', tenantType: 'ADMIN', tenantVersion: '0' },
      { tenantId: '2', tenantCode: 'org', tenantName: '组织租户', tenantType: 'ORGANIZATION', tenantVersion: '0' }
    ], currentTenantId: '1', pending: false, onSelect: vi.fn() }} />);
  const trigger = screen.getByRole('button', { name: /打开用户菜单/ });
  trigger.focus();
  await userEvent.keyboard('{ArrowDown}');
  const item = await screen.findByRole('menuitem', { name: '切换租户' });
  await waitFor(() => expect(item).toHaveFocus());
  expect(fireEvent.keyDown(item, { key: 'Enter', keyCode: 13, which: 13 })).toBe(false);
  expect(trigger).toHaveAttribute('aria-expanded', 'false');
  const selector = screen.getByRole('combobox', { name: '当前租户' });
  await waitFor(() => expect(selector).toHaveFocus());
  fireEvent.keyDown(selector, { key: 'Escape', keyCode: 27, which: 27 });
  await waitFor(() => expect(screen.queryByRole('dialog', { name: '切换租户' })).not.toBeInTheDocument());
  expect(trigger).toHaveFocus();
});

it.each(['compact', 'moved', 'session'])('restores retry focus only for the originating control and session (%s)', async flow => {
  const retry = vi.fn();
  const tenants = [
    { tenantId: '1', tenantCode: 'admin', tenantName: '管理租户', tenantType: 'ADMIN' as const, tenantVersion: '0' },
    { tenantId: '2', tenantCode: 'org', tenantName: '组织租户', tenantType: 'ORGANIZATION' as const, tenantVersion: '0' }
  ];
  const menu = (phase: 'failed' | 'loading' | 'loaded') => <>
    <UserMenu compact={flow === 'compact'} label="当前用户" items={[]} onSelect={vi.fn()}
      sessionKey={phase === 'loaded' && flow === 'session' ? 'next' : 'first'}
      tenantSelection={{
        currentTenantId: '1', onSelect: vi.fn(), pending: false,
        tenants: phase === 'loaded' ? tenants : [],
        recovery: phase === 'loaded' ? undefined : { retry, pending: phase === 'loading' }
      }} />
    <input aria-label="未提交内容" />
  </>;
  const { rerender } = renderWithDesign(menu('failed'));
  const retryButton = screen.getByRole('button', { name: '重试加载租户' });
  retryButton.focus();
  await userEvent.keyboard('{Enter}');
  rerender(menu('loading'));
  expect(retryButton).toHaveAttribute('aria-busy', 'true');
  await userEvent.keyboard('{Enter}');
  expect(retry).toHaveBeenCalledTimes(1);
  const input = screen.getByRole('textbox');
  if (flow === 'moved') input.focus();
  rerender(menu('loaded'));
  expect(retryButton).not.toBeInTheDocument();
  if (flow === 'compact') expect(screen.getByRole('button', { name: /打开用户菜单/ })).toHaveFocus();
  if (flow === 'moved') expect(input).toHaveFocus();
  if (flow === 'session') expect(screen.getByRole('combobox', { name: '当前租户' })).not.toHaveFocus();
});

it.each(['target', 'moved', 'unrelated', 'retry'])('waits for the requested tenant menu only (%s)', async flow => {
  const tenants = ['1', '2', '3'].map(id => ({
    tenantId: id, tenantCode: 'org-' + id, tenantName: '组织 ' + id, tenantType: 'ORGANIZATION' as const, tenantVersion: '0'
  }));
  const select = vi.fn();
  const menu = (phase: 'ready' | 'switching' | 'waiting' | 'loaded') => {
    const next = phase === 'waiting' || phase === 'loaded';
    const retry = phase === 'loaded' && flow === 'retry';
    return <>
      <UserMenu label="用户" sessionKey={next ? 'next' : 'first'} items={[]} onSelect={vi.fn()} tenantSelection={{
        pending: phase === 'switching', onSelect: select,
        currentTenantId: next ? (flow === 'unrelated' ? '3' : '2') : '1',
        tenants: phase === 'waiting' || retry ? [] : tenants,
        recovery: retry ? { retry: vi.fn(), pending: false } : undefined
      }} />
      <input aria-label="模型筛选" />
    </>;
  };
  const { rerender } = renderWithDesign(menu('ready'));
  const field = screen.getByRole('combobox', { name: '当前租户' });
  await userEvent.type(field, 'org-2');
  await userEvent.click(await screen.findByText('组织 2'));
  expect(select).toHaveBeenCalledWith('2');
  rerender(menu('switching'));
  rerender(menu('waiting'));
  const input = screen.getByRole('textbox', { name: '模型筛选' });
  if (flow === 'moved') input.focus();
  rerender(menu('loaded'));
  if (flow === 'retry') expect(screen.getByRole('button', { name: '重试加载租户' })).toHaveFocus();
  else if (flow === 'moved') expect(input).toHaveFocus();
  else if (flow === 'unrelated') expect(screen.getByRole('combobox')).not.toHaveFocus();
  else expect(screen.getByRole('combobox')).toHaveFocus();
});
