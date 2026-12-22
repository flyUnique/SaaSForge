import { describe, expect, it } from 'vitest';

import type { FileParseArtifact } from '../../entities/file-parsing/types';
import { sourceFixtures } from './fileParseSourceEvidence.fixtures';
import { readArtifactFieldEvidence, resolveArtifactRegion } from './fileParseSourceEvidence';

describe('immutable artifact source evidence', () => {
  it('resolves retained source page and exact rounded crop pixels', () => {
    const artifacts = sourceFixtures();
    expect(resolveArtifactRegion(artifacts[2], artifacts)).toMatchObject({
      artifactId: '2', polygons: [[{ x: 50, y: 0 }, { x: 100, y: 0 }, { x: 100, y: 40 }, { x: 50, y: 40 }]]
    });
  });

  it('projects OCR crop block pixels back onto the actual retained source page', () => {
    const evidence = readArtifactFieldEvidence(sourceFixtures());
    expect(evidence).toHaveLength(1);
    expect(evidence[0]).toMatchObject({ target: '/document/value', sourceArtifactId: '3', rawArtifactId: '4', highlight: {
      artifactId: '2', polygons: [[{ x: 55, y: 4 }, { x: 65, y: 4 }, { x: 65, y: 10 }, { x: 55, y: 10 }]]
    } });
  });

  it('locates the three fields published by unified Flow using the RAW preprocess source binding', () => {
    const evidence = readArtifactFieldEvidence(flowFixtures());
    expect(evidence.map(entry => entry.target)).toEqual(['/amount', '/reference', '/currency']);
    expect(evidence[0]).toMatchObject({ sourceArtifactId: '2', rawArtifactId: '4', highlight: {
      artifactId: '2', polygons: [[
        { x: 57, y: 255.8571434020996 }, { x: 306, y: 255.8571434020996 },
        { x: 306, y: 292.1428565979004 }, { x: 57, y: 292.1428565979004 }
      ]]
    } });
  });

  it('accepts matching direct and preprocess source declarations', () => {
    const artifacts = flowFixtures();
    artifacts[1].safeSummary.sourceArtifactId = '2';
    expect(readArtifactFieldEvidence(artifacts)).toHaveLength(3);
  });

  it.each([
    ['sourceArtifactId', '3'], ['sourceArtifactId', 2], ['inputDigest', 'f'.repeat(64)],
    ['outputDigest', 'f'.repeat(64)], ['recipeCode', 'image-pages'], ['recipeVersion', '2'],
    ['unitId', 'invalid'], ['planDigest', 'invalid'], ['recipeDigest', 'invalid']
  ])('rejects a conflicting or malformed RAW preprocess %s even when the direct source matches', (key, value) => {
    const artifacts = flowFixtures();
    artifacts[1].safeSummary.sourceArtifactId = '2';
    const binding = artifacts[1].safeSummary.preprocessBinding as Record<string, unknown>;
    binding[key] = value;
    expect(readArtifactFieldEvidence(artifacts)).toEqual([]);
  });

  it('rejects a malformed binding or conflicting direct source instead of falling back to either declaration', () => {
    const invalid = flowFixtures();
    invalid[1].safeSummary.sourceArtifactId = '2';
    invalid[1].safeSummary.preprocessBinding = null;
    expect(readArtifactFieldEvidence(invalid)).toEqual([]);
    const conflict = flowFixtures();
    conflict[1].safeSummary.sourceArtifactId = '3';
    expect(readArtifactFieldEvidence(conflict)).toEqual([]);
  });

  it.each(['cross-stage', 'missing-stage', 'missing-dimensions', 'outside', 'wrong-role'])('keeps the %s rejection for Flow field evidence', change => {
    const artifacts = flowFixtures();
    if (change === 'cross-stage') artifacts[1].stageReceiptId = '12';
    else if (change === 'missing-stage') artifacts[1].stageReceiptId = undefined;
    else if (change === 'missing-dimensions') artifacts[0].width = undefined;
    else if (change === 'wrong-role') artifacts[1].artifactRole = 'AI_RAW';
    else artifacts[0].width = 1;
    expect(readArtifactFieldEvidence(artifacts)).toEqual([]);
  });

  it('rejects missing identities, tampered mappings, out-of-bounds blocks and unsupported deskew coordinates', () => {
    const missing = sourceFixtures().filter(artifact => artifact.artifactId !== '2');
    expect(resolveArtifactRegion(missing[1], missing)).toBeNull();
    expect(readArtifactFieldEvidence(missing)).toEqual([]);
    for (const change of ['mapping', 'outside', 'deskew', 'raw-owner']) {
      const artifacts = sourceFixtures();
      if (change === 'mapping') {
        const geometry = artifacts[2].safeSummary.geometry as Record<string, unknown>;
        geometry.cropToSource = { scaleX: 2, scaleY: 1, translateX: 50, translateY: 0 };
      } else if (change === 'raw-owner') {
        artifacts[3].safeSummary.sourceArtifactId = '1';
      } else {
        const entries = artifacts[4].safeSummary.fieldEvidence as Array<Record<string, unknown>>;
        const blocks = entries[0].sources as Array<Record<string, unknown>>;
        const region = blocks[0].region as Record<string, unknown>;
        if (change === 'deskew') region.frame = 'DESKEWED_IMAGE';
        else region.pixelPolygon = [{ x: -1, y: 0 }, { x: 10, y: 0 }, { x: 10, y: 10 }];
      }
      expect(readArtifactFieldEvidence(artifacts)).toEqual([]);
    }
  });

  it('ignores candidate-shaped metadata and never resolves preview URLs from evidence', () => {
    const artifacts = sourceFixtures().slice(0, 4);
    artifacts[2].safeSummary.candidate = { fieldEvidence: [{ target: '/forged', sourceArtifactId: '3', rawArtifactId: '4' }] };
    expect(readArtifactFieldEvidence(artifacts)).toEqual([]);
  });
});

/** Unified Flow publication shape and source polygons captured from the synthetic layout acceptance. */
function flowFixtures(): FileParseArtifact[] {
  const [, originalSource, , originalRaw, originalExtracted] = sourceFixtures();
  const source = { ...originalSource, width: 1000, height: 500, checksumSha256: '442f3241a746ff65ae12ea35124a04a82183b6d452f0bff079657adaaafc7310', safeSummary: {} };
  const raw = { ...originalRaw, pageIndex: 0, width: undefined, height: undefined, checksumSha256: 'daad6603d8e5a9a9a59f43bb4cc13eb58d203d1bce23b61a771c5077a49f1a6a', safeSummary: {
    recognitionId: '7', nativeResultDigest: 'daad6603d8e5a9a9a59f43bb4cc13eb58d203d1bce23b61a771c5077a49f1a6a',
    targetBindingDigest: '2f1d45a65a56e816339510edc655af446f8e4373e671efa2bfe6dab4e76a5157',
    preprocessBinding: { sourceArtifactId: '2', inputDigest: source.checksumSha256,
      outputDigest: 'daad6603d8e5a9a9a59f43bb4cc13eb58d203d1bce23b61a771c5077a49f1a6a',
      recipeCode: 'flow.extract-artifact', recipeVersion: '1', unitId: '8',
      planDigest: '0440a0a1c99b683808946c6568c98c9dbbf0d95f6cca2c2c17674fcd06a68438',
      recipeDigest: '432f9bdc1888e5996af71acadf8c45214b60e7f85c8a4766943b570e4f8e1ec2' }
  } };
  const fieldEvidence = [
    { target: '/amount', pixelPolygon: [{ x: 57, y: 255.8571434020996 }, { x: 306, y: 255.8571434020996 }, { x: 306, y: 292.1428565979004 }, { x: 57, y: 292.1428565979004 }] },
    { target: '/reference', pixelPolygon: [{ x: 58, y: 154.6428565979004 }, { x: 584, y: 154.6428565979004 }, { x: 584, y: 192.3571434020996 }, { x: 58, y: 192.3571434020996 }] },
    { target: '/currency', pixelPolygon: [{ x: 57.8428899070103, y: 355.739091958187 }, { x: 342.9463153764525, y: 354.30641143960844 }, { x: 343.1701716164272, y: 398.8538035496255 }, { x: 58.06674614698501, y: 400.28648406820406 }] }
  ].map(({ target, pixelPolygon }) => ({ target, sourceArtifactId: '2', rawArtifactId: '4', anchors: [], sources: [{
    pageId: 'p1', blockId: target.slice(1), providerPath: '/data/raw_out/0/1',
    region: { frame: 'INPUT_IMAGE', pixelPolygon, normalizedPolygon: [] }
  }] }));
  return [source, raw, { ...originalExtracted, pageIndex: 0, width: undefined, height: undefined,
    checksumSha256: '6bff45a0f69f700a09140ff7dec0cdba51005c94935c847ab7d27146bffe8167', safeSummary: {
      sourceArtifactId: '2', rawArtifactId: '4', fieldEvidence,
      preprocessBinding: { sourceArtifactId: '4', inputDigest: raw.checksumSha256,
        outputDigest: '6bff45a0f69f700a09140ff7dec0cdba51005c94935c847ab7d27146bffe8167',
        recipeCode: 'flow.extract-artifact', recipeVersion: '1', unitId: '9',
        planDigest: 'a0a8e705cfe7e002e57c71a654a2b4ca6d43382e65665dda6203f50c90295bcd',
        recipeDigest: '4f327b4fa854a262ea6800f01104a38ab8409250c5e01870cc6da40d7e0a720b' }
    } }];
}
