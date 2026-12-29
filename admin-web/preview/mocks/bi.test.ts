import { webcrypto } from 'node:crypto';
import { expect, it, vi } from 'vitest';
import { createBiApplication, createBiDemo } from './bi';
import { createExchange } from './exchange';
import { createExchangeApplication } from './exchangeCatalog';
import { createFilesDemo } from './files';
import { createReportsApplication, createReportsDemo } from './reports';
import { createReleaseCatalog } from './releaseCatalog';
import { receive } from './releaseInstallation';
import { createAsyncJobs } from './asyncJobs';
import { sampleWorkbook } from './reportWorkbook';
import type { Fields } from './runtime';

function demoRequest(path: string, body?: Fields) {
  return {
    path,
    method: body ? 'POST' : 'GET',
    params: new URLSearchParams(),
    headers: new Headers(),
    signal: new AbortController().signal,
    body: body ?? {}
  };
}

function reportScope(tenantId: string, appId: string) {
  let seq = 30000;
  const jobs = createAsyncJobs(tenantId, appId, () => String(++seq));
  return { jobs, tenantId, sourceAppCode: 'demo-' + appId, enqueue: jobs.enqueue };
}

function session(app: ReturnType<typeof createExchangeApplication>, tenantId: string) {
  return createExchange(
    tenantId,
    createFilesDemo(),
    app,
    {
      materialPins: () => {
        throw new Error('系统数据源不应固定凭据');
      },
      requireScoped: () => {
        throw new Error('系统数据源不应读取租户凭据');
      }
    },
    () => true
  );
}

it('keeps definitions and revision writes within an App while checking pinned BI reads against live source state', async () => {
  const app = createExchangeApplication('11');
  const metadata = createBiApplication(app.appId);
  const exchange = session(app, '101');
  const owner = createBiDemo(exchange, metadata);
  const viewer = createBiDemo(session(app, '102'), metadata);
  const other = session(createExchangeApplication('22'), '101');
  const isolated = createBiDemo(other, createBiApplication(other.appId));
  expect(() => createBiDemo(other, metadata)).toThrow('不属于同一应用');

  const invalid = {
    code: 'SALES_APP',
    name: '应用销售额',
    queryVersionId: '401',
    bindings: [],
    maxRows: 501,
    queryTimeoutSeconds: 16,
    cacheTtlSeconds: 60
  };
  expect(() => owner.handle(demoRequest('/bi/datasets', invalid))).toThrow('最大行数');
  expect(() => owner.handle(demoRequest('/bi/datasets', { ...invalid, maxRows: 500 }))).toThrow('查询超时');
  const dataset = owner.handle(
    demoRequest('/bi/datasets', {
      code: 'SALES_APP',
      name: '应用销售额',
      queryVersionId: '401',
      bindings: [],
      maxRows: 100,
      queryTimeoutSeconds: 15,
      cacheTtlSeconds: 60
    })
  ) as Fields;
  const url = '/bi/dataset-versions/' + dataset.versionId;
  expect(viewer.handle(demoRequest(url))).toMatchObject({ status: 'DRAFT' });
  expect(() => isolated.handle(demoRequest(url))).toThrow('找不到');
  expect(() => isolated.handle(demoRequest(url + '/validate', {}))).toThrow('找不到');
  expect(owner.handle(demoRequest(url + '/validate', {}))).toMatchObject({ valid: true });
  expect(() => viewer.handle(demoRequest(url + '/publish', { expectedVersionNo: '1' }))).toThrow('版本已变化');
  viewer.handle(demoRequest(url + '/publish', { expectedVersionNo: '2', expectedDatasetVersionNo: '1' }));
  owner.handle(demoRequest('/bi/datasets/' + dataset.datasetId + '/enable', {}));
  const preview = () =>
    viewer.handle(demoRequest('/bi/published-dataset-versions/' + dataset.versionId + '/preview', {}));
  expect(preview()).toMatchObject({ columns: ['region', 'day', 'amount', 'quantity'] });
  await exchange.handle(demoRequest('/data-exchange/data-sources/1/disable', {}));
  expect(preview).toThrow('授权不可用');
  expect(owner.handle(demoRequest(url))).toMatchObject({ status: 'PUBLISHED' });
  await exchange.handle(demoRequest('/data-exchange/data-sources/1/enable', {}));
  expect(preview()).toMatchObject({ columns: ['region', 'day', 'amount', 'quantity'] });
});

it('shares export progress with the tenant job and operations view, retaining the first accepted request', async () => {
  vi.useFakeTimers({ toFake: ['Date'] });
  try {
    const create = (appId: string, tenantId: string, metadata = createReportsApplication(appId)) => {
      const exchange = createExchangeApplication(appId);
      const bi = createBiDemo(session(exchange, tenantId), createBiApplication(appId));
      const scope = reportScope(tenantId, appId);
      const files = createFilesDemo();
      const write = vi.spyOn(files, 'add');
      const reports = createReportsDemo(bi, files, metadata, scope);
      return { reports, scope, write };
    };
    const metadata = createReportsApplication('11');
    const { reports, scope, write } = create('11', '101', metadata);
    const peers = [create('11', '102', metadata), create('22', '101')];
    const path = '/report-snapshots/1/exports';
    const request = { format: 'XLSX', idempotencyKey: 'one-click' };
    const submit = () => reports.handle(demoRequest(path, request)) as Fields;
    const overview = () => reports.handle(demoRequest('/reports/operations/overview'));
    const { id, asyncJobId } = submit();
    const read = () => reports.handle(demoRequest(path + '/' + id)) as Fields;
    const job = () => scope.jobs.handle(demoRequest('/async-jobs/' + asyncJobId));
    expect(read()).toMatchObject({ status: 'QUEUED', asyncJobId });
    expect(read().fileCode).toBeFalsy();
    expect(submit()).toMatchObject({ id, asyncJobId });
    expect(overview()).toMatchObject({ activeExports: '1' });
    expect(job()).toMatchObject({
      jobType: 'REPORT_EXPORT',
      bizType: 'report-export',
      bizId: id,
      sourceAppId: '11',
      tenantId: '101',
      status: 'PENDING',
      triggerMode: 'THREAD',
      payload: { exportId: id, snapshotId: '1', sourceAppCode: scope.sourceAppCode }
    });
    expect(() => scope.jobs.handle(demoRequest('/async-jobs/' + asyncJobId + '/cancel', {}))).toThrow();
    expect(() => reports.handle(demoRequest(path, { ...request, format: 'PDF' }))).toThrow(
      expect.objectContaining({ code: 'REPORT_IDEMPOTENCY_CONFLICT' })
    );
    for (const peer of peers) {
      expect(peer.reports.handle(demoRequest('/reports/operations/overview'))).toMatchObject({ activeExports: '0' });
      expect(() => peer.reports.handle(demoRequest(path + '/' + id))).toThrow();
      expect(() => peer.scope.jobs.handle(demoRequest('/async-jobs/' + asyncJobId))).toThrow();
    }
    vi.setSystemTime(Date.now() + 1000);
    await scope.jobs.advance();
    expect(read()).toMatchObject({ status: 'RUNNING' });
    expect(job()).toMatchObject({ status: 'RUNNING', attempts: 1 });
    expect(write).not.toHaveBeenCalled();
    vi.setSystemTime(Date.now() + 4000);
    await Promise.all([scope.jobs.advance(), scope.jobs.advance()]);
    const finished = read();
    expect(finished).toMatchObject({
      status: 'SUCCEEDED',
      fileCode: expect.any(String),
      finishedAt: expect.any(String)
    });
    expect(submit()).toEqual(finished);
    expect(write).toHaveBeenCalledTimes(1);
    expect(job()).toMatchObject({ status: 'SUCCEEDED', resultPayload: { exportId: id, fileCode: finished.fileCode } });
    expect(overview()).toMatchObject({ activeExports: '0' });
    const list = reports.handle(demoRequest('/report-snapshots')) as { items: Fields[] };
    expect(list.items.find((row) => row.id === '1')?.exports).toEqual([
      expect.objectContaining({ id, status: 'SUCCEEDED' })
    ]);
    write.mockImplementationOnce(() => {
      throw new Error('storage unavailable');
    });
    const retry = { ...request, idempotencyKey: 'another-click' };
    const second = reports.handle(demoRequest(path, retry)) as Fields;
    expect(second.id).not.toBe(id);
    vi.setSystemTime(Date.now() + 4000);
    await scope.jobs.advance();
    expect(reports.handle(demoRequest(path, retry))).toMatchObject({
      status: 'FAILED',
      errorCode: 'REPORT_INTERNAL_FAILURE',
      asyncJobId: second.asyncJobId
    });
    expect(second.fileCode).toBeFalsy();
    expect(scope.jobs.handle(demoRequest('/async-jobs/' + second.asyncJobId))).toMatchObject({ status: 'FAILED' });
    expect(overview()).toMatchObject({ activeExports: '0' });
    expect(submit()).toEqual(finished);
    for (const peer of peers)
      expect(peer.reports.handle(demoRequest(path, request))).toMatchObject({ status: 'QUEUED' });
  } finally {
    vi.useRealTimers();
  }
});

it('shares report definitions and plan invalidation only inside the BI app, never tenant jobs or snapshots', () => {
  const app = createExchangeApplication('11');
  const biApp = createBiApplication(app.appId);
  const metadata = createReportsApplication(app.appId);
  const first = createBiDemo(session(app, '101'), biApp);
  const second = createBiDemo(session(app, '102'), biApp);
  const other = createBiDemo(session(createExchangeApplication('22'), '101'), createBiApplication('22'));
  expect(() => createReportsDemo(other, createFilesDemo(), metadata, reportScope('101', other.appId))).toThrow(
    '不属于同一应用'
  );
  const owner = createReportsDemo(first, createFilesDemo(), metadata, reportScope('101', first.appId));
  const isolated = createReportsDemo(
    other,
    createFilesDemo(),
    createReportsApplication(other.appId),
    reportScope('101', other.appId)
  );
  const definition = { name: '跨租户报表', code: 'report-team', definition: sampleWorkbook('跨租户报表') };
  const report = owner.handle(demoRequest('/reports', definition)) as Fields;
  const path = '/reports/' + report.id;
  const schedule = owner.handle(
    demoRequest('/reports/1/schedules', {
      scheduleName: '仅本租户',
      cronExpression: '0 0 9 * * *',
      timezone: 'Asia/Shanghai',
      enabled: true
    })
  ) as Fields;
  const trigger = '/reports/1/schedules/' + schedule.id + '/trigger';
  const run = owner.handle(demoRequest(trigger, {})) as Fields;
  const overview = demoRequest('/reports/operations/overview');
  owner.handle(demoRequest('/reports/operations/cache/invalidate', {}));
  const peer = createReportsDemo(second, createFilesDemo(), metadata, reportScope('102', second.appId));
  expect(report.versionNo).toBe('0');
  expect(peer.handle(demoRequest(path + '/draft'))).toMatchObject({ id: report.currentDraftVersionId, versionNo: '0' });
  expect(() => peer.handle(demoRequest('/reports', { ...definition, code: '  ' }))).toThrow('编码');
  expect(() => peer.handle(demoRequest('/reports', definition))).toThrow('已存在');
  expect(owner.handle(demoRequest(path + '/archive', { expectedDefinitionVersionNo: '0' }))).toMatchObject({
    enabled: false,
    versionNo: '1'
  });
  expect(() => peer.handle(demoRequest('/reports', { ...definition, code: ' report-team ' }))).toThrow('已存在');
  for (const action of ['validate', 'preview', 'publish', 'drafts', 'archive']) {
    expect(() => peer.handle(demoRequest(path + '/' + action, { expectedVersionNo: '0' }))).toThrow('已归档');
  }
  expect(peer.handle(demoRequest(path + '/draft'))).toMatchObject({ versionNo: '0', validation: null });
  expect(peer.handle(demoRequest(path + '/enable', { expectedDefinitionVersionNo: '1' }))).toMatchObject({
    enabled: true
  });
  expect(() => peer.handle(demoRequest(path + '/preview', { expectedVersionNo: '1' }))).toThrow('记录已变更');
  expect(peer.handle(demoRequest(path + '/preview', { expectedVersionNo: '0' }))).toHaveProperty('cellValues');
  expect(() => isolated.handle(demoRequest(path + '/draft'))).toThrow('记录不存在');
  expect(isolated.handle(demoRequest('/reports', definition))).toMatchObject({ code: definition.code });
  expect(peer.handle(overview)).toMatchObject({ cache: { estimatedSize: '0' } });
  expect(isolated.handle(overview)).toMatchObject({ cache: { estimatedSize: '2' } });
  expect(run.status).toBe('SUCCEEDED');
  for (const separate of [peer, isolated]) {
    expect(() => separate.handle(demoRequest(trigger, {}))).toThrow('记录不存在');
    expect(() => separate.handle(demoRequest('/report-executions/' + run.id))).toThrow('记录不存在');
    expect(() => separate.handle(demoRequest('/report-snapshots/' + run.snapshotId))).toThrow('记录不存在');
  }
  for (const demo of [owner, peer, isolated, first, second, other]) demo.close();
});

it('requires current validation and keeps only previously pinned report schedules on the archived revision', () => {
  const app = createExchangeApplication('11');
  const bi = createBiDemo(session(app, '101'), createBiApplication(app.appId));
  const reports = createReportsDemo(
    bi,
    createFilesDemo(),
    createReportsApplication(app.appId),
    reportScope('101', bi.appId)
  );
  const send = (path: string, body?: Fields) => reports.handle(demoRequest('/reports/1/' + path, body)) as Fields;
  const draft = send('draft');
  const before = draft.versionNo;
  expect(() => send('publish', { expectedDraftVersionNo: before })).toThrow('校验');
  const validated = send('validate', { draftVersionId: draft.id, expectedVersionNo: before });
  expect(validated.versionNo).not.toBe(before);
  expect(() => send('publish', { expectedDraftVersionNo: before })).toThrow('记录已变更');
  expect(send('versions/1')).toMatchObject({ status: 'PUBLISHED' });
  const validatedAt = (validated.validation as Fields).validatedAt;
  const published = send('publish', { expectedDraftVersionNo: validated.versionNo });
  expect(published).toMatchObject({ status: 'PUBLISHED', validation: { validatedAt } });
  expect(send('versions/1')).toMatchObject({ status: 'ARCHIVED' });
  const plans = reports.handle(demoRequest('/report-schedules')) as { items: Fields[] };
  const pinned = { ...plans.items[0] };
  const plan = 'schedules/' + pinned.id + '/';
  expect(send(plan + 'disable', {})).toMatchObject({ status: 'DISABLED' });
  expect(send(plan + 'enable', {})).toMatchObject({ reportVersionId: '1', routeBindingId: pinned.routeBindingId });
  expect(send(plan + 'trigger', {})).toMatchObject({ reportVersionId: '1', status: 'SUCCEEDED' });
  const options = { scheduleName: '二次发布', cronExpression: '0 0 9 * * *', timezone: 'Asia/Shanghai', enabled: true };
  expect(() => send('schedules', { ...options, reportVersionId: '1' })).toThrow('已发布版本');
  const follow = send('schedules', { ...options, selectionMode: 'FOLLOW' });
  expect(send('schedules/' + follow.id + '/trigger', {})).toMatchObject({
    reportVersionId: published.id,
    status: 'SUCCEEDED'
  });
  reports.close();
  bi.close();
});

it('pins installed executions to a sealed version while keeping the route and candidates inside their app', async () => {
  vi.stubGlobal('crypto', webcrypto);
  const app = createExchangeApplication('11');
  const exchange = session(app, '101');
  const bi = createBiDemo(exchange, createBiApplication(app.appId));
  const reports = createReportsDemo(
    bi,
    createFilesDemo(),
    createReportsApplication(app.appId),
    reportScope('101', bi.appId)
  );
  const other = createBiDemo(session(createExchangeApplication('22'), '101'), createBiApplication('22'));
  const isolated = createReportsDemo(
    other,
    createFilesDemo(),
    createReportsApplication('22'),
    reportScope('101', other.appId)
  );
  try {
    const catalog = createReleaseCatalog(
      () => {
        throw new Error('应用报表不应读取租户编码');
      },
      reports,
      bi,
      exchange,
      () => ['101', '102']
    );
    const bundle = await catalog.build(
      [
        {
          resourceType: 'REPORT_VERSION',
          resourceCode: 'ops-daily',
          metadataScope: 'APP',
          localVersionId: '1',
          appCode: 'test',
          originDomain: 'reporting'
        }
      ],
      '1'
    );
    const prepare = (tenantId: string) => {
      const entry = receive(
        bundle,
        '1',
        tenantId,
        () => {
          throw new Error('不派发任务');
        },
        catalog
      );
      entry.installation.planRevision = '1';
      const route = entry.routes[0];
      route.seal();
      return route;
    };
    const route = prepare('101');
    const second = prepare('102');
    const { identity, candidate } = route.target();
    expect(candidate.version).not.toBe(second.target().candidate.version);
    expect(identity.appId).toBe(app.appId);
    expect(() => isolated.reportRoute(identity, 'test')).toThrow('不属于当前应用');
    const change = (action: string, expectedVersion: string, values: Fields = {}) => {
      const req = demoRequest('/metadata-version-routes/REPORT_VERSION/ops-daily/' + action, {
        ...values,
        expectedVersion,
        reason: '本地验证'
      });
      req.params.set('metadataScope', 'APP');
      return route.handle(req);
    };
    const stableVersion = { origin: 'NATIVE', version: '1', preparation: null };
    const save = (target: Fields) =>
      change('full-audience', '0', { dimension: 'tenant', salt: 'rollout', candidate: target, stableVersion });
    expect(() => save({ ...candidate, version: second.target().candidate.version })).toThrow();
    save(candidate);
    const runtime = demoRequest('/reports/by-code/ops-daily/runtime-definition');
    await expect(reports.handle(runtime)).rejects.toMatchObject({ code: 'REPORT_RELEASE_UNAVAILABLE' });
    change('activate', '1');
    expect(await reports.handle(runtime)).toMatchObject({
      managed: true,
      version: { id: candidate.version, status: 'SEALED' }
    });
    expect(await isolated.handle(runtime)).toMatchObject({ managed: false, version: { id: '1', status: 'PUBLISHED' } });
    const create = (mode: string, reportVersionId?: string) =>
      reports.handle(
        demoRequest('/reports/1/schedules', {
          scheduleName: mode,
          cronExpression: '0 0 9 * * *',
          timezone: 'Asia/Shanghai',
          enabled: true,
          selectionMode: mode,
          reportVersionId
        })
      );
    const fixed = (await create('FIXED')) as Fields;
    const follow = (await create('FOLLOW')) as Fields;
    const manual = (await create('FIXED', '1')) as Fields;
    expect(fixed.reportVersionId).toBe(candidate.version);
    expect(follow.reportVersionId).toBeNull();
    expect(manual.reportVersionId).toBe('1');
    expect(() => create('FIXED', candidate.version)).toThrow('记录不存在');
    const send = (plan: Fields, operation: string) =>
      reports.handle(demoRequest('/reports/1/schedules/' + plan.id + '/' + operation, {}));
    expect(await send(follow, 'trigger')).toMatchObject({ reportVersionId: candidate.version });
    expect(await send(manual, 'trigger')).toMatchObject({ reportVersionId: '1' });
    const binding = fixed.routeBindingId;
    const run = demoRequest('/reports/ops-daily/executions', { parameters: {} });
    run.headers.set('Idempotency-Key', 'route-selection');
    const accepted = (await reports.handle(run)) as Fields;
    expect(accepted.reportVersionId).toBe(candidate.version);
    change('pause', '2');
    expect(await send(fixed, 'disable')).toMatchObject({ status: 'DISABLED', routeBindingId: binding });
    expect(await send(fixed, 'enable')).toMatchObject({ status: 'ENABLED', routeBindingId: binding });
    expect(await send(fixed, 'trigger')).toMatchObject({ reportVersionId: candidate.version });
    expect(await send(follow, 'trigger')).toMatchObject({ reportVersionId: '1' });
    expect(await reports.handle(runtime)).toMatchObject({ managed: true, version: { id: '1', status: 'PUBLISHED' } });
    expect(await reports.handle(run)).toMatchObject({ id: accepted.id, reportVersionId: candidate.version });
    expect(reports.handle(demoRequest('/reports/1/versions'))).toMatchObject({
      total: '2',
      items: [{ id: '3' }, { id: '1' }]
    });
    expect(reports.handle(demoRequest('/reports/1/draft'))).toMatchObject({ id: '3', status: 'DRAFT' });
    const appliedAt = new Date().toISOString();
    second.nativeCurrent({ applicationId: '1024', appliedAt, appliedBy: '1001' });
    expect(route.status()).toBeNull();
    expect(route.revision()).toMatchObject({ versionNo: '4' });
    expect(change('revisions', '4')).toMatchObject({
      items: [
        {
          revision: '4',
          action: 'NATIVE_CURRENT',
          policy: null,
          executionReference: 'metadata-application:1024',
          changedAt: appliedAt
        },
        { revision: '3', action: 'PAUSE' },
        { revision: '2', action: 'ACTIVATE' },
        { revision: '1', action: 'SAVE' }
      ]
    });
    expect(await change('explain', '4', { mode: 'FOLLOW' })).toMatchObject({
      reason: 'NATIVE_CURRENT',
      policyRevision: null
    });
    expect(await reports.handle(runtime)).toMatchObject({ managed: false, version: { id: '1', status: 'PUBLISHED' } });
    expect(await send(fixed, 'trigger')).toMatchObject({ reportVersionId: candidate.version });
    expect(await send(follow, 'trigger')).toMatchObject({ reportVersionId: '1' });
    expect(await reports.handle(run)).toMatchObject({ id: accepted.id, reportVersionId: candidate.version });
    expect(() => change('activate', '3')).toThrow('记录已变更');
  } finally {
    for (const demo of [reports, isolated, bi, other]) demo.close();
    vi.unstubAllGlobals();
  }
});

it('freezes exchange definitions at export, binds each plan separately and exposes only installed reviews', async () => {
  vi.stubGlobal('crypto', webcrypto);
  const app = createExchangeApplication('11');
  const exchange = session(app, '101');
  const bi = createBiDemo(exchange, createBiApplication(app.appId));
  const reports = createReportsDemo(
    bi,
    createFilesDemo(),
    createReportsApplication(app.appId),
    reportScope('101', bi.appId)
  );
  try {
    const catalog = createReleaseCatalog(
      () => ({ tenantCode: 'demo', tenantId: '101', tenantName: '演示', tenantType: 'ADMIN', tenantVersion: '1' }),
      reports,
      bi,
      exchange,
      () => ['101']
    );
    const query = {
      resourceType: 'EXCHANGE_QUERY_VERSION',
      resourceCode: 'sales_daily_query',
      metadataScope: 'APP',
      localVersionId: '401',
      appCode: 'test',
      originDomain: 'data-exchange'
    } as const;
    await expect(catalog.build([{ ...query, metadataScope: 'TENANT', tenantCode: 'another' }], '1')).rejects.toThrow(
      '当前租户'
    );
    const bundle = await catalog.build([query], '1');
    const frozen = JSON.parse(bundle.bundle.artifacts[0].payloadJson);
    expect(frozen.sql).toContain('public.sales');
    const { enqueue } = createAsyncJobs('101', app.appId, () => '55');
    const entry = receive(bundle, '1', '101', enqueue, catalog);
    const send = (action: string, body?: Fields) =>
      entry.handle(demoRequest('/metadata-releases/installations/1/' + action, body));
    const candidates = async () => ((await send('exchange-candidates')) as { items: Fields[] }).items;
    const prepare = async (configRevisionId: string, revision: string) => {
      await send('bindings', {
        logicalKey: 'source.current',
        expectedRevision: revision,
        value: { kind: 'EXCHANGE_DATA_SOURCE', versionId: '601', configRevisionId }
      });
      await send('preflight', {});
      expect(await candidates()).toEqual([]);
      await send('install', { planRevision: entry.installation.planRevision, idempotencyKey: revision });
      const [review] = await candidates();
      const { content, target } = JSON.parse(String(review.inputJson));
      expect(content).toEqual(frozen);
      expect(target).toMatchObject({ owner: { scope: 'APP', appId: '11' }, configurationRevisionId: configRevisionId });
      expect(review).not.toHaveProperty('payloadJson');
      expect(review.review).toMatchObject({ state: 'NOT_SUBMITTED' });
      return review;
    };
    await send('preflight', {});
    expect(entry.installation.state).toBe('BINDING_REQUIRED');
    expect(await candidates()).toEqual([]);
    const first = await prepare('1001', '0');
    await send('exchange-candidates/' + first.versionId + '/submissions', { subjectDigest: first.subjectDigest });
    expect(await candidates()).toMatchObject([{ review: { state: 'PENDING' } }]);
    app.queries.items[0].enabled = false;
    const second = await prepare('1002', '1');
    expect(second.subjectDigest).not.toEqual(first.subjectDigest);
    expect(second.contentDigest).toEqual(first.contentDigest);
    await expect(
      send('exchange-candidates/' + second.versionId + '/submissions', { subjectDigest: first.subjectDigest })
    ).rejects.toThrow('审核内容已变化');
  } finally {
    reports.close();
    bi.close();
    vi.unstubAllGlobals();
  }
});

it('两应用使用相同报表编码和数据集编号，历史版本返回各自应用的身份', async () => {
  vi.stubGlobal('crypto', webcrypto);
  try {
    for (const appId of ['11', '22']) {
      const exchange = createExchangeApplication(appId);
      const bi = createBiDemo(session(exchange, '101'), createBiApplication(appId));
      const files = createFilesDemo();
      const reports = createReportsDemo(bi, files, createReportsApplication(appId), reportScope('101', appId));
      try {
        const dataset = await bi.handle(demoRequest('/metadata-changes/BI_DATASET/1/versions'));
        const report = await reports.handle(demoRequest('/metadata-changes/REPORT/ops-daily/versions'));
        for (const result of [dataset, report]) {
          const rows = (result as { items: Fields[] }).items;
          expect(rows.length).toBeGreaterThan(0);
          for (const row of rows) expect(row.identity).toMatchObject({ scope: 'APP', appId });
        }
      } finally {
        reports.close();
        files.close();
        bi.close();
      }
    }
  } finally {
    vi.unstubAllGlobals();
  }
});
