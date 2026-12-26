import { act, renderHook, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { fixtures } from '../../entities/im/fixtures.test-support';
import { imApi } from '../../shared/api/im/imApi';
import { useImManagementList } from './useImManagementList';

afterEach(() => { vi.restoreAllMocks(); });

it('keeps the server cursor separate from newly prepended records and overlapping pages', async () => {
  vi.spyOn(imApi, 'availability').mockResolvedValue({ ...fixtures.availability, enabled: true, canManageBindings: true });
  const first = { id: '9007199254740993' };
  const second = { id: '9007199254740994' };
  const inserted = { id: '9007199254740995' };
  const request = vi.fn()
    .mockResolvedValueOnce([first])
    .mockResolvedValueOnce([second, inserted])
    .mockResolvedValueOnce([])
    .mockResolvedValueOnce([first]);
  const { result } = renderHook(() => useImManagementList('canManageBindings', request));
  await waitFor(() => expect(result.current.rows).toEqual([first]));
  act(() => result.current.setRows([inserted, first]));
  await act(async () => { await result.current.load(); });
  expect(request).toHaveBeenNthCalledWith(2, { after: first.id, limit: 20 }, expect.any(AbortSignal));
  expect(result.current.rows).toEqual([inserted, first, second]);
  await act(async () => { await result.current.load(); });
  expect(request).toHaveBeenNthCalledWith(3, { after: inserted.id, limit: 20 }, expect.any(AbortSignal));
  expect(result.current.more).toBe(false);
  await act(async () => { await result.current.load(true); });
  expect(result.current.rows).toEqual([first]);
  expect(result.current.more).toBe(true);
});
