import { act, cleanup, renderHook, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { useSandboxAction } from './useSandboxAction';

const api = vi.hoisted(() => ({ getSandboxOperationResult: vi.fn() }));
vi.mock('../../shared/api/sandboxApi', () => api);
describe('interactive operation lifecycle', () => {
  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });
  it('returns the confirmed result and never replays an unknown side effect', async () => {
    api.getSandboxOperationResult.mockResolvedValue({
      operation: { operationId: 'op1', status: 'UNKNOWN' },
      result: null
    });
    const submit = vi.fn().mockResolvedValue({ operationId: 'op1' });
    const { result } = renderHook(() => useSandboxAction('7001', true));
    await act(async () => {
      await result.current.run(submit);
    });
    await waitFor(() =>
      expect(result.current.result?.operation.status).toBe('UNKNOWN')
    );
    expect(result.current.busy).toBe(false);
    expect(submit).toHaveBeenCalledTimes(1);
    expect(result.current.notice).toContain('对账');
  });
});
