import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, setAuthSession } from './authSessionStorage';
import {
  listSandboxConfigCatalog,
  listSandboxProviders,
  validateSandboxProviderRoute,
  testSandboxProviderConnection,
  publishSandboxProfileConfig,
  publishSandboxProviderRouteConfig,
  publishSandboxTemplateConfig
} from './sandboxConfigApi';

describe('sandboxConfigApi', () => {
  it.each(['scope', 'resourceScope'])('rejects legacy %s alongside current profile ownership', async (field) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response(profileResponse({ [field]: 'APP' }))));
    await expect(publishSandboxProfileConfig('profile', 1, { metadataScope: 'GLOBAL' } as never)).rejects.toThrow();
  });

  it.each([publishSandboxTemplateConfig, publishSandboxProfileConfig, publishSandboxProviderRouteConfig])
  ('rejects legacy payload ownership before making a request', async (publish) => {
    const fetcher = vi.fn().mockResolvedValue(response(profileResponse()));
    vi.stubGlobal('fetch', fetcher);
    await expect(publish('config', 1, { metadataScope: 'GLOBAL', scope: 'APP' } as never)).rejects.toThrow();
    expect(fetcher).not.toHaveBeenCalled();
  });

  it('retains declared operations for capability-aware configuration', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        response([
          {
            providerCode: 'opensandbox',
            protocolVersion: 'runtime-v1',
            allowedScopes: ['GLOBAL', 'APP'],
            initialRouteSnapshot: '{}',
            routeFields: [],
            supportedOperations: ['SANDBOX_CREATE', 'PROCESS_ATTACH']
          }
        ])
      )
    );
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    expect((await listSandboxProviders())[0]).toHaveProperty(
      'supportedOperations',
      ['SANDBOX_CREATE', 'PROCESS_ATTACH']
    );
  });
  afterEach(() => {
    clearAuthSession();
    vi.unstubAllGlobals();
  });

  it('loads sandbox configuration catalog without client-side tenant or app overrides', async () => {
    const fetchMock = vi.fn().mockResolvedValue(response(catalogResponse()));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const catalog = await listSandboxConfigCatalog();

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/sandbox/config/catalog',
      expect.objectContaining({
        headers: expect.objectContaining({
          Authorization: 'Bearer access-token'
        })
      })
    );
    expect(catalog.templates[0]).toMatchObject({
      id: '7101',
      metadataScope: 'GLOBAL',
      appId: undefined,
      code: 'file-parse-python',
      version: 1,
      versionNo: '0'
    });
    expect(catalog.profiles[0]?.ttlSeconds).toBe('600');
    expect(catalog.providerRoutes[0]?.routeSnapshot).toBe(
      '{"functionCode":"sandbox.protocol.dispatch"}'
    );
    expect(JSON.stringify(fetchMock.mock.calls[0]?.[1] ?? {})).not.toContain(
      'tenantId'
    );
    expect(JSON.stringify(fetchMock.mock.calls[0]?.[1] ?? {})).not.toContain(
      'appId'
    );
  });

  it('publishes versioned template, profile and provider route configurations', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        response(templateResponse({ code: 'python-worker', version: 2 }))
      )
      .mockResolvedValueOnce(
        response(
          profileResponse({
            code: 'file-parse-medium',
            version: 3,
            ttlSeconds: '900'
          })
        )
      )
      .mockResolvedValueOnce(
        response(
          providerRouteResponse({ code: 'file-parse-default', version: 2 })
        )
      );
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await publishSandboxTemplateConfig('python-worker', 2, {
      metadataScope: 'GLOBAL',
      templateSnapshot:
        '{"runtimeContract":"saasforge-sandbox-runtime-v1","runtimeFamily":"PYTHON"}',
      enabled: true,
      expectedVersionNo: '0'
    });
    await publishSandboxProfileConfig('file-parse-medium', 3, {
      metadataScope: 'GLOBAL',
      ttlSeconds: '900',
      networkAllowed: true,
      backgroundProcessAllowed: false,
      enabled: true,
      expectedVersionNo: '7'
    });
    await publishSandboxProviderRouteConfig('file-parse-default', 2, {
      metadataScope: 'GLOBAL',
      templateScope: 'GLOBAL',
      templateCode: 'file-parse-python',
      templateVersion: 1,
      providerCode: 'cloud-function',
      protocolVersion: 'saasforge-cloud-function-v3',
      routeSnapshot: '{"functionCode":"sandbox.protocol.dispatch"}',
      enabled: true,
      expectedVersionNo: '3'
    });

    expect(fetchMock).toHaveBeenNthCalledWith(
      1,
      '/api/v1/sandbox/config/templates/python-worker/versions/2',
      expect.objectContaining({
        method: 'PUT',
        body: JSON.stringify({
          metadataScope: 'GLOBAL',
          templateSnapshot:
            '{"runtimeContract":"saasforge-sandbox-runtime-v1","runtimeFamily":"PYTHON"}',
          enabled: true,
          expectedVersionNo: '0'
        })
      })
    );
    expect(fetchMock).toHaveBeenNthCalledWith(
      2,
      '/api/v1/sandbox/config/profiles/file-parse-medium/versions/3',
      expect.objectContaining({
        method: 'PUT',
        body: JSON.stringify({
          metadataScope: 'GLOBAL',
          ttlSeconds: '900',
          networkAllowed: true,
          backgroundProcessAllowed: false,
          enabled: true,
          expectedVersionNo: '7'
        })
      })
    );
    expect(fetchMock).toHaveBeenNthCalledWith(
      3,
      '/api/v1/sandbox/config/provider-routes/file-parse-default/versions/2',
      expect.objectContaining({
        method: 'PUT',
        body: JSON.stringify({
          metadataScope: 'GLOBAL',
          templateScope: 'GLOBAL',
          templateCode: 'file-parse-python',
          templateVersion: 1,
          providerCode: 'cloud-function',
          protocolVersion: 'saasforge-cloud-function-v3',
          routeSnapshot: '{"functionCode":"sandbox.protocol.dispatch"}',
          enabled: true,
          expectedVersionNo: '3'
        })
      })
    );
  });

  it('uses provider metadata and safe route validation endpoints without metadataScope overrides', async () => {
    const provider = {
      providerCode: 'cloud-function',
      protocolVersion: 'sandbox-function-v1',
      routeFields: [
        {
          name: 'functionCode',
          label: '函数编码',
          required: true,
          options: ['sandbox.protocol.dispatch']
        }
      ],
      allowedScopes: ['APP'],
      initialRouteSnapshot: '{}',
      supportedOperations: ['SANDBOX_CREATE']
    };
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(response([provider]))
      .mockResolvedValueOnce(
        response({ valid: true, healthy: null, safeMessage: '配置校验通过' })
      )
      .mockResolvedValueOnce(
        response({ valid: true, healthy: true, safeMessage: '连接正常' })
      );
    vi.stubGlobal('fetch', fetchMock);
    expect(await listSandboxProviders()).toEqual([provider]);
    const payload = {
      metadataScope: 'APP' as const,
      templateScope: 'APP' as const,
      templateCode: 'file-parse-python',
      templateVersion: 1,
      providerCode: 'cloud-function',
      protocolVersion: 'sandbox-function-v1',
      routeSnapshot: '{"functionCode":"sandbox.protocol.dispatch"}'
    };
    expect(await validateSandboxProviderRoute(payload)).toMatchObject({
      valid: true,
      healthy: null
    });
    expect(await testSandboxProviderConnection(payload)).toMatchObject({
      healthy: true
    });
    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      '/api/v1/sandbox/config/providers',
      '/api/v1/sandbox/config/provider-routes/validate',
      '/api/v1/sandbox/config/provider-routes/test-connection'
    ]);
    expect(JSON.parse(fetchMock.mock.calls[2]?.[1]?.body)).toEqual(payload);
  });
});

function response(data: unknown) {
  return {
    ok: true,
    json: async () => ({ success: true, data })
  };
}

function catalogResponse() {
  return {
    templates: [templateResponse()],
    profiles: [profileResponse()],
    providerRoutes: [providerRouteResponse()]
  };
}

function templateResponse(overrides: Record<string, unknown> = {}) {
  return {
    id: '7101',
    metadataScope: 'GLOBAL',
    appId: null,
    code: 'file-parse-python',
    version: 1,
    digest: 'sha256:' + 'a'.repeat(64),
    templateSnapshot:
      '{"runtimeContract":"saasforge-sandbox-runtime-v1","runtimeFamily":"PYTHON"}',
    enabled: true,
    publishedAt: '2026-09-04T03:00:00Z',
    createdAt: '2026-09-04T03:00:00Z',
    updatedAt: '2026-09-04T03:00:00Z',
    versionNo: '0',
    createdByType: 'SYSTEM',
    createdById: null,
    updatedByType: 'SYS_USER',
    updatedById: '1001',
    ...overrides
  };
}

function profileResponse(overrides: Record<string, unknown> = {}) {
  return {
    ...templateResponse({ id: '7201', code: 'file-parse-small' }),
    ttlSeconds: '600',
    networkAllowed: false,
    backgroundProcessAllowed: false,
    enabled: true,
    ...overrides
  };
}

function providerRouteResponse(overrides: Record<string, unknown> = {}) {
  return {
    ...templateResponse({ id: '7301', code: 'file-parse-default' }),
    templateScope: 'GLOBAL',
    templateAppId: null,
    templateCode: 'file-parse-python',
    templateVersion: 1,
    templateDigest: 'sha256:' + 'a'.repeat(64),
    providerCode: 'cloud-function',
    protocolVersion: 'saasforge-cloud-function-v3',
    routeDigest: 'sha256:' + 'b'.repeat(64),
    routeSnapshot: '{"functionCode":"sandbox.protocol.dispatch"}',
    ...overrides
  };
}
