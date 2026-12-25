import { assertions } from './goldenComparison';
import { zipSync } from 'fflate';
import { checksum, record, type DemoRequest } from './runtime';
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
    expected: sampleDocument,
    assertions
  };
}

export function createEvidence(
  tenantId: string,
  profiles: ReturnType<typeof createParseProfiles>,
  requests: ReturnType<typeof createParseRequests>
) {
  return ({ path, params }: DemoRequest, requestId: string) => {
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
      const entry = {
        ...context,
        evidenceArtifactId,
        sourceArtifactId,
        rawArtifactId,
        debugRawFileId: null,
        rulePath: '/fields/0',
        ruleDigest: artifact.checksumSha256,
        target: '/code',
        layer: 'VALUE',
        reason: 'SELECTED',
        pageId: '1',
        frameIndex: 0,
        blockId: 'code',
        providerPath: '/pages/0/blocks/0',
        inputBounds: null,
        geometry: {
          space: 'SOURCE_NORMALIZED_TOP_LEFT',
          artifactId: sourceArtifactId,
          pageIndex: 0,
          width: 720,
          height: 920,
          polygon: [
            { x: 0.4, y: 0.465 },
            { x: 0.566, y: 0.465 },
            { x: 0.566, y: 0.5 },
            { x: 0.4, y: 0.5 }
          ],
          chain: [],
          unlocatableReason: null
        }
      };
      const entries =
        (!params.get('target') || params.get('target') === entry.target) &&
        (!params.get('layer') || params.get('layer') === entry.layer)
          ? [entry]
          : [];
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
