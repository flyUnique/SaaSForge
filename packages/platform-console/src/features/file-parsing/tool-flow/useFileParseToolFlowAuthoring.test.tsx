import { act, renderHook } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { clearAuthSession } from '../../../shared/api/authSessionStorage';
import { parseFileParseFlowDefinition } from '../../../shared/api/fileParsingToolFlowContract';
import { useFileParseToolFlowAuthoring } from './useFileParseToolFlowAuthoring';
const flow = (id: string) =>
  parseFileParseFlowDefinition(
    `{"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"TOOL","id":"${id}","tool":{"code":"test","version":"1"},"inputs":{},"parameters":{},"retry":{"maxAttempts":1}}}`
  );
function deferred<T>() {
  let resolve!: (v: T) => void;
  let reject!: (e: Error) => void;
  const promise = new Promise<T>((yes, no) => {
    resolve = yes;
    reject = no;
  });
  return { promise, resolve, reject };
}
afterEach(clearAuthSession);
describe('Flow authoring epochs and writes', () => {
  it('discards stale success on incomplete input or failed re-preview without replacing the graph', async () => {
    const preview = vi.fn().mockResolvedValueOnce('first').mockResolvedValueOnce('second')
      .mockRejectedValueOnce(new Error('invalid flow'));
    const { result } = renderHook(() => useFileParseToolFlowAuthoring({
      identity: 'one', initialFlow: flow('one'), rowVersionNo: '1', actions: { preview }
    }));
    await act(async () => { await result.current.preview(); });
    expect(result.current.previewResult).toBe('first');
    act(() => result.current.clearPreview());
    expect(result.current.previewResult).toBeUndefined();
    await act(async () => { await result.current.preview(); });
    expect(result.current.previewResult).toBe('second');
    await act(async () => { await result.current.preview(); });
    expect(result.current.previewResult).toBeUndefined();
    expect(result.current.error?.message).toBe('invalid flow');
    act(() => result.current.clearPreview());
    expect(result.current.error).toBeUndefined();
    expect(result.current.draft.body.id).toBe('one');
  });

  it('keeps the new draft when an old preview fails late', async () => {
    const old = deferred<string>();
    const actions = { preview: vi.fn(() => old.promise) };
    const { result, rerender } = renderHook(
      ({ key }) =>
        useFileParseToolFlowAuthoring({
          identity: key,
          initialFlow: flow(key),
          rowVersionNo: '1',
          actions
        }),
      { initialProps: { key: 'one' } }
    );
    let pending!: Promise<void>;
    act(() => {
      pending = result.current.preview();
    });
    rerender({ key: 'two' });
    await act(async () => {
      old.reject(new Error('old'));
      await pending;
    });
    expect(result.current.draft.body.id).toBe('two');
    expect(result.current.error).toBeUndefined();
  });
  it('deduplicates publish and does not replay an unknown response; preserves draft on failure', async () => {
    const unknown = deferred<void>();
    const publish = vi.fn((flow: unknown, version: string) => {
      void flow;
      void version;
      return unknown.promise;
    });
    const { result } = renderHook(() =>
      useFileParseToolFlowAuthoring({
        identity: 'one',
        initialFlow: flow('one'),
        rowVersionNo: '7',
        actions: { publish }
      })
    );
    act(() => result.current.edit(flow('edited')));
    let a!: Promise<void>, b!: Promise<void>;
    act(() => {
      a = result.current.publish();
      b = result.current.publish();
    });
    await act(async () => {
      unknown.reject(new Error('network unknown'));
      await Promise.all([a, b]);
    });
    expect(publish).toHaveBeenCalledTimes(1);
    expect(publish.mock.calls[0][1]).toBe('7');
    expect(result.current.draft.body.id).toBe('edited');
    expect(result.current.dirty).toBe(true);
    expect(result.current.error?.message).toBe('network unknown');
  });
  it('drops late success after close, session change, or edit', async () => {
    const old = deferred<string>();
    const { result, rerender } = renderHook(
      ({ open }) =>
        useFileParseToolFlowAuthoring({
          identity: 'one',
          open,
          initialFlow: flow('one'),
          rowVersionNo: '1',
          actions: { preview: () => old.promise }
        }),
      { initialProps: { open: true } }
    );
    let pending!: Promise<void>;
    act(() => {
      pending = result.current.preview();
    });
    rerender({ open: false });
    await act(async () => {
      old.resolve('stale');
      await pending;
    });
    expect(result.current.previewResult).toBeUndefined();
  });
  it('drops a pending preview when the authenticated session changes', async () => {
    const old = deferred<string>();
    const { result } = renderHook(() =>
      useFileParseToolFlowAuthoring({
        identity: 'one',
        initialFlow: flow('one'),
        rowVersionNo: '1',
        actions: { preview: () => old.promise }
      })
    );
    let pending!: Promise<void>;
    act(() => {
      pending = result.current.preview();
    });
    act(() => clearAuthSession());
    await act(async () => {
      old.resolve('stale');
      await pending;
    });
    expect(result.current.previewResult).toBeUndefined();
    expect(result.current.pending).toBe(false);
  });
  it('updates CAS after successful save and preserves newer local changes', async () => {
    const old = deferred<{ rowVersionNo: string }>();
    const save = vi.fn(() => old.promise);
    const { result } = renderHook(() =>
      useFileParseToolFlowAuthoring({
        identity: 'one',
        initialFlow: flow('one'),
        rowVersionNo: '1',
        actions: { save }
      })
    );
    act(() => result.current.edit(flow('edited')));
    let pending!: Promise<void>;
    act(() => {
      pending = result.current.save();
    });
    act(() => result.current.edit(flow('newer')));
    await act(async () => {
      old.resolve({ rowVersionNo: '2' });
      await pending;
    });
    expect(result.current.rowVersionNo).toBe('2');
    expect(result.current.draft.body.id).toBe('newer');
    expect(result.current.dirty).toBe(true);
  });
});
