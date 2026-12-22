import type { FileParseDiagnosticEntry, FileParseDiagnosticStep } from '../../../entities/file-parsing/debugTypes';

type Point = { x: number; y: number };
export type DiagnosticView = {
  kind: 'SOURCE' | 'TECHNICAL'; id: string; pageIndex: number | null;
  width: number | null; height: number | null; digest: string | null;
  label: string; step: number | null;
};
export function diagnosticViewKey(view: DiagnosticView) { return `${view.kind}:${view.id}:${view.pageIndex ?? 'image'}`; }

/** Choices come exclusively from the currently authorized diagnostic proof, never editor rules or arbitrary file codes. */
export function diagnosticViews(entry: FileParseDiagnosticEntry): DiagnosticView[] {
  const geometry = entry.geometry;
  const original: DiagnosticView = { kind: 'SOURCE', id: geometry.artifactId, pageIndex: geometry.pageIndex,
    width: geometry.width, height: geometry.height, digest: geometry.chain[geometry.chain.length - 1]?.sourceDigest ?? null,
    label: `原始来源 ${geometry.artifactId} · 原页索引 ${geometry.pageIndex ?? '无'}`, step: null };
  if (chainProblem(entry)) return [original];
  return [original, ...geometry.chain.map((step, index): DiagnosticView => ({
    kind: step.technicalFileId ? 'TECHNICAL' : 'SOURCE', id: step.technicalFileId ?? step.artifactId!,
    // A rendered page/crop is its own image body, not page N of that image.
    pageIndex: null, width: step.outputToSource.outputWidth, height: step.outputToSource.outputHeight,
    digest: step.outputDigest, label: `${index === 0 ? '解析输入' : '派生中间页'} · ${step.kind} ${step.technicalFileId ?? step.artifactId}`, step: index
  }))].filter((view, index, views) => views.findIndex(other => diagnosticViewKey(other) === diagnosticViewKey(view)) === index);
}

export function locateDiagnostic(entry: FileParseDiagnosticEntry, view: DiagnosticView, measured: { width: number; height: number }): { polygon: Point[]; reason: string | null } {
  const fail = (reason: string) => ({ polygon: [], reason });
  if (entry.geometry.unlocatableReason) return fail(entry.geometry.unlocatableReason);
  const problem = chainProblem(entry);
  if (problem) return fail(problem);
  const matched = diagnosticViews(entry).find(candidate => diagnosticViewKey(candidate) === diagnosticViewKey(view));
  if (!matched || matched.digest !== view.digest || matched.width !== view.width || matched.height !== view.height) return fail('BODY_NOT_IN_PROOF');
  if (measured.width !== matched.width || measured.height !== matched.height) return fail('BODY_DIMENSIONS_MISMATCH');
  if (!validPolygon(entry.geometry.polygon)) return fail('MISSING_OR_INVALID_POLYGON');
  let points = inputPolygon(entry);
  if (entry.geometry.chain.length) {
    if (!points) return fail('MISSING_NATIVE_GEOMETRY');
    const first = entry.geometry.chain[0].outputToSource;
    let pixels = points.map(point => ({ x: point.x * first.outputWidth, y: point.y * first.outputHeight }));
    let selected: Point[] | undefined;
    entry.geometry.chain.forEach((step, index) => {
      const matrix = step.outputToSource;
      if (matched.step === index) selected = pixels.map(point => ({ x: point.x / matrix.outputWidth, y: point.y / matrix.outputHeight }));
      pixels = transform(pixels, step);
    });
    const expected = pixels.map(point => ({ x: point.x / entry.geometry.width!, y: point.y / entry.geometry.height! }));
    if (expected.some((point, index) => Math.abs(point.x - entry.geometry.polygon[index]?.x) > 1e-7 || Math.abs(point.y - entry.geometry.polygon[index]?.y) > 1e-7)) return fail('POLYGON_CHAIN_MISMATCH');
    points = matched.step === null ? entry.geometry.polygon : selected ?? null;
  } else points = entry.geometry.polygon;
  return points && validPolygon(points) ? { polygon: points, reason: null } : fail('MISSING_OR_INVALID_POLYGON');
}
function validPolygon(points: Point[]) {
  return points.length === 4 && points.every(point => Number.isFinite(point.x) && Number.isFinite(point.y) && point.x >= 0 && point.x <= 1 && point.y >= 0 && point.y <= 1);
}
function inputPolygon(entry: FileParseDiagnosticEntry): Point[] | null {
  const b = entry.inputBounds;
  if (!b || b.left >= b.right || b.top >= b.bottom) return null;
  const points = [{ x: b.left, y: b.top }, { x: b.right, y: b.top }, { x: b.right, y: b.bottom }, { x: b.left, y: b.bottom }];
  return validPolygon(points) ? points : null;
}
function transform(points: Point[], step: FileParseDiagnosticStep) {
  const m = step.outputToSource;
  return points.map(p => ({ x: m.a * p.x + m.c * p.y + m.tx, y: m.b * p.x + m.d * p.y + m.ty }));
}
function chainProblem(entry: FileParseDiagnosticEntry): string | null {
  const { chain, artifactId, width, height } = entry.geometry;
  if (chain.length > 64) return 'CHAIN_LIMIT';
  if (!chain.length) return artifactId === entry.sourceArtifactId ? null : 'UNVERIFIED_ORIGIN';
  let current = entry.sourceArtifactId;
  let previous: FileParseDiagnosticStep | undefined;
  const seen = new Set<string>();
  for (const [index, step] of chain.entries()) {
    const matrix = step.outputToSource;
    const identity = step.technicalFileId ? `file:${step.technicalFileId}` : `artifact:${step.artifactId}`;
    if (seen.has(identity)) return 'CHAIN_LOOP';
    seen.add(identity);
    if (![step.sourceDigest, step.outputDigest, step.recipeDigest].every(digest => /^[a-f0-9]{64}$/.test(digest))) return 'CHAIN_DIGEST_INVALID';
    if (!Object.values(matrix).every(Number.isFinite) || [matrix.sourceWidth, matrix.sourceHeight, matrix.outputWidth, matrix.outputHeight].some(dimension => !Number.isSafeInteger(dimension) || dimension <= 0) || Math.abs(matrix.a * matrix.d - matrix.b * matrix.c) < 1e-12) return 'CHAIN_MATRIX_INVALID';
    if (step.kind === 'DEBUG_RECIPE') {
      if (index !== 0 || !step.technicalFileId || step.artifactId !== null || step.sourceArtifactId !== current) return 'CHAIN_PARENT_MISMATCH';
    } else if (!step.artifactId || step.technicalFileId !== null || step.artifactId !== current || step.artifactId === step.sourceArtifactId) return 'CHAIN_PARENT_MISMATCH';
    if (previous && (previous.sourceDigest !== step.outputDigest || previous.outputToSource.sourceWidth !== matrix.outputWidth || previous.outputToSource.sourceHeight !== matrix.outputHeight)) return 'CHAIN_CONTINUITY_MISMATCH';
    current = step.sourceArtifactId;
    previous = step;
  }
  const finalPage = [...chain].reverse().find(step => step.pageIndex !== null)?.pageIndex;
  if (finalPage !== undefined && finalPage !== entry.geometry.pageIndex) return 'CHAIN_PAGE_MISMATCH';
  if (seen.has(`artifact:${current}`)) return 'CHAIN_LOOP';
  if (current !== artifactId || previous?.outputToSource.sourceWidth !== width || previous.outputToSource.sourceHeight !== height) return 'CHAIN_ORIGIN_MISMATCH';
  return null;
}
