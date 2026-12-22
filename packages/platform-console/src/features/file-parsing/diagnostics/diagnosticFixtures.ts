import type { FileParseDiagnosticEntry } from '../../../entities/file-parsing/debugTypes';
export function fixtureEntry(): FileParseDiagnosticEntry {
  return {
    evidenceArtifactId: null, sourceArtifactId: '20', rawArtifactId: null, debugRawFileId: '900',
    rulePath: '/fields/0', ruleDigest: 'a'.repeat(64), target: '/amount', layer: 'TITLE', reason: 'SELECTED',
    pageId: 'native-page', frameIndex: 0, blockId: 'block', providerPath: '/pages/0/blocks/0',
    inputBounds: { left: 0.1, top: 0.2, right: 0.3, bottom: 0.4 },
    geometry: { space: 'SOURCE_NORMALIZED_TOP_LEFT', artifactId: '10', pageIndex: 1, width: 1000, height: 800,
      polygon: [{ x: 0.26, y: 0.2625 }, { x: 0.26, y: 0.2875 }, { x: 0.22, y: 0.2875 }, { x: 0.22, y: 0.2625 }],
      chain: [
        { kind: 'DEBUG_RECIPE', sourceArtifactId: '20', artifactId: null, technicalFileId: '800', sourceDigest: 'b'.repeat(64), outputDigest: 'c'.repeat(64), recipeDigest: 'd'.repeat(64), pageIndex: 1,
          outputToSource: { sourceWidth: 400, sourceHeight: 200, outputWidth: 100, outputHeight: 200, a: 0, b: 1, c: -1, d: 0, tx: 200, ty: 0 } },
        { kind: 'PREPROCESS', sourceArtifactId: '10', artifactId: '20', technicalFileId: null, sourceDigest: 'e'.repeat(64), outputDigest: 'b'.repeat(64), recipeDigest: 'f'.repeat(64), pageIndex: 1,
          outputToSource: { sourceWidth: 1000, sourceHeight: 800, outputWidth: 400, outputHeight: 200, a: 1, b: 0, c: 0, d: 1, tx: 100, ty: 200 } }
      ], unlocatableReason: null },
    rootCode: 'root', location: 'strategy:crop', state: 'CONTENT_FAILURE', errorCode: 'FIELD_MISSING'
  };
}
