import type { FileParseArtifact } from '../../entities/file-parsing/types';

export function sourceFixtures(): FileParseArtifact[] {
  const base: FileParseArtifact = {
    artifactId: '1', artifactRole: 'INPUT', fileCode: 'input', contentType: 'image/png', sizeBytes: 100,
    checksumSha256: 'digest', width: 100, height: 80, groupable: true, restricted: true, safeSummary: {}, createdAt: '2026-10-26T00:00:00Z'
  };
  const source = { ...base, artifactId: '2', artifactRole: 'PREPROCESS_PAGE', fileCode: 'source', pageIndex: 0, stageReceiptId: '10' };
  const crop = {
    ...base, artifactId: '3', artifactRole: 'PREPROCESS_PAGE', fileCode: 'crop', pageIndex: 0, stageReceiptId: '10', width: 50, height: 40,
    safeSummary: { geometry: {
      version: 1, coordinateSpace: 'NORMALIZED_TOP_LEFT', rootArtifactId: '1', sourceArtifactId: '2',
      pageIndex: 0, sourceWidth: 100, sourceHeight: 80, regionCode: 'one', detectorCode: 'configured.rectangles',
      normalizedBounds: { x: 0.5, y: 0, width: 0.5, height: 0.5 }, pixelBounds: { x: 50, y: 0, width: 50, height: 40 },
      cropToSource: { scaleX: 1, scaleY: 1, translateX: 50, translateY: 0 },
      sourceToCrop: { scaleX: 1, scaleY: 1, translateX: -50, translateY: 0 }
    } }
  };
  const raw = { ...base, artifactId: '4', artifactRole: 'OCR_RAW', fileCode: 'raw', contentType: 'application/json', stageReceiptId: '11',
    safeSummary: { sourceArtifactId: '3' } };
  const extracted = { ...raw, artifactId: '5', artifactRole: 'EXTRACTED_JSON', fileCode: 'extracted', safeSummary: {
    fieldEvidence: [{ target: '/document/value', sourceArtifactId: '3', rawArtifactId: '4', anchors: [], sources: [{
      pageId: 'page-1', blockId: 'block-1', providerPath: '/blocks/0', region: { frame: 'INPUT_IMAGE',
        pixelPolygon: [{ x: 5, y: 4 }, { x: 15, y: 4 }, { x: 15, y: 10 }, { x: 5, y: 10 }], normalizedPolygon: [] }
    }] }]
  } };
  return [base, source, crop, raw, extracted];
}
