import { describe, expect, it } from 'vitest';
import { parseRoutePolicy } from './metadataRoutingApi';

describe('canonical typed routing policy', () => {
  const reference = { origin: 'NATIVE', version: '9223372036854775807', preparation: null };
  const policy = { stableVersion: null, bucketDimension: 'tenant', salt: 'release-1', excluded: null,
    rules: [{ key: 'pilot', condition: { kind: 'PREDICATE', children: [], dimension: 'tenant', operator: 'IN', values: ['17'] }, candidates: [{ reference, basisPoints: 10000 }] }],
    health: { windowSeconds: 30, minimumSamples: '1', maximumFailureBasisPoints: 100, automaticRollback: false } };
  it('preserves a typed candidate and explicitly absent baseline without precision loss', () => {
    expect(parseRoutePolicy(policy)).toEqual(policy);
  });
  it('rejects numeric native IDs and origin without a preparation', () => {
    const invalid = (ref: unknown) => ({ ...policy, rules: [{ ...policy.rules[0], candidates: [{ reference: ref, basisPoints: 10000 }] }] });
    expect(() => parseRoutePolicy(invalid({ ...reference, version: 23 }))).toThrow();
    expect(() => parseRoutePolicy(invalid({ origin: 'PREPARED', version: '23', preparation: null }))).toThrow();
  });
});
