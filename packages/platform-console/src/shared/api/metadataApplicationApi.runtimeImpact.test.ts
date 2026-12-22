import { afterEach, describe, expect, it, vi } from 'vitest';
import { listMetadataApplications, previewMetadataApplication, previewMetadataApplicationRevert } from './metadataApplicationApi';

const id = '9007199254740995';
const digest = 'a'.repeat(64);
const owner = { scope: 'APP', appId: id, tenantId: null };
const key = { resourceType: 'BI_DASHBOARD_VERSION', resourceCode: 'operations', owner };
const head = { kind: 'EXISTING', key, resourceId: id, rowRevision: { kind: 'COUNTER', value: '1' }, stateJson: '{"enabled":false}', stateDigest: digest };
const impact = { status: 'KNOWN', effects: [
  { field: 'ENABLED', before: { kind: 'BOOLEAN', value: false }, proposed: { kind: 'BOOLEAN', value: true } },
  { field: 'DEFAULT_NAVIGATION', before: { kind: 'BOOLEAN', value: true }, proposed: { kind: 'BOOLEAN', value: false } }
] };
const item = { ...key, installedVersionId: id, action: 'REPLACE', expectedHead: head, semanticDigest: digest,
  dependenciesDigest: digest, bindingDigest: null, findings: [], runtimeImpact: impact };
const preview = { schemaVersion: 2, previewId: id, installationId: id, operation: 'APPLY', revertsApplicationId: null,
  digest, expiresAt: '2099-10-08T00:00:00Z', items: [item], reverts: [], routeVersions: [] };
const source = { key: { resourceType: key.resourceType, resourceCode: key.resourceCode, metadataScope: 'APP', appCode: 'source' },
  originDomain: 'source', version: '1', portableDigest: digest };
const applied = { plan: item, before: head, after: head, nativeVersion: { source, key, resourceId: id, versionId: id,
  revision: { kind: 'COUNTER', value: '1' }, contentDigest: digest, dependenciesDigest: digest, bindingDigest: null } };
const reply = (data: unknown) => new Response(JSON.stringify({ success: true, code: 'SUCCESS', data }), { headers: { 'Content-Type': 'application/json' } });
afterEach(() => { vi.unstubAllGlobals(); });

describe('server runtime impact contract', () => {
  it('retains the exact server before and proposed facts without reading stateJson', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply(preview)));
    expect((await previewMetadataApplication(id)).items[0]).toHaveProperty('runtimeImpact', impact);
  });

  it('uses the revert impact instead of the historical apply direction', async () => {
    const restoration = { status: 'KNOWN', effects: [{ field: 'ENABLED', before: { kind: 'BOOLEAN', value: true }, proposed: { kind: 'BOOLEAN', value: false } }] };
    const revert = { applied, expectedCurrent: head, restoreTarget: head, restoredDependencies: [], withdrawsCurrent: true,
      restorationDigest: digest, findings: [], runtimeImpact: restoration };
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ ...preview, operation: 'REVERT', revertsApplicationId: id, items: [], reverts: [revert] })));
    expect((await previewMetadataApplicationRevert(id)).reverts[0]).toHaveProperty('runtimeImpact', restoration);
  });

  it.each(['NOT_APPLICABLE', 'UNAVAILABLE'])('preserves explicit %s with no inferred effects', async (status) => {
    const runtimeImpact = { status, effects: [] };
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ ...preview, items: [{ ...item, runtimeImpact }] })));
    expect((await previewMetadataApplication(id)).items[0]).toHaveProperty('runtimeImpact', runtimeImpact);
  });

  it('keeps zero and milliseconds beyond the browser safe integer range lossless', async () => {
    const runtimeImpact = { status: 'KNOWN', effects: [{ field: 'CACHE_LOCAL_TTL_MILLIS',
      before: { kind: 'MILLISECONDS', value: '0' }, proposed: { kind: 'MILLISECONDS', value: '9007199254740993' } }] };
    vi.stubGlobal('BigInt', undefined);
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ ...preview, items: [{ ...item, runtimeImpact }] })));
    expect((await previewMetadataApplication(id)).items[0]).toHaveProperty('runtimeImpact', runtimeImpact);
  });

  it('retains the actual active IAM template switch rather than reducing it to an enabled flag', async () => {
    const runtimeImpact = { status: 'KNOWN', effects: [{ field: 'ACTIVE_INITIALIZATION_TEMPLATE',
      before: { kind: 'TEXT', value: 'existing-access' }, proposed: { kind: 'TEXT', value: 'new-access' } }] };
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ ...preview, items: [{ ...item, runtimeImpact }] })));
    expect((await previewMetadataApplication(id)).items[0]).toHaveProperty('runtimeImpact', runtimeImpact);
  });

  it('keeps explicit unknown alias values and the unchanged action in saved history', async () => {
    const runtimeImpact = { status: 'KNOWN', effects: [{ field: 'AGENT_ALIASES', before: { kind: 'UNAVAILABLE' }, proposed: { kind: 'UNCHANGED' } }] };
    const receipt = { applicationId: id, installationId: id, operation: 'APPLY', revertsApplicationId: null,
      requestDigest: digest, appliedAt: '2026-10-08T00:00:00Z', appliedBy: id, reason: '发布依赖版本', items: [{ ...applied, plan: { ...item, runtimeImpact } }] };
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ items: [{ ...receipt, schemaVersion: 2, current: receipt }],
      total: '1', pageNo: 1, pageSize: 10 })));
    expect((await listMetadataApplications(id)).items[0].current?.items[0].plan).toHaveProperty('runtimeImpact', runtimeImpact);
  });

  it.each([
    undefined,
    null,
    { status: 'ASSUMED', effects: [] },
    { status: 'KNOWN', effects: [] },
    { status: 'UNAVAILABLE', effects: impact.effects },
    { status: 'NOT_APPLICABLE', effects: impact.effects },
    { status: 'KNOWN', effects: [impact.effects[0], impact.effects[0]] },
    { status: 'KNOWN', effects: [{ ...impact.effects[0], field: 'ENABLE_EVERYTHING' }] },
    { status: 'KNOWN', effects: [{ ...impact.effects[0], before: { kind: 'BOOLEAN', value: 'false' } }] },
    { status: 'KNOWN', effects: [{ ...impact.effects[0], proposed: { kind: 'BOOLEAN', value: 1 } }] },
    { status: 'KNOWN', effects: [{ ...impact.effects[0], proposed: { kind: 'ABSENT', value: false } }] },
    { status: 'KNOWN', effects: [{ ...impact.effects[0], proposed: { kind: 'UNCHANGED', value: true } }] },
    { status: 'KNOWN', effects: [{ ...impact.effects[0], before: { kind: 'UNAVAILABLE', value: null } }] },
    { status: 'KNOWN', effects: [{ field: 'CACHE_LOCAL_TTL_MILLIS', before: { kind: 'ABSENT' }, proposed: { kind: 'MILLISECONDS', value: 9007199254740992 } }] },
    { status: 'KNOWN', effects: [{ field: 'CACHE_LOCAL_TTL_MILLIS', before: { kind: 'ABSENT' }, proposed: { kind: 'MILLISECONDS', value: '-1' } }] },
    { status: 'KNOWN', effects: [{ field: 'CACHE_LOCAL_TTL_MILLIS', before: { kind: 'ABSENT' }, proposed: { kind: 'MILLISECONDS', value: '01' } }] },
    { status: 'KNOWN', effects: [{ field: 'CACHE_LOCAL_TTL_MILLIS', before: { kind: 'ABSENT' }, proposed: { kind: 'MILLISECONDS', value: '1e3' } }] },
    { status: 'KNOWN', effects: [{ field: 'CACHE_LOCAL_TTL_MILLIS', before: { kind: 'ABSENT' }, proposed: { kind: 'MILLISECONDS', value: '9223372036854775808' } }] },
    { status: 'KNOWN', effects: [{ field: 'CACHE_MODE', before: { kind: 'ABSENT' }, proposed: { kind: 'TEXT', value: null } }] },
    { status: 'KNOWN', effects: [{ field: 'CACHE_MODE', before: { kind: 'ABSENT' }, proposed: { kind: 'TEXT', value: ' ' } }] },
    { status: 'KNOWN', effects: [{ field: 'CACHE_MODE', before: { kind: 'ABSENT' }, proposed: { kind: 'TEXT', value: 'a'.repeat(129) } }] },
    { status: 'KNOWN', effects: [{ ...impact.effects[0], proposed: { kind: 'TEXT', value: 'LOCAL' } }] },
    { status: 'KNOWN', effects: [{ field: 'ACTIVE_INITIALIZATION_TEMPLATE', before: { kind: 'ABSENT' }, proposed: { kind: 'BOOLEAN', value: true } }] },
    { status: 'KNOWN', effects: [{ field: 'ACTIVE_INITIALIZATION_TEMPLATE', before: { kind: 'ABSENT' }, proposed: { kind: 'TEXT', value: 'a'.repeat(121) } }] },
    { status: 'KNOWN', effects: [{ ...impact.effects[0], proposed: { kind: 'UNCHANGED' } }] },
    { status: 'KNOWN', effects: [{ field: 'AGENT_ALIASES', before: { kind: 'TEXT', value: 'latest' }, proposed: { kind: 'UNCHANGED' } }] },
    { status: 'KNOWN', effects: [{ field: 'AGENT_ALIASES', before: { kind: 'UNAVAILABLE' }, proposed: { kind: 'ABSENT' } }] },
    { ...impact, guessedFromState: true },
    { status: 'KNOWN', effects: [{ ...impact.effects[0], after: { kind: 'BOOLEAN', value: true } }] }
  ])('rejects missing, ambiguous or malformed runtime impact %j', async (runtimeImpact) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(reply({ ...preview, items: [{ ...item, runtimeImpact }] })));
    await expect(previewMetadataApplication(id)).rejects.toThrow('正式应用响应或请求无效');
  });
});
