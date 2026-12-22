import { StrictMode, useEffect } from 'react';
import { act, renderHook, waitFor } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import { useImControlScope } from './useImControlScope';

it('releases the current session while an aborted StrictMode request is still settling', async () => {
  const accept = vi.fn();
  let finishAborted!: (value: string) => void;
  const read = vi.fn()
    .mockImplementationOnce(() => new Promise<string>(resolve => { finishAborted = resolve; }))
    .mockResolvedValue('current');

  const { result } = renderHook(() => {
    const scope = useImControlScope();
    useEffect(() => {
      void scope.run(read, accept);
      // Repeat the mount-time check used by the IM workbench.
      // eslint-disable-next-line react-hooks/exhaustive-deps
    }, []);
    return scope;
  }, { wrapper: StrictMode });

  await waitFor(() => expect(accept).toHaveBeenCalledWith('current'));
  expect(result.current.busy).toBe(false);
  await act(async () => finishAborted('old'));
  expect(accept).toHaveBeenCalledTimes(1);
  expect(result.current.busy).toBe(false);
});
