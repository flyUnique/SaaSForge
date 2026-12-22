import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, setAuthSession } from './authSessionStorage';
import { getWorkflowDesignerCatalog, parseWorkflowDesignerCatalog } from './workflowDesignerCatalogApi';

describe('workflowDesignerCatalogApi', () => {
  it.each(['nodeCapabilities', 'toolCapabilities'])('requires current capability collection %s', field => {
    expect(() => parseWorkflowDesignerCatalog({ sandboxTemplates: [], sandboxProfiles: [], sandboxProviderRoutes: [], loopReducerKeys: [], nodeCapabilities: [], toolCapabilities: [], [field]: undefined })).toThrow();
  });
  it('preserves runtime availability independently of resource schemas', () => {
    const raw = { sandboxTemplates: [], sandboxProfiles: [], sandboxProviderRoutes: [], loopReducerKeys: [],
      nodeCapabilities: [{ nodeType: 'WAIT', mode: 'DELAY', available: true, unavailableReason: null }],
      toolCapabilities: [{ capabilityCode: 'transfer', capabilityVersion: 2, available: false,
        unavailableReason: 'WORKFLOW_TOOL_APPROVAL_UNAVAILABLE' }] };
    expect(parseWorkflowDesignerCatalog(raw)).toMatchObject(raw);
  });
  afterEach(() => {
    clearAuthSession();
    vi.unstubAllGlobals();
  });

  it('loads explicit APP and GLOBAL designer references', async () => {
    const fetchMock = vi.fn().mockResolvedValue(response({
      sandboxTemplates: [reference('APP', 'python', 2)],
      sandboxProfiles: [reference('GLOBAL', 'standard', 1)],
      sandboxProviderRoutes: [reference('GLOBAL', 'default-route', 3)],
      loopReducerKeys: ['collect-results'], nodeCapabilities: [], toolCapabilities: []
    }));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'catalog-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const catalog = await getWorkflowDesignerCatalog('APP');

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/workflows/designer/catalog?metadataScope=APP',
      expect.objectContaining({
        headers: expect.objectContaining({ Authorization: 'Bearer catalog-token' })
      })
    );
    expect(catalog.sandboxTemplates[0]).toEqual({
      metadataScope: 'APP',
      code: 'python',
      version: 2,
      displayName: 'python · v2 · APP'
    });
    expect(catalog.loopReducerKeys).toEqual(['collect-results']);
  });

  it.each([
    { ...reference('APP', 'python', 1), metadataScope: 'TENANT' },
    { ...reference('APP', 'python', 1), version: '1' },
    { ...reference('APP', '', 1) }
  ])('rejects malformed catalog references %#', async (invalidReference) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({
      sandboxTemplates: [invalidReference],
      sandboxProfiles: [],
      sandboxProviderRoutes: [],
      loopReducerKeys: [], nodeCapabilities: [], toolCapabilities: []
    })));

    await expect(getWorkflowDesignerCatalog('APP')).rejects.toThrow(/Invalid (workflow designer catalog|metadata ownership scope)/);
  });
});

function reference(metadataScope: 'APP' | 'GLOBAL', code: string, version: number) {
  return { metadataScope, code, version, displayName: `${code} · v${version} · ${metadataScope}` };
}

function response(data: unknown) {
  return {
    ok: true,
    json: async () => ({ success: true, data })
  };
}
