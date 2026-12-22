import { afterEach, describe, expect, it, vi } from 'vitest';
import { clearAuthSession, setAuthSession } from './authSessionStorage';
import * as api from './exchangeTemplateApi';

afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });
function server(value: unknown) {
  const fetcher = vi.fn().mockResolvedValue(new Response(JSON.stringify({ success: true, data: value }), { status: 200 }));
  vi.stubGlobal('fetch', fetcher); setAuthSession({ accessToken: 'token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); return fetcher;
}
describe('exchange template management contract', () => {
  it('retains an accepted draft without another read that could turn success into a repeated create', async () => {
    const fetcher = server({ resourceType: 'TEMPLATE', resourceId: '9007199254740993', versionId: '9007199254740994',
      versionNo: 1, source: 'ONLINE', status: 'DRAFT', contentDigest: 'actual-digest' });
    const input: api.CreateExchangeTemplateVersion = { processingMode: 'DIRECT_WRITE', queryVersionId: '9007199254740995',
      definition: {}, maxRows: 1000, timeoutSeconds: 60 };
    expect(await api.createExchangeTemplateVersion('9007199254740993', input)).toMatchObject({
      ...input, versionId: '9007199254740994', contentDigest: 'actual-digest' });
    expect(fetcher).toHaveBeenCalledTimes(1);
    expect(fetcher.mock.calls[0][0]).toContain('/templates/9007199254740993/versions');
  });
  it('sends the current digest and bound file reference without client scope or actor fields', async () => {
    const fetcher = server({ versionId: '9007199254740994', valid: true, validationStatus: 'VALID',
      templateFileCode: 'sealed-workbook', contentDigest: 'sealed-digest' });
    expect(await api.uploadExchangeTemplateWorkbook('9007199254740994', 'draft-digest', 'uploaded-workbook'))
      .toMatchObject({ templateFileCode: 'sealed-workbook', contentDigest: 'sealed-digest' });
    expect(fetcher.mock.calls[0][1].method).toBe('PUT');
    expect(JSON.parse(fetcher.mock.calls[0][1].body)).toEqual({ expectedContentDigest: 'draft-digest', fileCode: 'uploaded-workbook' });
  });
  it('rejects lossy numeric internal identifiers before making a request', async () => {
    const fetcher = server({});
    await expect(api.getExchangeTemplateVersion(Number('9007199254740993') as unknown as string)).rejects.toThrow();
    expect(fetcher).not.toHaveBeenCalled();
  });
});
