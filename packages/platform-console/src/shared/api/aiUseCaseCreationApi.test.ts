import { afterEach, describe, expect, it, vi } from 'vitest';
import * as api from './aiUseCaseApi';
import { clearAuthSession, setAuthSession } from './authSessionStorage';

describe('ordinary AI first creation API', () => {
  afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });
  it.each(['APP', 'TENANT'] as const)('creates the first %s draft with the full explicit contract and no authority fields', async ownerScope => {
    const snapshot = { useCaseCode: 'brand-new', executionMode: 'SYNC', allowRawInput: false, modelProfileCode: 'registered',
      activeTemplateVersion: 1, enabled: true, versionNo: '9007199254740993', createdAt: '2026-10-08T03:00:00Z', updatedAt: '2026-10-08T03:00:00Z' };
    const template = { templateVersion: 1, systemPromptTemplate: 'System {{name}}', userPromptTemplate: 'Input {{name}}',
      variableSchemaJson: '{"type":"object"}', outputJsonSchema: '{"type":"object"}', temperature: '0.123456789012345678',
      maxOutputTokens: 777, status: 'DRAFT', versionNo: '9007199254740995', createdAt: snapshot.createdAt, updatedAt: snapshot.updatedAt };
    const fetchMock = vi.fn().mockResolvedValue({ ok: true, status: 200, json: async () => ({ success: true, code: 'SUCCESS', data: {
      useCaseCode: 'brand-new', sharedUseCase: ownerScope === 'APP' ? snapshot : null,
      tenantUseCase: ownerScope === 'TENANT' ? snapshot : null,
      sharedTemplates: ownerScope === 'APP' ? [template] : [], tenantTemplates: ownerScope === 'TENANT' ? [template] : []
    } }) });
    vi.stubGlobal('fetch', fetchMock); setAuthSession({ accessToken: 'trusted-session', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const create = (api as unknown as Record<string, (body: unknown) => Promise<{ sharedUseCase?: { versionNo: string }; tenantUseCase?: { versionNo: string } }>>).createAiUseCase;
    expect(create).toBeTypeOf('function');
    const payload = { ownerScope, useCaseCode: 'brand-new', executionMode: 'SYNC', allowRawInput: false,
      modelProfileCode: 'registered', systemPromptTemplate: 'System {{name}}', userPromptTemplate: 'Input {{name}}',
      variableSchemaJson: '{"type":"object"}', outputJsonSchema: '{"type":"object"}', temperature: '0.123456789012345678', maxOutputTokens: 777 };
    const detail = await create(payload);
    expect(fetchMock).toHaveBeenCalledWith('/api/v1/ai/use-cases', expect.objectContaining({ method: 'POST', body: JSON.stringify(payload),
      headers: expect.objectContaining({ Authorization: 'Bearer trusted-session' }) }));
    expect(ownerScope === 'APP' ? detail.sharedUseCase?.versionNo : detail.tenantUseCase?.versionNo).toBe('9007199254740993');
    const body = JSON.parse(fetchMock.mock.calls[0][1].body);
    for (const key of ['appId', 'tenantId', 'createdBy', 'updatedBy', 'actorId']) expect(body).not.toHaveProperty(key);
  });
});
