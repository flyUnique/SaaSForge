import type { FormInstance } from 'antd';
import { act, cleanup, render, renderHook, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { DesignProvider } from '../design/DesignProvider';
import { useEditorInteraction } from './useEditorInteraction';

afterEach(cleanup);

it('reports dirty state for route owners and clears it only on explicit clean or owner change', () => {
  const { result, rerender } = renderHook(({ identity }) => useEditorInteraction({
    open: true, identity, onClose: vi.fn()
  }), { initialProps: { identity: 'resource-a' }, wrapper: DesignProvider });
  expect(result.current.dirty).toBe(false);
  act(() => result.current.markDirty());
  expect(result.current.dirty).toBe(true);
  act(() => result.current.markClean());
  expect(result.current.dirty).toBe(false);
  act(() => result.current.markDirty());
  rerender({ identity: 'resource-b' });
  expect(result.current.dirty).toBe(false);
});

it('does not inspect a lazily mounted form while the editor is closed', () => {
  const isDirty = vi.fn(() => true);
  const { result, rerender } = renderHook(({ open }) => useEditorInteraction({
    open, isDirty, onClose: vi.fn()
  }), { initialProps: { open: false }, wrapper: DesignProvider });
  expect(isDirty).not.toHaveBeenCalled();
  expect(result.current.dirty).toBe(false);
  rerender({ open: true });
  expect(result.current.dirty).toBe(true);
  isDirty.mockClear();
  rerender({ open: false });
  expect(isDirty).not.toHaveBeenCalled();
  expect(result.current.dirty).toBe(false);
});

it('focuses only the first invalid field once the submitting form is enabled again', async () => {
  let submit!: ReturnType<typeof useEditorInteraction>['submit'];
  function Example() {
    const interaction = useEditorInteraction({ open: true, identity: 'editor', onClose: vi.fn() });
    submit = interaction.submit;
    return <input aria-label="名称" disabled={interaction.pending} />;
  }
  render(<DesignProvider><Example /></DesignProvider>);
  const input = screen.getByRole('textbox');
  const scrollToField = vi.fn(() => input.focus());
  const form = { scrollToField, getFieldInstance: () => input } as unknown as FormInstance;
  let reject!: (reason: unknown) => void;
  const request = new Promise<void>((_, rejectRequest) => { reject = rejectRequest; });
  let done!: Promise<void>;
  act(() => { done = submit(() => request, form); });
  expect(input).toBeDisabled();
  await act(async () => {
    reject({ errorFields: [{ name: ['items', 0, 'label'] }, { name: ['title'] }] });
    await done;
  });
  expect(input).toBeEnabled();
  expect(scrollToField).toHaveBeenCalledTimes(1);
  expect(scrollToField).toHaveBeenCalledWith(['items', 0, 'label'], expect.objectContaining({ focus: true }));
  expect(input).toHaveFocus();
});

it('centers an invalid group and focuses its first editable control only after submission', () => {
  render(<div data-testid="scope"><input type="checkbox" disabled /><input type="checkbox" aria-label="ALL" /></div>);
  const form = {
    setFields: vi.fn(), scrollToField: vi.fn(), getFieldInstance: () => screen.getByTestId('scope')
  } as unknown as FormInstance;
  const { result, rerender } = renderHook(({ busy }) => useEditorInteraction({
    open: true, busy, onClose: vi.fn()
  }), { initialProps: { busy: true }, wrapper: DesignProvider });
  act(() => result.current.reportFieldError(form, 'scope', '请选择范围'));
  expect(form.scrollToField).not.toHaveBeenCalled();
  rerender({ busy: false });
  expect(form.scrollToField).toHaveBeenCalledWith('scope', {
    block: 'center', focus: true, scrollMode: 'always', boundary: expect.any(Function)
  });
  expect(screen.getByRole('checkbox', { name: 'ALL' })).toHaveFocus();
});

it('ignores outdated validation and never focuses fields from a replaced editor', async () => {
  const { result, rerender } = renderHook(({ identity }) => useEditorInteraction({
    open: true, identity, onClose: vi.fn()
  }), { initialProps: { identity: 'first' }, wrapper: DesignProvider });
  const scrollToField = vi.fn();
  const form = { scrollToField } as unknown as FormInstance;
  await act(async () => {
    await result.current.submit(async () => {
      throw { errorFields: [{ name: ['title'] }], outOfDate: true };
    }, form);
  });
  expect(scrollToField).not.toHaveBeenCalled();
  let reject!: (reason: unknown) => void;
  const request = new Promise<void>((_, rejectRequest) => { reject = rejectRequest; });
  let done!: Promise<void>;
  act(() => { done = result.current.submit(() => request, form); });
  rerender({ identity: 'second' });
  await act(async () => {
    reject({ errorFields: [{ name: ['items', 0, 'label'] }] });
    await done;
  });
  expect(scrollToField).not.toHaveBeenCalled();
});
