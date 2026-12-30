import {
  advance,
  contentDigest,
  MockFailure,
  parseExactCommand,
  record,
  textChecksum,
  type DemoRequest,
  type Fields
} from './runtime';
import { fileParseDebugMaxReuseDepth } from '../../../packages/platform-console/src/entities/file-parsing/debugTypes';
import type {
  FileParseDebugCase as Example,
  FileParseDebugRun,
  FileParseDebugSourceSelection,
  FileParseDebugSide,
  FileParseDebugTargetSelection
} from '../../../packages/platform-console/src/entities/file-parsing/debugTypes';
import { debugCaseInput } from '../../../packages/platform-console/src/shared/api/fileParsingDebugContract';
import { canonicalJsonValue } from '../../../packages/platform-console/src/shared/utils/canonicalJsonValue';
import { createEvidence, layoutAssertions, layoutEvidence, offsetPage } from './parseEvidence';
import { compareGolden, exactAssertions, validateGolden } from './goldenComparison';
import { sampleDocument, sampleArtifact, type createParseRequests } from './parseRequests';
import { rootCode, selectedDecision, technicalFiles } from './parseTimeline';
import { parseFlowFacts } from './parseFlows';
import { validateGoldenSource } from './parseSourceCatalog';
import type { createPrompts } from './aiPrompts';
import { demoCode, extractionUseCase, type createParseProfiles } from './parseProfiles';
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
  enqueue: Enqueue,
  debugTemplate: ReturnType<typeof createPrompts>['debugTemplate']
) {
  const evidence = createEvidence(tenantId, profiles, requests);
  let seq = 6100;
  const next = () => String(++seq);
  const cases: Example[] = [],
    revisions: Revision[] = [];
  function dependencies(mode: string, stages: Fields[], target: FileParseDebugTargetSelection) {
    const invalid = () => new MockFailure('FILE_PARSE_DEBUG_AI_DEPENDENCIES_INVALID', 400, 'BAD_REQUEST');
    const choices = target.templates ?? [];
    const codes = new Set(
      mode === 'PARSE_COMPARE' ? stages.map(extractionUseCase).filter((code): code is string => !!code) : []
    );
    if (
      choices.length > 100 ||
      new Set(choices.map((choice) => choice.useCaseCode)).size !== choices.length ||
      choices.some((choice) => !codes.has(choice.useCaseCode) || !['APP', 'TENANT'].includes(choice.metadataScope))
    )
      throw invalid();
    return [...codes].sort().map((code) => {
      const binding = debugTemplate(
        code,
        choices.find((item) => item.useCaseCode === code)
      );
      if (!binding) throw invalid();
      return binding;
    });
  }
  function metadata(data: Fields, current?: Example) {
    let fields;
    try {
      fields = debugCaseInput(data);
    } catch {
      throw new MockFailure('样本编码、说明或标签不符合要求');
    }
    if (cases.some((item) => item !== current && item.code === fields.code)) throw new MockFailure('样本编码已存在');
    return fields;
  }
  function create(data: Fields) {
    const fields = metadata(data);
    const item: Example = {
      caseId: next(),
      ...fields,
      versionNo: '0',
      archived: false,
      currentRevisionId: null,
      createdAt: now(),
      updatedAt: now()
    };
    cases.unshift(item);
    return item;
  }
  function append(item: Example, data: Fields) {
    item.versionNo = advance(item.versionNo, data.expectedVersion, 'DEBUG_CASE_VERSION_CONFLICT');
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
        append(item, {
          expectedVersion: item.versionNo,
          source,
          expected: { fields: expected },
          assertions: layoutAssertions
        });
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
      expectedVersion: example.versionNo,
      source,
      expected: { fields: mismatch ? { ...sampleDocument, department: '行政组' } : sampleDocument },
      assertions: layoutAssertions
    });
  }
  const getRevision = (id: string) => record(revisions, (row) => row.revisionId === id);
  const getCase = (id: string) => record(cases, (row) => row.caseId === id);
  type Run = Awaited<ReturnType<typeof run>>;
  type Entry = ReturnType<typeof evaluateCase>;
  const runs: Run[] = [];
  const receipts = new Map<string, { command: string; pending: Promise<Run['receipt']> }>();
  const versions = () => profiles.profiles.flatMap((profile) => profile.versions);

  function evaluateCase(
    mode: string,
    state: string,
    runCaseId: string,
    createdAt: string,
    revision: Revision,
    selection: FileParseDebugRun['selections'][number]
  ) {
    const { caseOrder, targets } = selection;
    const counts = {
      pageCount: revision.source.roots.reduce((sum, root) => sum + root.pageArtifactIds.length, 0),
      candidateCount: revision.source.roots.length
    };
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
      reusedFromRunCaseId: null as string | null,
      outputBytes: resultAvailable ? String(new Blob([JSON.stringify(output)]).size) : '0',
      resultAvailable,
      errorCode: resultAvailable ? candidateGolden.errorCode : null
    };
    const owner = { runCaseId, attempt: detail.attempt, createdAt, completedAt: resultAvailable ? createdAt : null };
    return { selection, detail, owner, files, diff: { schemaVersion: 'file-parse-debug-diff/v2', ...diff }, output };
  }

  async function run(
    mode: string,
    commands: Fields[],
    state: string,
    prior?: { receipt: Pick<FileParseDebugRun, 'runId' | 'reuseDepth' | 'frozenDigest'>; entries: Entry[] },
    seed = false
  ) {
    const runId = next(),
      createdAt = now();
    const entries = await Promise.all(
      commands.map(async (command, caseOrder): Promise<Entry> => {
        const runCaseId = next();
        const previous = prior?.entries[caseOrder];
        if (previous && ['PASS', 'FAIL'].includes(previous.detail.state)) {
          return {
            ...previous,
            detail: { ...previous.detail, runCaseId, attempt: 0, reusedFromRunCaseId: previous.detail.runCaseId }
          };
        }
        const revision = getRevision(String(command.revisionId));
        // A cancelled or failed case retries from the original inputs, even after a draft changes.
        if (previous) return evaluateCase(mode, state, runCaseId, createdAt, revision, previous.selection);
        if (revision.retiredAt || getCase(revision.caseId).archived)
          throw new MockFailure('所选样本或版本已归档，请重新选择', 409);
        validateGoldenSource(requests.find(revision.source.sourceRequestId).row, profiles, revision.source, mode);
        const targets = await Promise.all(
          (command.targets as FileParseDebugTargetSelection[]).map(async (target) => {
            const version = record(versions(), (row) => row.profileVersionId === target.versionId);
            if (target.rowVersion !== version.rowVersionNo || target.contentHash !== version.contentHash)
              throw new MockFailure('配置版本已变化，请重新选择', 409);
            const ai = dependencies(mode, version.stageConfig, target);
            const planDigest = await textChecksum(canonicalJsonValue({ mode, target, ...(ai.length ? { ai } : {}) }));
            return { ...target, profileId: version.profileId, planDigest };
          })
        );
        return evaluateCase(mode, state, runCaseId, createdAt, revision, {
          caseOrder,
          revisionId: revision.revisionId,
          sourceRequestId: revision.source.sourceRequestId,
          targets
        });
      })
    );
    const selections = entries.map((entry) => entry.selection);
    const frozenDigest =
      prior?.receipt.frozenDigest ?? (await textChecksum(canonicalJsonValue({ mode, cases: selections })));
    const results = entries.map((entry) => entry.detail);
    const summary = {
      runId,
      state,
      passCount: results.filter((r) => r.state === 'PASS').length,
      failCount: results.filter((r) => r.state === 'FAIL').length,
      errorCount: results.filter((r) => r.state === 'ERROR').length,
      cancelledCount: 0
    };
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
      resumeFromRunId: prior?.receipt.runId ?? null,
      reuseDepth: prior ? prior.receipt.reuseDepth + 1 : 0,
      caseCount: results.length,
      outputBytes: String(results.reduce((sum, r) => sum + Number(r.outputBytes), 0)),
      createdAt,
      deadline: new Date(Date.now() + 3600000).toISOString(),
      completedAt: state === 'COMPLETED' ? createdAt : null,
      selections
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
      ...(await Promise.all([
        run('RULE_REPLAY', samples.slice(0, 2), 'COMPLETED', undefined, true),
        run('RULE_REPLAY', samples.slice(0, 1), 'RUNNING', undefined, true),
        // The last development run covers the whole library so both lists have a second page.
        ...samples
          .slice(2)
          .map((sample, index, group) =>
            run('RULE_REPLAY', index === group.length - 1 ? samples : [sample], 'COMPLETED', undefined, true)
          )
      ]))
    );
  });

  function submit(body: Fields, prior?: Run) {
    const key = String(body.idempotencyKey);
    const mode = prior?.receipt.mode ?? String(body.mode);
    const commands = prior?.commands ?? (body.cases as Fields[]);
    const command = canonicalJsonValue(prior ? { resumeFromRunId: prior.receipt.runId } : { mode, cases: commands });
    const existing = receipts.get(key);
    if (existing) {
      if (existing.command !== command)
        throw new MockFailure('幂等键已用于不同的评估命令', 409, 'DEBUG_IDEMPOTENCY_CONFLICT');
      return existing.pending;
    }
    if (
      prior &&
      (!['COMPLETED', 'CANCELLED', 'ERROR'].includes(prior.receipt.state) ||
        prior.receipt.reuseDepth >= fileParseDebugMaxReuseDepth)
    )
      throw new MockFailure('仅终态且未达到续跑上限的运行可以续跑', 409, 'DEBUG_REUSE_OWNER_UNAVAILABLE');
    const pending = run(mode, commands, 'COMPLETED', prior)
      .then((result) => {
        runs.unshift(result);
        return result.receipt;
      })
      .catch((error: unknown) => {
        receipts.delete(key);
        throw error;
      });
    receipts.set(key, { command, pending });
    return pending;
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
      if (op === 'revisions') {
        validateGolden(body.expected, body.assertions as Revision['assertions']);
        const source = body.source as FileParseDebugSourceSelection;
        validateGoldenSource(requests.find(source.sourceRequestId).row, profiles, source, String(body.captureMode));
        const revision = append(item, body);
        return Promise.all([hash(body.source), hash(body.expected)]).then(([sourceDigest, expectedDigest]) =>
          Object.assign(revision, { sourceDigest, expectedDigest })
        );
      }
      const versionNo = advance(item.versionNo, body.expectedVersion, 'DEBUG_CASE_VERSION_CONFLICT');
      if (op === 'archive') item.archived = true;
      else if (method === 'PUT') Object.assign(item, metadata(body, item));
      item.versionNo = versionNo;
      item.updatedAt = now();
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
      owner: entry.owner,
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
