import { afterEach, expect, it, vi } from 'vitest';
import { explainMetadataRoute, getMetadataRoute, parseRoutePolicy, saveMetadataRoute } from './metadataRoutingApi';

const identity = { scope: 'APP' as const, resourceType: 'CONFIG', resourceKey: 'query/a' };
const native=(version:string)=>({origin:'NATIVE' as const,version,preparation:null});
const policy = { stableVersion: native('9007199254740993'),health:null, bucketDimension: 'tenantId', salt: 'keep-me', excluded: null,
  rules: [{ key: 'pilot', condition: { kind: 'PREDICATE' as const, children: [], dimension: 'tenantId', operator: 'IN' as const, values: ['2'] }, candidates: [{ reference: native('9007199254740994'), basisPoints: 1000 }] }] };
const descriptor = { resourceType: 'CONFIG', label: '配置', fixedSupported: true,scopes:['APP'],
  dimensions: [{ key: 'tenantId', label: '租户', type: 'STRING', operators: ['EQ', 'IN'] }], bucketDimensions: ['tenantId'] };
const response = (data: unknown) => new Response(JSON.stringify({ success: true, data }), { status: 200 });
afterEach(() => { vi.unstubAllGlobals(); });

it('parses empty route capability and preserves opaque exact versions on save', async () => {
  const fetcher = vi.fn().mockImplementation(async () => response({ descriptor, policy: null }));
  vi.stubGlobal('fetch', fetcher);
  expect((await getMetadataRoute(identity)).descriptor.dimensions[0].label).toBe('租户');
  expect(fetcher.mock.calls[0][0]).toContain('/metadata-version-routes/CONFIG/query%2Fa?metadataScope=APP');
  await saveMetadataRoute(identity, '0', policy, '试点');
  expect(JSON.parse(fetcher.mock.calls[1][1].body)).toMatchObject({ expectedVersion: '0', policy: { stableVersion: native('9007199254740993') } });
});

it('rejects a numeric revision before UI could silently round it', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({ descriptor, policy: { id: 9007199254740992 } })));
  await expect(getMetadataRoute(identity)).rejects.toThrow();
});

it('does not send caller supplied routing dimensions in the current-context explanation', async () => {
  const fetcher = vi.fn().mockResolvedValue(response({ identity: {scope:'APP',tenantId:null,appId:'1', resourceType: 'CONFIG', resourceKey: 'query/a' },
    version: {reference:native('9007199254740994'), contentRevision: '5', digest: 'a'.repeat(64), dependencies: [],admissionRevisions:{},expectedResourceStates:{} },
    policyRevision: '3', mode: 'FIXED', ruleKey: null, reason: 'FIXED', bucket: null }));
  vi.stubGlobal('fetch', fetcher);
  const result = await explainMetadataRoute(identity, 'FIXED', native('9007199254740994'));
  expect(result.version.reference.version).toBe('9007199254740994');
  expect(JSON.parse(fetcher.mock.calls[0][1].body)).toEqual({ mode: 'FIXED', reference: native('9007199254740994') });
});

it('rejects impossible candidate allocations before sending a mutation', async () => {
  const fetcher = vi.fn();
  vi.stubGlobal('fetch', fetcher);
  await expect(saveMetadataRoute(identity, '0', { ...policy, rules: [{ ...policy.rules[0], candidates: [
    { reference:native('2'),basisPoints:7000 },{ reference:native('3'),basisPoints:4000 }
  ] }] }, 'bad')).rejects.toThrow();
  expect(fetcher).not.toHaveBeenCalled();
});

it('accepts a stable-only matching rule with no candidate intervals', () => {
  const stableOnly = { ...policy, rules: [{ ...policy.rules[0], candidates: [] }] };
  expect(parseRoutePolicy(stableOnly).rules[0].candidates).toEqual([]);
});
