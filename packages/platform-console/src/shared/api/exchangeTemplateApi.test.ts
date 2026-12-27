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
  const receipt = {
    resourceType: 'TEMPLATE', resourceId: '9007199254740993', versionId: '9007199254740994',
    versionNo: 1, source: 'ONLINE', status: 'DRAFT', contentDigest: 'new-digest'
  };
  it('uses the accepted definition and digest even if a subsequent detail read would fail', async () => {
    const fetcher = server(receipt);
    const definition = { sheetName: '订单', headers: ['订单号', '金额'] };
    const saved = await api.updateExchangeTemplateDraft(receipt.versionId, 'old-digest', definition);
    expect(saved).toMatchObject({ definition, versionId: receipt.versionId, contentDigest: 'new-digest' });
    expect(fetcher).toHaveBeenCalledTimes(1);
    expect(JSON.parse(fetcher.mock.calls[0][1].body)).toEqual({ expectedContentDigest: 'old-digest', definition });
  });
  it.each([
    ['PENDING_REVIEW', api.submitExchangeTemplateVersion],
    ['PUBLISHED', api.approveExchangeTemplateVersion],
    ['REJECTED', (id: string) => api.rejectExchangeTemplateVersion(id, '调整表头')],
    ['ARCHIVED', api.archiveExchangeTemplateVersion]
  ] as const)('retains the %s decision without issuing another detail request', async (status, change) => {
    const fetcher = server({ ...receipt, status });
    await expect(change(receipt.versionId)).resolves.toMatchObject({ status, versionId: receipt.versionId });
    expect(fetcher).toHaveBeenCalledTimes(1);
  });
  it.each([{ resourceType: 'QUERY' }, { versionId: '11' }, { status: 'PUBLISHED' }])(
    'rejects a receipt unrelated to this save (%o)', async mismatch => {
      const fetcher = server({ ...receipt, ...mismatch });
      await expect(api.updateExchangeTemplateDraft(receipt.versionId, 'digest', {})).rejects.toThrow();
      expect(fetcher).toHaveBeenCalledTimes(1);
    }
  );
  it('rejects validation results for a different version', async () => {
    server({ versionId: '12', valid: true, validationStatus: 'VALID', contentDigest: 'other' });
    await expect(api.validateExchangeTemplateVersion(receipt.versionId)).rejects.toThrow();
  });
  it('rejects lossy numeric internal identifiers before making a request', async () => {
    const fetcher = server({});
    await expect(api.getExchangeTemplateVersion(Number('9007199254740993') as unknown as string)).rejects.toThrow();
    expect(fetcher).not.toHaveBeenCalled();
  });
});
