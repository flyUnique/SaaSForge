import { act, renderHook, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { definition, page } from './ledgerFixtures.test-support';
import type { LedgerGateway, LedgerPage } from './types';
import { useLedgerExplorer } from './useLedgerExplorer';

describe('ledger submission interaction', () => {
  it('locks a query synchronously before React publishes the pending state', async () => {
    let finish!: (value: LedgerPage) => void;
    const gateway: LedgerGateway = { catalog: vi.fn().mockResolvedValue([definition]),
      query: vi.fn().mockImplementation(() => new Promise<LedgerPage>(resolve => { finish = resolve; })),
      view: vi.fn(), drill: vi.fn(), lineage: vi.fn() };
    const { result } = renderHook(() => useLedgerExplorer(gateway));
    await waitFor(() => expect(result.current.selected).toEqual(definition));
    act(() => { result.current.query(); result.current.query(); });
    expect(gateway.query).toHaveBeenCalledTimes(1);
    await act(async () => { finish(page()); });
    act(() => result.current.query());
    expect(gateway.query).toHaveBeenCalledTimes(2);
  });
});
