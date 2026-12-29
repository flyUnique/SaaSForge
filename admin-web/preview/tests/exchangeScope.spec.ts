import { expect, test } from '@playwright/test';
import { createExchange } from '../mocks/exchange';
import { createExchangeApplication } from '../mocks/exchangeCatalog';
import { createCredentialCatalog, createCredentialsDemo } from '../mocks/credentials';
import { createFilesDemo } from '../mocks/files';
import type { Fields } from '../mocks/runtime';

function session(
  app: ReturnType<typeof createExchangeApplication>,
  tenantId: string,
  store = createCredentialCatalog([app.appId]).forApp(app.appId),
  isSuperAdmin = () => true
) {
  const files = createFilesDemo();
  const credentials = createCredentialsDemo(() => {
    throw new Error('意外的异步任务');
  }, store);
  const exchange = createExchange(tenantId, files, app, credentials, isSuperAdmin);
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
  async function file(path: string, body: Fields) {
    return files.handle({
      path: '/files/' + path,
      method: 'POST',
      body,
      params: new URLSearchParams(),
      headers: new Headers(),
      signal: new AbortController().signal
    });
  }
  return { ...exchange, request, file, files, credentials };
}

const configured = {
  databaseType: 'POSTGRESQL',
  credentialMode: 'CONFIG_REF',
  configRef: 'saasforge.data-exchange.sources.current',
  connectionConfig: {},
  resourcePolicy: { schemas: ['public'], tables: ['public.sales'] },
  tenantIsolationMode: 'SQL_GUARD'
};

test('普通审核人不能批准自己提交的租户资源，超级管理员可批准但也不能自驳回', async () => {
  const app = createExchangeApplication('11');
  let admin = false;
  const reviewer = session(app, '101', undefined, () => admin);
  const source = (await reviewer.request('data-sources', {
    metadataScope: 'TENANT',
    dataSourceCode: 'regional_read'
  })) as Fields;
  const draft = (await reviewer.request('data-sources/' + source.id + '/versions', configured)) as Fields;
  const path = 'data-source-versions/' + draft.versionId;
  await reviewer.request(path + '/submit', {});
  const blocked = { status: 409, code: 'EXCHANGE_SELF_APPROVAL_FORBIDDEN' };
  await expect(reviewer.request(path + '/approve', {})).rejects.toMatchObject(blocked);
  admin = true;
  await expect(reviewer.request(path + '/reject', { reason: '检查范围' })).rejects.toMatchObject(blocked);
  await expect(reviewer.request(path)).resolves.toMatchObject({ status: 'PENDING_REVIEW' });
  await reviewer.request(path + '/approve', {});
  await expect(reviewer.request(path)).resolves.toMatchObject({ status: 'PUBLISHED' });
});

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
  await expect(peer.request(version + '/reject', { reason: ' ' })).rejects.toThrow('请填写驳回原因');
  await expect(peer.request(version + '/reject', { reason: '调整权限' })).rejects.toMatchObject({
    status: 409,
    code: 'EXCHANGE_SELF_APPROVAL_FORBIDDEN'
  });
  await expect(peer.request(version + '/archive', {})).rejects.toThrow();
  await expect(a.request(version)).resolves.toMatchObject({ status: 'PENDING_REVIEW' });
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
  const other = session(createExchangeApplication('22'), '101');
  await expect(other.request(route)).rejects.toThrow();
  await expect(other.request(route + '/approve', {})).rejects.toThrow();
  await expect(a.request('queries/' + query.id + '/open-version')).resolves.toMatchObject({
    versionId: config.versionId
  });
  await a.request(route + '/approve', {});
  await expect(a.request(route + '/selection')).resolves.toMatchObject({ queryId: query.id });
  expect(a.publishedQueries().some((item) => item.queryCode === queryCode)).toBe(true);
  expect(other.publishedQueries().some((item) => item.queryCode === queryCode)).toBe(false);
  const selection = () => b.request(route + '/selection');
  const runPinned = () => b.requirePinnedQuery(config.versionId);
  expect(runPinned).toThrow('授权');
  const listed = () => b.publishedQueries().some((item) => item.queryCode === queryCode);
  await expect(selection()).rejects.toThrow('授权');
  expect(listed()).toBe(false);
  await b.request(path + '/grants', {});
  await expect(selection()).resolves.toMatchObject({ queryId: query.id, versionId: config.versionId });
  expect(listed()).toBe(true);
  expect(runPinned).not.toThrow();
  await a.request(path + '/disable', {});
  expect(runPinned).toThrow('授权');
  await expect(selection()).rejects.toThrow();
  expect(listed()).toBe(false);
  await a.request(path + '/enable', {});
  expect(listed()).toBe(true);
  expect(runPinned).not.toThrow();
});

test('数据库连接固定同归属的凭据版本，阻止直接轮换，停用旧凭据后可单独发布新引用', async () => {
  const app = createExchangeApplication('31');
  const catalog = createCredentialCatalog(['31', '32']);
  const owner = catalog.forApp('31');
  const a = session(app, '101', owner),
    peer = session(app, '102', owner);
  const account = owner.app.entries.find((item) => item.kind === 'USERNAME_PASSWORD')!;
  const foreign = catalog.forApp('32').app.entries.find((item) => item.kind === 'USERNAME_PASSWORD')!;
  await expect(a.request('data-source-config-refs')).resolves.toEqual([
    { databaseType: 'POSTGRESQL', configRef: configured.configRef, current: true, label: '当前系统数据库' }
  ]);
  const source = (await a.request('data-sources', { metadataScope: 'APP', dataSourceCode: 'warehouse' })) as Fields;
  const route = 'data-sources/' + source.id + '/versions';
  const managed = {
    databaseType: 'MYSQL',
    credentialMode: 'MANAGED',
    resourcePolicy: configured.resourcePolicy,
    tenantIsolationMode: 'SQL_GUARD',
    connectionConfig: { host: 'db.example.test', port: 3306, sslMode: 'VERIFY_FULL', database: 'sales' },
    credentialId: account.id
  };
  for (const invalid of [
    { ...configured, databaseType: 'MYSQL', configRef: 'saasforge.data-exchange.sources.analytics' },
    { ...configured, credentialId: account.id },
    { ...managed, credentialId: foreign.id },
    { ...managed, credentialId: owner.app.entries.find((item) => item.kind === 'API_KEY')!.id },
    { ...managed, credentialId: undefined }
  ])
    await expect(a.request(route, invalid)).rejects.toThrow();
  const draft = (await a.request(route, managed)) as Fields;
  expect(draft).not.toHaveProperty('credentialId');
  const version = 'data-source-versions/' + draft.versionId;
  await expect(peer.request(version)).resolves.toMatchObject({
    credentialsConfigured: true,
    connectionConfig: managed.connectionConfig
  });
  await expect(peer.request(version)).resolves.not.toHaveProperty('credentialId');
  await a.request(version + '/submit', {});
  await a.request(version + '/approve', {});
  const pinned = await a.request(version + '/configuration-revisions', {});
  await expect(peer.request(version + '/configuration-revisions', {})).resolves.toEqual(pinned);
  const change = (action: string) =>
    peer.credentials.handle({
      method: 'POST',
      path: '/app-credentials/' + account.id + '/' + action,
      headers: new Headers(),
      params: new URLSearchParams(),
      signal: new AbortController().signal,
      body: { versionNo: account.versionNo, material: { kind: 'USERNAME_PASSWORD' } }
    });
  expect(() => change('versions')).toThrow('固定引用');
  expect(account).toMatchObject({ currentVersion: '1', versionNo: '1' });
  await expect(peer.request(version + '/configuration-revisions', {})).resolves.toEqual(pinned);
  change('disable');
  await expect(peer.request(version)).resolves.toMatchObject({ credentialsConfigured: false });
  await expect(peer.request(version + '/test', {})).resolves.toMatchObject({ status: 'FAILED' });
  await expect(peer.request(version + '/configuration-revisions', {})).rejects.toThrow();
  const other = peer.credentials.handle({
    method: 'POST',
    path: '/app-credentials',
    headers: new Headers(),
    params: new URLSearchParams(),
    signal: new AbortController().signal,
    body: { code: 'warehouse-replacement', name: '新连接账号', material: { kind: 'USERNAME_PASSWORD' } }
  }) as Fields;
  const replacement = (await peer.request(route, { ...managed, credentialId: other.id })) as Fields;
  await expect(a.request('data-source-versions/' + replacement.versionId + '/test', {})).resolves.toMatchObject({
    status: 'SUCCEEDED'
  });
  await expect(a.request(version + '/test', {})).resolves.toMatchObject({ status: 'FAILED' });
});

test('查询固定配置随已发布版本继承，换源需显式重绑，未固定的查询仍可换源', async () => {
  const a = session(createExchangeApplication('11'), '101');
  const source = (await a.request('data-sources', { metadataScope: 'APP', dataSourceCode: 'backup' })) as Fields;
  const next = (await a.request('data-sources/' + source.id + '/versions', configured)) as Fields;
  const other = 'data-source-versions/' + next.versionId;
  await a.request(other + '/submit', {});
  await a.request(other + '/approve', {});
  const capture = (await a.request('data-source-versions/601/configuration-revisions', {})) as Fields;
  const target = (await a.request(other + '/configuration-revisions', {})) as Fields;
  const query = async (queryCode: string, metadataScope = 'APP') => {
    const row = (await a.request('queries', { metadataScope, queryCode })) as Fields;
    return 'queries/' + row.id + '/versions';
  };
  const definition = {
    dataScope: 'PLATFORM',
    dataSourceVersionId: '601',
    sql: 'SELECT amount FROM public.sales',
    maxRows: 1000,
    queryTimeoutSeconds: 15
  };
  const publish = async (path: string, payload: Fields) => {
    const draft = (await a.request(path, payload)) as Fields;
    const version = 'query-versions/' + draft.versionId;
    await a.request(version + '/submit', {});
    await a.request(version + '/approve', {});
  };
  const pinned = await query('pinned');
  const fixed = { ...definition, configRevisionId: capture.revisionId };
  await publish(pinned, fixed);
  await publish(pinned, definition);
  const changed = { ...definition, dataSourceVersionId: next.versionId };
  await expect(a.request(pinned, changed)).rejects.toThrow('重新固定');
  await expect(a.request(pinned, { ...changed, configRevisionId: capture.revisionId })).rejects.toThrow('重新固定');
  await publish(pinned, { ...changed, configRevisionId: target.revisionId });
  const direct = await query('direct');
  await publish(direct, definition);
  await publish(direct, changed);
  await expect(a.request(await query('private_query', 'TENANT'), fixed)).rejects.toThrow('重新固定');
});

test('私有查询、版本与同名 App 查询分别维护，后进入的租户只读到共享版本', async () => {
  const app = createExchangeApplication('11');
  const a = session(app, '101');
  const write = async (metadataScope: string) => {
    const query = (await a.request('queries', { queryCode: 'same_code', metadataScope })) as Fields;
    const version = (await a.request('queries/' + query.id + '/versions', {
      dataScope: 'TENANT',
      sql: 'SELECT amount FROM public.sales WHERE tenant_id = :__tenantId AND :__allScope = true',
      dataSourceVersionId: '601',
      maxRows: 1000,
      queryTimeoutSeconds: 15,
      parameterSchema: { type: 'object' },
      outputSchema: [{ name: 'amount', type: 'number' }],
      securityScopeContract: { resourceCode: 'bi:dataset', enforcementMode: 'SQL_GUARD' }
    })) as Fields;
    const route = 'query-versions/' + version.versionId;
    await a.request(route + '/submit', {});
    await a.request(route + '/approve', {});
    return { query, version, route };
  };
  const privateQuery = await write('TENANT');
  const shared = await write('APP');
  const peer = session(app, '102');
  const other = session(createExchangeApplication('22'), '101');
  await expect(peer.request('queries/' + privateQuery.query.id)).rejects.toThrow();
  await expect(peer.request(privateQuery.route)).rejects.toThrow();
  await expect(peer.request(shared.route)).resolves.toMatchObject({ status: 'PUBLISHED' });
  await expect(other.request(shared.route)).rejects.toThrow();
  await expect(peer.request('queries', { metadataScope: 'TENANT', queryCode: 'same_code' })).resolves.toMatchObject({
    tenantId: '102'
  });
  for (const catalog of [a.catalog, peer.catalog, a.publishedQueries(), peer.publishedQueries()]) {
    expect(catalog.filter((entry) => entry.queryCode === 'same_code').map((entry) => entry.queryVersionId)).toEqual([
      shared.version.versionId
    ]);
  }
  await peer.request('queries/' + shared.query.id + '/disable', {});
  await expect(a.request(shared.route + '/selection')).rejects.toThrow();
  await expect(a.request(privateQuery.route + '/selection')).resolves.toMatchObject({ metadataScope: 'TENANT' });
  await peer.request('queries/' + shared.query.id + '/enable', {});
  await expect(a.request(shared.route + '/selection')).resolves.toMatchObject({ metadataScope: 'APP' });
});

test('App 工作簿按封存版本共享，原始上传、私有模板和任务留在当前租户', async () => {
  const app = createExchangeApplication('11');
  const a = session(app, '101'),
    peer = session(app, '102'),
    other = session(createExchangeApplication('22'), '101');
  const template = { templateCode: 'linked', metadataScope: 'APP', direction: 'IMPORT' };
  const shared = (await a.request('templates', template)) as Fields;
  const local = (await a.request('templates', { ...template, metadataScope: 'TENANT' })) as Fields;
  await expect(peer.request('templates/' + local.id)).rejects.toThrow();
  await expect(peer.request('templates/' + shared.id)).resolves.toMatchObject(template);
  await expect(other.request('templates/' + shared.id)).rejects.toThrow();
  const draft = (await a.request('templates/' + shared.id + '/versions', {
    processingMode: 'STRICT_TEMPLATE',
    importHandlerCode: 'orders',
    definition: { sheetName: '订单', headers: ['数量'] }
  })) as Fields;
  const source = (await a.file('direct-upload', {
    file: new File(['source'], 'local.xlsx'),
    bizType: 'exchange_template_version',
    bizId: draft.versionId,
    bizRole: 'EXCHANGE_TEMPLATE_SOURCE'
  })) as Fields;
  const id = String(draft.versionId);
  await expect(a.files.templateSource(String(source.fileCode), id)).resolves.toBeInstanceOf(Blob);
  await expect(peer.files.templateSource(String(source.fileCode), id)).rejects.toThrow();
  const sealed = new Blob(['sealed']);
  app.templates.workbooks.set(id, { name: 'shared.xlsx', create: async () => sealed });
  const version = app.templates.versions.find((v) => v.versionId === id)!;
  version.templateFileCode = 'sealed-' + id;
  const path = version.templateFileCode + '/access-urls';
  const access = { action: 'DOWNLOAD', bizType: 'exchange_template_version', bizId: id };
  await expect(peer.files.templateSource(String(version.templateFileCode), id)).resolves.toBe(sealed);
  await expect(peer.file(path, access)).rejects.toThrow();
  const route = 'template-versions/' + id;
  await a.request(route + '/submit', {});
  await peer.request(route + '/approve', {});
  await expect(peer.file(path, access)).resolves.toMatchObject({ filename: 'shared.xlsx' });
  await expect(peer.file(path, { ...access, bizId: '702' })).rejects.toThrow();
  await expect(peer.file(path, { ...access, bizType: 'async_job' })).rejects.toThrow();
  await expect(other.file(path, access)).rejects.toThrow();
  const job = (await peer.request('import-jobs', { idempotencyKey: 'peer-job', templateVersionId: id })) as Fields;
  await expect(a.request('jobs/' + job.jobId)).rejects.toThrow();
  await expect(peer.request('jobs/' + job.jobId)).resolves.toMatchObject({ bizId: id });
  peer.files.close();
  await expect(a.file(path, access)).resolves.toMatchObject({ filename: 'shared.xlsx' });
  a.files.close();
  other.files.close();
});

test('查询版本拒绝无效执行限制，修正后仍是首个草稿', async () => {
  const a = session(createExchangeApplication('11'), '101');
  const query = (await a.request('queries', { queryCode: 'query_limits', metadataScope: 'APP' })) as Fields;
  const path = 'queries/' + query.id + '/versions';
  const definition = {
    dataScope: 'PLATFORM',
    dataSourceVersionId: '601',
    sql: 'SELECT amount FROM public.sales',
    maxRows: 1000,
    queryTimeoutSeconds: 15
  };
  for (const key of ['maxRows', 'queryTimeoutSeconds']) {
    for (const value of [undefined, 0, 1.5, 2147483648]) {
      await expect(a.request(path, { ...definition, [key]: value })).rejects.toThrow('正整数');
    }
  }
  await expect(a.request(path, definition)).resolves.toMatchObject({
    versionNo: 1,
    maxRows: 1000,
    queryTimeoutSeconds: 15
  });
});
