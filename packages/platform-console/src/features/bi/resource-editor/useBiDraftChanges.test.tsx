import { act, renderHook } from '@testing-library/react';
import { expect, it } from 'vitest';
import { useBiDraftChanges } from './useBiDraftChanges';

it('marks user changes and clears only the exact revision that was saved', () => {
  const { result } = renderHook(() => useBiDraftChanges());
  expect(result.current.dirty).toBe(false);
  act(() => result.current.markDirty());
  const saving = result.current.revision();
  act(() => result.current.markDirty());
  act(() => result.current.markSaved(saving));
  expect(result.current.dirty).toBe(true);
  act(() => result.current.markSaved(result.current.revision()));
  expect(result.current.dirty).toBe(false);
});
