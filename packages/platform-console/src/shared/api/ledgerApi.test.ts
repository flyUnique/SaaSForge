import { afterEach, describe, expect, it, vi } from 'vitest';
import { clearAuthSession, setAuthSession } from './authSessionStorage';
import { defaultLedgerGateway } from './ledgerApi';
import { definition, lineage, page } from '../../features/ledger/ledgerFixtures.test-support';

afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });
function respond(data: unknown) {
  setAuthSession({ accessToken: 'test-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  const fetch = vi.fn().mockResolvedValue({ ok: true, json: async () => ({ success: true, data }) });
  vi.stubGlobal('fetch', fetch); return fetch;
}
describe('ledger API boundary', () => {
  it('loads catalog and preserves all decimal/id strings', async () => {
    respond([definition]); expect(await defaultLedgerGateway.catalog()).toEqual([definition]);
    respond(page()); expect(await defaultLedgerGateway.view('id/a', 2, 20)).toEqual(page());
  });
  it('encodes opaque identifiers and forwards only the query contract', async () => {
    const fetch = respond(page());
    const command = { version: '1', parameters: { amount: { type: 'NUMBER' as const, value: '9007199254740993.01' } }, groupBy: ['currency'], idempotencyKey: 'same-key' };
    await defaultLedgerGateway.query('code/a', command);
    expect(fetch).toHaveBeenLastCalledWith('/api/v1/ledgers/code%2Fa/queries', expect.objectContaining({ method: 'POST', body: JSON.stringify(command) }));
    await defaultLedgerGateway.drill('view/a', 'row/a');
    expect(fetch).toHaveBeenLastCalledWith('/api/v1/ledger-views/view%2Fa/drill', expect.objectContaining({ body: JSON.stringify({ rowKey: 'row/a' }) }));
    respond(lineage); expect(await defaultLedgerGateway.lineage('view/a', 'row/a')).toEqual(lineage);
  });

  it('accepts explicit JSON null only for NULL scalars', async () => {
    const payload = page();
    respond({ ...payload, totals: { sum: { type: 'NULL', value: null } } });
    expect((await defaultLedgerGateway.view('v', 1, 20)).totals.sum).toEqual({ type: 'NULL' });
    respond({ ...payload, totals: { sum: { type: 'NULL', value: '0' } } });
    await expect(defaultLedgerGateway.view('v', 1, 20)).rejects.toThrow();
  });

  it.each([9007199254740992, null, 'NaN', '1,000'])('rejects an invalid decimal payload %s', async value => {
    const invalid = page(); invalid.rows[0].metrics.sum = { type: 'NUMBER', value } as never;
    respond(invalid); await expect(defaultLedgerGateway.view('v', 1, 20)).rejects.toThrow();
  });
  it('rejects malformed ids, pagination and lineage without coercion', async () => {
    respond({ ...page(), viewId: 42 }); await expect(defaultLedgerGateway.view('v', 1, 20)).rejects.toThrow();
    respond({ ...page(), pageNo: -1 }); await expect(defaultLedgerGateway.view('v', 1, 20)).rejects.toThrow();
    respond({ ...lineage, edges: [{ from: lineage.root, to: { type: 'FILE', id: 12, version: '1' }, relation: 'source' }] });
    await expect(defaultLedgerGateway.lineage('v', 'r')).rejects.toThrow();
  });
});
