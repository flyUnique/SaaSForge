import { act, renderHook } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import { usePaginationState } from './usePaginationState';

describe('usePaginationState', () => {
  it('uses the shared default page query', () => {
    const { result } = renderHook(() => usePaginationState());

    expect(result.current.pageQuery).toEqual({ pageNo: 1, pageSize: 20 });
  });

  it('tracks one-based pagination state and resets when page size changes', () => {
    const { result } = renderHook(() => usePaginationState({ pageNo: 2, pageSize: 50 }));

    expect(result.current.pageQuery).toEqual({ pageNo: 2, pageSize: 50 });

    act(() => result.current.setPage(3));
    expect(result.current.pageQuery).toEqual({ pageNo: 3, pageSize: 50 });

    act(() => result.current.setPageSize(20));
    expect(result.current.pageQuery).toEqual({ pageNo: 1, pageSize: 20 });
  });

  it('rejects page sizes above the backend maximum', () => {
    const { result } = renderHook(() => usePaginationState());

    expect(() => {
      act(() => result.current.setPageSize(101));
    }).toThrow('Invalid page query');
  });
});
