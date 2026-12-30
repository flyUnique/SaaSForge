import type {
  FileParseDebugSourceRoot,
  FileParseDebugSourceSelection,
  FileParseDebugSourceReplay
} from '../../../packages/platform-console/src/entities/file-parsing/debugTypes';
import type { createParseProfiles } from './parseProfiles';
import { sampleArtifact, type createParseRequests } from './parseRequests';
import { extractionPages, extractions, rootCode } from './parseTimeline';
import { MockFailure, record, rowsAfterId, type DemoRequest } from './runtime';

type Row = ReturnType<ReturnType<typeof createParseRequests>['find']>['row'];
type Root = { root: FileParseDebugSourceRoot; pages: ReturnType<typeof extractionPages> };
const coverageLimit = 100;

function replayCandidates({ root, pages }: Root) {
  const { rootUnitId, requestId, groupOrder, unitState } = root;
  const truncated = pages.length > coverageLimit;
  const canReplay = unitState === 'SUCCEEDED';
  const raw: FileParseDebugSourceReplay = {
    artifactId: groupOrder === 1 ? requestId + '07' : requestId + '4' + String(groupOrder).padStart(3, '0'),
    role: 'EXTRACTED_JSON',
    pageIndex: pages[0]?.pageIndex ?? null,
    contentType: 'application/json',
    checksumSha256: sampleArtifact.checksumSha256,
    producerUnitId: rootUnitId,
    producerCode: root.rootCode,
    producerState: unitState,
    pageArtifactIds: pages.slice(0, coverageLimit).map((item) => item.artifactId),
    coverageTruncated: truncated,
    selectable: canReplay && !truncated,
    availability: truncated ? 'REPLAY_COVERAGE_LIMIT' : canReplay ? 'REQUIRES_ADMISSION' : 'PRODUCER_OUTPUT_UNAVAILABLE'
  };
  if (!truncated) return [raw];
  // The long document also has per-page OCR receipts. Its aggregate cannot prove more than 100 pages.
  return [
    raw,
    ...pages.map((page, i) => ({
      ...raw,
      artifactId: requestId + '3' + String(i + 1).padStart(3, '0'),
      role: 'OCR_RAW',
      pageIndex: page.pageIndex,
      producerUnitId: requestId + '7' + String(i + 1).padStart(3, '0'),
      producerCode: root.rootCode + '.page-' + (i + 1),
      pageArtifactIds: [page.artifactId],
      coverageTruncated: false,
      selectable: canReplay,
      availability: canReplay ? 'REQUIRES_ADMISSION' : 'PRODUCER_OUTPUT_UNAVAILABLE'
    }))
  ];
}

function sourceBindings(row: Row, profiles: ReturnType<typeof createParseProfiles>): Root[] {
  const { requestId } = row;
  const profile = profiles.get(row.profileCode);
  const version = record(profile.versions, (item) => item.profileVersionId === row.profileVersionId);
  const stage = extractions(row).at(-1);
  return stage
    ? row.groups.map((group) => {
        const pages = extractionPages(row, group);
        const order = group.groupOrder;
        return {
          pages,
          root: {
            requestId,
            rootUnitId: order === 1 ? requestId + '15' : requestId + '5' + String(order).padStart(3, '0'),
            rootCode: order === 1 ? rootCode : 'document-' + order,
            groupId: group.groupId,
            groupCode: group.groupCode,
            groupType: group.groupType,
            groupOrder: order,
            groupState: group.state,
            profileId: profile.profileId,
            profileVersionId: version.profileVersionId,
            profileCode: row.profileCode,
            profileVersion: version.versionNo,
            profileContentHash: version.contentHash,
            businessHandlerCode: profile.businessHandlerCode,
            unitState: stage.status,
            generation: '1',
            attempt: stage.stageAttempt,
            pageCount: pages.length,
            availability: 'METADATA_ONLY'
          }
        };
      })
    : [];
}

function invalidSource(kind: string): never {
  throw new MockFailure('FILE_PARSE_DEBUG_SOURCE_' + kind);
}

// Use the full catalog for admission, independently of which cursor the UI last read.
export function validateGoldenSource(
  row: Row,
  profiles: ReturnType<typeof createParseProfiles>,
  source: FileParseDebugSourceSelection,
  mode: string
) {
  const { roots } = source;
  if (mode !== 'PARSE_COMPARE' && mode !== 'RULE_REPLAY') invalidSource('MODE');
  if (!roots.length || new Set(roots.map((item) => item.rootCode)).size !== roots.length) invalidSource('ROOT');
  const bindings = sourceBindings(row, profiles);
  for (const selected of roots) {
    const { rootCode, groupId, pageArtifactIds, replayArtifactIds } = selected;
    const binding = bindings.find(({ root }) => root.rootCode === rootCode && root.groupId === groupId);
    if (!binding) invalidSource('ROOT');
    const selectedPages = new Set(pageArtifactIds);
    const ordered = binding.pages.map((page) => page.artifactId).filter((id) => selectedPages.has(id));
    if (
      !ordered.length ||
      ordered.length !== pageArtifactIds.length ||
      ordered.some((id, i) => id !== pageArtifactIds[i])
    )
      invalidSource('PAGE_ORDER');
    if (!replayArtifactIds.length) {
      if (mode === 'RULE_REPLAY') invalidSource('REPLAY_INPUT_MISSING');
      continue;
    }
    const available = new Map(
      replayCandidates(binding)
        .filter((item) => item.selectable)
        .map((item) => [item.artifactId, item])
    );
    if (new Set(replayArtifactIds).size !== replayArtifactIds.length) invalidSource('REPLAY_SOURCE');
    const covered = new Set<string>();
    for (const id of replayArtifactIds) {
      const candidate = available.get(id);
      if (!candidate || !candidate.pageArtifactIds.every((page) => selectedPages.has(page)))
        invalidSource('REPLAY_SOURCE');
      candidate.pageArtifactIds.forEach((page) => covered.add(page));
    }
    if (covered.size !== selectedPages.size) invalidSource('REPLAY_INPUT_INCOMPLETE');
  }
}

export function sourceCatalog(
  row: Row,
  profiles: ReturnType<typeof createParseProfiles>,
  { path, params }: Pick<DemoRequest, 'path' | 'params'>
) {
  const requestId = row.requestId;
  const mode = params.get('mode') ?? 'RULE_REPLAY';
  const limit = Number(params.get('limit') ?? (path.endsWith('/roots') ? 20 : 100));
  if (!Number.isInteger(limit) || limit < 1 || limit > 100) throw new MockFailure('来源分页条数无效');
  const bindings = sourceBindings(row, profiles);
  if (path.endsWith('/roots')) {
    const rows = rowsAfterId(
      bindings.map((item) => item.root),
      'rootUnitId',
      params.get('afterId')
    );
    const entries = rows.slice(0, limit);
    return {
      requestId,
      mode,
      entries,
      nextAfterId: rows.length > limit ? entries.at(-1)!.rootUnitId : null,
      hasMore: rows.length > limit,
      requiresAdmission: true,
      availability: entries.length ? 'METADATA_ONLY' : 'NO_ROOTS_ON_THIS_PAGE'
    };
  }
  const code = path.split('/').at(-2);
  const { root, pages } = record(bindings, (item) => item.root.rootCode === code);
  const offset = Number(params.get('pageOffset') ?? 0);
  if (!Number.isInteger(offset) || offset < 0 || offset > 20000) throw new MockFailure('来源页偏移无效');
  const end = offset + limit;
  // Match FileParseDebugSourceSelectionQuery: advance over the request before filtering by ROOT.
  const scanned = rowsAfterId(bindings.flatMap(replayCandidates), 'artifactId', params.get('replayAfterId'));
  const ids = new Set(pages.map((page) => page.artifactId));
  return {
    root,
    mode,
    pages: pages.slice(offset, end).map((item, i) => ({
      ...item,
      role: item.artifactRole,
      rootOrder: i + offset,
      groupItemOrder: i + offset,
      groupItemRole: 'PAGE',
      selectable: true,
      availability: 'REQUIRES_ADMISSION'
    })),
    nextPageOffset: end < pages.length ? end : null,
    hasMorePages: end < pages.length,
    replay: scanned.slice(0, limit).filter((item) => item.pageArtifactIds.some((id) => ids.has(id))),
    nextReplayAfterId: scanned.length > limit ? scanned[limit - 1].artifactId : null,
    hasMoreReplay: scanned.length > limit,
    requiresAdmission: true,
    availability: root.availability
  };
}
