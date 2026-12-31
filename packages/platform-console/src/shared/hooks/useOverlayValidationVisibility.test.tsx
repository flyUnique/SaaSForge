import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { ConfirmationError } from '../design/useFeedback';
import { useOverlayValidationVisibility } from './useOverlayValidationVisibility';

function Editor() {
  useOverlayValidationVisibility();
  return <>
    <div className="ant-drawer-body">
      <input aria-invalid="true" aria-describedby="hint error" />
      <span id="error">检查字段</span>
    </div>
    <button>取消</button>
    <span id="hint">页面说明</span>
  </>;
}

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

it('keeps a failed save visible when rotating the drawer and stops following it once editing resumes', () => {
  function Drawer({ failed }: { failed: boolean }) {
    useOverlayValidationVisibility();
    return <div role="dialog">
      <div className="ant-drawer-body">
        <input />
        {failed && <ConfirmationError message="保存失败" />}
      </div>
      <div className="ant-drawer-footer"><button className="ant-btn-primary">保存</button></div>
    </div>;
  }
  const view = render(<Drawer failed={false} />);
  screen.getByRole('button').focus();
  view.rerender(<Drawer failed />);
  const alert = screen.getByRole('alert');
  expect(document.activeElement).toBe(alert);
  const body = alert.parentElement!;
  Object.defineProperty(body, 'offsetHeight', { value: 110 });
  vi.spyOn(body, 'getBoundingClientRect').mockReturnValue(new DOMRect(0, 50, 300, 110));
  vi.spyOn(alert, 'getBoundingClientRect').mockReturnValue(new DOMRect(0, 178, 280, 40));
  const frames = vi.spyOn(window, 'requestAnimationFrame').mockReturnValue(74);
  fireEvent.resize(window);
  frames.mock.calls[0][0](0);
  expect(body.scrollTop).toBeGreaterThanOrEqual(58);
  const input = screen.getByRole('textbox');
  input.focus();
  view.rerender(<Drawer failed={false} />);
  view.rerender(<Drawer failed />);
  expect(document.activeElement).toBe(input);
});

it('only takes focus from a portaled confirmation belonging to the same dialog', () => {
  function Dialogs({ result }: { result?: string }) {
    return <>
      <div role="dialog">
        <button aria-describedby="hint pop:1">激活</button>
        {result === 'activation' && <ConfirmationError message="激活失败" />}
      </div>
      <div role="dialog">{result === 'other' && <ConfirmationError message="保存失败" />}</div>
      <div className="ant-popconfirm">
        <div id="pop:1" role="tooltip"><button>确认</button></div>
      </div>
    </>;
  }
  const view = render(<Dialogs />);
  const confirm = screen.getByRole('button', { name: '确认' });
  confirm.focus();
  view.rerender(<Dialogs result="other" />);
  expect(document.activeElement).toBe(confirm);
  view.rerender(<Dialogs result="activation" />);
  expect(document.activeElement).toBe(screen.getByRole('alert'));
});

it('leaves an inline confirmation in charge of returning focus to its footer button', () => {
  function Mapping({ failed }: { failed?: boolean }) {
    return <div role="dialog">
      {failed && <ConfirmationError message="映射已被引用" />}
      <button aria-describedby="remove-mapping">删除映射</button>
      <div className="ant-popconfirm">
        <div id="remove-mapping" role="tooltip"><button className="ant-btn-primary">确定</button></div>
      </div>
    </div>;
  }
  const view = render(<Mapping />);
  const confirm = screen.getByRole('button', { name: '确定' });
  confirm.focus();
  view.rerender(<Mapping failed />);
  expect(document.activeElement).toBe(confirm);
});

function openEditor(trigger: 'resize' | 'focus' = 'resize') {
  const { unmount } = render(<Editor />);
  const field = screen.getByRole('textbox');
  const body = field.parentElement!;
  Object.defineProperty(body, 'offsetHeight', { value: 120 });
  vi.spyOn(body, 'getBoundingClientRect').mockReturnValue(new DOMRect(0, 60, 300, 120));
  vi.spyOn(field, 'getBoundingClientRect').mockReturnValue(new DOMRect(0, 148, 200, 32));
  vi.spyOn(screen.getByText('检查字段'), 'getBoundingClientRect').mockReturnValue(new DOMRect(0, 180, 200, 22));
  vi.spyOn(screen.getByText('页面说明'), 'getBoundingClientRect').mockReturnValue(new DOMRect(0, 800, 200, 30));
  const frames = vi.spyOn(window, 'requestAnimationFrame').mockReturnValue(73);
  const cancel = vi.spyOn(window, 'cancelAnimationFrame');
  if (trigger === 'resize') field.removeAttribute('aria-invalid');
  field.focus();
  if (trigger === 'resize') {
    field.setAttribute('aria-invalid', 'true');
    fireEvent.resize(window);
  }
  return { field, body, unmount, frames, cancel, flush: () => frames.mock.calls[0][0](0) };
}

it.each(['resize', 'focus'] as const)('keeps a clipped error visible on %s without following external hints', trigger => {
  const { field, body, flush } = openEditor(trigger);
  flush();
  expect(body.scrollTop).toBeGreaterThanOrEqual(22);
  expect(body.scrollTop).toBeLessThanOrEqual(88);
  expect(document.activeElement).toBe(field);
});

it('rechecks a message that grows after Tab, and stops observing when focus leaves it', () => {
  const observed = new Set<Element>();
  let resized: (() => void) | undefined;
  vi.stubGlobal('ResizeObserver', class {
    constructor(callback: () => void) { resized = callback; }
    observe(node: Element) { observed.add(node); }
    disconnect() { observed.clear(); }
  });
  try {
    const { field, body, flush } = openEditor('focus');
    const message = screen.getByText('检查字段');
    vi.mocked(message.getBoundingClientRect).mockReturnValueOnce(new DOMRect(0, 180, 200, 0));
    flush();
    expect(body.scrollTop).toBe(0);
    expect(observed.has(message)).toBe(true);
    expect(observed.has(screen.getByText('页面说明'))).toBe(false);
    resized?.();
    expect(body.scrollTop).toBeGreaterThanOrEqual(22);
    expect(document.activeElement).toBe(field);
    screen.getByRole('button').focus();
    expect(observed.size).toBe(0);
    body.scrollTop = 0;
    resized?.();
    expect(body.scrollTop).toBe(0);
  } finally {
    vi.unstubAllGlobals();
  }
});

it('uses scroll coordinates even while the dialog is scaling into view', () => {
  const { body, field, flush } = openEditor();
  body.scrollTop = 200;
  // The opening animation is at half size. The input is 80 layout pixels above the body.
  vi.mocked(body.getBoundingClientRect).mockReturnValue(new DOMRect(0, 100, 150, 60));
  vi.mocked(field.getBoundingClientRect).mockReturnValue(new DOMRect(0, 60, 100, 16));
  vi.mocked(screen.getByText('检查字段').getBoundingClientRect).mockReturnValue(new DOMRect(0, 76, 100, 11));
  flush();
  expect(body.scrollTop).toBeLessThanOrEqual(120);
  expect(body.scrollTop).toBeGreaterThanOrEqual(54);
});

it.each(['move', 'resolve', 'hide'])('leaves a stale validation target alone after %s', change => {
  const { body, field, flush } = openEditor();
  if (change === 'move') screen.getByRole('button').focus();
  if (change === 'resolve') field.removeAttribute('aria-invalid');
  if (change === 'hide') body.setAttribute('inert', '');
  flush();
  expect(body.scrollTop).toBe(0);
});

it('cancels pending checks on unmount and stops listening to resize', () => {
  const { frames, cancel, unmount } = openEditor();
  unmount();
  expect(cancel).toHaveBeenCalledWith(73);
  fireEvent.resize(window);
  expect(frames).toHaveBeenCalledTimes(1);
});
