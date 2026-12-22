import { afterEach, expect, it, vi } from 'vitest';
import { listRoles, listOrgUnits, listEmployeeOrganizations } from './iamApi';
import { getAsyncJob } from './asyncJobApi';
import { getDataset } from './biApi';
import { listDocumentTemplates, createDocumentTemplate } from './documentTemplateApi';
import { clearAuthSession, setAuthSession } from './authSessionStorage';
import { pauseAuthenticatedRequests, StaleAuthSessionError } from './httpClient';
const invalidIds = [10, undefined, '0', '01', '-1', '1e3', ' 1 ', '9223372036854775808'];
const template = { id: '1', appId: '2', templateCode: 'doc', templateVersion: 'v1', templateName: 'Document', templateType: 'DOCX_TEXT', sourceType: 'FILE_ASSET', contentType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document', checksumSha256: 'abc', status: 'DRAFT', configPayload: {}, versionNo: '0', draftRevisionId: null, publishedRevisionId: null, currentFile: null, mappings: [] };
const job = { jobId: '301', tenantId: '10', jobType: 'scheduled-task', executionScope: 'PLATFORM', sourceAppId: null, payload: {}, maxAttempts: 3, triggerMode: 'SCHEDULED', priority: 0, status: 'SUCCEEDED', attempts: 1, progressPercent: 100, resultPayload: {}, createdAt: 'now', updatedAt: 'now', versionNo: '0', steps: [] };
const dataset = { datasetId: '1', code: 'dataset', name: 'Dataset', currentPublishedVersionId: null, description: null, enabled: true, createdBy: null, updatedBy: null, versionNo: '0' };
const role = { tenantId: '1', roleId: '2', roleCode: 'reader', roleName: 'Reader', userType: 'INTERNAL', status: 'ACTIVE', createdAt: 'now', updatedAt: 'now' };
const response = (data: unknown) => ({ ok: true, json: async () => ({ success: true, data }) });
afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });
for (const [name, valid, key, invoke] of [
  ['async job', job, 'jobId', () => getAsyncJob('301')],
  ['BI dataset', dataset, 'datasetId', () => getDataset('1')],
  ['document template', template, 'id', () => listDocumentTemplates()],
  ['IAM role', role, 'roleId', () => listRoles()]
] as const) {
  it(`${name} accepts its current complete DTO`, async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response(name === 'document template' || name === 'IAM role' ? [valid] : valid)));
    await expect(invoke()).resolves.toBeDefined();
  });
  it.each(invalidIds)(`${name} rejects noncanonical or missing internal ID %s`, async value => {
    const payload = { ...valid, [key]: value };
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response(name === 'document template' || name === 'IAM role' ? [payload] : payload)));
    await expect(invoke()).rejects.toThrow();
  });
}
it.each(['templateType', 'status'] as const)('requires declared template %s instead of guessing an active DOCX template', async field => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response([{ ...template, [field]: undefined }])));
  await expect(listDocumentTemplates()).rejects.toThrow();
});
it('rejects unknown template source types', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response([{ ...template, sourceType: 'FILE' }])));
  await expect(listDocumentTemplates()).rejects.toThrow();
});
it('rejects unknown field mapping types', async () => {
  const mapping = { id: '4', appId: '2', templateId: '1', mappingCode: 'mapping', mappingName: 'Mapping', status: 'DRAFT', versionNo: '0', definition: { fields: [{ targetField: 'name', sourcePath: 'name', type: 'UNKNOWN', required: false, defaultValue: null, transforms: [], onValue: null, offValue: null, invertBoolean: false }] } };
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response([{ ...template, mappings: [mapping] }])));
  await expect(listDocumentTemplates()).rejects.toThrow();
});
it('preserves bigint ID and zero optimistic version', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response([{ ...template, id: '9223372036854775807' }])));
  expect((await listDocumentTemplates())[0]).toMatchObject({ id: '9223372036854775807', versionNo: '0' });
});
it('shares the authenticated pause with multipart uploads and rejects a replaced session before sending', async () => {
  setAuthSession({ accessToken: 'old-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  const resume = pauseAuthenticatedRequests();
  const fetchMock = vi.fn().mockResolvedValue(response(template)); vi.stubGlobal('fetch', fetchMock);
  const pending = createDocumentTemplate({ templateCode: 'doc', templateVersion: 'v1', templateName: 'Document', templateType: 'DOCX_TEXT' }, new File(['doc'], 'doc.docx'));
  const assertion = expect(pending).rejects.toBeInstanceOf(StaleAuthSessionError);
  setAuthSession({ accessToken: 'new-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); resume();
  await assertion; expect(fetchMock).not.toHaveBeenCalled();
});

it('refreshes the complete session before a multipart upload and keeps the browser multipart boundary', async () => {
  setAuthSession({ accessToken: 'expired-token', accessTokenExpiresAt: '2000-01-01T00:00:00Z', refreshToken: 'old-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  const fetchMock = vi.fn(async (url: string) => response(url.endsWith('/auth/refresh') ? { status: 'AUTHENTICATED', tokenType: 'Bearer', accessToken: 'fresh-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fresh-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' } : template));
  vi.stubGlobal('fetch', fetchMock);
  await expect(createDocumentTemplate({ templateCode: 'doc', templateVersion: 'v1', templateName: 'Document', templateType: 'DOCX_TEXT' }, new File(['doc'], 'doc.docx'))).resolves.toMatchObject({ id: '1' });
  expect(fetchMock).toHaveBeenCalledTimes(2);
  const upload = (fetchMock.mock.calls[1] as unknown as [string, RequestInit])[1];
  expect(upload.body).toBeInstanceOf(FormData);
  expect(upload.headers).toMatchObject({ Authorization: 'Bearer fresh-token' });
  expect(new Headers(upload.headers).has('Content-Type')).toBe(false);
});

it('discards a multipart upload response arriving after tenant session replacement', async () => {
  setAuthSession({ accessToken: 'old-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'old-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  let resolveUpload!: (value: ReturnType<typeof response>) => void;
  const fetchMock = vi.fn(() => new Promise<ReturnType<typeof response>>(resolve => { resolveUpload = resolve; }));
  vi.stubGlobal('fetch', fetchMock);
  const pending = createDocumentTemplate({ templateCode: 'doc', templateVersion: 'v1', templateName: 'Document', templateType: 'DOCX_TEXT' }, new File(['doc'], 'doc.docx'));
  const assertion = expect(pending).rejects.toBeInstanceOf(StaleAuthSessionError);
  await vi.waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
  setAuthSession({ accessToken: 'new-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'new-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9002' });
  resolveUpload(response(template));
  await assertion;
});

it.each(['draftRevisionId', 'publishedRevisionId', 'currentFile'] as const)('requires nullable template field %s to be present', async field => {
  const incomplete: Record<string, unknown> = { ...template }; delete incomplete[field];
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response([incomplete])));
  await expect(listDocumentTemplates()).rejects.toThrow();
});
it('requires the current Long wire format for template file byte size', async () => {
  const file = { fileCode: 'FILE-1', filename: 'doc.docx', contentType: 'application/docx', sizeBytes: '12', checksumSha256: 'abc' };
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response([{ ...template, currentFile: file }])));
  expect((await listDocumentTemplates())[0].currentFile?.sizeBytes).toBe(12);
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response([{ ...template, currentFile: { ...file, sizeBytes: 12 } }])));
  await expect(listDocumentTemplates()).rejects.toThrow();
});

it.each(invalidIds)('rejects invalid organization leader user ID %s', async value => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response([{ tenantId: '1', orgId: '2', orgType: 'DEPARTMENT', status: 'ACTIVE', leader: { userId: value } }])));
  await expect(listOrgUnits()).rejects.toThrow();
});
it.each(invalidIds)('rejects invalid employee primary organization ID %s', async value => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({ items: [{ userId: '1', status: 'ACTIVE', organizationMemberships: [], primaryOrganization: { orgId: value } }], total: '1', pageNo: 1, pageSize: 20, totalPages: '1', hasNext: false })));
  await expect(listEmployeeOrganizations({ pageNo: 1, pageSize: 20 })).rejects.toThrow();
});
