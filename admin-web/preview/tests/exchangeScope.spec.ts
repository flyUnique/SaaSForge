import { expect, test } from '@playwright/test';
import { createExchange, createExchangeApplication } from '../mocks/exchange';
import { createFilesDemo } from '../mocks/files';
import type { Fields } from '../mocks/runtime';

function session(app: ReturnType<typeof createExchangeApplication>, tenantId: string) {
  const files = createFilesDemo();
  const exchange = createExchange(tenantId, files, app);
  async function request(route: string, body?: Fields) {
    return exchange.handle({
      path: '/data-exchange/' + route,
      method: body ? 'POST' : 'GET',
      params: new URLSearchParams(),
      headers: new Headers(),
      signal: new AbortController().signal,
      body: body ?? {}
    });
  }
  return { ...exchange, request, files };
}

const configured = {
  databaseType: 'POSTGRESQL',
  credentialMode: 'CONFIG_REF',
  configRef: 'saasforge.data-exchange.sources.current',
  connectionConfig: {},
  resourcePolicy: { schemas: ['public'], tables: ['public.sales'] },
  tenantIsolationMode: 'SQL_GUARD'
};

test('数据源的发布记录和配置修订在当前应用共享，私有版本和其他应用隔离', async () => {
  const app = createExchangeApplication('11');
  const a = session(app, '101'),
    peer = session(app, '102'),
    other = session(createExchangeApplication('22'), '101');
  const body = { metadataScope: 'APP', dataSourceCode: 'sales_read' };
  const source = (await a.request('data-sources', body)) as Fields;
  const path = 'data-sources/' + source.id;
  const draft = (await a.request(path + '/versions', configured)) as Fields;
  const version = 'data-source-versions/' + draft.versionId;
  await a.request(version + '/submit', {});
  await expect(peer.request(path)).resolves.toMatchObject({ pendingReviewVersionId: draft.versionId });
  await expect(peer.request('data-sources', body)).rejects.toThrow('编码已存在');
  await expect(other.request(path)).rejects.toThrow();
  await expect(other.request(version + '/approve', {})).rejects.toThrow();
  await expect(other.request('data-sources', body)).resolves.toMatchObject({ dataSourceCode: body.dataSourceCode });
  await peer.request(version + '/approve', {});
  const captured = (await peer.request(version + '/configuration-revisions', {})) as Fields;
  const bound = a.bindingCandidates(body.dataSourceCode);
  expect(bound).toMatchObject([{ targetConfigRevision: captured.revisionId }]);
  expect(other.bindingCandidates(body.dataSourceCode)).toEqual([]);
  await a.request(path + '/disable', {});
  expect(peer.bindingCandidates(body.dataSourceCode)).toEqual([]);
  await peer.request(path + '/enable', {});
  expect(a.bindingCandidates(body.dataSourceCode)).toEqual(bound);
  const local = (await a.request('data-sources', { metadataScope: 'TENANT', dataSourceCode: 'local_read' })) as Fields;
  const privatePath = 'data-sources/' + local.id;
  const localDraft = (await a.request(privatePath + '/versions', configured)) as Fields;
  await expect(peer.request(privatePath)).rejects.toThrow();
  await expect(peer.request('data-source-versions/' + localDraft.versionId)).rejects.toThrow();
  await expect(peer.request(privatePath + '/versions', configured)).rejects.toThrow();
  await expect(a.request(privatePath + '/versions')).resolves.toMatchObject({ total: '1' });
});

test('查询选择和数据集目录按当前租户的数据源授权与启停状态联动', async () => {
  const app = createExchangeApplication('11');
  const a = session(app, '101'),
    b = session(app, '102');
  const source = (await a.request('data-sources', { metadataScope: 'APP', dataSourceCode: 'sales_read' })) as Fields;
  const path = 'data-sources/' + source.id;
  const draft = (await a.request(path + '/versions', configured)) as Fields;
  const version = 'data-source-versions/' + draft.versionId;
  await a.request(version + '/submit', {});
  await a.request(version + '/approve', {});
  await a.request(path + '/grants', {});
  const queryCode = 'selected_sales';
  const query = (await b.request('queries', { metadataScope: 'APP', queryCode })) as Fields;
  const config = (await b.request('queries/' + query.id + '/versions', {
    dataScope: 'TENANT',
    dataSourceVersionId: draft.versionId,
    sql: 'SELECT * FROM public.sales WHERE tenant_id = :__tenantId AND :__allScope = true',
    securityScopeContract: {
      resourceCode: 'analytics:sales',
      enforcementMode: 'SQL_GUARD',
      supportedDataScopeTypes: ['ALL'],
      protectedRelationsOrViews: ['public.sales'],
      requiredSessionKeys: ['tenantId'],
      contractVersion: 1
    },
    parameterSchema: { type: 'object', properties: {} },
    outputSchema: [{ name: 'amount', type: 'DECIMAL', sensitive: false }],
    maxRows: 100,
    queryTimeoutSeconds: 30
  })) as Fields;
  const route = 'query-versions/' + config.versionId;
  await b.request(route + '/submit', {});
  await b.request(route + '/approve', {});
  const selection = () => b.request(route + '/selection');
  const listed = () => b.publishedQueries().some((item) => item.queryCode === queryCode);
  await expect(selection()).rejects.toThrow('授权');
  expect(listed()).toBe(false);
  await b.request(path + '/grants', {});
  await expect(selection()).resolves.toMatchObject({ queryId: query.id, versionId: config.versionId });
  expect(listed()).toBe(true);
  await a.request(path + '/disable', {});
  await expect(selection()).rejects.toThrow();
  expect(listed()).toBe(false);
  await a.request(path + '/enable', {});
  expect(listed()).toBe(true);
});
