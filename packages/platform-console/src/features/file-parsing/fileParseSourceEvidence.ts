import type { FileParseArtifact } from '../../entities/file-parsing/types';

type Point = { x: number; y: number };
type Bounds = Point & { width: number; height: number };
export type SourceHighlight = { artifactId: string; polygons: Point[][]; label: string };
export type FieldSourceEvidence = {
  key: string;
  target: string;
  sourceArtifactId: string;
  rawArtifactId: string;
  highlight: SourceHighlight;
};

type Geometry = {
  source: FileParseArtifact;
  bounds: Bounds;
  label: string;
};

/** Accept only server-returned artifact metadata. Candidate/editor JSON is deliberately absent from this API. */
export function resolveArtifactRegion(artifact: FileParseArtifact, artifacts: FileParseArtifact[]): SourceHighlight | null {
  const geometry = readGeometry(artifact, artifacts);
  if (!geometry) return null;
  const { x, y, width, height } = geometry.bounds;
  return {
    artifactId: geometry.source.artifactId,
    polygons: [[{ x, y }, { x: x + width, y }, { x: x + width, y: y + height }, { x, y: y + height }]],
    label: `区域 ${geometry.label}`
  };
}

export function readArtifactFieldEvidence(artifacts: FileParseArtifact[]): FieldSourceEvidence[] {
  const byId = new Map(artifacts.map(artifact => [artifact.artifactId, artifact]));
  return artifacts.filter(artifact => artifact.artifactRole === 'EXTRACTED_JSON').flatMap(extracted => {
    const entries = extracted.safeSummary.fieldEvidence;
    if (!Array.isArray(entries) || entries.length > 256) return [];
    return entries.flatMap<FieldSourceEvidence>((entry, index) => {
      if (!object(entry) || typeof entry.target !== 'string' || entry.target.length > 256
        || !entry.target.startsWith('/') || !id(entry.sourceArtifactId) || !id(entry.rawArtifactId)) return [];
      const source = byId.get(entry.sourceArtifactId);
      const raw = byId.get(entry.rawArtifactId);
      if (!source || source.artifactRole !== 'PREPROCESS_PAGE' || !image(source) || !dimensions(source)
        || !raw || raw.artifactRole !== 'OCR_RAW'
        || !id(raw.stageReceiptId) || raw.stageReceiptId !== extracted.stageReceiptId
        || !rawSourceMatches(raw, source)) return [];
      const blocks = Array.isArray(entry.sources) && entry.sources.length ? entry.sources : entry.anchors;
      if (!Array.isArray(blocks) || !blocks.length || blocks.length > 32) return [];
      const polygons = blocks.map(block => readBlockPolygon(block, source));
      if (polygons.some(polygon => !polygon)) return [];
      const geometry = source.safeSummary.geometry === undefined ? null : readGeometry(source, artifacts);
      if (source.safeSummary.geometry !== undefined && !geometry) return [];
      const mapped = (polygons as Point[][]).map(polygon => polygon.map(point => ({
        x: point.x + (geometry?.bounds.x ?? 0), y: point.y + (geometry?.bounds.y ?? 0)
      })));
      return [{
        key: `${extracted.artifactId}:${index}`,
        target: entry.target,
        sourceArtifactId: source.artifactId,
        rawArtifactId: raw.artifactId,
        highlight: { artifactId: geometry?.source.artifactId ?? source.artifactId, polygons: mapped, label: `字段 ${entry.target}` }
      }];
    });
  });
}

function rawSourceMatches(raw: FileParseArtifact, source: FileParseArtifact): boolean {
  const directSource = raw.safeSummary.sourceArtifactId;
  const binding = raw.safeSummary.preprocessBinding;
  if (binding === undefined) return directSource === source.artifactId;
  if (!object(binding) || binding.recipeCode !== 'flow.extract-artifact' || binding.recipeVersion !== '1'
    || !id(binding.unitId) || binding.sourceArtifactId !== source.artifactId
    || ![binding.planDigest, binding.recipeDigest, binding.inputDigest, binding.outputDigest]
      .every(value => typeof value === 'string' && /^[a-f0-9]{64}$/.test(value))
    || binding.inputDigest !== source.checksumSha256 || binding.outputDigest !== raw.checksumSha256) return false;
  return directSource === undefined || directSource === source.artifactId;
}

function readGeometry(crop: FileParseArtifact, artifacts: FileParseArtifact[]): Geometry | null {
  const value = crop.safeSummary.geometry;
  if (!object(value) || value.version !== 1 || value.coordinateSpace !== 'NORMALIZED_TOP_LEFT'
    || !id(value.sourceArtifactId) || !id(value.rootArtifactId) || typeof value.regionCode !== 'string'
    || !Number.isInteger(value.pageIndex) || !positiveInteger(value.sourceWidth) || !positiveInteger(value.sourceHeight)) return null;
  const source = artifacts.find(artifact => artifact.artifactId === value.sourceArtifactId);
  const root = artifacts.find(artifact => artifact.artifactId === value.rootArtifactId);
  if (!source || !root || root.artifactRole !== 'INPUT' || source.artifactId === crop.artifactId
    || crop.artifactRole !== 'PREPROCESS_PAGE' || source.artifactRole !== 'PREPROCESS_PAGE'
    || !image(source) || source.width !== value.sourceWidth || source.height !== value.sourceHeight
    || source.pageIndex !== value.pageIndex || crop.pageIndex !== value.pageIndex
    || !id(source.stageReceiptId) || source.stageReceiptId !== crop.stageReceiptId
    || source.safeSummary.geometry !== undefined) return null;
  const normalized = bounds(value.normalizedBounds);
  const pixels = bounds(value.pixelBounds);
  if (!normalized || !pixels || normalized.x < 0 || normalized.y < 0 || normalized.x + normalized.width > 1
    || normalized.y + normalized.height > 1 || ![pixels.x, pixels.y, pixels.width, pixels.height].every(Number.isInteger)
    || pixels.x !== Math.floor(normalized.x * value.sourceWidth) || pixels.y !== Math.floor(normalized.y * value.sourceHeight)
    || pixels.width !== Math.ceil((normalized.x + normalized.width) * value.sourceWidth) - pixels.x
    || pixels.height !== Math.ceil((normalized.y + normalized.height) * value.sourceHeight) - pixels.y
    || crop.width !== pixels.width || crop.height !== pixels.height
    || !transform(value.cropToSource, pixels.x, pixels.y) || !transform(value.sourceToCrop, -pixels.x, -pixels.y)) return null;
  return { source, bounds: pixels, label: value.regionCode };
}

function readBlockPolygon(value: unknown, source: FileParseArtifact): Point[] | null {
  if (!object(value) || !object(value.region) || value.region.frame !== 'INPUT_IMAGE' || !dimensions(source)) return null;
  if (Array.isArray(value.region.pixelPolygon) && value.region.pixelPolygon.length) {
    return readPolygon(value.region.pixelPolygon, source.width, source.height);
  }
  const normalized = readPolygon(value.region.normalizedPolygon, 1, 1);
  return normalized?.map(point => ({ x: point.x * source.width!, y: point.y * source.height! })) ?? null;
}

function readPolygon(value: unknown, width: number, height: number): Point[] | null {
  if (!Array.isArray(value) || value.length < 3 || value.length > 64) return null;
  const result: Point[] = [];
  for (const point of value) {
    if (!object(point) || !finite(point.x) || !finite(point.y) || point.x < 0 || point.y < 0 || point.x > width || point.y > height) return null;
    result.push({ x: point.x, y: point.y });
  }
  const twiceArea = result.reduce((sum, point, index) => {
    const next = result[(index + 1) % result.length];
    return sum + point.x * next.y - next.x * point.y;
  }, 0);
  return Math.abs(twiceArea) > 0 ? result : null;
}

function transform(value: unknown, x: number, y: number) {
  return object(value) && value.scaleX === 1 && value.scaleY === 1 && value.translateX === x && value.translateY === y;
}

function bounds(value: unknown): Bounds | null {
  return object(value) && finite(value.x) && finite(value.y) && finite(value.width) && finite(value.height)
    && value.width > 0 && value.height > 0 ? { x: value.x, y: value.y, width: value.width, height: value.height } : null;
}

function dimensions(value: FileParseArtifact): value is FileParseArtifact & { width: number; height: number } {
  return positiveInteger(value.width) && positiveInteger(value.height);
}

function positiveInteger(value: unknown): value is number { return finite(value) && Number.isSafeInteger(value) && value > 0; }
function finite(value: unknown): value is number { return typeof value === 'number' && Number.isFinite(value); }
function id(value: unknown): value is string { return typeof value === 'string' && /^[1-9]\d{0,18}$/.test(value); }
function object(value: unknown): value is Record<string, unknown> { return typeof value === 'object' && value !== null && !Array.isArray(value); }
function image(artifact: FileParseArtifact) { return artifact.contentType.toLowerCase().startsWith('image/'); }
