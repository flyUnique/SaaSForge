import { StrictMode } from 'react';
import { cleanup, render, renderHook, screen, waitFor } from '@testing-library/react';
import { Button, Input } from 'antd';
import { afterEach, expect, it, vi } from 'vitest';
import { useDrawerFocusReturn } from './useDrawerFocusReturn';
import { captureOverlayOpener, useOverlayFocusRestore } from './useOverlayFocusRestore';

const auth = vi.hoisted(() => ({ version: 'first' }));
vi.mock('../api/authSessionStorage', () => ({ getAuthSessionVersion: () => auth.version }));
afterEach(() => { cleanup(); auth.version = 'first'; });

it('returns a closed drawer to the same record after the list changes layout and order', () => {
  const list = (keys: string[], layout = 'table') => <div className="responsive-table">
    <table><tbody key={layout}>{keys.map(key => <tr key={key} data-row-key={key}>
      <td><button>继续对话</button></td>
    </tr>)}</tbody></table>
  </div>;
  const fallback = document.createElement('button');
  const view = render(list(['a', 'b']));
  const { result, rerender } = renderHook((open: boolean) => useDrawerFocusReturn(open, () => fallback), { initialProps: false });
  const trigger = screen.getAllByRole('button')[1];
  result.current.captureOpener(trigger);
  rerender(true);
  view.rerender(list(['b', 'a'], 'cards'));
  expect(trigger).not.toBeInTheDocument();
  expect(result.current.returnFocusTo()).toBeUndefined();
  rerender(false);
  expect(result.current.returnFocusTo()).toBe(screen.getAllByRole('button')[0]);
  view.rerender(list(['a'], 'cards'));
  expect(result.current.returnFocusTo()).toBe(fallback);
  auth.version = 'changed';
  expect(result.current.returnFocusTo()).toBeUndefined();
});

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

it('uses an explicit page target only when the opening action disappears and focus is unclaimed', async () => {
  const view = render(<><Button>刷新保留</Button><Button>释放保留</Button><Input /></>);
  const refresh = screen.getByRole('button', { name: '刷新保留' });
  const release = screen.getByRole('button', { name: '释放保留' });
  release.focus();
  const restore = captureOverlayOpener(undefined, () => refresh);
  view.rerender(<><Button>刷新保留</Button><Input /></>);
  const field = screen.getByRole('textbox');
  field.focus();
  restore?.();
  await Promise.resolve();
  expect(field).toHaveFocus();
  field.blur();
  restore?.();
  await waitFor(() => expect(refresh).toHaveFocus());
});

it('treats focus held by an inert outgoing drawer as released, without taking it from a new editor', async () => {
  const content = (closing: boolean) => <>
    <button key={closing ? 'next' : 'previous'}>配置版本</button>
    <div className={closing ? 'console-detail-drawer' : 'console-detail-drawer ant-drawer-open'}>
      <div {...(closing ? { inert: '' } : {})}><button>发布版本</button></div>
    </div>
    <input aria-label="新编辑器" />
  </>;
  const view = render(content(false));
  const trigger = () => screen.getByRole('button', { name: '配置版本' });
  const opener = trigger();
  opener.focus();
  const restore = captureOverlayOpener(undefined, trigger);
  const publish = screen.getByRole('button', { name: '发布版本' });
  publish.focus();
  view.rerender(content(true));
  expect(opener).not.toBeInTheDocument();
  expect(publish).toHaveFocus();
  restore?.();
  await Promise.resolve();
  expect(trigger()).toHaveFocus();

  const next = screen.getByRole('textbox');
  next.focus();
  restore?.();
  await Promise.resolve();
  expect(next).toHaveFocus();
});

it('continues from a drawer’s temporary title focus only for a replaced action, never from a chosen input', async () => {
  const content = (changing: boolean) => <div role="dialog">
    <span role="heading" aria-level={2} tabIndex={-1}>应用</span>
    <input aria-label="搜索" />
    <input type="checkbox" aria-label="选中应用" />
    {changing && <Button>绑定</Button>}
  </div>;
  const view = render(content(true));
  const bind = screen.getByRole('button');
  const target = screen.getByRole('checkbox');
  bind.focus();
  const restore = captureOverlayOpener(bind, () => target);
  view.rerender(content(false));
  const field = screen.getByRole('textbox');
  field.focus();
  restore?.();
  await Promise.resolve();
  expect(field).toHaveFocus();
  screen.getByRole('heading').focus();
  restore?.();
  await waitFor(() => expect(target).toHaveFocus());
});

it('prefers the refreshed selection over extra fields when a card action changes', async () => {
  const members = (bound: boolean) => <div role="dialog">
    <div className="responsive-table">
      <table><tbody><tr data-row-key="42"><td>
        <input type="checkbox" aria-label="选择成员" />
        <button className="record-card__more" aria-expanded="false">更多字段</button>
        <button key={String(bound)}>{bound ? '解绑' : '绑定'}</button>
      </td></tr></tbody></table>
    </div>
  </div>;
  const view = render(members(false));
  const member = () => screen.getByRole('checkbox');
  const bind = screen.getByRole('button', { name: '绑定' });
  bind.focus();
  const restore = captureOverlayOpener(bind, member);
  const { result } = renderHook(() => useDrawerFocusReturn(false, member));
  result.current.captureOpener(bind);
  view.rerender(members(true));
  restore?.();
  await Promise.resolve();
  expect(member()).toHaveFocus();
  expect(result.current.returnFocusTo()).toBe(member());
});

it('ignores a fallback after the parent dialog has disappeared', async () => {
  const view = render(<><Button>刷新列表</Button><div role="dialog"><Button>提交修改</Button></div></>);
  const refresh = screen.getByRole('button', { name: '刷新列表' });
  const restore = captureOverlayOpener(screen.getByRole('button', { name: '提交修改' }), () => refresh);
  view.rerender(<><Button>刷新列表</Button></>);
  restore?.();
  await Promise.resolve();
  expect(refresh).not.toHaveFocus();
});

it('waits for a closing confirmation and returns to the table if its action became disabled', async () => {
  const content = (disabled: boolean, closing: boolean) => <>
    <div role="region" className="data-table-shell" tabIndex={-1}><Button disabled={disabled}>归档操作</Button></div>
    {closing && <div className="ant-popconfirm"><Button>确认归档</Button></div>}
  </>;
  const view = render(content(false, true));
  const trigger = screen.getByRole('button', { name: '归档操作' });
  const restore = captureOverlayOpener(trigger);
  const confirm = screen.getByRole('button', { name: '确认归档' });
  confirm.focus();
  view.rerender(content(true, true));
  restore?.();
  await Promise.resolve();
  expect(confirm).toHaveFocus();
  view.rerender(content(true, false));
  await waitFor(() => expect(screen.getByRole('region')).toHaveFocus());
});

it('returns to the visible results region when a filtered row disappears, unless a target is supplied', async () => {
  const table = (row: boolean, hidden = false, closing = false) => <>
    <Button>刷新记录</Button>
    <div role="region" className="data-table-shell" tabIndex={-1} hidden={hidden}>
      {row && <Button>查看详情</Button>}
    </div>
    {closing && <div className="ant-drawer"><Button>关闭详情</Button></div>}
  </>;
  const view = render(table(true));
  const region = screen.getByRole('region');
  const trigger = screen.getByRole('button', { name: '查看详情' });
  const refresh = screen.getByRole('button', { name: '刷新记录' });
  trigger.focus();
  const restore = captureOverlayOpener();
  const explicit = captureOverlayOpener(trigger, () => refresh);
  view.rerender(table(false, false, true));
  const close = screen.getByRole('button', { name: '关闭详情' });
  close.focus();
  restore?.();
  await Promise.resolve();
  expect(close).toHaveFocus();
  view.rerender(table(false));
  await waitFor(() => expect(region).toHaveFocus());
  region.blur();
  explicit?.();
  await waitFor(() => expect(refresh).toHaveFocus());
  refresh.blur();
  view.rerender(table(false, true));
  restore?.();
  await Promise.resolve();
  expect(region).not.toHaveFocus();
});

it('returns to the same record after table and card layouts replace a unique action', async () => {
  function table(mode: 'wide' | 'card' | 'duplicate' | 'disabled' | 'changed' | 'removed') {
    return <div role="region" className="data-table-shell" tabIndex={-1}>
      <table><tbody>
        <tr data-row-key="11"><td><button>详情</button></td></tr>
        {mode !== 'removed' && <tr data-row-key="12">
          <td key={mode}>
            <button disabled={mode === 'disabled'}>{mode === 'changed' ? '编辑' : '详情'}</button>
            {mode === 'duplicate' && <button>详情</button>}
          </td>
        </tr>}
      </tbody></table>
    </div>;
  }
  const view = render(table('wide'));
  const region = screen.getByRole('region');
  function capture() {
    const button = screen.getAllByRole('button', { name: '详情' })[1];
    button.focus();
    return captureOverlayOpener();
  }
  const restore = capture();
  view.rerender(table('card'));
  restore?.();
  await waitFor(() => expect(screen.getAllByRole('button')[1]).toHaveFocus());
  for (const mode of ['duplicate', 'disabled', 'changed', 'removed'] as const) {
    view.rerender(table('wide'));
    const restore = capture();
    view.rerender(table(mode));
    restore?.();
    await waitFor(() => expect(region).toHaveFocus());
  }
});

it('does not scroll back to the old row between a new pointer press and its click during confirmation exit', async () => {
  const view = setup();
  view.first.focus();
  view.open();
  const confirm = document.createElement('div');
  confirm.className = 'ant-popconfirm';
  const cancel = document.createElement('button');
  confirm.append(cancel);
  document.body.append(confirm);
  cancel.focus();
  view.close();
  await Promise.resolve();

  // Native blur precedes focus on the pressed button. Chrome can run a microtask in between.
  view.second.dispatchEvent(new Event('pointerdown', { bubbles: true }));
  cancel.blur();
  await Promise.resolve();
  confirm.remove();
  expect(view.first).not.toHaveFocus();
  view.second.focus();
  await Promise.resolve();
  expect(view.second).toHaveFocus();
});

it('reveals an already refocused opener after a reordered row moves it above the viewport', async () => {
  const { first, second } = setup();
  const scrollIntoView = vi.fn();
  first.scrollIntoView = scrollIntoView;
  vi.spyOn(first, 'getBoundingClientRect').mockReturnValue({ top: -644, bottom: -612, left: 60, right: 150 } as DOMRect);
  first.focus();
  const resume = captureOverlayOpener();
  // A portal can restore DOM focus with preventScroll before its afterClose callback.
  second.focus();
  first.focus({ preventScroll: true });
  resume?.();
  await Promise.resolve();
  expect(first).toHaveFocus();
  expect(scrollIntoView).toHaveBeenCalledWith({ block: 'center', inline: 'nearest' });
  scrollIntoView.mockClear();
  second.focus();
  resume?.();
  await Promise.resolve();
  expect(second).toHaveFocus();
  expect(scrollIntoView).not.toHaveBeenCalled();
});

it('shows the start of a tall results region when its last row action disappears', async () => {
  const table = (active: boolean) => (
    <div role="region" className="data-table-shell" tabIndex={-1}>
      {active && <button>查看版本</button>}
    </div>
  );
  const view = render(table(true));
  const results = screen.getByRole('region');
  results.scrollIntoView = vi.fn();
  vi.spyOn(results, 'getBoundingClientRect').mockReturnValue({
    top: -809, bottom: window.innerHeight, height: window.innerHeight + 809, left: 10, right: 600
  } as DOMRect);
  screen.getByRole('button').focus();
  const restore = captureOverlayOpener();
  view.rerender(table(false));
  restore?.();
  await Promise.resolve();
  expect(results).toHaveFocus();
  expect(results.scrollIntoView).toHaveBeenCalledWith({ block: 'start', inline: 'nearest' });
});

it('reveals an opener clipped by the drawer footer without moving a fully visible opener', async () => {
  render(<div className="ant-drawer-body"><button>编排</button></div>);
  const opener = screen.getByRole('button');
  const body = opener.parentElement!;
  vi.spyOn(body, 'getBoundingClientRect').mockReturnValue(new DOMRect(0, 60, 390, 540));
  const rect = vi.spyOn(opener, 'getBoundingClientRect').mockReturnValue(new DOMRect(20, 615, 120, 32));
  const scrollIntoView = vi.fn();
  opener.scrollIntoView = scrollIntoView;
  opener.focus();
  const resume = captureOverlayOpener();
  resume?.();
  await Promise.resolve();
  expect(scrollIntoView).toHaveBeenCalledWith({ block: 'center', inline: 'nearest' });
  rect.mockReturnValue(new DOMRect(20, 530, 120, 32));
  resume?.();
  await Promise.resolve();
  expect(scrollIntoView).toHaveBeenCalledTimes(1);
});
