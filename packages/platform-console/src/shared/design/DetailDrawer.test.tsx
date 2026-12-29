import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import { Button, Input, Modal } from 'antd';
import { StrictMode } from 'react';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { DetailDrawer } from './DetailDrawer';

it('names the real dialog from its string title', () => {
  renderWithDesign(<DetailDrawer open title="任务详情" onClose={() => {}}>任务正文</DetailDrawer>);
  expect(screen.getByRole('dialog', { name: '任务详情' })).toBeInTheDocument();
});
it('explicitly associates a composed title with the dialog', () => {
  renderWithDesign(<DetailDrawer open title={<span>版本 <strong>12</strong> 详情</span>} onClose={() => {}}>版本正文</DetailDrawer>);
  expect(screen.getByRole('dialog', { name: '版本 12 详情' })).toBeInTheDocument();
});
it('keeps focus in a StrictMode drawer and returns an explicit opener only after actual unmount', async () => {
  const focusReturn = { returnFocusTo: () => screen.getByRole('button', { name: '打开详情' }) };
  const view = renderWithDesign(<StrictMode><Button>打开详情</Button>
    <DetailDrawer open title="异步详情" onClose={() => {}} {...focusReturn}>详情正文</DetailDrawer>
  </StrictMode>);
  const opener = screen.getByRole('button', { name: '打开详情' });
  await waitFor(() => expect(document.activeElement?.closest('.ant-drawer')).not.toBeNull());
  expect(opener).not.toHaveFocus();
  view.rerender(<StrictMode><Button>打开详情</Button></StrictMode>);
  await waitFor(() => expect(opener).toHaveFocus());
});

it('prevents every default close path while pending without changing caller policy', () => {
  const onClose = vi.fn();
  renderWithDesign(<DetailDrawer open title="保存配置" closable={false} onClose={onClose}>正文</DetailDrawer>);
  const dialog = screen.getByRole('dialog', { name: '保存配置' });
  expect(within(dialog).getByRole('button', { name: /^关\s*闭$/ })).toBeDisabled();
  expect(dialog.querySelector('.ant-drawer-mask')).toBeNull();
  fireEvent.click(document.querySelector('.ant-drawer-mask')!);
  expect(onClose).not.toHaveBeenCalled();
});

it('keeps the parent open when Escape comes from a pending child overlay', () => {
  const onClose = vi.fn();
  renderWithDesign(<DetailDrawer open title="服务商配置" onClose={onClose}>
    <Button>抽屉操作</Button>
    <Modal open title="保存修订" keyboard={false} closable={false} maskClosable={false}>
      <Input aria-label="修订地址" />
    </Modal>
  </DetailDrawer>);
  fireEvent.keyDown(screen.getByRole('textbox', { name: '修订地址' }), { key: 'Escape', keyCode: 27 });
  expect(onClose).not.toHaveBeenCalled();
  fireEvent.keyDown(within(screen.getByRole('dialog', { name: '服务商配置' })).getByRole('button', { name: '抽屉操作' }),
    { key: 'Escape', keyCode: 27 });
  expect(onClose).toHaveBeenCalledOnce();
});

it('makes an overflowing read-only body keyboard reachable and releases the tab stop on close', async () => {
  const view = renderWithDesign(<DetailDrawer open title="任务详情" onClose={() => {}}>任务正文</DetailDrawer>);
  const dialog = screen.getByRole('dialog', { name: '任务详情' });
  const body = dialog.querySelector<HTMLElement>('.ant-drawer-body')!;
  expect(within(dialog).getByRole('heading', { name: '任务详情', level: 2 })).toBeVisible();
  expect(body).not.toHaveAttribute('tabindex');
  Object.defineProperty(body, 'clientHeight', { value: 320, configurable: true });
  Object.defineProperty(body, 'scrollHeight', { value: 680, configurable: true });
  view.rerender(<DetailDrawer open title="任务详情" onClose={() => {}}><div>长内容</div></DetailDrawer>);
  await waitFor(() => expect(body).toHaveAttribute('tabindex', '0'));
  expect(body).toHaveAccessibleName('任务详情');
  view.rerender(<DetailDrawer open={false} title="任务详情" onClose={() => {}}><div>长内容</div></DetailDrawer>);
  await waitFor(() => expect(body).not.toHaveAttribute('tabindex'));
});

it('recovers drawer focus after retry removes its button without overriding a live control', async () => {
  const onClose = vi.fn();
  const content = (failed: boolean) => <DetailDrawer open title="加载成员" onClose={onClose}>
    <Input aria-label="成员姓名" />
    {failed && <Button>重试</Button>}
  </DetailDrawer>;
  const view = renderWithDesign(content(true));
  const retry = () => screen.getByRole('button', { name: /重\s*试/ });
  retry().focus();
  view.rerender(content(false));
  await waitFor(() => expect(screen.getByRole('heading', { name: '加载成员' })).toHaveFocus());
  fireEvent.keyDown(document.activeElement!, { key: 'Escape', keyCode: 27 });
  expect(onClose).toHaveBeenCalledOnce();

  view.rerender(content(true));
  retry().focus();
  const field = screen.getByRole('textbox', { name: '成员姓名' });
  field.focus();
  view.rerender(content(false));
  await waitFor(() => expect(field).toHaveFocus());
});

it('keeps Escape in the drawer when submitting disables the focused button', async () => {
  const onClose = vi.fn();
  const content = (checking: boolean) => <DetailDrawer open title="节点试运行" onClose={onClose}>
    <Input aria-label="样例输入" />
    <Button disabled={checking}>检查样例</Button>
  </DetailDrawer>;
  const view = renderWithDesign(content(false));
  const submit = screen.getByRole('button', { name: '检查样例' });
  submit.focus();
  // Chrome can report the disabled mutation just before blurring the submit button.
  view.rerender(content(true));
  await waitFor(() => expect(screen.getByRole('heading', { name: '节点试运行' })).toHaveFocus());
  fireEvent.keyDown(document.activeElement!, { key: 'Escape', keyCode: 27 });
  expect(onClose).toHaveBeenCalledOnce();

  view.rerender(content(false));
  const input = screen.getByRole('textbox', { name: '样例输入' });
  input.focus();
  view.rerender(content(true));
  await waitFor(() => expect(input).toHaveFocus());
});

it('keeps the next drawer focused when a closing drawer restores its page trigger', async () => {
  const opener = document.createElement('button');
  document.body.appendChild(opener);
  try {
    opener.focus();
    const afterClose = vi.fn((open: boolean) => {
      if (!open) screen.getByRole('textbox', { name: '继续输入' }).focus();
    });
    const content = (first: boolean) => <>
      <DetailDrawer open={first} title="提交运行" afterOpenChange={afterClose}>新建运行</DetailDrawer>
      <DetailDrawer open={!first} title="对话"><Input aria-label="继续输入" /></DetailDrawer>
    </>;
    const view = renderWithDesign(content(true));
    await waitFor(() => expect(afterClose).toHaveBeenCalledWith(true));
    view.rerender(content(false));
    await waitFor(() => expect(afterClose).toHaveBeenCalledWith(false));
    await waitFor(() => expect(screen.getByRole('textbox', { name: '继续输入' })).toHaveFocus());
  } finally {
    opener.remove();
  }
});

it('does not return to the opener after the next page control receives focus', async () => {
  const opener = document.createElement('button');
  const field = document.createElement('input');
  document.body.append(opener, field);
  try {
    opener.focus();
    const afterClose = vi.fn((open: boolean) => {
      if (!open) field.focus();
    });
    const content = (open: boolean) => <DetailDrawer open={open} title="执行路由" afterOpenChange={afterClose}>配置</DetailDrawer>;
    const view = renderWithDesign(content(true));
    await waitFor(() => expect(afterClose).toHaveBeenCalledWith(true));
    view.rerender(content(false));
    await waitFor(() => expect(afterClose).toHaveBeenCalledWith(false));
    await waitFor(() => expect(field).toHaveFocus());
    expect(opener).not.toHaveAttribute('inert');
  } finally {
    opener.remove();
    field.remove();
  }
});

it('brings the restored trigger back into view after a portaled picker scrolled the page', async () => {
  const opener = document.createElement('button');
  const reveal = vi.fn();
  opener.scrollIntoView = reveal;
  document.body.appendChild(opener);
  try {
    opener.focus();
    const opened = vi.fn();
    const content = (open: boolean) => (
      <DetailDrawer open={open} title="新建策略" afterOpenChange={opened}>策略目标</DetailDrawer>
    );
    const view = renderWithDesign(content(true));
    await waitFor(() => expect(opened).toHaveBeenCalledWith(true));
    vi.spyOn(opener, 'getBoundingClientRect').mockReturnValue({ top: -480, bottom: -436 } as DOMRect);
    view.rerender(content(false));
    await waitFor(() => expect(opened).toHaveBeenCalledWith(false));
    await waitFor(() => expect(opener).toHaveFocus());
    expect(reveal).toHaveBeenCalledWith({ block: 'center', inline: 'nearest' });
  } finally {
    opener.remove();
  }
});
