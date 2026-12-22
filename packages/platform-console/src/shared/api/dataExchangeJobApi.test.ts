import { afterEach, describe, expect, it, vi } from 'vitest';
import { clearAuthSession, setAuthSession } from './authSessionStorage';
import * as api from './dataExchangeJobApi';
const job = { jobId: '9007199254740993', jobType: 'data_exchange_import', bizType: 'data_exchange_template_version', bizId: '9007199254740994',
  status: 'WAITING_INPUT', progressPercent: 0, progressDescription: 'waiting for import source', steps: [], statistics: {}, lastError: null };
afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });
function server(value: unknown) { const fetcher = vi.fn().mockResolvedValue(new Response(JSON.stringify({ success: true, data: value }), { status: 200 })); vi.stubGlobal('fetch', fetcher); setAuthSession({ accessToken: 'token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); return fetcher; }
describe('exchange job API contract', () => {
  it('preserves job and template IDs beyond JavaScript numeric precision', async () => {
    const fetcher = server(job);
    expect(await api.createExchangeImportJob('9007199254740994', 'stable-request')).toMatchObject({ jobId: '9007199254740993' });
    const [, init] = fetcher.mock.calls[0];
    expect(JSON.parse(init.body)).toEqual({ templateVersionId: '9007199254740994', idempotencyKey: 'stable-request' });
  });
  it('uses the bound source endpoint for replacement without accepting client actor or scope', async () => {
    const fetcher = server({ fileCode: 'source' });
    const file = new File(['xlsx'], 'source.xlsx', { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' });
    await api.uploadExchangeImportSource(job.jobId, file);
    expect(fetcher.mock.calls[0][0]).toContain(`/data-exchange/import-jobs/${job.jobId}/source`);
    expect([...fetcher.mock.calls[0][1].body.keys()]).toEqual(['file']);
  });
  it.each([{ ...job, jobId: Number('9007199254740993') }, { ...job, status: 'UNKNOWN' }, { ...job, progressPercent: 101 }])('rejects invalid current response contract', async value => {
    server(value);
    await expect(api.getExchangeJob(job.jobId)).rejects.toThrow();
  });
});
