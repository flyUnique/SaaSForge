import { afterEach, describe, expect, it, vi } from 'vitest';
import { clearAuthSession } from './authSessionStorage';
import { createAiModel, listAiModels, listAiModelRevisions, listAiDeploymentDefaults, setAiModelEnabled, updateAiModel } from './aiModelApi';

const config = { code: 'managed', modelName: 'gateway-model', maxInputTokens: 16000, maxOutputTokens: 2000,
  inputModalities: ['TEXT', 'IMAGE'], imageInputTokenReserve: 1000, audioInputTokenReserve: 8192, enabled: true };
const model = { ...config, versionNo: '9007199254740993', createdAt: '2026-10-15T00:00:00Z', updatedAt: '2026-10-15T00:00:00Z' };
const response = (data: unknown) => ({ ok: true, json: async () => ({ success: true, data }) });
const page = (items: unknown[]) => ({ items, total: String(items.length), pageNo: 2, pageSize: 10, totalPages: '2', hasNext: false });
describe('AI model management API', () => {
  afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });
  it('queries managed models by server page and search and preserves Long version strings', async () => {
    const fetchMock = vi.fn().mockResolvedValue(response(page([model]))); vi.stubGlobal('fetch', fetchMock);
    expect((await listAiModels({ pageNo: 2, pageSize: 10, search: ' gateway ' })).items[0].versionNo).toBe('9007199254740993');
    expect(fetchMock.mock.calls[0][0]).toBe('/api/v1/ai/models?pageNo=2&pageSize=10&search=gateway');
  });
  it('sends model config and exact versions without client scope, actor or gateway settings', async () => {
    const fetchMock = vi.fn().mockResolvedValue(response(model)); vi.stubGlobal('fetch', fetchMock);
    await createAiModel(config as Parameters<typeof createAiModel>[0]);
    await updateAiModel('managed/model', { modelName: config.modelName, maxInputTokens: config.maxInputTokens, maxOutputTokens: config.maxOutputTokens,
      inputModalities: ['TEXT', 'IMAGE'], imageInputTokenReserve: 1000, audioInputTokenReserve: 8192, enabled: true, expectedVersionNo: model.versionNo });
    await setAiModelEnabled('managed/model', false, model.versionNo);
    await setAiModelEnabled('managed/model', true, model.versionNo);
    expect(fetchMock.mock.calls.map(call => [call[0], call[1].method])).toEqual([
      ['/api/v1/ai/models', 'POST'], ['/api/v1/ai/models/managed%2Fmodel', 'PUT'],
      ['/api/v1/ai/models/managed%2Fmodel/disable', 'POST'], ['/api/v1/ai/models/managed%2Fmodel/enable', 'POST']
    ]);
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual(config);
    expect(JSON.parse(fetchMock.mock.calls[2][1].body)).toEqual({ expectedVersionNo: '9007199254740993' });
  });
  it('reads immutable revisions and bounded deployment defaults separately', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(response(page([{ ...model, action: 'UPDATE', actorId: '9007199254740995', occurredAt: model.updatedAt }])))
      .mockResolvedValueOnce(response([{ code: 'deployment', providerCode: 'gateway', modelName: 'preset', inputModalities: ['TEXT'], maxInputTokens: 100, maxOutputTokens: 20,
        imageInputTokenReserve: 4096, audioInputTokenReserve: 8192 }])));
    expect((await listAiModelRevisions('managed', { pageNo: 2, pageSize: 10 })).items[0].actorId).toBe('9007199254740995');
    expect((await listAiDeploymentDefaults())[0].modelName).toBe('preset');
  });
  it.each([{ versionNo: 9007199254740992 }, { inputModalities: ['IMAGE'] }, { imageInputTokenReserve: -1 }, { code: '' }, { modelName: ' ' }])('rejects malformed managed records %j', async patch => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response(page([{ ...model, ...patch }]))));
    await expect(listAiModels()).rejects.toThrow();
  });
});
