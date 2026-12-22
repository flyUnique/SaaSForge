import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, setAuthSession } from './authSessionStorage';
import {
  activateAiUseCaseTemplate,
  activateAiUseCaseSharedTemplate,
  createAiUseCaseSharedDraft,
  saveAiUseCaseSharedDraft,
  createAiUseCaseTenantOverride,
  getAiUseCase,
  listAiModelProfiles,
  listAiUseCases,
  updateAiUseCaseModelProfile
} from './aiUseCaseApi';

describe('aiUseCaseApi', () => {
  afterEach(() => {
    clearAuthSession();
    vi.unstubAllGlobals();
  });

  it('uses explicit shared draft and activation contracts without authority overrides', async () => {
    const fetchMock = vi.fn().mockResolvedValue(response(detailResponse()));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    await createAiUseCaseSharedDraft('document-summary');
    await saveAiUseCaseSharedDraft('document-summary', {
      executionMode: 'SYNC', allowRawInput: false, modelProfileCode: 'registered-model',
      systemPromptTemplate: 'shared', userPromptTemplate: '{{text}}', variableSchemaJson: '{}',
      outputJsonSchema: '{}', temperature: '0.1', maxOutputTokens: 200,
      expectedUseCaseVersionNo: '9007199254740993', expectedTemplateVersionNo: '9007199254740995'
    });
    await activateAiUseCaseSharedTemplate('document-summary', 2, '9007199254740993', '9007199254740995');
    expect(fetchMock.mock.calls.map(call => call[0])).toEqual([
      '/api/v1/ai/use-cases/document-summary/shared-draft',
      '/api/v1/ai/use-cases/document-summary/shared-draft',
      '/api/v1/ai/use-cases/document-summary/shared-templates/2/activate'
    ]);
    const body = JSON.parse(fetchMock.mock.calls[1][1].body);
    expect(body.expectedTemplateVersionNo).toBe('9007199254740995');
    expect(body).not.toHaveProperty('appId');
    expect(body).not.toHaveProperty('tenantId');
  });

  it('lists use cases with trusted bearer context and no client authority fields', async () => {
    const fetchMock = vi.fn().mockResolvedValue(response([summaryResponse()]));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const items = await listAiUseCases();

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/ai/use-cases',
      expect.objectContaining({
        headers: expect.objectContaining({ Authorization: 'Bearer access-token' })
      })
    );
    expect(items).toEqual([
      {
        useCaseCode: 'document-summary',
        executionMode: 'SYNC',
        modelProfileCode: 'structured-default',
        activeTemplateVersion: 1,
        enabled: true,
        scope: 'APP_SHARED',
        hasTenantOverride: false
      }
    ]);
    expect(JSON.stringify(fetchMock.mock.calls[0]?.[1] ?? {})).not.toContain('tenantId');
    expect(JSON.stringify(fetchMock.mock.calls[0]?.[1] ?? {})).not.toContain('appId');
  });

  it('loads detail with string Long version numbers and creates a tenant override', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(response(detailResponse()))
      .mockResolvedValueOnce(response(detailResponse({
        tenantUseCase: snapshotResponse('3'),
        tenantTemplates: [templateResponse('DRAFT')]
      })));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const detail = await getAiUseCase('document-summary');
    expect(detail.sharedUseCase?.versionNo).toBe('1');
    expect(detail.sharedTemplates[0]?.versionNo).toBe('2');

    const overridden = await createAiUseCaseTenantOverride('document-summary');
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/ai/use-cases/document-summary/tenant-override',
      expect.objectContaining({ method: 'POST' })
    );
    expect(overridden.tenantUseCase?.versionNo).toBe('3');
    expect(overridden.tenantTemplates[0]?.status).toBe('DRAFT');
  });

  it('activates a tenant draft with optimistic version numbers', async () => {
    const fetchMock = vi.fn().mockResolvedValue(response(detailResponse({
      tenantUseCase: snapshotResponse('4'),
      tenantTemplates: [templateResponse('ACTIVE')]
    })));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const detail = await activateAiUseCaseTemplate('document-summary', 1, '3', '0');

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/ai/use-cases/document-summary/templates/1/activate',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({ expectedUseCaseVersionNo: '3', expectedTemplateVersionNo: '0' })
      })
    );
    expect(detail.tenantTemplates[0]?.status).toBe('ACTIVE');
  });

  it('lists model selection metadata without routing credentials', async () => {
    const fetchMock = vi.fn().mockResolvedValue(catalogResponse([
      { code: 'structured-default', providerCode: 'gateway', modelName: 'model-a', inputModalities: ['TEXT', 'IMAGE'], maxInputTokens: 16000, maxOutputTokens: 2000 }
    ]));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await expect(listAiModelProfiles()).resolves.toEqual([
      { code: 'structured-default', providerCode: 'gateway', modelName: 'model-a', inputModalities: ['TEXT', 'IMAGE'], maxInputTokens: 16000, maxOutputTokens: 2000 }
    ]);

    fetchMock.mockResolvedValueOnce(catalogResponse([
      { code: 'bad', providerCode: 'gateway', modelName: 'model-a', inputModalities: ['UNKNOWN'], maxInputTokens: 1, maxOutputTokens: 1 }
    ]));
    await expect(listAiModelProfiles()).rejects.toThrow('Invalid AI input modality');
  });

  it('loads later effective model pages without changing profile fields', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(response({ items: [
      { code: 'first', providerCode: 'gateway', modelName: 'one', inputModalities: ['TEXT'], maxInputTokens: 100, maxOutputTokens: 10 }
    ], total: '2', pageNo: 1, pageSize: 20, totalPages: '2', hasNext: true })).mockResolvedValueOnce(response({ items: [
      { code: 'later', providerCode: 'gateway', modelName: 'two', inputModalities: ['TEXT'], maxInputTokens: 100, maxOutputTokens: 10 }
    ], total: '2', pageNo: 2, pageSize: 20, totalPages: '2', hasNext: false }));
    vi.stubGlobal('fetch', fetchMock);
    expect((await listAiModelProfiles()).map(item => item.code)).toEqual(['first', 'later']);
    expect(fetchMock.mock.calls.map(call => call[0])).toEqual([
      '/api/v1/ai/model-profiles?pageNo=1&pageSize=20', '/api/v1/ai/model-profiles?pageNo=2&pageSize=20'
    ]);
  });

  it('saves a model selection with string version and no client scope or actor', async () => {
    const fetchMock = vi.fn().mockResolvedValue(response(detailResponse()));
    vi.stubGlobal('fetch', fetchMock);
    await updateAiUseCaseModelProfile('document/summary', 'alternate', '9007199254740993');
    expect(fetchMock).toHaveBeenCalledWith('/api/v1/ai/use-cases/document%2Fsummary/model-profile', expect.objectContaining({
      method: 'PUT', body: JSON.stringify({ modelProfileCode: 'alternate', expectedUseCaseVersionNo: '9007199254740993' })
    }));
  });

  it.each([0, -1, 1.5])('rejects an invalid catalog Token limit: %s', async maxOutputTokens => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(catalogResponse([
      { code: 'a', providerCode: 'gateway', modelName: 'model-a', inputModalities: ['TEXT'], maxInputTokens: 100, maxOutputTokens }
    ])));
    await expect(listAiModelProfiles()).rejects.toThrow('Invalid maxOutputTokens');
  });

  it.each([[], ['IMAGE'], ['TEXT', 'TEXT']].map(inputModalities => ({ inputModalities })))
    ('rejects invalid catalog input modalities: $inputModalities', async ({ inputModalities }) => {
      vi.stubGlobal('fetch', vi.fn().mockResolvedValue(catalogResponse([
        { code: 'a', providerCode: 'gateway', modelName: 'model-a', inputModalities, maxInputTokens: 100, maxOutputTokens: 100 }
      ])));
      await expect(listAiModelProfiles()).rejects.toThrow('Invalid AI input modalities');
    });
});

function response(data: unknown) {
  return {
    ok: true,
    json: async () => ({ success: true, data })
  };
}

function summaryResponse() {
  return {
    useCaseCode: 'document-summary',
    executionMode: 'SYNC',
    modelProfileCode: 'structured-default',
    activeTemplateVersion: 1,
    enabled: true,
    scope: 'APP_SHARED',
    hasTenantOverride: false
  };
}

function detailResponse(overrides: Record<string, unknown> = {}) {
  return {
    useCaseCode: 'document-summary',
    sharedUseCase: snapshotResponse('1'),
    tenantUseCase: null,
    sharedTemplates: [templateResponse('ACTIVE')],
    tenantTemplates: [],
    ...overrides
  };
}

function snapshotResponse(versionNo: string) {
  return {
    useCaseCode: 'document-summary',
    executionMode: 'SYNC',
    allowRawInput: false,
    modelProfileCode: 'structured-default',
    activeTemplateVersion: 1,
    enabled: true,
    versionNo,
    createdAt: '2026-08-31T15:00:00Z',
    updatedAt: '2026-08-31T15:00:00Z'
  };
}

function templateResponse(status: string) {
  return {
    templateVersion: 1,
    systemPromptTemplate: 'system',
    userPromptTemplate: 'user',
    variableSchemaJson: '{"type":"object"}',
    outputJsonSchema: '{"type":"object"}',
    temperature: '0.1',
    maxOutputTokens: 200,
    status,
    versionNo: '2',
    createdAt: '2026-08-31T15:00:00Z',
    updatedAt: '2026-08-31T15:00:00Z'
  };
}

function catalogResponse(items: unknown[]) {
  return response({ items, total: String(items.length), pageNo: 1, pageSize: 20, totalPages: items.length ? '1' : '0', hasNext: false });
}
