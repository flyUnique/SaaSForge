import { act, renderHook, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';

import { useAgentAutosave } from './useAgentAutosave';
import { ApiError } from '../../shared/api/httpClient';

const equalText = (left: string, right: string) => left === right;

describe('useAgentAutosave', () => {
  it('replaces a rejected payload but reconciles a timed-out write before the latest edit', async () => {
    const save = vi.fn().mockRejectedValueOnce(new ApiError('validation', 'rejected', 400))
      .mockRejectedValueOnce(new ApiError('network', 'timeout')).mockResolvedValue(undefined);
    const view = renderHook(({ value }) => useAgentAutosave({ value, enabled: true, delay: 60000, equals: equalText, save }),
      { initialProps: { value: 'initial' } });
    for (const value of ['bad', 'corrected', 'latest']) {
      act(() => view.rerender({ value }));
      await act(async () => { await view.result.current.retry(); });
    }
    expect(save.mock.calls.map(call => call[0])).toEqual(['bad', 'corrected', 'corrected', 'latest']);
    expect(save.mock.calls[0][1]).not.toBe(save.mock.calls[1][1]);
    expect(save.mock.calls[1][1]).toBe(save.mock.calls[2][1]);
    expect(view.result.current.state).toBe('saved');
  });
  it.each([
    new Error('network failure'),
    new ApiError('validation', 'version changed', 409, 'AGENT_DRAFT_VERSION_CONFLICT')
  ])('rejects an explicit save boundary when persistence fails: %s', async (failure) => {
    const save = vi.fn().mockRejectedValue(failure);
    const view = renderHook(({ value }) => useAgentAutosave({
      value, enabled: true, delay: 60000, equals: equalText, save
    }), { initialProps: { value: 'persisted' } });
    act(() => view.rerender({ value: 'edited' }));
    await act(async () => { await expect(view.result.current.saveNow()).rejects.toBe(failure); });
    expect(view.result.current.state).toBe(failure instanceof ApiError ? 'conflict' : 'failed');
    if (failure instanceof ApiError) {
      await act(async () => { await expect(view.result.current.saveNow()).rejects.toBe(failure); });
      expect(save).toHaveBeenCalledTimes(1);
    }
  });

  it('does not claim an invalid draft was explicitly saved', async () => {
    const save = vi.fn();
    const view = renderHook(({ value }) => useAgentAutosave({
      value, enabled: true, delay: 60000, equals: equalText,
      canSave: candidate => candidate !== 'invalid', save
    }), { initialProps: { value: 'persisted' } });
    act(() => view.rerender({ value: 'invalid' }));
    await act(async () => { await expect(view.result.current.saveNow()).rejects.toThrow(); });
    expect(save).not.toHaveBeenCalled();
  });

  it('debounces changes and reuses the mutation id after an unknown result', async () => {
    const save = vi.fn()
      .mockRejectedValueOnce(new Error('network'))
      .mockResolvedValueOnce(undefined);
    const equals = (left: string, right: string) => left === right;
    const view = renderHook(({ value }) => useAgentAutosave({
      value,
      enabled: true,
      delay: 1,
      equals,
      save
    }), { initialProps: { value: 'old' } });

    act(() => view.rerender({ value: 'new' }));
    await waitFor(() => expect(view.result.current.state).toBe('failed'));
    const mutationId = save.mock.calls[0][1];

    await act(async () => view.result.current.retry());

    expect(save).toHaveBeenLastCalledWith('new', mutationId);
    expect(view.result.current.state).toBe('saved');
  });

  it('serializes overlapping saves and persists the newest local value last', async () => {
    let finishFirst: (() => void) | undefined;
    const first = new Promise<void>((resolve) => { finishFirst = resolve; });
    const save = vi.fn()
      .mockImplementationOnce(() => first)
      .mockResolvedValueOnce(undefined);
    const view = renderHook(({ value }) => useAgentAutosave({
      value,
      enabled: true,
      delay: 1,
      equals: (left, right) => left === right,
      save
    }), { initialProps: { value: 'old' } });

    act(() => view.rerender({ value: 'first' }));
    await waitFor(() => expect(save).toHaveBeenCalledTimes(1));
    act(() => view.rerender({ value: 'newest' }));
    expect(view.result.current.state).toBe('saving');
    await new Promise((resolve) => window.setTimeout(resolve, 5));
    expect(save).toHaveBeenCalledTimes(1);

    await act(async () => finishFirst?.());
    await waitFor(() => expect(save).toHaveBeenCalledTimes(2));
    expect(save.mock.calls[1][0]).toBe('newest');
    await waitFor(() => expect(view.result.current.state).toBe('saved'));
  });

  it('stops all later saves after a version conflict until the draft is reset', async () => {
    const save = vi.fn().mockRejectedValue(
      new ApiError('validation', 'conflict', 409, 'AGENT_DRAFT_VERSION_CONFLICT')
    );
    const view = renderHook(({ value }) => useAgentAutosave({
      value,
      enabled: true,
      delay: 1,
      equals: (left, right) => left === right,
      save
    }), { initialProps: { value: 'old' } });

    act(() => view.rerender({ value: 'first' }));
    await waitFor(() => expect(view.result.current.state).toBe('conflict'));
    act(() => view.rerender({ value: 'newer' }));
    await new Promise((resolve) => window.setTimeout(resolve, 5));
    await act(async () => view.result.current.retry());

    expect(save).toHaveBeenCalledTimes(1);
    expect(view.result.current.state).toBe('conflict');
  });

  it('does not persist an invalid latest value after an in-flight save and resumes when corrected', async () => {
    let finishFirst: (() => void) | undefined;
    const save = vi.fn().mockImplementationOnce(() => new Promise<void>((resolve) => { finishFirst = resolve; }))
      .mockResolvedValue(undefined);
    const view = renderHook(({ value }) => useAgentAutosave({
      value, enabled: true, delay: 1, equals: (left, right) => left === right,
      canSave: (candidate: string) => candidate !== 'invalid', save
    }), { initialProps: { value: 'old' } });
    act(() => view.rerender({ value: 'first' }));
    await waitFor(() => expect(save).toHaveBeenCalledTimes(1));
    act(() => view.rerender({ value: 'invalid' }));
    await act(async () => finishFirst?.());
    expect(save).toHaveBeenCalledTimes(1);
    expect(view.result.current.state).toBe('dirty');
    act(() => view.rerender({ value: 'corrected' }));
    await waitFor(() => expect(save).toHaveBeenCalledTimes(2));
    expect(save.mock.calls[1][0]).toBe('corrected');
  });

  it('clears the unsaved state when an invalid edit is restored to the persisted value', async () => {
    const save = vi.fn();
    const view = renderHook(({ value }) => useAgentAutosave({
      value, enabled: true, delay: 1, equals: (left, right) => left === right,
      canSave: (candidate: string) => candidate !== '', save
    }), { initialProps: { value: '16384' } });
    act(() => view.rerender({ value: '' }));
    expect(view.result.current.state).toBe('dirty');
    act(() => view.rerender({ value: '16384' }));
    expect(view.result.current.state).toBe('saved');
    expect(save).not.toHaveBeenCalled();
  });
});
