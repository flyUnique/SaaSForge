import { expect, it } from 'vitest';
import { createBiApplication, createBiDemo } from './bi';
import { createExchange } from './exchange';
import { createExchangeApplication } from './exchangeCatalog';
import { createFilesDemo } from './files';
import { createReportsApplication, createReportsDemo } from './reports';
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

function session(app: ReturnType<typeof createExchangeApplication>, tenantId: string) {
  return createExchange(tenantId, createFilesDemo(), app, {
    requireScoped: () => {
      throw new Error('系统数据源不应读取租户凭据');
    }
  });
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

it('shares report definitions and plan invalidation only inside the BI app, never tenant jobs or snapshots', () => {
  const app = createExchangeApplication('11');
  const biApp = createBiApplication(app.appId);
  const metadata = createReportsApplication(app.appId);
  const first = createBiDemo(session(app, '101'), biApp);
  const second = createBiDemo(session(app, '102'), biApp);
  const other = createBiDemo(session(createExchangeApplication('22'), '101'), createBiApplication('22'));
  expect(() => createReportsDemo(other, createFilesDemo(), metadata)).toThrow('不属于同一应用');
  const owner = createReportsDemo(first, createFilesDemo(), metadata);
  const isolated = createReportsDemo(other, createFilesDemo(), createReportsApplication(other.appId));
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
  const peer = createReportsDemo(second, createFilesDemo(), metadata);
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
  const reports = createReportsDemo(bi, createFilesDemo(), createReportsApplication(app.appId));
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
