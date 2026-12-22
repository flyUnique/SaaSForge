import { afterEach, describe, expect, it, vi } from 'vitest';
import { listAgentDirectory, getDirectoryImpact, getDirectoryReceipt, submitDirectoryAction } from './agentDirectoryApi';
import { updateAgentMcpConnection } from './agentApi';

const row = {
  resourceType: 'ALIAS', resourceId: '9007199254740993', metadataScope: 'TENANT', name: '账单', code: 'live',
  definitionId: '123', releaseId: '456', status: 'ACTIVE', versionNo: '9007199254740994'
} as const;
const target = { resourceType: row.resourceType, metadataScope: row.metadataScope };
const intent = {
  ...target, resourceId: row.resourceId, expectedVersionNo: row.versionNo,
  action: 'DISABLE', idempotencyKey: 'alias:123'
} as const;
const receipt = { ...intent, operationId: '99', status: 'DISABLED', occurredAt: '2026-12-12', versionNo: '9007199254740995' };
const preview = {
  ...row, activeVersions: '0', activeAliases: '1', inFlightRuns: '3',
  hasOtherImpact: true, action: 'DISABLE', allowed: true
};
const respond = (data: unknown) => {
  const fetch = vi.fn().mockResolvedValue({ ok: true, json: async () => ({ success: true, data }) });
  vi.stubGlobal('fetch', fetch);
  return fetch;
};
afterEach(() => { vi.unstubAllGlobals(); });

describe('agent directory response boundaries', () => {
  it('scopes the cursor and sends only explicit filters', async () => {
    const fetch = respond({ items: [row], nextId: null });
    const query = { ...target, keyword: ' live&7 ', afterId: '42', appId: '18', tenantId: '51' };
    expect((await listAgentDirectory(query)).items).toEqual([row]);
    const url = new URL(fetch.mock.calls[0][0], 'http://localhost');
    expect(url.pathname).toBe('/api/v1/agent-directories/aliases');
    expect(Object.fromEntries(url.searchParams)).toEqual({ metadataScope: 'TENANT', keyword: 'live&7', afterId: '42', pageSize: '20' });
    await expect(listAgentDirectory({ resourceType: 'MCP', metadataScope: 'APP' })).rejects.toThrow();
    expect(fetch).toHaveBeenCalledTimes(1);
  });

  it.each([
    { items: [row, row] }, { items: [row], nextId: '9' }, { items: [{ ...row, releaseId: null }] },
    { items: [{ ...row, resourceType: 'DEFINITION' }] }, { items: [{ ...row, metadataScope: 'APP' }] },
    { items: [{ ...row, versionNo: 2 }] }, { items: [{ ...row, status: 'ENABLED' }] }
  ])('rejects mixed, stale or malformed rows', async page => {
    respond(page);
    await expect(listAgentDirectory(target)).rejects.toThrow();
  });

  it('rejects a retargeted alias or action and contradictory impact flags', async () => {
    for (const change of [{ releaseId: '77' }, { action: 'ENABLE' }, { inFlightRuns: 4 }, { allowed: false }, { resourceId: '123' }]) {
      respond({ ...preview, ...change });
      await expect(getDirectoryImpact(row)).rejects.toThrow();
    }
    respond(preview);
    await expect(getDirectoryImpact(row)).resolves.toMatchObject(preview);
  });

  it('checks the exact next revision on both write and receipt and discards client identity fields', async () => {
    const fetch = respond(receipt);
    const command = { ...intent, reason: '  计划下线  ', actorId: '999', status: 'DISABLED', appId: '7' };
    await submitDirectoryAction(command);
    expect(fetch.mock.calls[0][0]).toContain('/agent-directories/aliases/9007199254740993/disable');
    expect(JSON.parse(fetch.mock.calls[0][1].body)).toEqual({
      idempotencyKey: intent.idempotencyKey, expectedVersionNo: row.versionNo, metadataScope: 'TENANT', reason: '计划下线'
    });
    await getDirectoryReceipt(intent);
    expect(fetch.mock.calls[1][0]).toContain('/aliases/operations/alias%3A123?metadataScope=TENANT');
    for (const reason of [' ', 'a'.repeat(1001), 'a\0']) {
      await expect(submitDirectoryAction({ ...command, reason })).rejects.toThrow();
    }
    await expect(getDirectoryReceipt({ ...intent, idempotencyKey: '../bad' })).rejects.toThrow();
    expect(fetch).toHaveBeenCalledTimes(2);
    for (const change of [{ versionNo: row.versionNo }, { resourceType: 'MCP' }, { status: 'ACTIVE' },
      { idempotencyKey: 'a' }, { metadataScope: 'APP' }, { action: 'ENABLE' }]) {
      respond({ ...receipt, ...change });
      await expect(getDirectoryReceipt(intent)).rejects.toThrow();
    }
  });

  it('never toggles MCP availability through edit', async () => {
    const fetch = respond({});
    const request = { name: 'registry', transport: 'STREAMABLE_HTTP' as const,
      endpointUri: 'https://example.com', expectedVersionNo: '8', status: 'DISABLED', actorId: '5' };
    await expect(updateAgentMcpConnection('7', request)).rejects.toThrow();
    expect(JSON.parse(fetch.mock.calls[0][1].body)).toEqual({
      name: request.name, transport: request.transport, endpointUri: request.endpointUri, expectedVersionNo: '8'
    });
  });
});
