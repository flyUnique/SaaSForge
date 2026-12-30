import { webcrypto } from 'node:crypto';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { createAi, createAiCatalog, createModelGateway } from './ai';
import { createFilesDemo } from './files';
import { createGolden } from './golden';
import { exactAssertions } from './goldenComparison';
import { createOperationsDemo } from './operations';
import { createParseProfiles, demoCode } from './parseProfiles';
import { createParseRequests } from './parseRequests';
import type { DemoRequest, Fields } from './runtime';

beforeEach(() => {
  vi.stubGlobal('crypto', webcrypto);
});
afterEach(() => {
  vi.unstubAllGlobals();
});

function request(path: string, body: Fields = {}, method = 'POST'): DemoRequest {
  return {
    path,
    method,
    body,
    params: new URLSearchParams(),
    headers: new Headers(),
    signal: new AbortController().signal
  };
}

function fixture() {
  const profiles = createParseProfiles('11');
  const enqueue = vi.fn(createOperationsDemo('101', profiles.appId).enqueue);
  const requests = createParseRequests('101', profiles, enqueue, createFilesDemo());
  const ai = createAi('101', createAiCatalog(profiles.appId, createModelGateway()), () => true);
  const debug = createGolden('101', profiles, requests, enqueue, ai.debugTemplate);
  return { profiles, enqueue, debug, ai };
}

const runs = '/file-parsing/debug/runs';

it('同一命令并发重试只建一次运行，后续修改草稿不改变续跑快照', async () => {
  const { profiles, enqueue, debug } = fixture();
  const path = '/file-parsing/profiles/' + demoCode + '/draft';
  await profiles.handle(request(path));
  const draft = profiles.get(demoCode).draftVersion!;
  const target = {
    side: 'CANDIDATE',
    kind: 'DRAFT_SNAPSHOT',
    versionId: draft.profileVersionId,
    rowVersion: draft.rowVersionNo,
    contentHash: draft.contentHash,
    templates: []
  };
  const command = { idempotencyKey: 'review', mode: 'RULE_REPLAY', cases: [{ revisionId: '6102', targets: [target] }] };
  const submit = () => debug(request(runs, command));
  const [one, two] = await Promise.all([submit(), submit()]);
  expect(one).toEqual(two);
  expect(enqueue).toHaveBeenCalledTimes(1);
  expect(one).toMatchObject({ runId: '6110', reuseDepth: 0 });
  await expect(debug(request(runs, { ...command, mode: 'PARSE_COMPARE' }))).rejects.toMatchObject({
    code: 'DEBUG_IDEMPOTENCY_CONFLICT'
  });
  await profiles.handle(
    request(
      path,
      {
        ...draft,
        expectedVersionNo: draft.rowVersionNo,
        inputPolicy: { ...(draft.inputPolicy as Fields), maxPages: 31 }
      },
      'PUT'
    )
  );
  expect(draft.contentHash).not.toBe(target.contentHash);
  await expect(submit()).resolves.toEqual(one);
  await expect(debug(request(runs, { ...command, idempotencyKey: 'stale' }))).rejects.toThrow('配置版本已变化');
  const resume = (id: string) => debug(request(runs + '/' + id + '/resume', { idempotencyKey: 'again' }));
  const next = await resume('6110');
  expect(next).toMatchObject({ resumeFromRunId: '6110', reuseDepth: 1, selections: [{ targets: [target] }] });
  expect(next).toHaveProperty('frozenDigest', (one as Fields).frozenDigest);
  expect(enqueue).toHaveBeenCalledTimes(2);
  await expect(resume('6110')).resolves.toEqual(next);
  await expect(resume('6105')).rejects.toMatchObject({ code: 'DEBUG_IDEMPOTENCY_CONFLICT' });
});

it('运行中不能续跑，取消项重新执行，达到八层后拒绝续跑且允许重试同一请求', async () => {
  const { debug, enqueue } = fixture();
  const resume = (id: string, key: string) => debug(request(runs + '/' + id + '/resume', { idempotencyKey: key }));
  await expect(resume('6108', 'retry')).rejects.toMatchObject({ code: 'DEBUG_REUSE_OWNER_UNAVAILABLE' });
  await debug(request(runs + '/6108/cancel'));
  await resume('6108', 'retry');
  await expect(debug(request(runs + '/6110/snapshot', {}, 'GET'))).resolves.toMatchObject({
    cases: [{ reusedFromRunCaseId: null, attempt: 1, state: 'PASS' }]
  });
  let id = '6110';
  for (let i = 2; i <= 8; i++) {
    const data = (await resume(id, String(i))) as Fields;
    expect(data).toMatchObject({ reuseDepth: i, resumeFromRunId: id });
    id = String(data.runId);
  }
  await expect(resume(id, 'ninth')).rejects.toMatchObject({ code: 'DEBUG_REUSE_OWNER_UNAVAILABLE' });
  expect(enqueue).toHaveBeenCalledTimes(8);
});

it('多次复用在列表关联直接来源，执行时间线追溯真正产出结果的执行项', async () => {
  const { debug } = fixture();
  await debug(request(runs + '/6105/resume', { idempotencyKey: 'first' }));
  await debug(request(runs + '/6110/resume', { idempotencyKey: 'second' }));
  await expect(debug(request(runs + '/6113/snapshot', {}, 'GET'))).resolves.toMatchObject({
    cases: [
      { runCaseId: '6114', attempt: 0, reusedFromRunCaseId: '6111' },
      { runCaseId: '6115', attempt: 0, reusedFromRunCaseId: '6112' }
    ]
  });
  await expect(debug(request(runs + '/6113/cases/6114/timeline', {}, 'GET'))).resolves.toMatchObject({
    entries: expect.arrayContaining([
      expect.objectContaining({ kind: 'RUN_CASE', attempt: 0 }),
      expect.objectContaining({ kind: 'REUSED_FROM', relatedId: '6106' }),
      expect.objectContaining({ kind: 'STRATEGY', attempt: 1 })
    ])
  });
});

it('rejects invalid Golden case metadata before creating a record or updating its version', async () => {
  const { debug } = fixture();
  const path = '/file-parsing/debug/cases';
  const valid = {
    code: 'case-A.x_5:'.padEnd(100, '1'),
    description: '测'.repeat(4000),
    tags: Array.from({ length: 20 }, (_, i) => String(i).padEnd(80, '标'))
  };
  const invalid = [
    { code: 'x/1' },
    { code: valid.code + 'z' },
    { description: valid.description + '!' },
    { tags: [...valid.tags, '21'] },
    { tags: ['x'.repeat(81)] },
    { tags: ['a\tb'] },
    { tags: ['  '] },
    { tags: [12] }
  ];
  for (const change of invalid)
    await expect(debug(request(path, { ...valid, ...change }))).rejects.toMatchObject({ status: 400 });
  const created = (await debug(request(path, valid))) as Fields;
  expect(created).toMatchObject({ ...valid, caseId: '6110', versionNo: '0' });
  const row = path + '/' + created.caseId;
  for (const change of invalid) {
    await expect(debug(request(row, { ...valid, ...change, expectedVersion: '0' }, 'PUT'))).rejects.toMatchObject({
      status: 400
    });
    expect(await debug(request(row, {}, 'GET'))).toMatchObject({ ...valid, versionNo: '0' });
  }
  await expect(debug(request(row, { ...valid, expectedVersion: '0', tags: ['验收'] }, 'PUT'))).resolves.toMatchObject({
    versionNo: '1',
    tags: ['验收']
  });
  await expect(debug(request(row, { ...valid, expectedVersion: '0' }, 'PUT'))).rejects.toMatchObject({
    status: 409,
    code: 'DEBUG_CASE_VERSION_CONFLICT'
  });
  expect(await debug(request(row, {}, 'GET'))).toMatchObject({ versionNo: '1', tags: ['验收'] });
});

it('无关模板或回放时选模板均在创建任务前拒绝，移除后允许重新提交', async () => {
  const { profiles, debug, enqueue } = fixture();
  const version = (await profiles.detail(profiles.get(demoCode))).currentVersion!;
  const template = { useCaseCode: 'document-summary', templateId: '7101', metadataScope: 'APP' };
  const target = {
    side: 'CANDIDATE',
    kind: 'PUBLISHED',
    versionId: version.profileVersionId,
    rowVersion: version.rowVersionNo,
    contentHash: version.contentHash,
    templates: []
  };
  const submit = (mode: string, targets: Fields[]) =>
    debug(request(runs, { idempotencyKey: 'templates', mode, cases: [{ revisionId: '6104', targets }] }));
  const baseline = { ...target, side: 'BASELINE' };
  const invalid = { code: 'BAD_REQUEST', status: 400, message: 'FILE_PARSE_DEBUG_AI_DEPENDENCIES_INVALID' };
  await expect(submit('RULE_REPLAY', [{ ...target, templates: [template] }])).rejects.toMatchObject(invalid);
  await expect(submit('PARSE_COMPARE', [target, { ...baseline, templates: [template] }])).rejects.toMatchObject(
    invalid
  );
  expect(enqueue).not.toHaveBeenCalled();
  await expect(debug(request(runs, {}, 'GET'))).resolves.toHaveLength(2);
  await expect(submit('PARSE_COMPARE', [target, baseline])).resolves.toMatchObject({ state: 'COMPLETED' });
  expect(enqueue).toHaveBeenCalledTimes(1);
});

it('按 App 和当前租户解析有效模板，允许明确选退役版本，拒绝草稿和作用域不符的编号', () => {
  const catalog = createAiCatalog('11', createModelGateway());
  const first = createAi('101', catalog, () => true);
  const second = createAi('102', catalog, () => true);
  const other = createAi('101', createAiCatalog('12', createModelGateway()), () => true);
  const code = 'document-summary';
  const base = '/ai/use-cases/' + code;
  const shared = { useCaseCode: code, metadataScope: 'APP' as const, templateId: '7101' };
  const local = { useCaseCode: code, metadataScope: 'TENANT' as const, templateId: '7102' };
  expect(first.debugTemplate(code)).toMatchObject({ templateId: shared.templateId, metadataScope: 'APP' });
  first.handle(request(base + '/tenant-override'));
  expect(first.debugTemplate(code, local)).toBeUndefined();
  expect(first.debugTemplate(code)).toMatchObject({ templateId: shared.templateId });
  first.handle(request(base + '/templates/1', { expectedTemplateVersionNo: '0' }));
  expect(first.debugTemplate(code)).toMatchObject({ templateId: local.templateId, metadataScope: 'TENANT' });
  expect(first.debugTemplate(code, shared)).toMatchObject({ templateId: shared.templateId });
  expect(first.debugTemplate(code, { ...local, metadataScope: 'APP' })).toBeUndefined();
  for (const isolated of [second, other]) {
    expect(isolated.debugTemplate(code, local)).toBeUndefined();
    expect(isolated.debugTemplate(code)).toMatchObject({ templateId: shared.templateId, metadataScope: 'APP' });
  }
  first.handle(request(base + '/shared-draft'));
  first.handle(request(base + '/shared-templates/2', { expectedTemplateVersionNo: '0' }));
  expect(second.debugTemplate(code, shared)).toMatchObject({ templateId: shared.templateId });
  expect(second.debugTemplate(code)).not.toMatchObject({ templateId: shared.templateId });
  expect(other.debugTemplate(code)).toMatchObject({ templateId: shared.templateId });
  first.handle(request(base + '/disable'));
  expect(first.debugTemplate(code, local)).toBeUndefined();
  expect(second.debugTemplate(code)).toBeDefined();
});

it('解析对比只读取启用的抽取处理器，并在用例变化后保持已受理计划的摘要', async () => {
  const { debug, ai, profiles, enqueue } = fixture();
  const path = '/file-parsing/profiles/' + demoCode + '/draft';
  await profiles.handle(request(path));
  const draft = profiles.get(demoCode).draftVersion!;
  const code = 'document-summary';
  const base = '/ai/use-cases/' + code;
  const processorCode = 'builtin.document-multimodal-ai-extract-v1';
  const stageConfig = draft.stageConfig.map((row) =>
    row.stageCode === 'EXTRACT'
      ? { ...row, processorCode, safeParameters: { aiUseCaseCode: code, outputSchema: { type: 'object' } } }
      : row
  );
  await profiles.handle(request(path, { ...draft, stageConfig, expectedVersionNo: draft.rowVersionNo }, 'PUT'));
  const target = {
    side: 'CANDIDATE',
    kind: 'DRAFT_SNAPSHOT',
    versionId: draft.profileVersionId,
    rowVersion: draft.rowVersionNo,
    contentHash: draft.contentHash,
    templates: []
  };
  const submit = (key: string, templates: Fields[] = []) =>
    debug(
      request(runs, {
        idempotencyKey: key,
        mode: 'PARSE_COMPARE',
        cases: [{ revisionId: '6104', targets: [target, { ...target, side: 'BASELINE', templates }] }]
      })
    );
  const template = { useCaseCode: code, metadataScope: 'APP', templateId: '7101' };
  for (const invalid of [
    [template, template],
    [{ ...template, metadataScope: 'TENANT' }],
    [{ ...template, templateId: '7777' }],
    [{ ...template, useCaseCode: 'task-review' }]
  ]) {
    await expect(submit('check', invalid)).rejects.toThrow('FILE_PARSE_DEBUG_AI_DEPENDENCIES_INVALID');
  }
  expect(enqueue).not.toHaveBeenCalled();
  const original = await submit('initial');
  await expect(submit('explicit', [template])).resolves.toMatchObject({ state: 'COMPLETED' });
  ai.handle(request(base + '/shared-draft'));
  ai.handle(request(base + '/shared-templates/2', { expectedTemplateVersionNo: '0' }));
  await expect(submit('initial')).resolves.toEqual(original);
  const fresh = await submit('new');
  expect(fresh).not.toMatchObject({ frozenDigest: (original as Fields).frozenDigest });
  await expect(submit('retired', [template])).resolves.toMatchObject({ state: 'COMPLETED' });
  const disable = request(base + '/disable');
  disable.params.set('metadataScope', 'APP');
  ai.handle(disable);
  await expect(submit('disabled')).rejects.toThrow('FILE_PARSE_DEBUG_AI_DEPENDENCIES_INVALID');
  await expect(submit('initial')).resolves.toEqual(original);
});

it('保存和发起规则回放都核对分组、页顺序和完整回放，拒绝后保留样本版本并且不派发任务', async () => {
  const { debug, enqueue, profiles } = fixture();
  const path = '/file-parsing/debug/cases/6101';
  const root = {
    rootCode: 'document-1',
    groupId: '12502',
    pageArtifactIds: ['12501', '12506'],
    replayArtifactIds: [] as string[]
  };
  function append(captureMode: string, patch: Partial<typeof root> = {}) {
    return debug(
      request(path + '/revisions', {
        expectedVersion: '1',
        captureMode,
        source: { sourceRequestId: '125', roots: [{ ...root, ...patch }] },
        expected: null,
        assertions: exactAssertions
      })
    );
  }
  await expect(append('RULE_REPLAY')).rejects.toThrow('FILE_PARSE_DEBUG_SOURCE_REPLAY_INPUT_MISSING');
  await expect(append('PARSE_COMPARE', { groupId: '1256021' })).rejects.toThrow('FILE_PARSE_DEBUG_SOURCE_ROOT');
  await expect(append('PARSE_COMPARE', { pageArtifactIds: ['12506', '12501'] })).rejects.toThrow(
    'FILE_PARSE_DEBUG_SOURCE_PAGE_ORDER'
  );
  await expect(append('PARSE_COMPARE', { pageArtifactIds: ['1252121'] })).rejects.toThrow(
    'FILE_PARSE_DEBUG_SOURCE_PAGE_ORDER'
  );
  await expect(append('PARSE_COMPARE', { replayArtifactIds: ['1253001'] })).rejects.toThrow(
    'FILE_PARSE_DEBUG_SOURCE_REPLAY_INPUT_INCOMPLETE'
  );
  await expect(append('RULE_REPLAY', { replayArtifactIds: ['1254021'] })).rejects.toThrow(
    'FILE_PARSE_DEBUG_SOURCE_REPLAY_SOURCE'
  );
  await expect(append('RULE_REPLAY', { replayArtifactIds: ['12507'] })).rejects.toThrow(
    'FILE_PARSE_DEBUG_SOURCE_REPLAY_SOURCE'
  );
  await expect(debug(request(path, {}, 'GET'))).resolves.toMatchObject({ versionNo: '1', currentRevisionId: '6102' });
  const saved = (await append('PARSE_COMPARE')) as { revisionId: string };
  const version = profiles.demoVersion;
  const candidate = {
    side: 'CANDIDATE',
    kind: 'PUBLISHED',
    versionId: version.profileVersionId,
    rowVersion: version.rowVersionNo,
    contentHash: version.contentHash,
    templates: []
  };
  const submit = (mode: string, targets: Fields[]) =>
    debug(
      request(runs, {
        mode,
        idempotencyKey: 'valid-after-correction',
        cases: [{ revisionId: saved.revisionId, targets }]
      })
    );
  await expect(submit('RULE_REPLAY', [candidate])).rejects.toThrow('FILE_PARSE_DEBUG_SOURCE_REPLAY_INPUT_MISSING');
  expect(enqueue).not.toHaveBeenCalled();
  await expect(submit('PARSE_COMPARE', [candidate, { ...candidate, side: 'BASELINE' }])).resolves.toMatchObject({
    state: 'COMPLETED'
  });
  expect(enqueue).toHaveBeenCalledTimes(1);
});
