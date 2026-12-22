import { afterEach, describe, expect, it, vi } from 'vitest';
import { clearAuthSession, setAuthSession } from './authSessionStorage';
import { requestJson, StaleAuthSessionError } from './httpClient';
import { loadModelCatalogPages } from './modelCatalogPages';
vi.mock('./httpClient', async () => ({ ...await vi.importActual<object>('./httpClient'), requestJson: vi.fn() }));
const page = (items: unknown[], patch = {}) => ({ items, total: '2', pageNo: 1, pageSize: 20, totalPages: '2', hasNext: true, ...patch });
const identity = (value: unknown) => value as { code: string };
afterEach(() => { clearAuthSession(); vi.resetAllMocks(); });
describe('model selection pagination boundary', () => {
  it.each([{ pageNo: 2 }, { items: [] }, { pageSize: 100 }, { totalPages: '1' }])('rejects a non-progressing response %j', async patch => {
    vi.mocked(requestJson).mockResolvedValue(page([{ code: 'a' }], patch));
    await expect(loadModelCatalogPages('/models', identity)).rejects.toThrow('Invalid model catalog page');
  });
  it('rejects repeated codes instead of producing duplicate model choices', async () => {
    vi.mocked(requestJson).mockResolvedValueOnce(page([{ code: 'a' }])).mockResolvedValueOnce(page([{ code: 'a' }], { pageNo: 2, hasNext: false }));
    await expect(loadModelCatalogPages('/models', identity)).rejects.toThrow('Invalid model catalog page');
  });
  it('discards the whole directory if the trusted session changes between pages', async () => {
    vi.mocked(requestJson).mockResolvedValueOnce(page([{ code: 'app-a' }])).mockImplementationOnce(async () => {
      setAuthSession({ accessToken: 'new-access', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '2' });
      return page([{ code: 'app-b' }], { pageNo: 2, hasNext: false });
    });
    await expect(loadModelCatalogPages('/models', identity)).rejects.toBeInstanceOf(StaleAuthSessionError);
  });
});
