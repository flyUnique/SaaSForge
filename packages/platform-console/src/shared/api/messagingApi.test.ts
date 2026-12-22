import { afterEach, expect, it, vi } from 'vitest';
import { probeMessaging, getMessagingResource, listMessaging, mutateMessaging, listMessagingRevisions, parseMessagingRevision } from './messagingApi';
const request = vi.hoisted(() => vi.fn());
vi.mock('./httpClient', () => ({ requestJson: request }));
const row = { id: '301', owner: { scope: 'APP', appId: '11' }, code: 'cluster', name: 'Cluster', brokerType: 'KAFKA', status: 'ACTIVE', activeRevisionId: '302', latestRevisionNo: '1', versionNo: '2', createdBy: '1001', updatedBy: '1001', createdAt: '2026-11-06T00:00:00Z', updatedAt: '2026-11-06T00:00:00Z' };
const page = (value: unknown) => ({ items: [value], total: '1', pageNo: 1, pageSize: 20, totalPages: '1', hasNext: false });
afterEach(() => { vi.clearAllMocks(); });
it('preserves string identifiers, CAS and explicit scope without client owner overrides', async () => {
  request.mockResolvedValue(page(row));
  const result = await listMessaging('connections', 'GLOBAL', { pageNo: 1, pageSize: 20 });
  expect(result.items[0].versionNo).toBe('2');
  expect(request.mock.calls[0][0]).toBe('/messaging/connections?scope=GLOBAL&pageNo=1&pageSize=20');
  request.mockResolvedValue(row);
  await mutateMessaging('connections', 'APP', '301', 'disable', { versionNo: '2' });
  expect(request.mock.calls[1][1].body).toBe('{"versionNo":"2"}');
});
it.each(['id', 'activeRevisionId', 'versionNo', 'latestRevisionNo'])('rejects numeric %s', async field => {
  request.mockResolvedValue(page({ ...row, [field]: 302 }));
  await expect(listMessaging('connections', 'APP', { pageNo: 1, pageSize: 20 })).rejects.toThrow();
});
it('strictly reads native revisions and never retains secret-shaped fields', async () => {
  const revision = { id: '302', owner: row.owner, connectionId: '301', revisionNo: '1', changedBy: '1001', createdAt: row.createdAt, settings: { brokerType: 'KAFKA', endpoints: ['host:9092'], securityProtocol: 'PLAINTEXT', authentication: 'NONE', timeout: 'PT3S' }, credentialConfigured: true, credential: { ciphertext: 'hidden' } };
  request.mockResolvedValue(page(revision));
  const result = await listMessagingRevisions('connections', 'APP', '301', { pageNo: 1, pageSize: 20 });
  expect(JSON.stringify(result)).not.toContain('hidden');
  expect(() => parseMessagingRevision('connections', { ...revision, id: 302 })).toThrow();
});
it('rejects numeric outgoing CAS and IDs before a network write', async () => {
  await expect(mutateMessaging('connections', 'APP', '301', 'disable', { versionNo: 2 })).rejects.toThrow();
  expect(request).not.toHaveBeenCalled();
});

it('refreshes the current head independently of immutable history before retrying a conflict', async () => {
  request.mockResolvedValue({ ...row, versionNo: '9' });
  expect((await getMessagingResource('connections', 'APP', '301')).versionNo).toBe('9');
  expect(request.mock.calls[0][0]).toBe('/messaging/connections/301?scope=APP');
});

it('uses the actual probe checkedAt field and preserves a failed handshake as a result', async () => {
  request.mockResolvedValue({ connected: false, errorCode: 'MESSAGING_CONNECTION_FAILED', checkedAt: '2026-11-06 19:28:06', durationMillis: '25' });
  expect(await probeMessaging('APP', '301', '302')).toEqual({ connected: false, errorCode: 'MESSAGING_CONNECTION_FAILED', checkedAt: '2026-11-06 19:28:06' });
});

it('retains minute-based native timeouts when preparing a new connection revision', async () => {
  const { messagingTimeoutSeconds } = await import('../../entities/messaging/settings');
  expect(messagingTimeoutSeconds('PT5M')).toBe(300);
  expect(messagingTimeoutSeconds('PT1M30S')).toBe(90);
  expect(messagingTimeoutSeconds('PT0.001S')).toBe(0.001);
  expect(() => messagingTimeoutSeconds('PT0S')).toThrow();
  expect(() => messagingTimeoutSeconds('PT6M')).toThrow();
});

it('reads Broker capabilities through the independently authorized connection catalog', async () => {
  const { getMessagingConnectionCatalog } = await import('./messagingApi');
  request.mockResolvedValue({ channels: [], consumers: [], brokers: [{ brokerType: 'KAFKA', capabilities: null }] });
  expect((await getMessagingConnectionCatalog('APP')).brokers[0].brokerType).toBe('KAFKA');
  expect(request).toHaveBeenCalledWith('/messaging/connections/catalog?scope=APP');
});

it('explicitly clears the APP default with the current string CAS', async () => {
  request.mockResolvedValue({ ...row, defaultTarget: false, versionNo: '3' });
  await mutateMessaging('bindings', 'APP', '301', 'clear-default', { versionNo: '2' });
  expect(request).toHaveBeenCalledWith('/messaging/bindings/301/clear-default?scope=APP', expect.objectContaining({ method: 'POST', body: '{"versionNo":"2"}' }));
});
