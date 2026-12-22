import { afterEach, describe, expect, it, vi } from 'vitest';
import { listMetadataApplications, previewMetadataApplication, previewMetadataApplicationRevert } from './metadataApplicationApi';

const id = '9007199254740995';
const sha = 'a'.repeat(64);
const owner = { scope: 'TENANT', appId: id, tenantId: '9007199254740997' };
const key = { resourceType: 'AGENT_POLICY', resourceCode: 'runtime-policy', owner };
const revision = { kind: 'STATE_DIGEST', value: sha };
const stateJson = '{"projectionDigest":"' + sha + '"}';
const head = { kind: 'NAMESPACE', key, revision, stateJson, stateDigest: sha };
const item = { ...key, installedVersionId: null, action: 'PUBLISH', expectedHead: head,
  semanticDigest: sha, dependenciesDigest: sha, bindingDigest: null, findings: [], runtimeImpact: { status: 'UNAVAILABLE', effects: [] } };
const preview = { schemaVersion: 2, previewId: id, installationId: id, operation: 'APPLY', revertsApplicationId: null,
  digest: sha, expiresAt: '2026-10-07T00:00:00Z', items: [item], reverts: [], routeVersions: [] };
const reply = (data: unknown) => new Response(JSON.stringify({ success: true, code: 'SUCCESS', data }), { headers: { 'Content-Type': 'application/json' } });
afterEach(() => { vi.unstubAllGlobals(); });

describe('current metadata application contract', () => {
  it.each([
    head,
    { kind: 'ABSENT', key },
    { kind: 'SCOPED_ABSENT', key, scopeRevision: revision, stateJson, stateDigest: sha },
    { kind: 'EXISTING', key, resourceId: id, rowRevision: { kind: 'COUNTER', value: '9223372036854775807' }, stateJson, stateDigest: sha }
  ])('reads exact owned %j without manufacturing a native version', async (expectedHead) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ ...preview, items: [{ ...item, expectedHead }] })));
    const result = await previewMetadataApplication(id);
    expect(result.items[0].expectedHead).toEqual(expectedHead);
    expect(result.items[0].installedVersionId).toBeUndefined();
    expect(result.items[0].owner).toEqual(owner);
  });
  it.each([
    { ...head, kind: 'UNKNOWN' },
    { ...head, revision: { kind: 'COUNTER', value: 1 } },
    { ...head, key: { ...key, owner: { ...owner, appId: Number(id) } } },
    { ...head, key: { ...key, owner: { scope: 'GLOBAL', appId: id, tenantId: null } } },
    { ...head, stateJson: '[]' },
    { resourceId: id, versionNo: '0', draftDigest: sha, enabled: true }
  ])('rejects malformed or historical head %j', async (expectedHead) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ ...preview, items: [{ ...item, expectedHead }] })));
    await expect(previewMetadataApplication(id)).rejects.toThrow();
  });
  it('rejects the removed schema-one historical snapshot', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ items: [{ schemaVersion: 1, applicationId: id, installationId: id,
      operation: 'APPLY', revertsApplicationId: null, appliedAt: '2026-10-07T00:00:00Z', appliedBy: id,
      reason: '历史审计', executable: false, current: null, historicalSnapshot: '{"schemaVersion":1}' }], total: '1', pageNo: 1, pageSize: 10 })));
    await expect(listMetadataApplications(id)).rejects.toThrow();
  });
  it('returns explicit revert findings and the desired state', async () => {
    const source = { key: { resourceType: key.resourceType, metadataScope: 'TENANT', appCode: 'target', tenantCode: 'tenant', resourceCode: key.resourceCode }, originDomain: 'source', version: '3', portableDigest: sha };
    const nativeVersion = { source, key, resourceId: id, versionId: id, revision, contentDigest: sha, dependenciesDigest: sha, bindingDigest: null };
    const applied = { plan: item, before: { kind: 'ABSENT', key }, after: head, nativeVersion };
    const revert = { applied, expectedCurrent: head, restoreTarget: { kind: 'ABSENT', key }, restoredDependencies: [], withdrawsCurrent: true,
      restorationDigest: sha, runtimeImpact: { status: 'UNAVAILABLE', effects: [] }, findings: [{ code: 'AGENT_POLICY_RESTORATION_UNAVAILABLE', resourceKey: key.resourceCode, fieldPath: '$.restore' }] };
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ ...preview, operation: 'REVERT', revertsApplicationId: id, items: [], reverts: [revert] })));
    const result = await previewMetadataApplicationRevert(id);
    expect(result.reverts[0].findings).toEqual(revert.findings);
    expect(result.reverts[0].restoreTarget.kind).toBe('ABSENT');
  });
});
