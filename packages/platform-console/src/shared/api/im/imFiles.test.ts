import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { fixtures, id } from '../../../entities/im/fixtures.test-support';
import { parseDraft } from '../../../entities/im/messages';
import { clearAuthSession, setAuthSession } from '../authSessionStorage';
import { uploadImAttachment, findImDraftFiles, accessImAttachment, imAttachmentPart } from './imFiles';
const fileAsset = { fileCode: 'fixture-file', originalFilename: 'note.txt', contentType: 'text/plain', extension: 'txt', sizeBytes: '5', checksumSha256: null, uploadMode: 'DIRECT', status: 'AVAILABLE', sensitivityLevel: 'INTERNAL', uploadExpiresAt: null, createdAt: '2026-09-09 09:02:03', updatedAt: '2026-09-09 09:02:03' };
beforeEach(() => { setAuthSession({ accessToken: 'fixture', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); });
afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });
it('uses exact authorized draft binding for upload, lost-response lookup and access without fetching external URLs', async () => {
  const draft = parseDraft(fixtures.draft); const requests: Array<{ url: string; body?: BodyInit | null }> = [];
  vi.stubGlobal('fetch', (url: string, init: RequestInit) => {
    requests.push({ url, body: init.body });
    const data = url.includes('direct-upload') ? fileAsset : url.includes('access-urls') ? { fileCode: 'fixture-file', action: 'PREVIEW', url: 'https://downloads.example.test/file', method: 'GET', headers: {}, expiresAt: '2026-09-09 09:02:03', contentType: 'text/plain', filename: 'note.txt' } : [fileAsset];
    return Promise.resolve(new Response(JSON.stringify({ success: true, data })));
  });
  const uploaded = await uploadImAttachment(draft, new File(['hello'], 'note.txt', { type: 'text/plain' }));
  expect(uploaded.sizeBytes).toBe(5);
  const form = requests[0].body as FormData;
  expect([form.get('bizType'), form.get('bizId'), form.get('bizRole'), form.get('filePurpose'), form.get('visibility')]).toEqual(['IM_ATTACHMENT_DRAFT', id, 'IM_ATTACHMENT', 'IM_ATTACHMENT', 'INTERNAL']);
  const files = await findImDraftFiles(draft);
  const part = imAttachmentPart(draft, files[0]);
  expect(part).toMatchObject({ kind: 'ATTACHMENT', fileCode: 'fixture-file', fileId: null, bizType: 'IM_ATTACHMENT_DRAFT', bizId: id });
  const access = await accessImAttachment(part, 'PREVIEW');
  expect(access.url).toBe('https://downloads.example.test/file');
  expect(requests.map((r) => r.url)).toEqual(['/api/v1/files/direct-upload', `/api/v1/files?bizType=IM_ATTACHMENT_DRAFT&bizId=${id}&bizRole=IM_ATTACHMENT`, '/api/v1/files/fixture-file/access-urls']);
  expect(JSON.parse(requests[2].body as string)).toEqual({ action: 'PREVIEW', bizType: 'IM_ATTACHMENT_DRAFT', bizId: id });
});
