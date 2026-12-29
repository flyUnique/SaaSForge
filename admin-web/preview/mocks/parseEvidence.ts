import { exactAssertions } from './goldenComparison';
import { zipSync } from 'fflate';
import { checksum, matchesFields, record, type DemoRequest } from './runtime';
import { sampleArtifact, sampleDocument, type createParseRequests } from './parseRequests';
import { attachmentUrl, sampleImage, sampleOcrInput, sampleUrl } from './parseImages';
import {
  debugTimeline,
  evidenceArtifact,
  evidenceId,
  extractions,
  productionTimeline,
  rootCode,
  extractionPages,
  selectedDecision,
  type DebugExecution
} from './parseTimeline';
import { demoCode, type createParseProfiles } from './parseProfiles';

export function offsetPage<T>(items: T[], params: URLSearchParams) {
  const offset = Number(params.get('offset') ?? 0),
    limit = Number(params.get('limit') ?? 20);
  return items.slice(offset, offset + limit);
}
// Only the fields are business expectations. Source IDs belong to the selected request.
export const layoutAssertions = {
  ...exactAssertions,
  ignoredPaths: ['/fieldEvidence'],
  expectedPageCount: 2,
  expectedCandidateCount: 1
};
const blocks = [
  { blockId: 'code', left: 0.4, right: 0.566 },
  { blockId: 'department', left: 0.1, right: 0.21 }
];
export function layoutEvidence(requestId: string, pageIds: string[], files: DebugExecution['files'] = []) {
  return blocks.flatMap(({ blockId }, pageIndex) => {
    const sourceArtifactId = requestId + (pageIndex === 0 ? '01' : '06');
    const file = files.find((item) => item.page.artifactId === sourceArtifactId);
    return pageIds.includes(sourceArtifactId)
      ? [
          {
            target: '/' + blockId,
            sourceArtifactId,
            rawArtifactId: file ? undefined : requestId + '07',
            debugRawFileId: file?.fileId,
            sources: [{ blockId, providerPath: '/pages/' + pageIndex + '/blocks/0' }]
          }
        ]
      : [];
  });
}
let archive: Promise<Blob> | undefined;
async function reference(download: boolean) {
  archive ??= Promise.all([sampleImage(), sampleImage(attachmentUrl)]).then(
    async ([first, second]) =>
      new Blob(
        [
          zipSync({
            '01.png': new Uint8Array(await first.arrayBuffer()),
            '02.png': new Uint8Array(await second.arrayBuffer())
          })
        ],
        { type: 'application/zip' }
      )
  );
  const blob = await archive;
  const sampleFilename = 'example.zip';
  if (download)
    return new Response(blob, { headers: { 'Content-Disposition': 'attachment; filename="' + sampleFilename + '"' } });
  return {
    profileCode: demoCode,
    profileVersionNo: 1,
    sampleFilename,
    sampleContentType: blob.type,
    sampleSizeBytes: blob.size,
    sampleChecksumSha256: await checksum(await blob.arrayBuffer()),
    description: '资料提交确认单',
    instructions: ['上传示例文件并创建解析任务', '用任务编号选择来源，核对样本与候选字段。'],
    expected: { fields: sampleDocument },
    assertions: layoutAssertions
  };
}

export function createEvidence(
  tenantId: string,
  profiles: ReturnType<typeof createParseProfiles>,
  requests: ReturnType<typeof createParseRequests>
) {
  return async ({ path, params }: DemoRequest, requestId: string, debug?: DebugExecution) => {
    if (path.startsWith('/file-parsing/debug/demo-profile/reference')) return reference(path.endsWith('/file'));
    const { row, inputs } = requests.find(requestId);
    const sources = extractionPages(row);
    const artifact = sources[0],
      sourceArtifactId = artifact.artifactId,
      rawArtifactId = requestId + '07';
    const profile = profiles.get(row.profileCode);
    const version = record(profile.versions, (item) => item.profileVersionId === row.profileVersionId);
    const unitId = requestId + '15';
    const mode = params.get('mode') ?? 'RULE_REPLAY';
    if (path.startsWith('/file-parsing/debug/sources/')) {
      const group = row.groups[0];
      const stage = extractions(row).at(-1);
      if (!stage || BigInt(unitId) <= BigInt(params.get('afterId') ?? 0)) {
        return {
          requestId,
          mode,
          entries: [],
          nextAfterId: null,
          hasMore: false,
          requiresAdmission: true,
          availability: 'NO_ROOTS_ON_THIS_PAGE'
        };
      }
      const root = {
        requestId,
        rootUnitId: unitId,
        rootCode,
        groupId: group.groupId,
        groupCode: group.groupCode,
        groupType: group.groupType,
        groupOrder: group.groupOrder,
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
        pageCount: sources.length,
        availability: 'METADATA_ONLY'
      };
      if (path.endsWith('/roots'))
        return {
          requestId,
          mode,
          entries: [root],
          nextAfterId: null,
          hasMore: false,
          requiresAdmission: true,
          availability: 'METADATA_ONLY'
        };
      const pages = sources.map((item, i) => ({
        ...item,
        role: item.artifactRole,
        rootOrder: i,
        groupItemOrder: i,
        groupItemRole: 'PAGE',
        selectable: true,
        availability: 'REQUIRES_ADMISSION'
      }));
      const raw = {
        artifactId: rawArtifactId,
        role: 'EXTRACTED_JSON',
        pageIndex: 0,
        contentType: 'application/json',
        checksumSha256: sampleArtifact.checksumSha256,
        producerUnitId: unitId,
        producerCode: rootCode,
        producerState: stage.status,
        pageArtifactIds: pages.map((item) => item.artifactId),
        coverageTruncated: false,
        selectable: stage.status === 'SUCCEEDED',
        availability: stage.status === 'SUCCEEDED' ? 'REQUIRES_ADMISSION' : 'PRODUCER_OUTPUT_UNAVAILABLE'
      };
      const offset = Number(params.get('pageOffset') ?? 0);
      const end = offset + Number(params.get('limit') ?? 100);
      return {
        root,
        mode,
        pages: pages.slice(offset, end),
        nextPageOffset: end < pages.length ? end : null,
        hasMorePages: end < pages.length,
        replay: BigInt(rawArtifactId) > BigInt(params.get('replayAfterId') ?? 0) ? [raw] : [],
        nextReplayAfterId: null,
        hasMoreReplay: false,
        requiresAdmission: true,
        availability: 'METADATA_ONLY'
      };
    }
    const offset = Number(params.get('offset') ?? 0),
      limit = Number(params.get('limit') ?? 20);
    function page<T>(entries: T[]) {
      return {
        entries: offsetPage(entries, params),
        offset,
        limit,
        hasMore: offset + limit < entries.length,
        truncated: false
      };
    }
    const files = debug?.files ?? [];
    if (path.endsWith('/timeline')) {
      if (debug) return page(await debugTimeline(debug));
      return page(matchesFields(params, { rootCode }, ['rootCode']) ? productionTimeline(row) : []);
    }
    if (path.endsWith('/failed-diagnostics')) {
      const afterId = BigInt(params.get('afterId') ?? 0);
      const failed = extractions(row).filter(
        (stage) =>
          stage.status === 'FAILED' &&
          matchesFields(params, { rootCode }, ['rootCode']) &&
          BigInt(stage.receiptId) > afterId
      );
      const entries = await Promise.all(
        failed.slice(0, limit).map(async (stage) => ({
          id: stage.receiptId,
          tenantId,
          sourceAppId: profiles.appId,
          requestId,
          unitId,
          rootUnitCode: rootCode,
          generation: '1',
          attempt: stage.stageAttempt,
          planDigest: sampleArtifact.checksumSha256,
          stageReceiptId: stage.receiptId,
          rawStageReceiptId: stage.receiptId,
          sourceArtifactId,
          rawArtifactId,
          evidenceArtifactId: evidenceId(row, stage),
          sourceDigest: artifact.checksumSha256,
          rawDigest: artifact.checksumSha256,
          evidenceDigest: (await evidenceArtifact(row, stage)).checksumSha256,
          failedAt: stage.createdAt,
          errorCode: stage.errorCode,
          retryable: stage.retryable,
          failureKind: 'CONTENT',
          executionReference: stage.invocationCode
        }))
      );
      const hasMore = failed.length > entries.length;
      return { entries, nextAfterId: hasMore ? entries.at(-1)?.id : null, hasMore };
    }
    if (path.endsWith('/content')) {
      const id = path.split('/').at(-2);
      if (path.includes('/technical-files/')) {
        const input = files.find((item) => item.input?.fileId === id)?.input;
        if (input) {
          const { body } = await sampleOcrInput(input.pageIndex);
          return new Response(body, { headers: { 'Content-Disposition': 'inline; filename="input.png"' } });
        }
        const file = record(files, (item) => item.fileId === id);
        const key = file.page.pageIndex === 0 ? 'code' : 'department';
        const value = sampleDocument[key];
        return Response.json(
          {
            providerRequestId: [file.side, file.page.artifactId, file.callId].join('-'),
            documentType: sampleDocument.documentType,
            fields: [{ key, value, confidence: 0.99 }],
            textBlocks: [{ text: value, confidence: 0.99 }],
            tables: [],
            warnings: []
          },
          { headers: { 'Content-Disposition': 'inline; filename="ocr.json"' } }
        );
      }
      const source = record(
        sources,
        (item) => item.artifactId === id && (!debug || debug.pageIds.includes(item.artifactId))
      );
      if (source.artifactRole === 'INPUT') {
        const input = record(inputs, (item) => item.fileCode === source.fileCode);
        return new Response(input.upload.read(), { headers: { 'Content-Disposition': 'attachment' } });
      }
      const body = await sampleImage(source.pageIndex === 1 ? attachmentUrl : sampleUrl);
      return new Response(body, { headers: { 'Content-Disposition': 'inline; filename="sample.png"' } });
    }
    if (path.includes('/diagnostics')) {
      const stage = debug
        ? undefined
        : record(extractions(row), (entry) => evidenceId(row, entry) === path.split('/').at(-1));
      const side = debug && record(debug.sides, (value) => value === params.get('side'));
      const context = {
        rootCode,
        location: debug ? selectedDecision.location : rootCode,
        state: debug ? selectedDecision.state : stage?.status === 'FAILED' ? 'CONTENT_FAILED' : 'SUCCEEDED',
        errorCode: stage?.errorCode ?? null
      };
      const sideFiles = files.filter((item) => item.side === side);
      const steps = new Map(
        await Promise.all(
          sideFiles
            .flatMap((file) => (file.input ? [file.input] : []))
            .map(async (input) => {
              const { geometry } = await sampleOcrInput(input.pageIndex);
              return [
                input.pageIndex,
                { ...geometry, kind: 'DEBUG_RECIPE', artifactId: null, technicalFileId: input.fileId }
              ] as const;
            })
        )
      );
      const entries = layoutEvidence(requestId, debug?.pageIds ?? sources.map((item) => item.artifactId), sideFiles)
        .flatMap((item) => {
          const source = record(row.artifacts, (page) => page.artifactId === item.sourceArtifactId);
          const { pageIndex } = source;
          if (pageIndex === undefined || !source.width || !source.height) return [];
          const { left, right } = blocks[pageIndex];
          const top = 0.465,
            bottom = 0.5;
          const step = steps.get(pageIndex);
          const matrix = step?.outputToSource;
          const inputBounds = matrix
            ? {
                left: (left * source.width - matrix.tx) / (matrix.a * matrix.outputWidth),
                right: (right * source.width - matrix.tx) / (matrix.a * matrix.outputWidth),
                top: (top * source.height - matrix.ty) / (matrix.d * matrix.outputHeight),
                bottom: (bottom * source.height - matrix.ty) / (matrix.d * matrix.outputHeight)
              }
            : { left, right, top, bottom };
          return {
            ...context,
            evidenceArtifactId: stage ? evidenceId(row, stage) : null,
            sourceArtifactId: item.sourceArtifactId,
            rawArtifactId: item.rawArtifactId ?? null,
            debugRawFileId: item.debugRawFileId ?? null,
            rulePath: '/fields/' + pageIndex,
            ruleDigest: source.checksumSha256,
            target: item.target,
            layer: 'VALUE',
            reason: 'SELECTED',
            pageId: String(pageIndex + 1),
            frameIndex: pageIndex,
            ...item.sources[0],
            inputBounds,
            geometry: {
              space: 'SOURCE_NORMALIZED_TOP_LEFT',
              artifactId: source.artifactId,
              pageIndex,
              width: source.width,
              height: source.height,
              polygon: [
                { x: left, y: top },
                { x: right, y: top },
                { x: right, y: bottom },
                { x: left, y: bottom }
              ],
              chain: step ? [{ ...step, sourceArtifactId: source.artifactId }] : [],
              unlocatableReason: null
            }
          };
        })
        .filter((item) =>
          matchesFields(
            params,
            { ...item, originalArtifactId: item.geometry.artifactId, originalPageIndex: item.geometry.pageIndex },
            [
              'rulePath',
              'ruleDigest',
              'pageId',
              'layer',
              'originalArtifactId',
              'originalPageIndex',
              'rootCode',
              'location'
            ]
          )
        );
      return {
        version: 2,
        schema: 'layout-diagnostics-v2',
        ...page(entries),
        truncatedRules: [],
        contexts: [
          {
            ...context,
            unitId: debug ? null : unitId,
            generation: debug ? null : '1',
            attempt: debug?.detail.attempt ?? stage?.stageAttempt
          }
        ]
      };
    }
  };
}
