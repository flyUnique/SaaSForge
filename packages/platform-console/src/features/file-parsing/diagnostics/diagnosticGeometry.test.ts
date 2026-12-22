import { describe, expect, it } from 'vitest';
import type { FileParseDiagnosticEntry } from '../../../entities/file-parsing/debugTypes';
import { diagnosticViews, locateDiagnostic } from './diagnosticGeometry';

import { fixtureEntry } from './diagnosticFixtures';
describe('diagnostic geometry bound to protected body identity', () => {
  it('offers actual original, intermediate crop and native variant identities, never technical row IDs', () => {
    const views = diagnosticViews(fixtureEntry());
    expect(views.map(view => [view.kind, view.id, view.pageIndex])).toEqual([['SOURCE', '10', 1], ['TECHNICAL', '800', null], ['SOURCE', '20', null]]);
    expect(locateDiagnostic(fixtureEntry(), views[0], { width: 1000, height: 800 }).polygon).toEqual(fixtureEntry().geometry.polygon);
    expect(locateDiagnostic(fixtureEntry(), views[1], { width: 100, height: 200 }).polygon).toEqual([{ x: 0.1, y: 0.2 }, { x: 0.3, y: 0.2 }, { x: 0.3, y: 0.4 }, { x: 0.1, y: 0.4 }]);
    expect(locateDiagnostic(fixtureEntry(), views[2], { width: 400, height: 200 }).polygon[0]).toEqual({ x: 0.4, y: 0.05 });
  });
  it('refuses foreign identity, page, dimension, digest, singular, loop and broken parent proofs', () => {
    const entry = fixtureEntry(); const original = diagnosticViews(entry)[0];
    expect(locateDiagnostic(entry, { ...original, id: '11' }, { width: 1000, height: 800 }).reason).toBe('BODY_NOT_IN_PROOF');
    expect(locateDiagnostic(entry, { ...original, pageIndex: 0 }, { width: 1000, height: 800 }).reason).toBe('BODY_NOT_IN_PROOF');
    expect(locateDiagnostic(entry, original, { width: 999, height: 800 }).reason).toBe('BODY_DIMENSIONS_MISMATCH');
    for (const mutate of [
      (e: FileParseDiagnosticEntry) => { e.geometry.chain[1].outputDigest = '0'.repeat(64); },
      (e: FileParseDiagnosticEntry) => { e.geometry.chain[0].outputToSource.d = Number.NaN; },
      (e: FileParseDiagnosticEntry) => { e.geometry.chain[0].outputToSource.c = 0; },
      (e: FileParseDiagnosticEntry) => { e.geometry.chain[1].sourceArtifactId = '20'; },
      (e: FileParseDiagnosticEntry) => { e.geometry.chain[1].artifactId = '99'; },
      (e: FileParseDiagnosticEntry) => { e.geometry.chain[1].outputToSource.outputWidth = 401; }
    ]) { const bad = fixtureEntry(); mutate(bad); expect(locateDiagnostic(bad, original, { width: 1000, height: 800 }).polygon).toEqual([]); }
  });
  it('preserves missing geometry and rejects a polygon that does not map from the declared input', () => {
    const entry = fixtureEntry(); entry.geometry.unlocatableReason = 'SCOPE_OUT_OF_BOUNDS'; entry.geometry.polygon = [];
    expect(locateDiagnostic(entry, diagnosticViews(entry)[0], { width: 1000, height: 800 }).reason).toBe('SCOPE_OUT_OF_BOUNDS');
    const bad = fixtureEntry(); bad.geometry.polygon[0].x = 0.5;
    expect(locateDiagnostic(bad, diagnosticViews(bad)[0], { width: 1000, height: 800 }).reason).toBe('POLYGON_CHAIN_MISMATCH');
  });
});
it('refuses a chain whose final source page differs from the selected original page', () => {
  const entry = fixtureEntry(); const original = diagnosticViews(entry)[0];
  entry.geometry.chain[1].pageIndex = 0;
  expect(locateDiagnostic(entry, original, { width: 1000, height: 800 }).reason).toBe('CHAIN_PAGE_MISMATCH');
});
