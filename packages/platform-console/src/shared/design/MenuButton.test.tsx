import { fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { MenuButton } from './MenuButton';

function setup() {
  const select = vi.fn();
  const items = [
    { key: 'a', label: '不可用', disabled: true },
    { key: 'b', label: '编辑' },
    { key: 'c', label: '复制' },
    { key: 'd', label: '已撤销', disabled: true }
  ];
  renderWithDesign(<>
    <MenuButton menu={{ items, onClick: select }}>操作菜单</MenuButton>
    <input aria-label="筛选" />
  </>);
  const trigger = screen.getByRole('button', { name: '操作菜单' });
  trigger.focus();
  return { trigger, select, filter: screen.getByRole('textbox') };
}

it('skips disabled items from either end and returns focus before running an action', async () => {
  const { trigger, select } = setup();
  for (const [key, name] of [['ArrowUp', '复制'], ['ArrowDown', '编辑']]) {
    await userEvent.keyboard('{' + key + '}');
    await waitFor(() => expect(screen.getByRole('menuitem', { name })).toHaveFocus());
    expect(trigger.getAttribute('aria-controls')).toBe(screen.getByRole('menu').id);
    fireEvent.keyDown(document.activeElement!, { key: 'Escape' });
    await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
    expect(trigger).toHaveFocus();
  }
  select.mockImplementation(() => expect(trigger).toHaveFocus());
  await userEvent.keyboard('{Enter}');
  const edit = await screen.findByRole('menuitem', { name: '编辑' });
  await waitFor(() => expect(edit).toHaveFocus());
  fireEvent.keyDown(edit, { key: 'Enter', keyCode: 13, which: 13 });
  expect(select).toHaveBeenCalledOnce();
  expect(trigger).toHaveAttribute('aria-expanded', 'false');
});

it('closes on Tab without cancelling the browser’s default focus navigation', async () => {
  const { trigger, select } = setup();
  await userEvent.keyboard('{ArrowDown}');
  const item = await screen.findByRole('menuitem', { name: '编辑' });
  await waitFor(() => expect(item).toHaveFocus());
  // jsdom cannot traverse from a portal back into the document. Browser tests cover the destination.
  expect(fireEvent.keyDown(item, { key: 'Tab', keyCode: 9, which: 9 })).toBe(true);
  expect(trigger).toHaveAttribute('aria-expanded', 'false');
  expect(trigger).toHaveFocus();
  expect(select).not.toHaveBeenCalled();
});

it('does not steal focus from a field selected during the opening frame', async () => {
  const { trigger, select, filter } = setup();
  fireEvent.click(trigger);
  filter.focus();
  await new Promise(requestAnimationFrame);
  expect(filter).toHaveFocus();
  expect(select).not.toHaveBeenCalled();
});
