import { webcrypto, createHash } from 'node:crypto';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import type { FileParseDebugFrozenTarget } from '../../../entities/file-parsing/debugTypes';
import type { FileParseProfileVersion } from '../../../entities/file-parsing/types';
import { fixtureEntry } from '../diagnostics/diagnosticFixtures';
import { matchesFrozenVersion, findSimpleLayoutRule, patchSimpleLayoutRule } from './goldenRuleModel';
import { canonicalJsonValue } from '../../../shared/utils/canonicalJsonValue';
beforeEach(() => { vi.stubGlobal('crypto', webcrypto); });
afterEach(() => { vi.unstubAllGlobals(); });
const rule = { target: '/amount', anchor: { text: '金额', match: 'EXACT' }, direction: 'RIGHT', maxDistance: 0.1, future: { retained: true } };
const digest = createHash('sha256').update('{"anchor":{"match":"EXACT","text":"金额"},"direction":"RIGHT","future":{"retained":true},"maxDistance":0.1,"target":"/amount"}').digest('hex');
const version: FileParseProfileVersion = { id: '51', profileVersionId: '51', profileId: '4', profileCode: 'test', versionNo: 2, status: 'DRAFT', businessHandlerCode: 'handler', contentHash: 'b'.repeat(64), rowVersionNo: '9007199254740993123', inputPolicy: { allowedContentTypes: ['image/png'], maxBytes: 1000, maxPages: 1, maxPixelsPerPage: 1000 }, stageConfig: [{ stageCode: 'EXTRACT', processorCode: 'document.layout-extract', processorVersion: '2', routePolicyCode: 'local-only-v1', weight: 100, skipped: false, safeParameters: { untouched: true, layoutRules: { version: 'v2', fields: [rule] } } }], outputSchema: {}, qualityPolicy: { minQualityScore: 0 }, reviewPolicy: { required: true }, retentionPolicy: { intermediateDays: 1 } };
const target: FileParseDebugFrozenTarget = { side: 'CANDIDATE', kind: 'DRAFT_SNAPSHOT', profileId: '4', versionId: '51', rowVersion: '9007199254740993123', contentHash: 'b'.repeat(64), planDigest: 'c'.repeat(64) };
it('refuses to present a changed draft as the frozen execution version', () => {
  expect(matchesFrozenVersion(version, target)).toBe(true);
  expect(matchesFrozenVersion({ ...version, contentHash: 'd'.repeat(64) }, target)).toBe(false);
  expect(matchesFrozenVersion({ ...version, rowVersionNo: '9007199254740993124' }, target)).toBe(false);
});
it('uses the server canonical number and key representation for rule verification', () => {
  expect(canonicalJsonValue({ z: 1e-7, a: -0, b: [1.23] })).toBe('{"a":0,"b":[1.23],"z":0.0000001}');
  expect(() => canonicalJsonValue({ unsafe: Number('9007199254740993123') })).toThrow();
});
it('edits a uniquely verified direct v2 rule while preserving all unedited properties', async () => {
  const binding = await findSimpleLayoutRule(version, { ...fixtureEntry(), ruleDigest: digest });
  expect(binding).not.toBeNull();
  const next = patchSimpleLayoutRule(version, binding!, { anchorText: '总计金额', direction: 'BELOW' });
  const rules = next.stageConfig[0].safeParameters.layoutRules as { fields: typeof rule[] };
  expect(rules.fields[0]).toEqual({ ...rule, anchor: { ...rule.anchor, text: '总计金额' }, direction: 'BELOW' });
  expect(version.stageConfig[0].safeParameters).toEqual({ untouched: true, layoutRules: { version: 'v2', fields: [rule] } });
  expect(next.stageConfig[0].safeParameters.untouched).toBe(true);
});
it('refuses a changed rule digest and ambiguous identical rules in different strategies', async () => {
  expect(await findSimpleLayoutRule(version, fixtureEntry())).toBeNull();
  const ambiguous = { ...version, stageConfig: [{ ...version.stageConfig[0], safeParameters: { strategies: [{ layoutRules: { version: 'v2', fields: [rule] } }, { layoutRules: { version: 'v2', fields: [rule] } }] } }] };
  expect(await findSimpleLayoutRule(ambiguous, { ...fixtureEntry(), ruleDigest: digest })).toBeNull();
});
it('keeps fragments and table rules in the complete editor instead of rewriting them as text anchors', async () => {
  expect(await findSimpleLayoutRule(version, { ...fixtureEntry(), rulePath: '/tables/0/columns/0', ruleDigest: digest })).toBeNull();
  const composite = { ...version, stageConfig: [{ ...version.stageConfig[0], safeParameters: { layoutRules: { version: 'v2', fields: [{ ...rule, anchor: { fragments: ['总计', '金额'] } }] } } }] };
  expect(await findSimpleLayoutRule(composite, { ...fixtureEntry(), ruleDigest: digest })).toBeNull();
});
it('does not edit coincidentally named layoutRules in a processor that does not own layout extraction', async () => {
  const unrelated = { ...version, stageConfig: [{ ...version.stageConfig[0], stageCode: 'MAP' as const, processorCode: 'builtin.map' }] };
  expect(await findSimpleLayoutRule(unrelated, { ...fixtureEntry(), ruleDigest: digest })).toBeNull();
});
it('does not treat ignored nested metadata as the native processor direct layoutRules', async () => {
  const ignored = { ...version, stageConfig: [{ ...version.stageConfig[0], safeParameters: { ignoredMetadata: { layoutRules: { version: 'v2', fields: [rule] } } } }] };
  expect(await findSimpleLayoutRule(ignored, { ...fixtureEntry(), ruleDigest: digest })).toBeNull();
});
