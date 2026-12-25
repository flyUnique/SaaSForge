import { historyResult } from './history';
import { catalog as initial } from './biFixtures';
import { createExchangeJobs } from './exchangeJobs';
import type { createFilesDemo } from './files';
import { keywordMatches, matchesFields, MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';

type Entry = Fields & { id: string; enabled: boolean };
type Version = Fields & { resourceId: string; versionId: string; status: string; contentDigest: string };
const now = () => new Date().toISOString();
const revision = () => 'revision-' + crypto.randomUUID();
const current = 'saasforge.data-exchange.sources.current';

function inferColumns(sql: string) {
  // Demo only. Extract result labels for ordinary projections, never execute the SQL.
  const projection = sql.trim().match(/^select\s+([\s\S]+?)(?:\s+from\s|;?$)/i)?.[1];
  if (!projection) throw new MockFailure('请填写 SELECT 查询');
  if (projection === '*' || projection.endsWith('.*')) return JSON.parse(initial[0].outputSchemaSnapshot);
  return projection.split(/,(?![^()]*\))/).map((value) => {
    const name = value.trim().match(/([a-zA-Z_]\w*)"?$/)?.[1];
    if (!name) throw new MockFailure('请为表达式设置字段别名');
    const type = /count\(|quantity|^\d+\s/i.test(value.trim())
      ? 'INTEGER'
      : /amount|sum\(|avg\(/i.test(value)
        ? 'DECIMAL'
        : /day|date/i.test(value)
          ? 'DATE'
          : 'STRING';
    return { name, type, sensitive: false };
  });
}

export function createExchange(tenantId: string, files: ReturnType<typeof createFilesDemo>) {
  const catalog = initial.slice();
  const common = { metadataScope: 'APP', enabled: true, createdAt: now(), updatedAt: now() };
  const published = { versionNo: 1, status: 'PUBLISHED', source: 'ONLINE' };
  const sources: Entry[] = [
    { ...common, id: '1', dataSourceCode: 'current', currentPublishedVersionId: '601', granted: true },
    {
      ...common,
      id: '2',
      dataSourceCode: 'analytics',
      metadataScope: 'TENANT',
      tenantId,
      pendingReviewVersionId: '602',
      pendingReviewStatus: 'PENDING_REVIEW'
    }
  ];
  const sourceVersions: Version[] = sources.map((item, i) => ({
    ...published,
    versionId: String(601 + i),
    resourceType: 'DATA_SOURCE',
    resourceId: item.id,
    contentDigest: revision(),
    status: i ? 'PENDING_REVIEW' : 'PUBLISHED',
    databaseType: 'POSTGRESQL',
    credentialMode: 'CONFIG_REF',
    credentialsConfigured: true,
    configRef: current,
    connectionConfig: {},
    resourcePolicy: { schemas: ['public'], statementTimeout: 30000, fetchSize: 500 },
    tenantIsolationMode: 'SQL_GUARD'
  }));
  const queries: Entry[] = catalog.map((item) => ({
    ...common,
    id: item.queryId,
    queryCode: item.queryCode,
    currentPublishedVersionId: item.queryVersionId
  }));
  const queryVersions: Version[] = catalog.map((item) => ({
    ...published,
    resourceType: 'QUERY',
    resourceId: item.queryId,
    versionId: item.queryVersionId,
    contentDigest: item.queryVersionDigest,
    dataScope: 'TENANT',
    dataSourceId: item.dataSourceId,
    dataSourceVersionId: item.dataSourceVersionId,
    sql:
      'SELECT f.region, f.day, f.amount, f.quantity FROM public.sales f WHERE f.tenant_id = :__tenantId AND :__allScope = true' +
      (JSON.parse(item.parameterSchemaSnapshot).required.includes('region')
        ? ' AND f.region = :region'
        : JSON.parse(item.parameterSchemaSnapshot).properties.region
          ? ' AND (:region IS NULL OR f.region = :region)'
          : ''),
    parameterSchema: JSON.parse(item.parameterSchemaSnapshot),
    outputSchema: JSON.parse(item.outputSchemaSnapshot),
    maxRows: item.maxRows,
    queryTimeoutSeconds: item.queryTimeoutSeconds,
    securityScopeContract: {
      resourceCode: item.dataScopeResourceCode,
      contractVersion: 1,
      enforcementMode: 'SQL_GUARD',
      supportedDataScopeTypes: ['ALL'],
      protectedRelationsOrViews: ['public.sales'],
      requiredSessionKeys: ['tenantId']
    }
  }));
  const templates: Entry[] = [
    { ...common, id: '1', templateCode: 'sales_export', direction: 'EXPORT', currentPublishedVersionId: '701' },
    { ...common, id: '2', templateCode: 'orders_import', direction: 'IMPORT', currentPublishedVersionId: '702' }
  ];
  const handler = { handlerCode: 'orders', supportedCommitModes: ['ATOMIC', 'PARTIAL'] };
  const templateVersions: Version[] = templates.map((item, i) => ({
    ...published,
    resourceId: item.id,
    versionId: String(item.currentPublishedVersionId),
    contentDigest: revision(),
    maxRows: 500,
    timeoutSeconds: 60,
    definition: { sheet: 'Sheet1' },
    processingMode: i ? 'STRICT_TEMPLATE' : 'DIRECT_WRITE',
    ...(i
      ? {
          importHandlerCode: handler.handlerCode,
          importCommitMode: 'ATOMIC',
          importExecutionMode: 'REQUIRE_CONFIRMATION'
        }
      : { queryVersionId: catalog[0].queryVersionId })
  }));
  const jobs = createExchangeJobs(files, templateVersions);
  const captures = ['1001', '1002'].map((configRevisionId) => ({ versionId: '601', configRevisionId }));
  let sequence = 1000;
  const groups = [
    {
      name: 'data-sources',
      versionsPath: 'data-source-versions',
      code: 'dataSourceCode',
      items: sources,
      versions: sourceVersions
    },
    { name: 'queries', versionsPath: 'query-versions', code: 'queryCode', items: queries, versions: queryVersions },
    {
      name: 'templates',
      versionsPath: 'template-versions',
      code: 'templateCode',
      items: templates,
      versions: templateVersions
    }
  ];
  function publishQuery(item: Entry, version: Version) {
    const scope = version.securityScopeContract as Fields | null;
    if (!scope) return; // The dataset editor lists tenant-scoped queries.
    const entry = {
      queryId: item.id,
      queryCode: String(item.queryCode),
      queryVersionId: version.versionId,
      queryVersionDigest: version.contentDigest,
      dataSourceId: String(version.dataSourceId),
      dataSourceVersionId: String(version.dataSourceVersionId),
      dataScopeResourceCode: String(scope.resourceCode),
      dataScopeEnforcement: String(scope.enforcementMode),
      parameterSchemaSnapshot: JSON.stringify(version.parameterSchema),
      outputSchemaSnapshot: JSON.stringify(version.outputSchema),
      maxRows: Number(version.maxRows),
      queryTimeoutSeconds: Number(version.queryTimeoutSeconds)
    };
    catalog.unshift(entry);
  }

  function publishedQueries() {
    // Keep pinned snapshots for existing datasets, but offer only currently usable queries to new ones.
    const available = new Set(
      sources
        .filter((row) => row.enabled && row.metadataScope === 'APP' && row.granted && row.currentPublishedVersionId)
        .map((row) => row.currentPublishedVersionId)
    );
    const currentQueries = new Set(
      queries.filter((row) => row.enabled && row.metadataScope === 'APP').map((row) => row.currentPublishedVersionId)
    );
    return catalog.filter(
      (entry) => currentQueries.has(entry.queryVersionId) && available.has(entry.dataSourceVersionId)
    );
  }
  function handle(request: DemoRequest) {
    const { path, method, params, body } = request;
    if (path === '/bi/published-query-catalog' && method === 'GET') return publishedQueries();
    const history = path.match(/^\/metadata-changes\/EXCHANGE_(DATA_SOURCE|QUERY|TEMPLATE)\/(\d+)\/versions/);
    if (history) {
      const group = groups[['DATA_SOURCE', 'QUERY', 'TEMPLATE'].indexOf(history[1])];
      const item = record(group.items, (row) => row.id === history[2]);
      return historyResult(request, () =>
        group.versions
          .filter((v) => v.resourceId === item.id)
          .map((v) => ({
            id: v.versionId,
            revisionNo: Number(v.versionNo),
            versionNo: String(v.versionNo),
            status: v.status,
            effective: v.versionId === item.currentPublishedVersionId,
            snapshot: v
          }))
      );
    }
    if (!path.startsWith('/data-exchange/')) return;
    const [, , resource, id, action] = path.split('/');
    if (resource.endsWith('jobs')) return jobs(request);
    if (resource === 'import-handlers') return [handler];
    if (resource === 'query-output-schema' && id === 'infer') return inferColumns(String(body.sql));
    if (resource === 'data-source-config-refs')
      return [
        { databaseType: 'POSTGRESQL', label: '当前应用数据库', configRef: current, current: true },
        {
          databaseType: 'MYSQL',
          label: '分析库',
          configRef: 'saasforge.data-exchange.sources.analytics',
          current: false
        }
      ];
    const group = groups.find((candidate) => [candidate.name, candidate.versionsPath].includes(resource));
    if (!group) return;
    const { items, versions, code } = group;
    if (resource === group.name) {
      if ((!id || id === 'management') && method === 'GET') {
        return pageOf(
          items.filter(
            (item) =>
              keywordMatches(params, [String(item[code])]) &&
              matchesFields(params, item, ['enabled']) &&
              (resource !== 'queries' || id || (item.enabled && item.currentPublishedVersionId))
          ),
          params
        );
      }
      if (!id && method === 'POST') {
        if (items.some((row) => row[code] === body[code])) throw new MockFailure('编码已存在，请更换后重试');
        const item: Entry = {
          ...common,
          ...body,
          id: String(++sequence),
          createdAt: now(),
          updatedAt: now(),
          tenantId: body.metadataScope === 'TENANT' ? tenantId : null
        };
        items.unshift(item);
        return item;
      }
      const item = record(items, (row) => row.id === id);
      const history = versions.filter((row) => row.resourceId === id);
      const pending = history.find((row) => ['DRAFT', 'PENDING_REVIEW'].includes(row.status));
      if (method === 'GET') {
        if (!action) return item;
        if (action === 'versions') return pageOf(history, params);
        if (action === 'open-version') return { versionId: pending?.versionId };
      }
      if (method !== 'POST') return;
      if (action === 'enable' || action === 'disable') {
        item.enabled = action === 'enable';
        item.updatedAt = now();
        return null;
      }
      if (action === 'grants' && items === sources) {
        if (!item.enabled || !item.currentPublishedVersionId || item.metadataScope !== 'APP')
          throw new MockFailure('只能授权已启用并发布的 App 数据源');
        item.granted = true;
        return null;
      }
      if (action !== 'versions') return;
      if (pending) throw new MockFailure('已有待处理版本，请先处理后再创建');
      const version: Version = {
        ...body,
        versionId: String(++sequence),
        versionNo: history.length + 1,
        resourceId: id,
        source: 'ONLINE',
        resourceType: items === sources ? 'DATA_SOURCE' : items === queries ? 'QUERY' : 'TEMPLATE',
        status: 'DRAFT',
        contentDigest: revision(),
        credentialsConfigured: true
      };
      if (items === queries)
        version.dataSourceId = record(sourceVersions, (row) => row.versionId === body.dataSourceVersionId).resourceId;
      versions.unshift(version);
      return version;
    }
    const version = record(versions, (row) => row.versionId === id);
    const item = record(items, (row) => row.id === version.resourceId);
    if (method === 'GET' && !action) return version;
    if (action === 'selection' && method === 'GET')
      return { versionId: id, queryId: item.id, metadataScope: item.metadataScope, dataScope: version.dataScope };
    if (action === 'configuration-revisions' && items === sources && method === 'POST') {
      if (
        !item.enabled ||
        item.metadataScope !== 'APP' ||
        item.currentPublishedVersionId !== id ||
        version.status !== 'PUBLISHED'
      )
        throw new MockFailure('仅能固定已启用的平台数据源当前发布版本', 409, 'DATA_SOURCE_CONFIG_REVISION_INVALID');
      const revisionId = String(1001 + captures.length);
      captures.unshift({ versionId: id, configRevisionId: revisionId });
      return { revisionId };
    }
    if (action === 'test') return { versionId: id, status: 'SUCCEEDED', message: '演示连接测试通过' };
    if (method === 'PUT' && items === templates) {
      if (version.status !== 'DRAFT' || version.contentDigest !== body.expectedContentDigest)
        throw new MockFailure('版本已变更，请刷新后再操作', 409);
      if (action === 'workbook') version.templateFileCode = body.fileCode;
      else version.definition = body.definition;
      version.contentDigest = revision();
      item.updatedAt = now();
      if (!action) return null;
    }
    if (action === 'validate' || action === 'workbook') {
      const valid = version.processingMode === 'DIRECT_WRITE' || Boolean(version.templateFileCode);
      return { ...version, valid, validationStatus: valid ? 'VALID' : 'WORKBOOK_REQUIRED' };
    }
    if (method !== 'POST') return;
    if (action === 'submit' && version.status === 'DRAFT') version.status = 'PENDING_REVIEW';
    else if (action === 'approve' && version.status === 'PENDING_REVIEW') {
      const previous = versions.find((row) => row.versionId === item.currentPublishedVersionId);
      if (previous) previous.status = 'ARCHIVED';
      version.status = 'PUBLISHED';
      item.currentPublishedVersionId = id;
      if (items === queries) publishQuery(item, version);
    } else if (action === 'reject' && version.status === 'PENDING_REVIEW') version.status = 'REJECTED';
    else if (action === 'archive') {
      version.status = 'ARCHIVED';
      if (item.currentPublishedVersionId === id) item.currentPublishedVersionId = null;
    } else throw new MockFailure('当前版本状态已更新，请刷新后重试');
    if (items === sources) {
      item.pendingReviewVersionId = version.status === 'PENDING_REVIEW' ? id : null;
      item.pendingReviewStatus = item.pendingReviewVersionId ? version.status : null;
    }
    item.updatedAt = now();
    return version;
  }

  function releaseSources(resourceType: string, scope: string) {
    const group = record(
      groups,
      (item) =>
        item.name ===
        (resourceType === 'EXCHANGE_DATA_SOURCE'
          ? 'data-sources'
          : resourceType === 'EXCHANGE_QUERY_VERSION'
            ? 'queries'
            : 'templates')
    );
    return group.items
      .filter((item) => item.metadataScope === scope)
      .map((item) => ({
        id: item.id,
        code: String(item[group.code]),
        label: String(item[group.code]),
        head: { enabled: item.enabled, currentPublishedVersionId: item.currentPublishedVersionId },
        versions: group.versions
          .filter((v) => v.resourceId === item.id && v.status === 'PUBLISHED')
          .map((v) => ({ id: v.versionId, label: String(item[group.code]) + ' · v' + v.versionNo }))
      }));
  }
  function sourceForRelease(resourceType: string, versionId: string) {
    if (!resourceType.startsWith('EXCHANGE_')) return;
    const queryId =
      resourceType === 'EXCHANGE_TEMPLATE'
        ? record(templateVersions, (v) => v.versionId === versionId).queryVersionId
        : versionId;
    if (!queryId) return;
    const sourceVersion =
      resourceType === 'EXCHANGE_DATA_SOURCE'
        ? versionId
        : record(queryVersions, (v) => v.versionId === queryId).dataSourceVersionId;
    const sourceId = record(sourceVersions, (v) => v.versionId === sourceVersion).resourceId;
    return String(record(sources, (s) => s.id === sourceId).dataSourceCode);
  }
  function bindingCandidates(sourceCode: string) {
    const source = sources.find((s) => s.dataSourceCode === sourceCode && s.metadataScope === 'APP' && s.enabled);
    return captures
      .filter((c) => source?.currentPublishedVersionId === c.versionId)
      .map(({ versionId, configRevisionId }) => ({
        value: { kind: 'EXCHANGE_DATA_SOURCE', versionId, configRevisionId },
        label: sourceCode + ' · 配置修订 ' + configRevisionId,
        targetConfigRevision: configRevisionId
      }));
  }
  return { handle, catalog, publishedQueries, releaseSources, sourceForRelease, bindingCandidates };
}
