import { keepRequiredOnCombobox } from './keepRequiredOnCombobox';
import { useConfirmAction, useFeedback } from './useFeedback';
import { useSubmissionLock } from '../hooks/useSubmissionLock';
import { App, Button, ConfigProvider, DatePicker, Form, Input, Modal, Select, theme } from 'antd';
import { act, fireEvent, render, renderHook, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter, Link, RouterProvider } from 'react-router-dom';
import { describe, expect, it, vi } from 'vitest';
import { platformTheme as adminTheme } from './theme';
import { DraftRouteGuard } from '../hooks/useDraftNavigationGuard';
import { DataTableShell } from '../ui/DataTableShell/DataTableShell';

function luminance(hex: string) {
  const channels = hex.replace('#', '').match(/../g)!.map(part => parseInt(part, 16) / 255)
    .map(value => value <= 0.04045 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4);
  return channels[0] * 0.2126 + channels[1] * 0.7152 + channels[2] * 0.0722;
}

describe('shared design foundation', () => {
  it('keeps the action name while a modal submits and moves to receipt recovery', async () => {
    const dialog = (pending: boolean) => (
      <Modal open confirmLoading={pending} okText={pending ? '创建分叉 Run' : '核对分叉结果'} />
    );
    const { rerender } = render(dialog(true));
    const submit = screen.getByRole('button', { name: '创建分叉 Run' });
    expect(submit).toHaveAttribute('aria-busy', 'true');
    expect(within(submit).queryByRole('img', { name: 'loading' })).toBeNull();
    rerender(dialog(false));
    expect(await screen.findByRole('button', { name: '核对分叉结果' })).toBe(submit);
    expect(submit).not.toHaveAttribute('aria-busy', 'true');
  });

  it('reports pending link actions without overriding an explicit busy state', () => {
    render(<>
      <Button href="#preview" loading>打开预览</Button>
      <Button loading aria-busy={false}>刷新列表</Button>
    </>);
    expect(screen.getByRole('link', { name: '打开预览' })).toHaveAttribute('aria-busy', 'true');
    expect(screen.getByRole('button', { name: '刷新列表' })).toHaveAttribute('aria-busy', 'false');
  });

  it('keeps primary buttons and compact installation step labels readable against white', () => {
    expect(1.05 / (luminance(adminTheme.token!.colorPrimary!) + 0.05)).toBeGreaterThanOrEqual(4.5);
    expect(1.05 / (luminance(adminTheme.components!.Steps!.colorTextQuaternary!) + 0.05)).toBeGreaterThanOrEqual(4.5);
  });

  it('keeps switch captions readable in both off states, including hover', () => {
    const off = adminTheme.components!.Switch!;
    for (const color of [off.colorTextQuaternary, off.colorTextTertiary]) {
      expect(1.05 / (luminance(color!) + 0.05)).toBeGreaterThanOrEqual(4.5);
    }
  });

  it('shows an actionable persistent error instead of an empty table', async () => {
    const retry = vi.fn();
    render(<ConfigProvider><App><DataTableShell title="资源" columns={[]} dataSource={[]}
      {...{ error: '加载失败，请重试', onRetry: retry }} /></App></ConfigProvider>);
    expect(screen.getByRole('alert')).toHaveTextContent('加载失败，请重试');
    expect(screen.queryByText('No data')).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: /重\s*试/ }));
    expect(retry).toHaveBeenCalledOnce();
  });

  it('confirms dirty navigation in the app and supports cancel then continue', async () => {
    const NativeRequest = Request;
    vi.stubGlobal('Request', class extends NativeRequest {
      constructor(input: RequestInfo | URL, init?: RequestInit) { super(input, { ...init, signal: undefined }); }
    });
    const nativeConfirm = vi.spyOn(window, 'confirm').mockReturnValue(false);
    const router = createMemoryRouter([
      { path: '/', element: <><DraftRouteGuard blocked /><Link to="/next">离开编辑</Link></> },
      { path: '/next', element: <div>目标页面</div> }
    ]);
    render(<ConfigProvider><App><RouterProvider router={router} /></App></ConfigProvider>);
    fireEvent.click(screen.getByRole('link', { name: '离开编辑' }));
    const cancel = await screen.findByRole('button', { name: '继续编辑' });
    await userEvent.click(cancel);
    expect(screen.queryByText('目标页面')).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('link', { name: '离开编辑' }));
    await userEvent.click(await screen.findByRole('button', { name: /离\s*开$/ }));
    await waitFor(() => expect(screen.getByText('目标页面')).toBeInTheDocument());
    expect(nativeConfirm).not.toHaveBeenCalled();
    nativeConfirm.mockRestore();
    vi.unstubAllGlobals();
  });
});

it('keeps async confirmation open with an error after failure and locks cancellation while pending', async () => {
  let rejectAction!: (error: Error) => void;
  const action = vi.fn(() => new Promise<void>((_, reject) => { rejectAction = reject; }));
  function Subject() {
    const confirm = useConfirmAction();
    return <button onClick={() => { void confirm({ title: '删除配置', okText: '执行', cancelText: '取消操作', onConfirm: action }); }}>打开确认</button>;
  }
  render(<ConfigProvider><App><Subject /></App></ConfigProvider>);
  await userEvent.click(screen.getByRole('button', { name: '打开确认' }));
  const dialog = await screen.findByRole('dialog');
  await userEvent.click(within(dialog).getByRole('button', { name: /执\s*行/ }));
  await waitFor(() => expect(action).toHaveBeenCalledOnce());
  expect(within(dialog).getByRole('button', { name: '取消操作' })).toBeDisabled();
  await act(async () => rejectAction(new Error('private internal message')));
  expect(await within(dialog).findByRole('alert')).toHaveTextContent('操作失败，请重试');
  expect(screen.queryByText('private internal message')).not.toBeInTheDocument();
  expect(dialog).toBeInTheDocument();
});

it('shares duplicate submission promises and permits a fresh action after failure', async () => {
  let rejectAction!: (error: Error) => void;
  const action = vi.fn(() => new Promise<void>((_, reject) => { rejectAction = reject; }));
  const { result } = renderHook(useSubmissionLock);
  let first!: Promise<void>;
  let duplicate!: Promise<void>;
  act(() => { first = result.current.run(action); duplicate = result.current.run(action); });
  expect(first).toBe(duplicate);
  expect(result.current.isLocked()).toBe(true);
  await act(async () => {
    await Promise.resolve();
    rejectAction(new Error('failed'));
    await first.catch(() => {});
  });
  expect(action).toHaveBeenCalledOnce();
  expect(result.current.pending).toBe(false);
  const next = vi.fn(async () => {});
  await act(async () => { await result.current.run(next); });
  expect(next).toHaveBeenCalledOnce();
});

it('rejects feedback use outside a real App provider', () => {
  const silence = vi.spyOn(console, 'error').mockImplementation(() => {});
  expect(() => renderHook(useFeedback)).toThrow('useFeedback requires');
  silence.mockRestore();
});

it('accepts Escape as soon as the confirmation appears, before animation timers run', async () => {
  const settled = vi.fn();
  const commit = vi.fn();
  function Subject() {
    const confirm = useConfirmAction();
    return <button onClick={() => {
      void confirm({ title: '停用资源？', cancelText: '暂不操作', onConfirm: commit }).then(settled);
    }}>停用入口</button>;
  }
  vi.useFakeTimers();
  try {
    render(<ConfigProvider><App><Subject /></App></ConfigProvider>);
    const trigger = screen.getByRole('button', { name: '停用入口' });
    trigger.focus();
    await act(async () => { fireEvent.click(trigger); });
    expect(screen.getByRole('button', { name: '暂不操作' })).toHaveFocus();
    fireEvent.keyDown(document.activeElement!, { key: 'Escape', code: 'Escape', keyCode: 27 });
    await act(async () => { await vi.runOnlyPendingTimersAsync(); });
    expect(settled).toHaveBeenCalledWith(false);
    expect(commit).not.toHaveBeenCalled();
  } finally {
    vi.useRealTimers();
  }
});

it('closes an unanswered confirmation when the selection changes without submitting it', async () => {
  const owner = new AbortController();
  const submit = vi.fn();
  const settled = vi.fn();
  function Subject() {
    const confirm = useConfirmAction();
    return <button onClick={() => {
      void confirm({ title: '确认重发？', signal: owner.signal, onConfirm: submit }).then(settled);
    }}>打开重发确认</button>;
  }
  render(<ConfigProvider><App><Subject /></App></ConfigProvider>);
  await userEvent.click(screen.getByRole('button', { name: '打开重发确认' }));
  const dialog = await screen.findByRole('dialog', { name: '确认重发？' });
  act(() => owner.abort());
  await waitFor(() => expect(dialog).not.toBeInTheDocument());
  expect(submit).not.toHaveBeenCalled();
  expect(settled).toHaveBeenCalledWith(false);
});

it('restores focus to the result even if refreshing the selection aborts the completed confirmation', async () => {
  const owner = new AbortController();
  function Subject() {
    const confirm = useConfirmAction();
    return <>
      <button onClick={event => {
        const trigger = event.currentTarget;
        void confirm({
          title: '重发本页？', okText: '确认重发', signal: owner.signal,
          returnFocusTo: () => document.getElementById('retry-result')
        }).then(accepted => {
          if (accepted) {
            trigger.disabled = true;
            owner.abort();
          }
        });
      }}>重发入口</button>
      <div id="retry-result" tabIndex={-1}>重发结果</div>
    </>;
  }
  render(<ConfigProvider><App><Subject /></App></ConfigProvider>);
  await userEvent.click(screen.getByRole('button', { name: '重发入口' }));
  await userEvent.click(await screen.findByRole('button', { name: '确认重发' }));
  expect(owner.signal.aborted).toBe(true);
  await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  await waitFor(() => expect(screen.getByText('重发结果')).toHaveFocus());
});

it('opens only one confirmation when the same action is triggered twice', async () => {
  function Subject() {
    const confirm = useConfirmAction();
    return <button onClick={() => { void confirm({ title: '继续操作？' }); }}>操作入口</button>;
  }
  render(<ConfigProvider><App><Subject /></App></ConfigProvider>);
  const trigger = screen.getByRole('button', { name: '操作入口' });
  fireEvent.click(trigger);
  fireEvent.click(trigger);
  expect(await screen.findAllByRole('dialog')).toHaveLength(1);
});

it.each([
  ['owner', 'idle'], ['provider', 'idle'],
  ['owner', 'success'], ['provider', 'success'],
  ['owner', 'failure'], ['provider', 'failure']
] as const)('settles confirmation false on %s unmount and ignores late %s', async (unmountScope, actionResult) => {
  let resolveAction!: () => void;
  let rejectAction!: (error: Error) => void;
  const action = vi.fn(() => new Promise<void>((resolve, reject) => {
    resolveAction = resolve;
    rejectAction = reject;
  }));
  let result: boolean | undefined;
  const finallyCompleted = vi.fn();
  function Subject() {
    const confirm = useConfirmAction();
    return <button onClick={() => {
      void confirm({ title: '确认卸载生命周期', okText: '执行操作', onConfirm: action })
        .then(value => { result = value; })
        .finally(finallyCompleted);
    }}>生命周期入口</button>;
  }
  const view = render(<ConfigProvider><App><Subject /></App></ConfigProvider>);
  await userEvent.click(screen.getByRole('button', { name: '生命周期入口' }));
  if (actionResult !== 'idle') {
    await userEvent.click(await screen.findByRole('button', { name: '执行操作' }));
    expect(action).toHaveBeenCalledOnce();
  }
  await act(async () => {
    if (unmountScope === 'owner') view.rerender(<ConfigProvider><App><div>保留宿主</div></App></ConfigProvider>);
    else view.unmount();
  });
  expect(result).toBe(false);
  expect(finallyCompleted).toHaveBeenCalledOnce();
  if (actionResult !== 'idle') {
    await act(async () => {
      if (actionResult === 'success') resolveAction();
      else rejectAction(new Error('late private error'));
    });
    expect(result).toBe(false);
    expect(finallyCompleted).toHaveBeenCalledOnce();
  }
  await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  expect(screen.queryByRole('alert')).not.toBeInTheDocument();
});

it('inherits a readable placeholder token for Input, Select and Picker', () => {
  function Tokens() {
    const { token } = theme.useToken();
    return <><output aria-label="placeholder token">{token.colorTextPlaceholder}</output><Input placeholder="输入编码" /><Select placeholder="选择类型" /><DatePicker placeholder="选择日期" /></>;
  }
  render(<ConfigProvider theme={adminTheme}><Tokens /></ConfigProvider>);
  const placeholder = screen.getByLabelText('placeholder token').textContent!;
  expect(placeholder).toBe('#6b6b6b');
  expect(1.05 / (luminance(placeholder) + 0.05)).toBeGreaterThanOrEqual(4.5);
  expect(screen.getByPlaceholderText('输入编码')).toBeEnabled();
  expect(screen.getByPlaceholderText('选择日期')).toBeEnabled();
  expect(screen.getByText('选择类型')).toBeInTheDocument();
});

it('keeps primary actions readable at rest, hover and press on light surfaces', () => {
  const tokens = theme.getDesignToken(adminTheme);
  for (const color of [tokens.colorPrimary, tokens.colorPrimaryHover, tokens.colorPrimaryActive]) {
    for (const surface of [tokens.colorBgContainer, tokens.colorBgLayout]) {
      expect((luminance(surface) + 0.05) / (luminance(color) + 0.05)).toBeGreaterThanOrEqual(4.5);
    }
  }
});

it('keeps danger actions readable at rest, hover and press on light surfaces', () => {
  const tokens = theme.getDesignToken(adminTheme);
  for (const color of [tokens.colorError, tokens.colorErrorHover, tokens.colorErrorActive]) {
    for (const surface of [tokens.colorBgContainer, tokens.colorBgLayout]) {
      expect((luminance(surface) + 0.05) / (luminance(color) + 0.05)).toBeGreaterThanOrEqual(4.5);
    }
  }
});

it('keeps normal links readable on both page and card surfaces', () => {
  const tokens = theme.getDesignToken(adminTheme);
  for (const surface of [tokens.colorBgLayout, tokens.colorBgContainer]) {
    for (const link of [tokens.colorLink, tokens.colorLinkHover, tokens.colorLinkActive]) {
      expect((luminance(surface) + 0.05) / (luminance(link) + 0.05)).toBeGreaterThanOrEqual(4.5);
    }
  }
});

it('keeps the required state exclusively on the usable combobox in single and multiple Select', () => {
  render(<Form>
    <Form.Item label="范围" name="scope" rules={[{ required: true }]}><Select ref={keepRequiredOnCombobox} /></Form.Item>
    <Form.Item label="文件类型" name="formats" rules={[{ required: true }]}><Select ref={keepRequiredOnCombobox} mode="multiple" /></Form.Item>
  </Form>);
  for (const name of ['范围', '文件类型']) {
    const input = screen.getByRole('combobox', { name });
    expect(input).toHaveAttribute('aria-required', 'true');
    expect(input.closest('.ant-select')).not.toHaveAttribute('aria-required');
  }
});

it('keeps small expired status tags legible on their pale orange background', () => {
  const foreground = adminTheme.components!.Tag!.volcano7 ?? theme.getDesignToken(adminTheme).volcano7;
  expect((luminance('#fff2e8') + 0.05) / (luminance(foreground) + 0.05)).toBeGreaterThanOrEqual(4.5);
});
