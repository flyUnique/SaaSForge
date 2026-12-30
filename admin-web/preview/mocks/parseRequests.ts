import type { SubmitFileParseDebugRequestPayload } from '../../../packages/platform-console/src/entities/file-parsing/types';
import {
  inputArtifacts,
  parseRequestPriority,
  resolveInputs,
  type ParseInputFiles,
  type ParseInputs
} from './parseInputs';
import { attachmentUrl, sampleUrl } from './parseImages';
import { evidenceArtifact, extractionPages, extractions } from './parseTimeline';
import { parseFlowFacts } from './parseFlows';
import { advance, MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';
import { demoCode, type createParseProfiles } from './parseProfiles';
import type { Enqueue } from './operations';
const now = () => new Date().toISOString();
export const sampleDocument = {
  title: '资料提交确认单',
  documentType: '确认单',
  department: '运营组',
  code: 'DOC-001',
  pages: 2
};
export const sampleArtifact = {
  fileCode: 'parse-sample-page',
  contentType: 'image/svg+xml',
  sizeBytes: '1429',
  checksumSha256: 'e755196981375cbe82ffdf1ee9dc520347e862c64e579ac983c72af63ec4e477',
  pageIndex: 0,
  pageLabel: '提交确认单',
  width: 720,
  height: 920
};

function makeRequest(
  requestId: string,
  status: string,
  createdAt: string,
  profileVersionId: string,
  submission?: SubmitFileParseDebugRequestPayload,
  job?: ReturnType<Enqueue>,
  inputs: ParseInputs = []
) {
  const asyncJobId = job?.jobId ?? requestId + '90';
  const files = submission?.files;
  const routeConfirmation = requestId === '107';
  const safeSummary = { title: sampleDocument.title, documentType: sampleDocument.documentType };
  const inputFileCode = files?.[0].fileCode ?? sampleArtifact.fileCode;
  const artifactId = requestId + '01',
    groupId = requestId + '02',
    receiptId = requestId + '03';
  const ready = status === 'CANDIDATE_READY',
    failed = status === 'FAILED',
    pending = status === 'WAITING_CONFIRMATION';
  const checkpoint = pending
    ? {
        checkpointId: requestId + '21',
        requestId,
        asyncJobId,
        stageCode: routeConfirmation ? 'ROUTE' : 'PREPROCESS',
        stageOrder: 2,
        stageAttempt: 1,
        checkpointType: routeConfirmation ? 'ROUTE_CONFIRMATION' : 'GROUP_CONFIRMATION',
        state: 'OPEN',
        safeSummary: routeConfirmation
          ? { choices: { [groupId]: ['document.review', 'document.archive'] } }
          : { groupCount: 1 },
        versionNo: '1',
        deadlineAt: new Date(Date.now() + 3600000).toISOString(),
        createdAt
      }
    : null;
  const stage = {
    receiptId,
    stageCode: checkpoint?.stageCode ?? 'EXTRACT',
    stageOrder: checkpoint?.stageOrder ?? 3,
    processorCode: 'builtin.' + (checkpoint?.stageCode ?? 'EXTRACT').toLowerCase(),
    processorVersion: '1',
    stageAttempt: 1,
    jobAttempt: 1,
    executionTarget: 'IN_PROCESS',
    invocationCode: 'stage.' + (checkpoint?.stageCode ?? 'EXTRACT').toLowerCase(),
    status: failed ? 'FAILED' : pending ? 'WAITING_CONFIRMATION' : ready ? 'SUCCEEDED' : 'WAITING_CALLBACK',
    errorCode: failed ? 'FORMAT_UNSUPPORTED' : null,
    retryable: failed,
    createdAt,
    dispatchedAt: createdAt,
    completedAt: failed || ready ? createdAt : null,
    safeMetrics: { pages: 2 },
    durationMs: '560'
  };
  const issues = failed
    ? [
        {
          issueId: requestId + '53',
          stageReceiptId: receiptId,
          groupId,
          artifactId,
          issueCode: 'FORMAT_UNSUPPORTED',
          severity: 'ERROR',
          blocking: true,
          retryable: true,
          safeMessage: '文件格式识别失败，请核对文件后重试',
          raisedAt: createdAt
        }
      ]
    : [];
  const originals = inputArtifacts(requestId, createdAt, inputs);
  const artifact = {
    ...sampleArtifact,
    artifactId,
    inputItemId: originals[0]?.inputItemId ?? requestId + '51',
    stageReceiptId: receiptId,
    artifactRole: 'PREPROCESS_PAGE',
    groupable: true,
    restricted: false,
    safeSummary: { page: 1 },
    createdAt
  };
  const attachment = {
    ...artifact,
    artifactId: requestId + '06',
    fileCode: 'parse-attachment',
    pageIndex: 1,
    pageLabel: '附件清单',
    sizeBytes: '1092',
    checksumSha256: '8d1de5427d26cc9b078500ae1eb9814a15c401e88684d74efdd6ad9c7279045c',
    safeSummary: { page: 2 }
  };
  // DOC-125 spans the ROOT, page and replay cursors of a submitted batch.
  const pageCounts = requestId === '125' ? [101, ...Array.from({ length: 20 }, () => 1)] : [2];
  const pages = [artifact, attachment];
  let offset = 0;
  const groups = pageCounts.map((pageCount, index) => {
    const order = index + 1;
    const start = offset;
    offset += pageCount;
    while (pages.length < offset) {
      const page = pages.length + 1;
      pages.push({
        ...attachment,
        artifactId: requestId + '2' + String(page).padStart(3, '0'),
        pageIndex: page - 1,
        pageLabel: '附件清单 · 第 ' + page + ' 页',
        safeSummary: { page }
      });
    }
    return {
      groupId: index ? requestId + '6' + String(order).padStart(3, '0') : groupId,
      groupCode: 'group-' + order,
      groupType: 'GENERIC',
      groupOrder: order,
      state: pending ? 'PENDING' : 'CONFIRMED',
      confidence: 0.96,
      safeSummary: {
        pageCount,
        ...(pageCounts.length > 1 ? { artifactIds: pages.slice(start, offset).map((p) => p.artifactId) } : {})
      },
      createdAt,
      updatedAt: createdAt
    };
  });
  stage.safeMetrics.pages = pages.length;
  const row = {
    requestId,
    asyncJobId,
    status,
    profileCode: submission?.profileCode ?? demoCode,
    profileVersionId,
    bizType: submission?.bizType ?? 'FILE_PARSE_DEMO_BATCH',
    bizId: String(submission?.bizId ?? 'DOC-' + requestId),
    inputFileCode,
    inputItemCount: files?.length ?? 1,
    detailStatusRevealed: true,
    artifactCount: originals.length + pages.length,
    groupCount: groups.length,
    candidateItemCount: 0,
    qualityScore: ready ? 96 : undefined,
    issueCount: issues.length,
    warningIssueCount: 0,
    blockingIssueCount: issues.length,
    safeSummary,
    artifacts: originals.concat(pages),
    groups,
    issues,
    stageTimeline: [stage],
    activeCheckpointId: checkpoint?.checkpointId,
    retryEligible: failed,
    cancelEligible: pending || status === 'PROCESSING',
    createdAt,
    candidateReadyAt: ready ? createdAt : undefined,
    versionNo: '1'
  };
  const items: Fields[] = [];
  function provide(count: number) {
    for (let i = 0; i < count; i++) {
      const candidateItemId = requestId + '11' + i;
      items.push({
        candidateItemId,
        requestId,
        groupId: (groups[i] ?? groups[0]).groupId,
        itemCode: 'DOC-' + requestId + '-' + (i + 1),
        schemaVersion: 'document.v1',
        state: 'READY',
        candidateDigest: 'digest-' + candidateItemId,
        qualityScore: 96,
        issueCount: 0,
        blockingIssueCount: 0,
        safeSummary,
        versionNo: '1',
        createdAt,
        updatedAt: createdAt,
        candidate: { ...sampleDocument, sequence: i + 1, pages: (groups[i] ?? groups[0]).safeSummary.pageCount }
      });
    }
    Object.assign(row, {
      status: 'CANDIDATE_READY',
      qualityScore: 96,
      candidateItemCount: items.length,
      candidateReadyAt: createdAt,
      cancelEligible: false,
      retryEligible: false,
      activeCheckpointId: undefined,
      issueCount: 0,
      blockingIssueCount: 0,
      issues: []
    });
  }
  if (ready) provide(requestId === '101' ? 3 : groups.length);
  return { row, items, checkpoint, provide, job, inputs };
}
export function createParseRequests(
  tenantId: string,
  profiles: ReturnType<typeof createParseProfiles>,
  enqueue: Enqueue,
  storage: ParseInputFiles
) {
  let seq = 200;
  const demoVersionId = profiles.demoVersion.profileVersionId;
  const requests = Array.from({ length: 27 }, (_, i) =>
    makeRequest(
      String(101 + i),
      ['CANDIDATE_READY', 'FAILED', 'WAITING_CONFIRMATION', 'PROCESSING'][i % 4],
      new Date(Date.now() - i * 3600000).toISOString(),
      demoVersionId
    )
  );
  const receipts = new Map<string, { requestId: string; fingerprint: string }>();
  const find = (id: string) => record(requests, (item) => item.row.requestId === id);
  async function handle(request: DemoRequest) {
    const { path, method, params, body } = request;
    if (path === '/file-parsing/debug/requests') {
      const input = body as SubmitFileParseDebugRequestPayload;
      const { profileCode, bizType, bizId, files, idempotencyKey } = input;
      const priority = parseRequestPriority(input.priority);
      const profile = profiles.get(profileCode);
      const profileVersionId = profile.currentVersionId;
      if (profile.status !== 'ACTIVE' || !profileVersionId) throw new MockFailure('请先启用已发布的配置');
      const demo = profile.businessHandlerCode === 'file-parsing.demo-batch-v1';
      if (demo && bizType !== 'FILE_PARSE_DEMO_BATCH')
        throw new MockFailure('示例配置需要 FILE_PARSE_DEMO_BATCH 业务类型');
      const inputs = await resolveInputs(input, storage);
      const key = JSON.stringify([profileCode, idempotencyKey]);
      const fingerprint = JSON.stringify([profileVersionId, bizType, bizId, files]);
      const prior = receipts.get(key);
      if (prior) {
        if (prior.fingerprint !== fingerprint) throw new MockFailure('幂等键已用于不同的配置、业务引用或输入文件', 409);
        const { requestId, asyncJobId, status } = find(prior.requestId).row;
        return { requestId, asyncJobId, profileVersionId, status, reusedExisting: true };
      }
      const requestId = String(++seq);
      const status = demo ? 'WAITING_CONFIRMATION' : 'CANDIDATE_READY';
      const job = enqueue(
        'file-parsing.pipeline',
        bizType,
        bizId,
        demo ? {} : { requestId },
        demo ? 'WAITING_INPUT' : 'SUCCEEDED',
        { requestId, profileCode, profileVersionId }
      );
      job.triggerMode = 'THREAD';
      job.priority = priority;
      requests.unshift(makeRequest(requestId, status, now(), profileVersionId, input, job, inputs));
      receipts.set(key, { requestId, fingerprint });
      return { requestId, profileVersionId, status, asyncJobId: job.jobId, reusedExisting: false };
    }
    const [, , resource, id, action, ref, op, decision] = path.split('/');
    if (resource !== 'requests') return;
    if (!id) {
      const keyword = params.get('keyword')?.trim() ?? '';
      const requestId = /^\d+$/.test(keyword) ? keyword.replace(/^0+/, '') : undefined;
      return pageOf(
        requests
          .map(({ row }) => ({ ...row, artifactCount: row.artifacts.length + extractions(row).length }))
          .filter(
            (row) =>
              row.profileCode === params.get('profileCode') &&
              (row.bizId.includes(keyword) || row.inputFileCode.includes(keyword) || row.requestId === requestId)
          ),
        params
      );
    }
    const { row, items, checkpoint, provide, job, inputs } = find(id);
    if (!action) {
      const stages = extractions(row);
      if (!stages.length) return row;
      // Keep diagnostic JSON out of page grouping, preview navigation and Golden source selections.
      return Promise.all(stages.map((stage) => evidenceArtifact(row, stage))).then((evidence) => ({
        ...row,
        artifactCount: row.artifacts.length + evidence.length,
        artifacts: [...row.artifacts, ...evidence]
      }));
    }
    if (action === 'artifacts' && op === 'preview-url') {
      const artifact = record(row.artifacts, (item) => item.artifactId === ref);
      const original =
        artifact.artifactRole === 'INPUT' ? record(inputs, (input) => input.fileCode === artifact.fileCode) : undefined;
      if (original && !['application/pdf', 'image/png', 'image/jpeg', 'image/webp'].includes(original.contentType))
        throw new MockFailure('当前文件类型不支持预览');
      const expiresAt = new Date(Date.now() + 600000).toISOString();
      return {
        ...artifact,
        requestId: id,
        url: original ? original.upload.previewUrl(expiresAt) : artifact.pageIndex ? attachmentUrl : sampleUrl,
        filename: original?.upload.filename ?? artifact.pageLabel + '.svg',
        expiresAt
      };
    }
    function update(status: string) {
      row.versionNo = String(Number(row.versionNo) + 1);
      row.status = status;
      if (job?.status === 'WAITING_INPUT' && (status === 'CANCELLED' || status === 'CANDIDATE_READY')) {
        const done = status === 'CANDIDATE_READY';
        const finishedAt = now();
        Object.assign(job, {
          status: done ? 'SUCCEEDED' : 'CANCELLED',
          updatedAt: finishedAt,
          finishedAt,
          versionNo: String(Number(job.versionNo) + 1),
          progressPercent: done ? 100 : job.progressPercent,
          resultPayload: done ? { requestId: id } : {}
        });
        job.steps[1].status = done ? 'SUCCEEDED' : 'FAILED';
      }
      row.retryEligible = false;
      row.cancelEligible = false;
      if (['ACCEPTED', 'REJECTED', 'PARTIALLY_ACCEPTED', 'CANCELLED', 'FAILED'].includes(status))
        Object.assign(row, { terminalAt: now() });
    }
    function aggregateReview() {
      if (items.some((item) => item.state === 'READY')) return;
      update(
        !items.length
          ? 'CANCELLED'
          : items.every((item) => item.state === 'ACCEPTED')
            ? 'ACCEPTED'
            : items.every((item) => item.state === 'REJECTED')
              ? 'REJECTED'
              : 'PARTIALLY_ACCEPTED'
      );
    }
    if (action === 'flows' || op === 'flows') {
      const receiptId = action === 'flows' ? ref.slice(0, -2) : ref;
      const stage = record(row.stageTimeline, (item) => item.receiptId === receiptId);
      const state = ['FAILED', 'SUCCEEDED', 'CANCELLED'].includes(stage.status) ? stage.status : 'RUNNING';
      const sources = extractionPages(row);
      return parseFlowFacts(request, {
        receiptId,
        jobId: row.asyncJobId,
        jobAttempt: stage.jobAttempt,
        state,
        at: stage.createdAt,
        flows: [
          {
            value: sampleDocument,
            flowId: receiptId + '01',
            sources,
            owner: {
              ownerKind: 'PRODUCTION_STAGE',
              scope: { tenantId, sourceAppId: profiles.appId },
              requestId: id,
              owningStage: stage.stageCode
            }
          }
        ]
      });
    }
    if (action === 'checkpoint') {
      if (method === 'GET') return checkpoint?.state === 'OPEN' ? checkpoint : null;
      if (!checkpoint || checkpoint.state !== 'OPEN' || checkpoint.checkpointId !== body.checkpointId)
        throw new MockFailure('确认单已更新', 409);
      const route = checkpoint.checkpointType === 'ROUTE_CONFIRMATION';
      if (ref === 'confirm-route') {
        const choices = checkpoint.safeSummary.choices;
        const selected = body.selectedRoutes as Record<string, string>;
        if (
          !choices ||
          !String(body.reason ?? '').trim() ||
          Object.entries(choices).some(([key, options]) => !options.includes(selected?.[key]))
        )
          throw new MockFailure('请选择分组允许的路由并填写确认原因');
      } else if (ref === 'confirm') {
        const order = body.confirmedArtifactOrder as string[];
        if (
          route ||
          !order.length ||
          new Set(order).size !== order.length ||
          order.some((id) => !row.artifacts.some((page) => page.groupable && page.artifactId === id))
        )
          throw new MockFailure('请检查确认的工件');
      } else if (ref !== 'reject') return;
      checkpoint.versionNo = advance(checkpoint.versionNo, body.checkpointVersionNo);
      const reject = ref === 'reject';
      Object.assign(checkpoint, {
        state: reject ? 'REJECTED' : 'CONFIRMED',
        resolvedById: '1001',
        resolvedByType: 'SYS_USER',
        resolvedAt: now()
      });
      if (!reject)
        Object.assign(
          row.groups[0].safeSummary,
          route
            ? { selectedRoutes: body.selectedRoutes }
            : { artifactIds: body.confirmedArtifactOrder, pageCount: (body.confirmedArtifactOrder as string[]).length }
        );
      row.groups[0].state = checkpoint.state;
      Object.assign(row.stageTimeline[0], { status: reject || route ? 'CANCELLED' : 'SUCCEEDED', completedAt: now() });
      delete row.activeCheckpointId;
      update(reject ? 'CANCELLED' : 'CANDIDATE_READY');
      if (!reject) {
        const at = now();
        row.stageTimeline.push({
          ...row.stageTimeline[0],
          receiptId: id + '04',
          stageCode: 'EXTRACT',
          stageOrder: 3,
          processorCode: 'builtin.extract',
          invocationCode: 'stage.extract',
          status: 'SUCCEEDED',
          createdAt: at,
          dispatchedAt: at,
          completedAt: at,
          safeMetrics: { pages: extractionPages(row).length }
        });
        provide(1);
      }
      return checkpoint;
    }
    if (action === 'retry' || action === 'cancel' || (action === 'stages' && op === 'retry')) {
      const cancel = action === 'cancel';
      if (cancel ? !row.cancelEligible : !row.retryEligible) throw new MockFailure('当前状态不支持此操作');
      const last = row.stageTimeline[0],
        at = now();
      update(cancel ? 'CANCELLED' : 'CANDIDATE_READY');
      if (cancel) {
        if (checkpoint) checkpoint.state = 'CANCELLED';
        delete row.activeCheckpointId;
        Object.assign(last, { status: 'CANCELLED', completedAt: at });
      } else {
        row.stageTimeline.push({
          ...last,
          receiptId: id + '04',
          status: 'SUCCEEDED',
          errorCode: null,
          stageAttempt: 2,
          jobAttempt: 2,
          retryable: false,
          createdAt: at,
          dispatchedAt: at,
          completedAt: at
        });
        provide(1);
      }
      return { ...row, asyncJobStatus: cancel ? 'CANCELLED' : 'SUCCEEDED', accepted: true, stageCode: ref };
    }
    if (action !== 'candidate-items') return;
    if (!ref) return items;
    if (ref === 'bulk-delete' || method === 'DELETE') {
      const targets = ref === 'bulk-delete' ? (body.items as Fields[]) : [{ ...body, candidateItemId: ref }];
      const deletedIds: string[] = [],
        blockedItems: Fields[] = [];
      for (const target of targets) {
        const match = items.find((i) => i.candidateItemId === target.candidateItemId);
        if (
          !match ||
          match.state !== 'READY' ||
          match.versionNo !== target.candidateItemVersionNo ||
          match.candidateDigest !== target.candidateDigest
        ) {
          blockedItems.push({
            candidateItemId: target.candidateItemId,
            reason: !match ? 'NOT_FOUND' : match.state !== 'READY' ? 'ALREADY_REVIEWED' : 'VERSION_CHANGED'
          });
          continue;
        }
        deletedIds.push(String(match.candidateItemId));
        items.splice(items.indexOf(match), 1);
      }
      row.candidateItemCount = items.length;
      if (deletedIds.length) aggregateReview();
      return { deletedIds, skippedIds: [], blockedItems };
    }
    const item = record(items, (entry) => entry.candidateItemId === ref);
    if (method === 'GET') return item;
    if (op === 'reviews') {
      if (item.state !== 'READY' || body.candidateDigest !== item.candidateDigest)
        throw new MockFailure('当前候选已变化，请重新加载', 409);
      item.versionNo = advance(String(item.versionNo), body.candidateItemVersionNo);
      item.state = decision === 'accept' ? 'ACCEPTED' : 'REJECTED';
      item.updatedAt = now();
      if (body.reviewedCandidate) item.candidate = body.reviewedCandidate;
      aggregateReview();
      return {
        reviewId: String(++seq),
        requestId: id,
        candidateItemId: ref,
        decision: item.state,
        reviewerId: '1001',
        reviewedAt: now()
      };
    }
  }
  return { handle, find };
}
