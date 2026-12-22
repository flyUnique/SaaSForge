import { afterEach, describe, expect, it, vi } from 'vitest';
import { decideExchangeInstallationCandidate, listExchangeInstallationCandidates, submitExchangeInstallationCandidate } from './exchangeInstallationReviewApi';
import { getInstallation } from './metadataReleaseApi';

const installationId = '2104453725610373123';
const versionId = '2104453725610373133';
const digest = 'a'.repeat(64);
const candidate = { versionId, resourceId: '2104453725610373132', resourceType: 'EXCHANGE_QUERY_VERSION', resourceCode: 'target-query',
  owner: { scope: 'TENANT', appId: '11', tenantId: '9' }, subjectDigest: digest, contentDigest: digest, bindingDigest: digest,
  inputJson: '{"sql":"select id from sample"}', createdBy: '701', lastEditedBy: '702', createdAt: '2026-10-07T04:00:00Z',
  review: { state: 'NOT_SUBMITTED', submittedBy: null, submittedAt: null, reviewedBy: null, reviewedAt: null, authority: null, reason: null },
  validationState: 'VALID', validationExpiresAt: '2099-10-07T04:10:00Z', canSubmit: true, canReview: false, canOverride: false };
const reply = (data: unknown) => new Response(JSON.stringify({ success: true, data }), { status: 200 });
afterEach(() => { vi.unstubAllGlobals(); });

describe('Exchange installation candidate API', () => {
  it.each(['APPROVAL_REQUIRED', 'CHECK_REQUIRED', 'PREVIEW_REQUIRED'])('reads the real backend preparation gate %s', async (state) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ installationId, bundleId: versionId, state, planRevision: '3',
      contentDigest: digest, bindingSetDigest: digest, versionNo: '1' })));
    expect((await getInstallation(installationId)).state).toBe(state);
  });
  it('keeps native IDs exact and pages the actual installation candidates', async () => {
    const fetcher = vi.fn().mockResolvedValue(reply({ installationId, items: [candidate], total: '21', pageNo: 2, pageSize: 10 }));
    vi.stubGlobal('fetch', fetcher);
    const result = await listExchangeInstallationCandidates(installationId, 2, 10);
    expect(result.items[0].versionId).toBe(versionId);
    expect(result.items[0].owner.tenantId).toBe('9');
    expect(fetcher.mock.calls[0][0]).toBe(`/api/v1/metadata-releases/installations/${installationId}/exchange-candidates?pageNo=2&pageSize=10`);
  });

  it('sends exact subject and decision without client actors or ownership', async () => {
    const fetcher = vi.fn().mockResolvedValueOnce(reply({ ...candidate, review: { ...candidate.review, state: 'PENDING', submittedBy: '703', submittedAt: '2026-10-07T04:01:00Z' } }))
      .mockResolvedValueOnce(reply({ ...candidate, review: { state: 'APPROVED', submittedBy: '703', submittedAt: '2026-10-07T04:01:00Z', reviewedBy: '704', reviewedAt: '2026-10-07T04:02:00Z', authority: 'ORDINARY' } }));
    vi.stubGlobal('fetch', fetcher);
    await submitExchangeInstallationCandidate(installationId, versionId, digest);
    const command = { subjectDigest: digest, outcome: 'APPROVED' as const, superAdministratorOverride: false, reason: '已核对目标 SQL' };
    await decideExchangeInstallationCandidate(installationId, versionId, { ...command, reviewedBy: '1' } as typeof command);
    expect(JSON.parse(fetcher.mock.calls[0][1].body)).toEqual({ subjectDigest: digest });
    expect(JSON.parse(fetcher.mock.calls[1][1].body)).toEqual(command);
    expect(fetcher.mock.calls[1][0]).toContain(`/${versionId}/decisions`);
  });

  it('rejects numeric native IDs, foreign installation replies and invalid subject before mutation', async () => {
    const fetcher = vi.fn().mockResolvedValueOnce(reply({ installationId, items: [{ ...candidate, versionId: Number(versionId) }], total: '1', pageNo: 1, pageSize: 10 }))
      .mockResolvedValueOnce(reply({ installationId: '999', items: [], total: '0', pageNo: 1, pageSize: 10 }));
    vi.stubGlobal('fetch', fetcher);
    await expect(listExchangeInstallationCandidates(installationId)).rejects.toThrow();
    await expect(listExchangeInstallationCandidates(installationId)).rejects.toThrow();
    await expect(submitExchangeInstallationCandidate(installationId, versionId, 'bad')).rejects.toThrow();
    expect(fetcher).toHaveBeenCalledTimes(2);
  });

  it('does not treat a different subject or unrecorded decision as successful approval', async () => {
    const fetcher = vi.fn().mockImplementation(async () => reply(candidate));
    vi.stubGlobal('fetch', fetcher);
    await expect(decideExchangeInstallationCandidate(installationId, versionId, { subjectDigest: digest,
      outcome: 'APPROVED', superAdministratorOverride: false })).rejects.toThrow('安装候选审核响应或请求无效');
    await expect(submitExchangeInstallationCandidate(installationId, versionId, 'b'.repeat(64))).rejects.toThrow('安装候选审核响应或请求无效');
  });
});
