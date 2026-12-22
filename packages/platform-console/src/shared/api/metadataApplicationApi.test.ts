import { afterEach, describe, expect, it, vi } from 'vitest';
import { applyMetadataApplication, listMetadataApplications, previewMetadataApplication, previewMetadataApplicationRevert, revertMetadataApplication } from './metadataApplicationApi';

const id = '2104453725610373123';
const digest = 'a'.repeat(64);
const owner = { scope: 'APP', appId: id, tenantId: null };
const key = { resourceType: 'REPORT_VERSION', resourceCode: 'sales', owner };
const head = { kind: 'EXISTING', key, resourceId: id, rowRevision: { kind: 'COUNTER', value: '0' }, stateJson: '{}', stateDigest: digest };
const item = { ...key, installedVersionId: id, action: 'PUBLISH', expectedHead: head,
  semanticDigest: digest, dependenciesDigest: digest, bindingDigest: null, findings: [], runtimeImpact: { status: 'UNAVAILABLE', effects: [] } };
const preview = { schemaVersion: 2, previewId: id, installationId: id, operation: 'APPLY', revertsApplicationId: null, digest,
  expiresAt: '2026-09-28T15:00:00Z', items: [item], reverts: [], routeVersions: [{ identity: { ...owner, resourceType: 'REPORT_VERSION', resourceKey: 'sales' }, versionNo: '2' }] };
const source = { key: { resourceType: 'REPORT_VERSION', resourceCode: 'sales', metadataScope: 'APP', appCode: 'target', tenantCode: null }, originDomain: 'source', version: '1', portableDigest: digest };
const receipt = { applicationId: id, installationId: id, operation: 'APPLY', revertsApplicationId: null, requestDigest: digest,
  appliedAt: '2026-09-28T14:55:00Z', appliedBy: id, reason: '验收通过', items: [{ plan: item, before: head,
    after: { ...head, rowRevision: { kind: 'COUNTER', value: '1' } },
    nativeVersion: { key, source, resourceId: id, versionId: id, revision: { kind: 'COUNTER', value: '1' },
      contentDigest: digest, dependenciesDigest: digest, bindingDigest: null } }] };
const history = { ...receipt, schemaVersion: 2, current: receipt };
const reply = (data: unknown) => new Response(JSON.stringify({ success: true, data }), { status: 200 });
afterEach(() => { vi.unstubAllGlobals(); });

describe('formal application API', () => {
  it.each([
    { scope: 'APP', appId: '1', tenantId: null },
    { scope: 'APP', appId: '2', tenantId: null },
    { scope: 'TENANT', appId: '1', tenantId: '3' },
    { scope: 'TENANT', appId: '2', tenantId: '4' },
    { scope: 'GLOBAL', appId: null, tenantId: null }
  ])('preserves the complete route root snapshot %j including absent policy version zero', async scope => {
    const routeVersions = [{ identity: { ...scope, resourceType: 'REPORT_VERSION', resourceKey: 'sales' }, versionNo: '0' }];
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ ...preview, routeVersions })));
    expect((await previewMetadataApplication(id)).routeVersions).toEqual(routeVersions);
  });
  it('rejects the removed rollout snapshot response', async () => {
    const { routeVersions: removed, ...base } = preview;
    void removed;
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ ...base, rollouts: [{ rolloutId: id, versionNo: '1' }] })));
    await expect(previewMetadataApplication(id)).rejects.toThrow();
  });
  it('reads exact Long IDs and zero revisions without BigInt browser support', async () => {
    vi.stubGlobal('BigInt', undefined);
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ ...preview, previewId: '9223372036854775807',
      routeVersions: [{ identity: { ...owner, resourceType: 'REPORT_VERSION', resourceKey: 'sales' }, versionNo: '9223372036854775807' }] })));
    const result = await previewMetadataApplication(id);
    expect(result.previewId).toBe('9223372036854775807');
    expect(result.items[0].expectedHead).toMatchObject({ rowRevision: { kind: 'COUNTER', value: '0' } });
    expect(result.routeVersions[0].versionNo).toBe('9223372036854775807');
  });

  it.each(['0', '9223372036854775807'])('keeps history total %s exact without BigInt browser support', async (total) => {
    vi.stubGlobal('BigInt', undefined);
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ items: [], total, pageNo: 1, pageSize: 10 })));
    expect((await listMetadataApplications(id)).total).toBe(total);
  });

  it.each(['01', '-1', '1e3', '9223372036854775808', '99999999999999999999'])('rejects invalid history total %s', async (total) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ items: [], total, pageNo: 1, pageSize: 10 })));
    await expect(listMetadataApplications(id)).rejects.toThrow('正式应用响应或请求无效');
  });

  it('still rejects zero as an internal ID', async () => {
    const fetcher = vi.fn();
    vi.stubGlobal('fetch', fetcher);
    await expect(previewMetadataApplication('0')).rejects.toThrow('正式应用响应或请求无效');
    expect(fetcher).not.toHaveBeenCalled();
  });

  it('keeps IDs and revisions lossless and serializes only the confirmed command', async () => {
    const fetcher = vi.fn().mockResolvedValueOnce(reply(preview)).mockResolvedValueOnce(reply(receipt));
    vi.stubGlobal('fetch', fetcher);
    expect((await previewMetadataApplication(id)).items[0].expectedHead).toMatchObject({ kind: 'EXISTING', resourceId: id });
    const input = { previewId: id, digest, idempotencyKey: 'same-attempt', reason: '验收通过', confirmedReplacements: [] };
    expect((await applyMetadataApplication(id, { ...input, actorId: '1' } as typeof input)).appliedBy).toBe(id);
    expect(fetcher.mock.calls[1][0]).toBe(`/api/v1/metadata-releases/installations/${id}/applications`);
    expect(JSON.parse(fetcher.mock.calls[1][1].body)).toEqual(input);
  });
  it.each([
    { ...history, schemaVersion: 1, current: null, executable: false, historicalSnapshot: '{}' },
    { ...history, current: undefined },
    { ...history, executable: true },
    { ...history, historicalSnapshot: '{}' }
  ])('rejects removed history schemas and missing current receipt %j', async entry => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ items: [entry], total: '1', pageNo: 1, pageSize: 10 })));
    await expect(listMetadataApplications(id)).rejects.toThrow('正式应用响应或请求无效');
  });

  it('pages server history and supports the separate revert preview and confirmation', async () => {
    const fetcher = vi.fn().mockResolvedValueOnce(reply({ items: [history], total: '21', pageNo: 2, pageSize: 20 }))
      .mockResolvedValueOnce(reply({ ...preview, operation: 'REVERT', revertsApplicationId: id, items: [], reverts: [] }))
      .mockResolvedValueOnce(reply({ ...receipt, operation: 'REVERT', revertsApplicationId: id }));
    vi.stubGlobal('fetch', fetcher);
    expect((await listMetadataApplications(id, 2, 20, 'retry key')).total).toBe('21');
    expect(fetcher.mock.calls[0][0]).toContain('idempotencyKey=retry+key');
    expect((await previewMetadataApplicationRevert(id)).operation).toBe('REVERT');
    expect((await revertMetadataApplication(id, { previewId: id, digest, idempotencyKey: 'revert', reason: '恢复', confirmedReplacements: [] })).revertsApplicationId).toBe(id);
  });
  it('rejects numeric IDs, unknown actions and malformed digests without silently coercing', async () => {
    const fetcher = vi.fn().mockResolvedValueOnce(reply({ ...preview, previewId: Number(id) }))
      .mockResolvedValueOnce(reply({ ...preview, items: [{ ...item, action: 'ENABLE_ALL' }] }))
      .mockResolvedValueOnce(reply({ ...preview, digest: 'bad' }));
    vi.stubGlobal('fetch', fetcher);
    await expect(previewMetadataApplication(id)).rejects.toThrow();
    await expect(previewMetadataApplication(id)).rejects.toThrow();
    await expect(previewMetadataApplication(id)).rejects.toThrow();
    await expect(listMetadataApplications(id, 1, 101)).rejects.toThrow();
    expect(fetcher).toHaveBeenCalledTimes(3);
  });
});
