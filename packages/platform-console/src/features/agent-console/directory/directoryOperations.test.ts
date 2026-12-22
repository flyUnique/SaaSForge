import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { clearAuthSession, replaceAuthSession } from '../../../shared/api/authSessionStorage';
import { UnconfirmedAgentOperation } from '../agentOperations';
import { missingReceipt, operations } from './directoryOperations';

const request = { resourceType: 'SKILL', resourceId: '15', metadataScope: 'APP', action: 'ENABLE',
  expectedVersionNo: '7', idempotencyKey: 'directory-key', reason: '必须保密的操作原因' } as const;
const receipt = { ...request, status: 'ACTIVE', versionNo: '8', operationId: '100', occurredAt: '2026-12-12' };
const session = { accessToken: 'fixture', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
  refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9' };
const ok = (data: unknown) => ({ ok: true, json: async () => ({ success: true, data }) });
const failed = (status: number, code: string) => ({ ok: false, status, json: async () => ({ success: false, code, message: 'error' }) });
const fetch = vi.fn();
function storageContents() {
  return Array.from({ length: sessionStorage.length }, (_, i) => sessionStorage.getItem(sessionStorage.key(i)!)).join('');
}
beforeEach(() => { replaceAuthSession(session); vi.stubGlobal('fetch', fetch); });
afterEach(() => { clearAuthSession(); fetch.mockReset(); vi.unstubAllGlobals(); });

describe('agent directory receipts', () => {
  it('reconciles a malformed write receipt once without another POST', async () => {
    fetch.mockResolvedValueOnce(ok({ ...receipt, resourceId: '55' })).mockResolvedValueOnce(ok(receipt));
    await expect(operations.execute(request)).resolves.toMatchObject({ operationId: '100' });
    expect(fetch.mock.calls.map(call => call[1].method ?? 'GET')).toEqual(['POST', 'GET']);
    expect(operations.pending()).toHaveLength(0);
  });
  it('retains only a scoped intent after a lost response and a specific missing receipt', async () => {
    fetch.mockRejectedValueOnce(new TypeError()).mockResolvedValueOnce(failed(404, 'AGENT_DIRECTORY_OPERATION_NOT_FOUND'));
    const error = await operations.execute(request).catch((caught: unknown) => caught);
    expect(error).toBeInstanceOf(UnconfirmedAgentOperation);
    expect(missingReceipt((error as UnconfirmedAgentOperation).lookupError)).toBe(true);
    expect(operations.pending()).toHaveLength(1);
    expect(storageContents()).not.toContain(request.reason);
    expect(storageContents()).toContain(request.idempotencyKey);
    replaceAuthSession({ ...session, sessionId: '10' });
    expect(storageContents()).not.toContain(request.idempotencyKey);
    expect(operations.pending()).toHaveLength(0);
    expect(fetch).toHaveBeenCalledTimes(2);
  });
  it('looks up the original operation on an idempotency conflict, retaining it if unavailable', async () => {
    fetch.mockResolvedValueOnce(failed(409, 'AGENT_DIRECTORY_OPERATION_KEY_CONFLICT')).mockRejectedValueOnce(new TypeError());
    await expect(operations.execute(request)).rejects.toBeInstanceOf(UnconfirmedAgentOperation);
    expect(operations.pending()[0]?.idempotencyKey).toBe(request.idempotencyKey);
    fetch.mockResolvedValueOnce(ok(receipt));
    await expect(operations.reconcile(request)).resolves.toMatchObject({ operationId: '100' });
    expect(operations.pending()).toHaveLength(0);
    expect(fetch.mock.calls.map(call => call[1].method ?? 'GET')).toEqual(['POST', 'GET', 'GET']);
  });
  it('preserves a confirmed receipt if clearing session storage fails after the write', async () => {
    fetch.mockResolvedValueOnce(ok(receipt));
    const remove = vi.spyOn(sessionStorage, 'removeItem').mockImplementationOnce(() => { throw new Error('storage'); });
    try {
      await expect(operations.execute(request)).resolves.toMatchObject({ operationId: '100' });
      expect(fetch).toHaveBeenCalledTimes(1);
    } finally { remove.mockRestore(); }
  });
  it('removes a rejected intent and does not retry a conflict', async () => {
    fetch.mockResolvedValueOnce(failed(409, 'AGENT_DIRECTORY_VERSION_CONFLICT'));
    await expect(operations.execute(request)).rejects.toMatchObject({ status: 409 });
    expect(fetch).toHaveBeenCalledTimes(1);
    expect(operations.pending()).toHaveLength(0);
  });
});
