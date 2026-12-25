import { assertions } from './goldenComparison';
import { zipSync } from 'fflate';
import { checksum, matchesFields, record, type DemoRequest } from './runtime';
import { attachmentUrl, sampleArtifact, sampleDocument, sampleUrl, type createParseRequests } from './parseRequests';
import { demoCode, type createParseProfiles } from './parseProfiles';

export function offsetPage<T>(items: T[], params: URLSearchParams) {
  const offset = Number(params.get('offset') ?? 0),
    limit = Number(params.get('limit') ?? 20);
  return items.slice(offset, offset + limit);
}
const images = new Map<string, Promise<Blob>>();
export function sampleImage(url = sampleUrl) {
  let image = images.get(url);
  if (!image)
    image = (async () => {
      const element = new Image();
      element.src = url;
      await element.decode();
      const canvas = document.createElement('canvas');
      canvas.width = element.width;
      canvas.height = element.height;
      canvas.getContext('2d')!.drawImage(element, 0, 0);
      return new Promise<Blob>((resolve, reject) =>
        canvas.toBlob((blob) => (blob ? resolve(blob) : reject(new Error('样本生成失败'))), 'image/png')
      );
    })();
  images.set(url, image);
  return image;
}
// Only the fields are business expectations. Source IDs belong to the selected request.
export const layoutAssertions = { ...assertions, ignoredPaths: ['/fieldEvidence'] };
const blocks = [
  { blockId: 'code', left: 0.4, right: 0.566 },
  { blockId: 'department', left: 0.1, right: 0.21 }
];
export function layoutEvidence(requestId: string, pageIds: string[]) {
  return blocks.flatMap(({ blockId }, pageIndex) => {
    const sourceArtifactId = requestId + (pageIndex === 0 ? '01' : '06');
    return pageIds.includes(sourceArtifactId)
      ? [
          {
            target: '/' + blockId,
            sourceArtifactId,
            rawArtifactId: requestId + '07',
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
  return ({ path, params }: DemoRequest, requestId: string, selectedPages?: string[]) => {
    if (path.startsWith('/file-parsing/debug/demo-profile/reference')) return reference(path.endsWith('/file'));
    const { row } = requests.find(requestId);
    const artifact = row.artifacts[0],
      sourceArtifactId = artifact.artifactId,
      rawArtifactId = requestId + '07',
      evidenceArtifactId = requestId + '08';
    const profile = profiles.get(row.profileCode);
    const version = record(profile.versions, (item) => item.profileVersionId === row.profileVersionId);
    const unitId = requestId + '15',
      rootCode = 'document-1';
    const location = 'body';
    const mode = params.get('mode') ?? 'RULE_REPLAY';
    if (path.startsWith('/file-parsing/debug/sources/')) {
      const group = row.groups[0];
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
        unitState: 'SUCCEEDED',
        generation: '1',
        attempt: 1,
        pageCount: row.artifactCount,
        availability: 'AVAILABLE'
      };
      if (path.endsWith('/roots'))
        return {
          requestId,
          mode,
          entries: [root],
          nextAfterId: null,
          hasMore: false,
          requiresAdmission: true,
          availability: 'AVAILABLE'
        };
      const pages = row.artifacts.map((item, i) => ({
        ...item,
        role: item.artifactRole,
        rootOrder: i,
        groupItemOrder: i,
        groupItemRole: 'PAGE',
        selectable: true,
        availability: 'AVAILABLE'
      }));
      const raw = {
        artifactId: rawArtifactId,
        role: 'EXTRACTED_JSON',
        pageIndex: 0,
        contentType: 'application/json',
        checksumSha256: sampleArtifact.checksumSha256,
        producerUnitId: unitId,
        producerCode: rootCode,
        producerState: 'SUCCEEDED',
        pageArtifactIds: pages.map((item) => item.artifactId),
        coverageTruncated: false,
        selectable: true,
        availability: 'AVAILABLE'
      };
      return {
        root,
        mode,
        pages,
        nextPageOffset: null,
        hasMorePages: false,
        replay: [raw],
        nextReplayAfterId: null,
        hasMoreReplay: false,
        requiresAdmission: true,
        availability: 'AVAILABLE'
      };
    }
    const offset = Number(params.get('offset') ?? 0),
      limit = Number(params.get('limit') ?? 20);
    const paging = { offset, limit, hasMore: false, truncated: false };
    if (path.endsWith('/timeline')) {
      const entries = row.stageTimeline.map((stage) => ({
        kind: 'STAGE',
        id: stage.receiptId,
        code: stage.stageCode,
        state: stage.status,
        attempt: stage.stageAttempt,
        classification: null,
        errorCode: stage.errorCode,
        at: stage.createdAt,
        nextRunAt: null,
        relatedId: null,
        inputDigest: sampleArtifact.checksumSha256,
        strategyCode: null,
        nativeFileId: null
      }));
      return { ...paging, entries: offsetPage(entries, params) };
    }
    if (path.endsWith('/failed-diagnostics')) {
      const entries = row.stageTimeline
        .filter((stage) => stage.status === 'FAILED')
        .map((stage) => ({
          id: stage.receiptId,
          tenantId,
          sourceAppId: '10',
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
          evidenceArtifactId,
          sourceDigest: artifact.checksumSha256,
          rawDigest: artifact.checksumSha256,
          evidenceDigest: artifact.checksumSha256,
          failedAt: stage.createdAt,
          errorCode: stage.errorCode,
          retryable: stage.retryable,
          failureKind: 'CONTENT',
          executionReference: stage.invocationCode
        }));
      return { entries, nextAfterId: null, hasMore: false };
    }
    if (path.endsWith('/content'))
      return sampleImage(
        path.endsWith('/' + row.artifacts[1].artifactId + '/content') ? attachmentUrl : sampleUrl
      ).then((blob) => new Response(blob, { headers: { 'Content-Disposition': 'inline; filename="sample.png"' } }));
    if (path.includes('/diagnostics')) {
      const context = { rootCode, location, state: 'SUCCEEDED', errorCode: null };
      const entries = layoutEvidence(requestId, selectedPages ?? row.artifacts.map((item) => item.artifactId))
        .map((item) => {
          const source = record(row.artifacts, (page) => page.artifactId === item.sourceArtifactId);
          const { pageIndex } = source;
          const { left, right } = blocks[pageIndex];
          return {
            ...context,
            evidenceArtifactId,
            sourceArtifactId: item.sourceArtifactId,
            rawArtifactId: item.rawArtifactId,
            debugRawFileId: null,
            rulePath: '/fields/' + pageIndex,
            ruleDigest: source.checksumSha256,
            target: item.target,
            layer: 'VALUE',
            reason: 'SELECTED',
            pageId: String(pageIndex + 1),
            frameIndex: pageIndex,
            ...item.sources[0],
            inputBounds: null,
            geometry: {
              space: 'SOURCE_NORMALIZED_TOP_LEFT',
              artifactId: source.artifactId,
              pageIndex,
              width: source.width,
              height: source.height,
              polygon: [
                { x: left, y: 0.465 },
                { x: right, y: 0.465 },
                { x: right, y: 0.5 },
                { x: left, y: 0.5 }
              ],
              chain: [],
              unlocatableReason: null
            }
          };
        })
        .filter((item) => matchesFields(params, item, ['target', 'layer']));
      return {
        version: 2,
        schema: 'layout-diagnostics-v2',
        entries: offsetPage(entries, params),
        ...paging,
        truncatedRules: [],
        contexts: [{ ...context, unitId, generation: '1', attempt: 1 }]
      };
    }
  };
}
