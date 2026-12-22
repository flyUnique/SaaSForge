import { afterEach, expect, it, vi } from 'vitest';
import { clearAuthSession, setAuthSession } from './authSessionStorage';
import { listAgentCapabilityPublicationTargets, stageAgentCapability } from './agentCapabilityPublicationApi';

afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });
it('loads the supported native targets and preserves the staged resource identity and Long token', async () => {
  const fetch = vi.fn().mockResolvedValueOnce(reply(['LOCAL_TRUSTED'])).mockResolvedValueOnce(reply({
    metadataScope: 'APP', capabilityCode: 'registered.tool', versionId: '9007199254740993', capabilityVersion: 2,
    versionNo: '9007199254740994', lifecycle: 'STAGED', contentHash: 'hash'
  }));
  vi.stubGlobal('fetch', fetch); setAuthSession({ accessToken: 'test', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  expect(await listAgentCapabilityPublicationTargets()).toEqual(['LOCAL_TRUSTED']);
  const result = await stageAgentCapability({ metadataScope: 'APP', code: 'registered.tool', name: 'Registered', version: 2,
    specification: { executionTarget: 'LOCAL_TRUSTED', inputSchema: {}, outputSchema: {}, dataClassification: 'INTERNAL',
      requiredPermissions: [], allowedPrincipalTypes: ['SYS_USER'], allowedAuthenticationMethods: ['BEARER'],
      audiences: ['agent-runtime'], riskLevel: 'READ_ONLY', minimumApprovalMode: 'NONE', idempotencyMode: 'IDEMPOTENT',
      timeoutMillis: '1000', maxInputBytes: '4096', maxOutputBytes: '4096', retryPolicyPayload: {}, costModelPayload: {} }
  });
  expect(result.versionId).toBe('9007199254740993');
  expect(result.versionNo).toBe('9007199254740994');
  expect(fetch.mock.calls[1][0]).toBe('/api/v1/agent-capabilities/versions/stage');
  expect(JSON.parse(fetch.mock.calls[1][1].body)).not.toHaveProperty('createdBy');
});
it('rejects unrecognized execution targets', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply(['UNKNOWN_TARGET'])));
  setAuthSession({ accessToken: 'test', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  await expect(listAgentCapabilityPublicationTargets()).rejects.toThrow();
});
function reply(data: unknown) { return new Response(JSON.stringify({ success: true, data }), { status: 200, headers: { 'Content-Type': 'application/json' } }); }
