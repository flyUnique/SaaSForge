import { afterEach, expect, it, vi } from 'vitest';

import { installRelease } from './metadataReleaseApi';

afterEach(() => { vi.unstubAllGlobals(); });

it.each(['PENDING', 'RUNNING', 'WAITING_RETRY', 'WAITING_INPUT', 'WAITING_CALLBACK', 'SUCCEEDED', 'FAILED', 'CANCELLED', 'TIMEOUT'])('accepts current installation job status %s', async status => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify({ success: true, data: { jobId: '703', installationId: '701', status } }))));
  expect((await installRelease('701', '1', 'install-status')).status).toBe(status);
});

it.each(['UNKNOWN', 1, undefined, ['PENDING']])('rejects malformed installation job status %j', async status => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify({ success: true, data: { jobId: '703', installationId: '701', status } }))));
  await expect(installRelease('701', '1', 'install-status')).rejects.toThrow();
});
