import { act, screen, waitFor, within } from '@testing-library/react';
import { Button } from 'antd';
import { expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { DetailDrawer } from './DetailDrawer';

vi.hoisted(() => {
  // jsdom lacks these browser event constructors, so rc-motion normally skips animations.
  // Enable its real transition path, then close without emitting an animation-end event.
  Object.defineProperty(window, 'AnimationEvent', { configurable: true, value: window.Event });
  Object.defineProperty(window, 'TransitionEvent', { configurable: true, value: window.Event });
});

it.each([false, true])('restores the opener on an interrupted entrance, clearing the selection = %s', async clearSelection => {
  const afterOpenChange = vi.fn();
  const content = (open: boolean, target?: HTMLElement) => <><Button>打开详情</Button>
    <DetailDrawer open={open} destroyOnClose title="动画详情" afterOpenChange={afterOpenChange}
      returnFocusTo={target ? () => target : undefined} onClose={() => {}}>
      <input aria-label="详情备注" />
    </DetailDrawer></>;
  const view = renderWithDesign(content(false));
  const opener = screen.getByRole('button', { name: '打开详情' });
  opener.focus(); opener.blur();
  view.rerender(content(true, opener));
  const dialog = screen.getByRole('dialog', { name: '动画详情' });
  within(dialog).getByRole('textbox', { name: '详情备注' }).focus();
  expect(afterOpenChange).not.toHaveBeenCalledWith(true);

  view.rerender(content(false, clearSelection ? undefined : opener));
  await act(async () => undefined);

  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  expect(afterOpenChange).not.toHaveBeenCalledWith(false);
  expect(opener).toHaveFocus();
});

it('holds the outgoing panel inert until hidden and shows only the next selection on reopen', async () => {
  const afterOpenChange = vi.fn();
  const content = (name?: string) => (
    <DetailDrawer open={Boolean(name)} title={name ?? '新增'} onClose={() => {}}
      afterOpenChange={afterOpenChange} footer={name && <Button>保存修改</Button>}>
      {name && <span>正在编辑{name}</span>}
    </DetailDrawer>
  );
  const view = renderWithDesign(content('甲'));
  await waitFor(() => expect(afterOpenChange).toHaveBeenCalledWith(true), { timeout: 2200 });
  const dialog = screen.getByRole('dialog', { name: '甲' });

  view.rerender(content());
  expect(dialog).toHaveAccessibleName('甲');
  expect(dialog).toHaveTextContent('正在编辑甲');
  expect(dialog).toHaveTextContent('保存修改');
  expect(dialog.closest('[inert]')).toBeTruthy();
  view.rerender(content('乙'));
  expect(screen.getByRole('dialog', { name: '乙' })).toHaveTextContent('正在编辑乙');
  expect(dialog.closest('[inert]')).toBeNull();
  expect(dialog).not.toHaveTextContent('正在编辑甲');

  view.rerender(content());
  await waitFor(() => expect(afterOpenChange).toHaveBeenCalledWith(false), { timeout: 2200 });
  await waitFor(() => expect(screen.queryByText('正在编辑乙')).not.toBeInTheDocument());
});
