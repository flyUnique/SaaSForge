import { afterEach, expect, it, vi } from 'vitest';
import { getInstallation, installRelease, preflightInstallation } from './metadataReleaseApi';
const max = '9223372036854775807';
const installation = { installationId: '701', bundleId: '702', state: 'RECEIVED', planRevision: '0', bindingSetDigest: 'a'.repeat(64), contentDigest: 'b'.repeat(64), versionNo: max };
const preflight = { state: 'READY_TO_INSTALL', planRevision: max, planDigest: 'a'.repeat(64), validationReport: { issues: [], evidenceDigest: 'b'.repeat(64) } };
const reply = (data: unknown) => new Response(JSON.stringify({ success: true, data }));
afterEach(() => { vi.unstubAllGlobals(); });
it('keeps zero and MAX_LONG plan revisions as canonical strings', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(reply(installation)).mockResolvedValueOnce(reply({ ...installation, planRevision: max })).mockResolvedValueOnce(reply(preflight)));
  expect((await getInstallation('701')).planRevision).toBe('0');
  expect((await getInstallation('701')).planRevision).toBe(max);
  expect((await preflightInstallation('701')).planRevision).toBe(max);
});
it('sends MAX_LONG plan revision without numeric conversion', async () => {
  const fetcher = vi.fn().mockResolvedValue(reply({ jobId: '703', installationId: '701', status: 'PENDING' }));
  vi.stubGlobal('fetch', fetcher);
  await installRelease('701', max, 'install-max');
  expect(JSON.parse(fetcher.mock.calls[0][1].body)).toEqual({ planRevision: max, idempotencyKey: 'install-max' });
});
it.each([1, undefined, '01', '9223372036854775808'])('rejects malformed plan revision %j from wire and install command', async planRevision => {
  const fetcher = vi.fn().mockResolvedValue(reply({ ...installation, planRevision }));
  vi.stubGlobal('fetch', fetcher);
  await expect(getInstallation('701')).rejects.toThrow();
  fetcher.mockClear();
  await expect(installRelease('701', planRevision as never)).rejects.toThrow();
  expect(fetcher).not.toHaveBeenCalled();
});
it('rejects zero installation revision while retaining zero before preflight', async () => {
  const fetcher = vi.fn(); vi.stubGlobal('fetch', fetcher);
  await expect(installRelease('701', '0')).rejects.toThrow();
  expect(fetcher).not.toHaveBeenCalled();
});
