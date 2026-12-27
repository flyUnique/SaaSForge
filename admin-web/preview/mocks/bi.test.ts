import { expect, it } from 'vitest';
import { createBiApplication, createBiDemo } from './bi';
import { createExchange } from './exchange';
import { createExchangeApplication } from './exchangeCatalog';
import { createFilesDemo } from './files';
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
