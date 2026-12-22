import { StrictMode } from 'react';
import { cleanup, render, screen, waitFor } from '@testing-library/react';
import { Button, Input } from 'antd';
import { afterEach, expect, it, vi } from 'vitest';
import { captureOverlayOpener, useOverlayFocusRestore } from './useOverlayFocusRestore';

const auth = vi.hoisted(() => ({ version: 'first' }));
vi.mock('../api/authSessionStorage', () => ({ getAuthSessionVersion: () => auth.version }));
afterEach(() => { cleanup(); auth.version = 'first'; });

function Editor({ open }: { open: boolean }) {
  useOverlayFocusRestore(open);
  return open ? <Input aria-label="名称" /> : null;
}

function setup() {
  const content = (open: boolean) => (
    <StrictMode>
      <Button>第一条</Button>
      <Button>第二条</Button>
      <Editor open={open} />
    </StrictMode>
  );
  const view = render(content(false));
  return {
    first: screen.getByRole('button', { name: '第一条' }),
    second: screen.getByRole('button', { name: '第二条' }),
    open: () => {
      view.rerender(content(true));
      screen.getByRole('textbox').focus();
    },
    close: () => view.rerender(content(false))
  };
}

it('restores only the opener of the latest activation, including a retained launcher', async () => {
  const view = setup();
  view.first.focus();
  view.open();
  view.close();
  await waitFor(() => expect(view.first).toHaveFocus());
  view.second.focus();
  view.open();
  view.close();
  await waitFor(() => expect(view.second).toHaveFocus());
});

it('leaves a focus handoff alone and never returns focus across a session change', async () => {
  const view = setup();
  view.first.focus();
  view.open();
  view.second.focus();
  view.close();
  await Promise.resolve();
  expect(view.second).toHaveFocus();
  view.open();
  auth.version = 'next';
  view.close();
  await Promise.resolve();
  expect(view.second).not.toHaveFocus();
});

it('restores after a nested confirmation is removed even when the browser emits no blur', async () => {
  const view = setup();
  view.first.focus();
  view.open();
  const confirm = document.createElement('div');
  const discard = document.createElement('button');
  confirm.className = 'ant-modal-confirm';
  confirm.append(discard);
  document.body.append(confirm);
  discard.focus();
  view.close();
  await Promise.resolve();
  expect(discard).toHaveFocus();
  confirm.remove();
  await waitFor(() => expect(view.first).toHaveFocus());
});

it('returns to a replacement control only inside its surviving parent dialog', async () => {
  const view = render(<div role="dialog"><Button>打开确认</Button><Button>新位置</Button></div>);
  const trigger = screen.getByRole('button', { name: '打开确认' });
  const next = screen.getByRole('button', { name: '新位置' });
  trigger.focus();
  const restore = captureOverlayOpener(undefined, () => next);
  view.rerender(<div role="dialog"><Button disabled>打开确认</Button><Button>新位置</Button></div>);
  expect(trigger).toBeDisabled();
  restore?.();
  await waitFor(() => expect(next).toHaveFocus());
  const stale = captureOverlayOpener(undefined, () => next);
  next.blur();
  auth.version = 'another';
  stale?.();
  await Promise.resolve();
  expect(next).not.toHaveFocus();
});
