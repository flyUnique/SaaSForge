import { parseFlowFacts } from './parseFlows';
import { advance, keywordMatches, MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';
import { demoCode, type createParseProfiles } from './parseProfiles';
import type { Enqueue } from './operations';
export const attachmentUrl = new URL('../sample-attachment.svg', import.meta.url).href;
export const sampleUrl = new URL('../sample-document.svg', import.meta.url).href;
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

function makeRequest(requestId: string, status: string, createdAt: string, submission?: Fields) {
  const asyncJobId = String(submission?.asyncJobId ?? requestId + '90');
  const files = submission?.files as Fields[] | undefined;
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
        stageCode: 'PREPROCESS',
        stageOrder: 2,
        stageAttempt: 1,
        checkpointType: 'GROUP_CONFIRMATION',
        state: 'OPEN',
        safeSummary: { groupCount: 1 },
        versionNo: '1',
        deadlineAt: new Date(Date.now() + 3600000).toISOString(),
        createdAt
      }
    : null;
  const stage = {
    receiptId,
    stageCode: 'EXTRACT',
    stageOrder: 3,
    processorCode: 'builtin.extract',
    processorVersion: '1',
    stageAttempt: 1,
    jobAttempt: 1,
    executionTarget: 'IN_PROCESS',
    invocationCode: 'stage.extract',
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
  const artifact = {
    ...sampleArtifact,
    artifactId,
    inputItemId: requestId + '51',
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
  const groups = [
    {
      groupId,
      groupCode: 'group-1',
      groupType: 'GENERIC',
      groupOrder: 1,
      state: pending ? 'PENDING' : 'CONFIRMED',
      confidence: 0.96,
      safeSummary: { pageCount: 2 },
      createdAt,
      updatedAt: createdAt
    }
  ];
  const row = {
    requestId,
    asyncJobId,
    status,
    profileCode: String(submission?.profileCode ?? demoCode),
    bizType: String(submission?.bizType ?? 'DOCUMENT'),
    bizId: String(submission?.bizId ?? 'DOC-' + requestId),
    inputFileCode,
    inputItemCount: files?.length ?? 1,
    detailStatusRevealed: true,
    artifactCount: 2,
    groupCount: 1,
    candidateItemCount: 0,
    qualityScore: ready ? 96 : undefined,
    issueCount: issues.length,
    warningIssueCount: 0,
    blockingIssueCount: issues.length,
    safeSummary,
    artifacts: [artifact, attachment],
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
        groupId,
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
        candidate: { ...sampleDocument, sequence: i + 1 }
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
  if (ready) provide(requestId === '101' ? 3 : 1);
  return { row, items, checkpoint, provide };
}
export function createParseRequests(
  tenantId: string,
  profiles: ReturnType<typeof createParseProfiles>,
  enqueue: Enqueue
) {
  let seq = 200;
  const requests = Array.from({ length: 27 }, (_, i) =>
    makeRequest(
      String(101 + i),
      ['CANDIDATE_READY', 'FAILED', 'WAITING_CONFIRMATION', 'PROCESSING'][i % 4],
      new Date(Date.now() - i * 3600000).toISOString()
    )
  );
  const receipts = new Map<string, Fields>();
  const find = (id: string) => record(requests, (item) => item.row.requestId === id);
  function handle(request: DemoRequest) {
    const { path, method, params, body } = request;
    if (path === '/file-parsing/debug/requests') {
      const key = String(body.idempotencyKey),
        receipt = receipts.get(key);
      if (receipt) return { ...receipt, reusedExisting: true };
      const profile = profiles.get(String(body.profileCode));
      if (profile.status !== 'ACTIVE') throw new MockFailure('请先启用该配置');
      const requestId = String(++seq);
      const { jobId } = enqueue('file.parse', 'file', requestId, { requestId });
      const result = {
        requestId,
        profileVersionId: profile.currentVersionId,
        status: body.bizType === 'FILE_PARSE_DEMO_BATCH' ? 'WAITING_CONFIRMATION' : 'CANDIDATE_READY',
        asyncJobId: jobId,
        reusedExisting: false
      };
      requests.unshift(makeRequest(requestId, result.status, now(), { ...body, asyncJobId: jobId }));
      receipts.set(key, result);
      return result;
    }
    const [, , resource, id, action, ref, op, decision] = path.split('/');
    if (resource !== 'requests') return;
    if (!id)
      return pageOf(
        requests
          .map((item) => item.row)
          .filter(
            (row) =>
              row.profileCode === params.get('profileCode') &&
              keywordMatches(params, [
                row.requestId,
                row.bizId,
                row.bizType,
                row.safeSummary.title,
                String(row.inputFileCode)
              ])
          ),
        params
      );
    const { row, items, checkpoint, provide } = find(id);
    if (!action) return row;
    if (action === 'artifacts' && op === 'preview-url') {
      const artifact = record(row.artifacts, (item) => item.artifactId === ref);
      return {
        ...artifact,
        requestId: id,
        url: artifact.pageIndex ? attachmentUrl : sampleUrl,
        filename: artifact.pageLabel + '.svg',
        expiresAt: new Date(Date.now() + 600000).toISOString()
      };
    }
    function update(status: string) {
      row.versionNo = String(Number(row.versionNo) + 1);
      row.status = status;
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
      return parseFlowFacts(
        request,
        {
          ownerKind: 'PRODUCTION_STAGE',
          scope: { tenantId, sourceAppId: '10' },
          requestId: id,
          owningStage: 'EXTRACT'
        },
        receiptId,
        row.asyncJobId,
        state,
        stage.createdAt,
        sampleDocument
      );
    }
    if (action === 'checkpoint') {
      if (method === 'GET') return checkpoint;
      if (!checkpoint || checkpoint.state !== 'OPEN' || checkpoint.checkpointId !== body.checkpointId)
        throw new MockFailure('确认单已更新', 409);
      if (
        ref === 'confirm' &&
        row.bizType === 'FILE_PARSE_DEMO_BATCH' &&
        (body.confirmedArtifactOrder as string[]).length !== row.artifacts.length
      )
        throw new MockFailure('请将两页示例工件归入同一分组');
      checkpoint.versionNo = advance(checkpoint.versionNo, body.checkpointVersionNo);
      const reject = ref === 'reject';
      Object.assign(checkpoint, {
        state: reject ? 'REJECTED' : 'CONFIRMED',
        resolvedById: '1001',
        resolvedByType: 'SYS_USER',
        resolvedAt: now()
      });
      row.groups[0].state = checkpoint.state;
      if (!reject) Object.assign(row.groups[0].safeSummary, { artifactIds: body.confirmedArtifactOrder });
      row.stageTimeline[0].status = reject ? 'CANCELLED' : 'SUCCEEDED';
      delete row.activeCheckpointId;
      update(reject ? 'CANCELLED' : 'CANDIDATE_READY');
      if (!reject) provide(1);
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
