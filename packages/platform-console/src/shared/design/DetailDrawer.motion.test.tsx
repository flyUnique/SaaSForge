import { act, screen, within } from '@testing-library/react';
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

it('restores a retained drawer opener when destroyOnClose interrupts its opening animation', async () => {
  const afterOpenChange = vi.fn();
  const content = (open: boolean, target?: HTMLElement) => <><Button>打开详情</Button>
    <DetailDrawer open={open} destroyOnClose title="动画详情" afterOpenChange={afterOpenChange}
      returnFocusTo={() => target} onClose={() => {}}>
      <input aria-label="详情备注" />
    </DetailDrawer></>;
  const view = renderWithDesign(content(false));
  const opener = screen.getByRole('button', { name: '打开详情' });
  opener.focus(); opener.blur();
  view.rerender(content(true, opener));
  const dialog = screen.getByRole('dialog', { name: '动画详情' });
  within(dialog).getByRole('textbox', { name: '详情备注' }).focus();
  expect(afterOpenChange).not.toHaveBeenCalledWith(true);

  view.rerender(content(false, opener));
  await act(async () => undefined);

  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  expect(afterOpenChange).not.toHaveBeenCalledWith(false);
  expect(opener).toHaveFocus();
});
