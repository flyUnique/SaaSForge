import {
  advance,
  contentDigest,
  MockFailure,
  parseExactCommand,
  record,
  type DemoRequest,
  type Fields
} from './runtime';
import type {
  FileParseDebugCase as Example,
  FileParseDebugSourceSelection,
  FileParseDebugSide,
  FileParseDebugTargetSelection
} from '../../../packages/platform-console/src/entities/file-parsing/debugTypes';
import { createEvidence, layoutAssertions, layoutEvidence, offsetPage } from './parseEvidence';
import { compareGolden, exactAssertions, validateGolden } from './goldenComparison';
import { sampleDocument, sampleArtifact, type createParseRequests } from './parseRequests';
import { rootCode, selectedDecision, technicalFiles } from './parseTimeline';
import { parseFlowFacts } from './parseFlows';
import { demoCode, type createParseProfiles } from './parseProfiles';
import type { Enqueue } from './operations';
import { isDevelopmentTenant } from './tenants';

const now = () => new Date().toISOString();
const hash = async (data: unknown) => (await contentDigest(data)).slice(7);

type Revision = {
  revisionId: string;
  caseId: string;
  revisionNo: number;
  previousRevisionId: string | null;
  source: FileParseDebugSourceSelection;
  sourceDigest: string;
  expected: unknown;
  expectedDigest: string;
  assertions: typeof exactAssertions;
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
  function selection(sourceRequestId: string) {
    const { row } = requests.find(sourceRequestId);
    return {
      sourceRequestId,
      roots: [
        {
          rootCode,
          groupId: row.groups[0].groupId,
          pageArtifactIds: row.artifacts.map((artifact) => artifact.artifactId),
          replayArtifactIds: [sourceRequestId + '07']
        }
      ]
    };
  }
  // Keep the short demo library. The development tenant has multiple authorized pages.
  if (isDevelopmentTenant(tenantId)) {
    for (const id of ['105', '109', '113', '117', '121']) {
      const source = selection(id);
      const variants = [
        ['original', '原始确认单', sampleDocument],
        ['department', '部门差异', { ...sampleDocument, department: '行政组' }],
        ['code', '编号差异', { ...sampleDocument, code: 'DOC-' + id }],
        ['pages', '页数差异', { ...sampleDocument, pages: 1 }]
      ] as const;
      for (const [name, description, expected] of variants) {
        const item = create({
          code: 'doc-' + id + '-' + name,
          description: 'DOC-' + id + ' · ' + description,
          tags: ['文件解析', description]
        });
        append(item, { source, expected: { fields: expected }, assertions: layoutAssertions });
      }
    }
  }
  const source = selection('101');
  for (const mismatch of [true, false]) {
    const example = create({
      code: mismatch ? 'doc-review' : 'doc-sample',
      description: mismatch ? '核对部门差异' : '提交确认单',
      tags: ['文件解析']
    });
    append(example, {
      source,
      expected: { fields: mismatch ? { ...sampleDocument, department: '行政组' } : sampleDocument },
      assertions: layoutAssertions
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
      const targets = (command.targets as FileParseDebugTargetSelection[]).map((target) => {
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
      const runCaseId = next();
      const resultAvailable = state === 'COMPLETED';
      const { sourceRequestId, roots } = revision.source;
      const files =
        mode === 'PARSE_COMPARE' && resultAvailable
          ? technicalFiles(
              requests.find(sourceRequestId).row,
              runCaseId,
              targets.map((target) => target.side),
              roots.flatMap((root) => root.pageArtifactIds)
            )
          : [];
      function outcome(side: FileParseDebugSide) {
        const sideFiles = files.filter((file) => file.side === side);
        const candidates = roots.map((root) => {
          const evidence = layoutEvidence(sourceRequestId, root.pageArtifactIds, sideFiles);
          return {
            rootCode: root.rootCode ?? rootCode,
            sourceGroupId: root.groupId,
            sourceRefs: root.pageArtifactIds.map((id) => 'artifact:' + id),
            value: { fields: sampleDocument, fieldEvidence: evidence },
            evidence
          };
        });
        const value = candidates.length === 1 ? candidates[0].value : candidates.map((item) => item.value);
        return {
          value,
          result: {
            completeness: 'COMPLETE_SELECTED_ROOTS',
            candidates,
            issues: [],
            transformations: [],
            diagnostics: candidates.flatMap((item) => item.evidence),
            decisions: [selectedDecision],
            counts
          }
        };
      }
      const candidate = outcome('CANDIDATE');
      const baseline = targets.some((target) => target.side === 'BASELINE') ? outcome('BASELINE') : undefined;
      const candidateGolden = compareGolden(revision.expected, candidate.value, revision.assertions, counts);
      const selection = { caseOrder, revisionId: revision.revisionId, sourceRequestId, targets };
      const diff = baseline
        ? {
            candidateGolden,
            baselineGolden: compareGolden(revision.expected, baseline.value, revision.assertions, counts),
            baselineCandidate: compareGolden(baseline.value, candidate.value, exactAssertions, counts)
          }
        : { candidateGolden };
      const output = {
        candidate: candidate.result,
        candidateValue: candidate.value,
        ...(baseline ? { baseline: baseline.result, baselineValue: baseline.value } : {})
      };
      const detail = {
        runCaseId,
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
      return { selection, detail, files, diff: { schemaVersion: 'file-parse-debug-diff/v2', ...diff }, output };
    });
    const results = entries.map((entry) => entry.detail);
    const summary = {
      runId,
      state,
      passCount: results.filter((r) => r.state === 'PASS').length,
      failCount: results.filter((r) => r.state === 'FAIL').length,
      errorCount: results.filter((r) => r.state === 'ERROR').length,
      cancelledCount: 0
    };
    const frozenDigest = sampleArtifact.checksumSha256;
    const asyncJobId = seed
      ? runId + '30'
      : enqueue('file-parsing.debug', 'FILE_PARSE_DEBUG_RUN', runId, summary, 'SUCCEEDED', {
          runId,
          frozenDigest,
          mediaIdentityContractVersion: 1,
          workloadClass: 'HEAVY'
        }).jobId;
    const receipt = {
      ...summary,
      asyncJobId,
      mode,
      frozenDigest,
      resumeFromRunId,
      reuseDepth: resumeFromRunId ? 1 : 0,
      caseCount: results.length,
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
    const current = profiles.demoVersion;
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
      run('RULE_REPLAY', samples.slice(0, 2), 'COMPLETED', null, true),
      run('RULE_REPLAY', samples.slice(0, 1), 'RUNNING', null, true),
      ...samples.slice(2).map((sample) => run('RULE_REPLAY', [sample], 'COMPLETED', null, true))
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
    const { path, method, params, bodySource } = request;
    const [, , , resource, id, op, subId, action] = path.split('/');
    const body =
      resource === 'cases' && op === 'revisions' && bodySource ? parseExactCommand(bodySource) : request.body;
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
    const { source } = getRevision(entry.selection.revisionId);
    if (action === 'flows') {
      const { row } = requests.find(source.sourceRequestId);
      // The runtime lists both sides and filters by owner in the selected workspace.
      const flows = entry.selection.targets
        .flatMap((target) =>
          source.roots.map((root, index) => ({
            value: (target.side === 'BASELINE' ? entry.output.baseline! : entry.output.candidate).candidates[index]
              .value,
            owner: {
              ownerKind: 'DEBUG_CASE',
              scope: { tenantId, sourceAppId: profiles.appId },
              runId: id,
              runCaseId: subId,
              side: target.side,
              rootCode: root.rootCode ?? rootCode,
              owningStage: 'EXTRACT',
              purpose: 'INITIAL_EXTRACT',
              repairRoundCode: null,
              sidePlanDigest: target.planDigest,
              repairSourceDigest: null
            },
            sources: root.pageArtifactIds.map((id) => record(row.artifacts, (item) => item.artifactId === id))
          }))
        )
        .map((flow, index) => ({ ...flow, flowId: subId + String(index + 1).padStart(2, '0') }));
      return parseFlowFacts(request, {
        flows,
        receiptId: null,
        jobId: receipt.asyncJobId,
        jobAttempt: entry.detail.attempt,
        state: receipt.state === 'COMPLETED' ? 'SUCCEEDED' : receipt.state,
        at: receipt.createdAt
      });
    }
    return evidence(request, entry.selection.sourceRequestId, {
      detail: entry.detail,
      files: entry.files,
      receipt,
      sides: entry.selection.targets.map((target) => target.side),
      pageIds: source.roots.flatMap((root) => root.pageArtifactIds)
    });
  }
  return (request: DemoRequest) =>
    ready.then<unknown>(() =>
      request.path.startsWith('/file-parsing/requests/')
        ? evidence(request, request.path.split('/')[3])
        : handle(request)
    );
}
