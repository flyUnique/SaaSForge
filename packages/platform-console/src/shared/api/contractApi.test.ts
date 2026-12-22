import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, setAuthSession } from './authSessionStorage';
import { listContractTemplateVersions } from './contractApi';

const templateId = '2098227000000000002';
const baseField = {
  fieldKey: 'signature', signerKey: 'customer', actionsBySignerType: { PERSON: 'PERSON_SIGNATURE' },
  positionType: 'COORDINATE', pageNo: 1, x: '125.50', y: '390.25', width: '120', height: '60',
  coordinateOrigin: 'PDF_BOTTOM_LEFT'
};

function respondWith(field: Record<string, unknown>) {
  const version = {
    id: '2098227000000000003', templateId, versionNo: '1', versionName: 'First', status: 'DRAFT',
    documentTemplateId: '2098227000000000004', documentRevisionId: "7101", documentMappingId: '2098227000000000005',
    variableSchema: {}, signerSchema: [], signFieldSchema: [field], sampleData: {},
    validationStatus: 'NOT_VALIDATED', validationErrors: [], rowVersionNo: '0',
    signingOptions: { entities: [], signers: [], seals: [] },
    createdAt: '2026-10-01T00:00:00Z', updatedAt: '2026-10-01T00:00:00Z'
  };
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify({
    success: true, data: { items: [version], total: "1", pageNo: 1, pageSize: 20, totalPages: "1", hasNext: false }
  }), { status: 200 })));
  setAuthSession({ accessToken: 'test-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
}

function versions() {
  return listContractTemplateVersions(templateId, { pageNo: 1, pageSize: 20 });
}

describe('current contract signing coordinates', () => {
  afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });

  it('preserves explicit PDF coordinates and string IDs', async () => {
    respondWith(baseField);
    const result = await versions();
    expect(result.items[0].templateId).toBe(templateId);
    expect(result.items[0].documentRevisionId).toBe("7101");
    expect(result.items[0].signFieldSchema[0]).toMatchObject({
      coordinateOrigin: 'PDF_BOTTOM_LEFT', x: '125.50', y: '390.25'
    });
  });

  it.each([undefined, 'A4_TOP_LEFT', 'A4_BOTTOM_LEFT'])('rejects coordinate origin %s', async (coordinateOrigin) => {
    respondWith({ ...baseField, coordinateOrigin });
    await expect(versions()).rejects.toThrow('Invalid contract sign field definition');
  });

  it.each([undefined, 0])('requires an explicit positive keyword occurrence %s', async (keywordOccurrence) => {
    respondWith({ ...baseField, positionType: 'KEYWORD', coordinateOrigin: null, keyword: 'Signature', keywordOccurrence });
    await expect(versions()).rejects.toThrow('Invalid contract sign field definition');
  });

  it('preserves the selected keyword occurrence', async () => {
    respondWith({ ...baseField, positionType: 'KEYWORD', coordinateOrigin: null, keyword: 'Signature', keywordOccurrence: 2 });
    const result = await versions();
    expect(result.items[0].signFieldSchema[0].keywordOccurrence).toBe(2);
  });
});
