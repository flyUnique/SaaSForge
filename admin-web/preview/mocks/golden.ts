import { advance, contentDigest, MockFailure, record, type DemoRequest, type Fields } from './runtime';
import type {
  FileParseDebugCase as Example,
  FileParseDebugSourceSelection
} from '../../../packages/platform-console/src/entities/file-parsing/debugTypes';
import { createEvidence, offsetPage } from './parseEvidence';
import { assertions, compareGolden, validateGolden } from './goldenComparison';
import { sampleDocument, sampleArtifact, type createParseRequests } from './parseRequests';
import { parseFlowFacts } from './parseFlows';
import { demoCode, type createParseProfiles } from './parseProfiles';
import type { Enqueue } from './operations';

const now = () => new Date().toISOString();
const hash = async (data: unknown) => (await contentDigest(data)).slice(7);
const rootCode = 'document-1';
type Revision = {
  revisionId: string;
  caseId: string;
  revisionNo: number;
  previousRevisionId: string | null;
  source: FileParseDebugSourceSelection;
  sourceDigest: string;
  expected: unknown;
  expectedDigest: string;
  assertions: typeof assertions;
  actionAt: string;
  retiredAt: string | null;
};

export function createGolden(
  tenantId: string,
  profiles: ReturnType<typeof createParseProfiles>,
  requests: ReturnType<typeof createParseRequests>,
  enqueue: Enqueue
) {
  const evidence = createEvidence(tenantId, profiles, requests);
  let seq = 6100;
  const next = () => String(++seq);
  const cases: Example[] = [],
    revisions: Revision[] = [];
  function create(data: Fields) {
    if (cases.some((item) => item.code === data.code)) throw new MockFailure('样本编码已存在');
    const item: Example = {
      caseId: next(),
      code: String(data.code),
      description: String(data.description),
      tags: data.tags as string[],
      versionNo: '1',
      archived: false,
      currentRevisionId: null,
      createdAt: now(),
      updatedAt: now()
    };
    cases.unshift(item);
    return item;
  }
  function append(item: Example, data: Fields) {
    const revision: Revision = {
      caseId: item.caseId,
      revisionId: next(),
      revisionNo: 1 + revisions.filter((r) => r.caseId === item.caseId).length,
      previousRevisionId: item.currentRevisionId,
      source: data.source as Revision['source'],
      expected: data.expected,
      sourceDigest: sampleArtifact.checksumSha256,
      expectedDigest: sampleArtifact.checksumSha256,
      assertions: data.assertions as Revision['assertions'],
      actionAt: now(),
      retiredAt: null
    };
    item.currentRevisionId = revision.revisionId;
    item.updatedAt = revision.actionAt;
    revisions.unshift(revision);
    return revision;
  }
  const source = {
    sourceRequestId: '101',
    roots: [{ rootCode, groupId: '10102', pageArtifactIds: ['10101', '10106'], replayArtifactIds: ['10107'] }]
  };
  for (const mismatch of [true, false]) {
    const example = create({
      code: mismatch ? 'doc-review' : 'doc-sample',
      description: mismatch ? '核对部门差异' : '提交确认单',
      tags: ['文件解析']
    });
    append(example, {
      source,
      expected: mismatch ? { ...sampleDocument, department: '行政组' } : sampleDocument,
      assertions
    });
  }
  const getRevision = (id: string) => record(revisions, (row) => row.revisionId === id);
  const getCase = (id: string) => record(cases, (row) => row.caseId === id);
  const runs: ReturnType<typeof run>[] = [];
  const receipts = new Map<string, string>();
  const versions = () => profiles.profiles.flatMap((profile) => profile.versions);
  function run(mode: string, commands: Fields[], state: string, resumeFromRunId: string | null = null, seed = false) {
    const runId = next(),
      createdAt = now();
    const entries = commands.map((command, caseOrder) => {
      const revision = getRevision(String(command.revisionId));
      const targets = (command.targets as Fields[]).map((target) => {
        const version = record(versions(), (row) => row.profileVersionId === target.versionId);
        if (!seed && (target.rowVersion !== version.rowVersionNo || target.contentHash !== version.contentHash))
          throw new MockFailure('配置版本已变化，请重新选择', 409);
        return { ...target, profileId: version.profileId, planDigest: target.contentHash };
      });
      if (!seed && (revision.retiredAt || getCase(revision.caseId).archived))
        throw new MockFailure('所选样本或版本已归档，请重新选择', 409);
      const counts = {
        pageCount: revision.source.roots.reduce((sum, root) => sum + root.pageArtifactIds.length, 0),
        candidateCount: revision.source.roots.length
      };
      const candidateGolden = compareGolden(revision.expected, sampleDocument, revision.assertions, counts);
      const selection = {
        caseOrder,
        revisionId: revision.revisionId,
        sourceRequestId: revision.source.sourceRequestId,
        targets
      };
      const diff =
        targets.length === 2
          ? {
              candidateGolden,
              baselineGolden: candidateGolden,
              baselineCandidate: { status: 'PASS', differences: [], truncated: false, errorCode: null }
            }
          : { candidateGolden };
      const candidate = {
        completeness: 'COMPLETE_SELECTED_ROOTS',
        candidates: revision.source.roots.map((root) => ({
          rootCode: root.rootCode ?? rootCode,
          sourceGroupId: root.groupId,
          sourceRefs: root.pageArtifactIds,
          value: sampleDocument,
          evidence: { code: sampleDocument.code }
        })),
        issues: [],
        transformations: [],
        diagnostics: [],
        decisions: [],
        counts
      };
      const output = {
        candidate,
        candidateValue: sampleDocument,
        ...(targets.length === 2 ? { baseline: candidate, baselineValue: sampleDocument } : {})
      };
      const resultAvailable = state === 'COMPLETED';
      const detail = {
        runCaseId: next(),
        revisionId: revision.revisionId,
        caseOrder,
        state: resultAvailable ? candidateGolden.status : state,
        attempt: 1,
        nextRunAt: null,
        reusedFromRunCaseId: null,
        outputBytes: resultAvailable ? String(new Blob([JSON.stringify(output)]).size) : '0',
        resultAvailable,
        errorCode: resultAvailable ? candidateGolden.errorCode : null
      };
      return { selection, detail, diff: { schemaVersion: 'file-parse-debug-diff/v2', ...diff }, output };
    });
    const results = entries.map((entry) => entry.detail);
    const asyncJobId = seed ? runId + '30' : enqueue('file.parse.debug', 'parse-debug', runId, { runId }).jobId;
    const receipt = {
      runId,
      asyncJobId,
      mode,
      state,
      frozenDigest: sampleArtifact.checksumSha256,
      resumeFromRunId,
      reuseDepth: resumeFromRunId ? 1 : 0,
      caseCount: results.length,
      passCount: results.filter((r) => r.state === 'PASS').length,
      failCount: results.filter((r) => r.state === 'FAIL').length,
      errorCount: results.filter((r) => r.state === 'ERROR').length,
      cancelledCount: 0,
      outputBytes: String(results.reduce((sum, r) => sum + Number(r.outputBytes), 0)),
      createdAt,
      deadline: new Date(Date.now() + 3600000).toISOString(),
      completedAt: state === 'COMPLETED' ? createdAt : null,
      selections: entries.map((item) => item.selection)
    };
    return { receipt, entries, commands };
  }
  const demo = profiles.get(demoCode);
  const ready = Promise.all(
    revisions.map(async (revision) => {
      revision.expectedDigest = await hash(revision.expected);
      revision.sourceDigest = await hash(revision.source);
    })
  ).then(async () => {
    await profiles.detail(demo);
    const current = demo.currentVersion!;
    const samples = revisions.map((revision) => ({
      revisionId: revision.revisionId,
      targets: [
        {
          side: 'CANDIDATE',
          kind: 'PUBLISHED',
          versionId: current.profileVersionId,
          rowVersion: current.rowVersionNo,
          contentHash: current.contentHash
        }
      ]
    }));
    runs.push(
      run('RULE_REPLAY', samples, 'COMPLETED', null, true),
      run('RULE_REPLAY', samples.slice(0, 1), 'RUNNING', null, true)
    );
  });

  function submit(body: Fields, prior?: ReturnType<typeof run>) {
    const key = String(body.idempotencyKey);
    if (receipts.has(key)) return record(runs, (item) => item.receipt.runId === receipts.get(key)).receipt;
    const result = run(
      prior?.receipt.mode ?? String(body.mode),
      prior?.commands ?? (body.cases as Fields[]),
      'COMPLETED',
      prior?.receipt.runId
    );
    receipts.set(key, result.receipt.runId);
    runs.unshift(result);
    return result.receipt;
  }
  function handle(request: DemoRequest) {
    const { path, method, params, body } = request;
    const [, , , resource, id, op, subId, action] = path.split('/');
    if (resource === 'sources' || resource === 'demo-profile') return evidence(request, id);
    if (resource === 'cases') {
      if (!id) return method === 'GET' ? offsetPage(cases, params) : create(body);
      const item = getCase(id);
      if (method === 'GET') return op === 'revisions' ? revisions.filter((row) => row.caseId === id) : item;
      if (item.archived) throw new MockFailure('该样本已归档', 409);
      if (op === 'revisions') validateGolden(body.expected, body.assertions as Revision['assertions']);
      if (method === 'PUT' && cases.some((row) => row !== item && row.code === body.code))
        throw new MockFailure('样本编码已存在');
      item.versionNo = advance(item.versionNo, body.expectedVersion);
      item.updatedAt = now();
      if (op === 'archive') item.archived = true;
      else if (op === 'revisions') {
        const revision = append(item, body);
        return Promise.all([hash(body.source), hash(body.expected)]).then(([sourceDigest, expectedDigest]) =>
          Object.assign(revision, { sourceDigest, expectedDigest })
        );
      } else if (method === 'PUT')
        Object.assign(item, { code: body.code, description: body.description, tags: body.tags });
      return item;
    }
    if (resource === 'revisions') {
      const revision = getRevision(id);
      const item = getCase(revision.caseId);
      if (op === 'lifecycle')
        return {
          revisionId: id,
          caseId: item.caseId,
          isRetired: !!revision.retiredAt,
          retiredAt: revision.retiredAt,
          caseVersion: item.versionNo,
          caseArchived: item.archived,
          currentRevisionId: item.currentRevisionId,
          isCurrent: item.currentRevisionId === id
        };
      if (op === 'expected') return revision.expected;
      if (op === 'retire') {
        item.versionNo = advance(item.versionNo, body.expectedVersion);
        revision.retiredAt = now();
        if (item.currentRevisionId === id) item.currentRevisionId = null;
        return true;
      }
      return revision;
    }
    if (resource !== 'runs') return;
    if (!id)
      return method === 'GET'
        ? offsetPage(
            runs.map((result) => result.receipt),
            params
          )
        : submit(body);
    const result = record(runs, (row) => row.receipt.runId === id);
    const { receipt, entries } = result;
    if (!op) return receipt;
    if (op === 'snapshot') return { run: receipt, cases: entries.map((entry) => entry.detail) };
    if (op === 'cancel') {
      if (receipt.completedAt) throw new MockFailure('运行已结束', 409);
      entries.forEach((entry) => {
        entry.detail.state = 'CANCELLED';
      });
      return Object.assign(receipt, { state: 'CANCELLED', cancelledCount: entries.length, completedAt: now() });
    }
    if (op === 'resume') return submit(body, result);
    if (op !== 'cases') return;
    if (!subId) return entries.map((entry) => entry.detail);
    const entry = record(entries, (row) => row.detail.runCaseId === subId);
    if (action === 'diff' || action === 'output') return entry[action];
    if (action === 'flows')
      return parseFlowFacts(
        request,
        {
          ownerKind: 'DEBUG_CASE',
          scope: { tenantId, sourceAppId: '10' },
          runId: id,
          runCaseId: subId,
          side: params.get('side') ?? 'CANDIDATE',
          rootCode,
          owningStage: 'EXTRACT',
          purpose: 'INITIAL_EXTRACT',
          repairRoundCode: null,
          sidePlanDigest: receipt.frozenDigest,
          repairSourceDigest: null
        },
        null,
        receipt.asyncJobId,
        receipt.state === 'COMPLETED' ? 'SUCCEEDED' : receipt.state,
        receipt.createdAt,
        sampleDocument
      );
    return evidence(request, entry.selection.sourceRequestId);
  }
  return (request: DemoRequest) =>
    ready.then<unknown>(() =>
      request.path.startsWith('/file-parsing/requests/')
        ? evidence(request, request.path.split('/')[3])
        : handle(request)
    );
}
