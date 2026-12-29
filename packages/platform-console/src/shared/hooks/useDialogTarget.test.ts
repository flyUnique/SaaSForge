import { act, renderHook } from '@testing-library/react';
import { expect, it } from 'vitest';
import { useDialogTarget } from './useDialogTarget';

it('retains the outgoing target and the focus handoff until the modal has left', () => {
  const { result } = renderHook(() => useDialogTarget<string>());
  act(() => result.current.show('first'));
  act(() => result.current.handoff());
  act(() => result.current.close());
  expect(result.current).toMatchObject({ open: false, value: 'first', focusTriggerAfterClose: false });
  act(() => result.current.afterClose());
  expect(result.current.value).toBeUndefined();
  act(() => result.current.show('second'));
  act(() => result.current.close());
  expect(result.current).toMatchObject({ open: false, value: 'second', focusTriggerAfterClose: true });
});

it('ignores a delayed afterClose when a new dialog has already opened', () => {
  const { result } = renderHook(() => useDialogTarget<string>());
  act(() => result.current.show('first'));
  act(() => result.current.handoff());
  const finishPrevious = result.current.afterClose;
  act(() => result.current.show('next'));
  act(() => finishPrevious());
  expect(result.current).toMatchObject({ open: true, value: 'next', focusTriggerAfterClose: true });
});
