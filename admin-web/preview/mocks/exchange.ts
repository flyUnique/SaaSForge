import { invalidResourceField } from '../../../packages/platform-console/src/features/bi/data-exchange/dataSourceAuthoring';
import { historyResult, isEffectiveVersion } from './history';
import { catalog as initial, outputColumns } from './biFixtures';
import { createExchangeJobs } from './exchangeJobs';
import { sealWorkbook, workbookLayout } from './exchangeWorkbook';
import { workbook } from './workbook';
import { isDevelopmentTenant } from './tenants';
import type { createCredentialsDemo } from './credentials';
import type { createFilesDemo } from './files';
import {
  contentDigest,
  keywordMatches,
  matchesFields,
  MockFailure,
  pageOf,
  record,
  type DemoRequest,
  type Fields
} from './runtime';

type Entry = Fields & { id: string; enabled: boolean };
type Version = Fields & { resourceId: string; versionId: string; status: string; contentDigest: string };
const now = () => new Date().toISOString();
const revision = () => 'revision-' + crypto.randomUUID();
const current = 'saasforge.data-exchange.sources.current';

// Match the identifier rules in ExchangeDataSourceJsonPolicy before storing a draft.
function requireSourcePolicy({ resourcePolicy, databaseType }: Fields) {
  if (!resourcePolicy || typeof resourcePolicy !== 'object' || Array.isArray(resourcePolicy))
    throw new MockFailure('请填写数据源资源权限');
  const policy = resourcePolicy as Fields;
  if (databaseType !== 'POSTGRESQL' && databaseType !== 'MYSQL' && databaseType !== 'CLICKHOUSE') {
    throw new MockFailure('不支持的数据库类型');
  }
  const error = invalidResourceField(policy, databaseType);
  if (error) throw new MockFailure(error.message);
  const schemas = policy.schemas;
  if (
    schemas !== undefined &&
    (!Array.isArray(schemas) ||
      !schemas.length ||
      schemas.some((name) => typeof name !== 'string' || !/^[a-z_][a-z0-9_]{0,62}$/.test(name)))
  ) {
    throw new MockFailure('Schema 格式不正确，请检查标识符及限定名称');
  }
}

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
        : name === 'visited_at'
          ? 'DATETIME'
          : /day|date/i.test(value)
            ? 'DATE'
            : 'STRING';
    return { name, type, sensitive: false };
  });
}

type Store = { items: Entry[]; versions: Version[] };

type SourceBinding = { id: string; currentVersion: string; policyGeneration: string };

function seedSource(tenantId?: string): Store & { bindings: Map<string, SourceBinding> } {
  const item: Entry = {
    id: tenantId ? '2' : '1',
    enabled: true,
    createdAt: now(),
    updatedAt: now(),
    ...(tenantId
      ? {
          dataSourceCode: 'analytics',
          metadataScope: 'TENANT',
          tenantId,
          pendingReviewVersionId: '602',
          pendingReviewStatus: 'PENDING_REVIEW'
        }
      : { dataSourceCode: 'current', metadataScope: 'APP', currentPublishedVersionId: '601' })
  };
  return {
    bindings: new Map(),
    items: [item],
    versions: [
      {
        versionNo: 1,
        source: 'ONLINE',
        versionId: tenantId ? '602' : '601',
        resourceType: 'DATA_SOURCE',
        resourceId: item.id,
        contentDigest: revision(),
        status: tenantId ? 'PENDING_REVIEW' : 'PUBLISHED',
        databaseType: 'POSTGRESQL',
        credentialMode: 'CONFIG_REF',
        credentialsConfigured: true,
        configRef: current,
        connectionConfig: {},
        resourcePolicy: { schemas: ['public'], statementTimeout: 30000, fetchSize: 500 },
        tenantIsolationMode: 'SQL_GUARD'
      }
    ]
  };
}

export function createExchangeApplication(appId: string) {
  let sequence = 1000;
  return {
    appId,
    nextId: () => String(++sequence),
    sources: seedSource(),
    captures: Array.from({ length: 21 }, (_, index) => ({
      versionId: '601',
      configRevisionId: String(1021 - index)
    }))
  };
}

export function createExchange(
  tenantId: string,
  files: ReturnType<typeof createFilesDemo>,
  app: ReturnType<typeof createExchangeApplication>,
  credentials: Pick<ReturnType<typeof createCredentialsDemo>, 'requireScoped'>
) {
  const catalog = initial.slice();
  const common = { metadataScope: 'APP', enabled: true, createdAt: now(), updatedAt: now() };
  const published = { versionNo: 1, status: 'PUBLISHED', source: 'ONLINE' };
  // Only definitions and their revisions are shared. Each tenant owns its grants, jobs and private definitions.
  const tenantSources = seedSource(tenantId);
  const grants = new Set(['1']);
  const sources = {
    name: 'data-sources',
    versionsPath: 'data-source-versions',
    code: 'dataSourceCode',
    get items() {
      return [...app.sources.items, ...tenantSources.items];
    },
    get versions() {
      return [...app.sources.versions, ...tenantSources.versions];
    },
    store(item: Entry) {
      return item.metadataScope === 'APP' ? app.sources : tenantSources;
    }
  };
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
      'SELECT ' +
      outputColumns(item.outputSchemaSnapshot)
        .map((column) => 'f.' + column.name)
        .join(', ') +
      ' FROM public.sales f WHERE f.tenant_id = :__tenantId AND :__allScope = true' +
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
  if (isDevelopmentTenant(tenantId)) {
    for (let month = 19; month >= 0; month--) {
      const period = [2025 + Math.floor(month / 12), String((month % 12) + 1).padStart(2, '0')].join('_');
      templates.push({
        ...common,
        id: String(10 + month),
        templateCode: 'sales_' + period,
        direction: 'EXPORT',
        metadataScope: 'TENANT',
        tenantId,
        currentPublishedVersionId: String(710 + month)
      });
    }
  }
  const handler = { handlerCode: 'orders', supportedCommitModes: ['ATOMIC', 'PARTIAL'] };
  const templateVersions: Version[] = templates.map((item) => ({
    ...published,
    resourceId: item.id,
    versionId: String(item.currentPublishedVersionId),
    contentDigest: revision(),
    maxRows: 500,
    timeoutSeconds: 60,
    definition:
      item.direction === 'IMPORT'
        ? { sheetName: 'Sheet1', headers: ['订单号', '数量'] }
        : { sheetName: '地区销售', headers: ['region', 'day', 'amount', 'quantity'] },
    processingMode: item.direction === 'IMPORT' ? 'STRICT_TEMPLATE' : 'DIRECT_WRITE',
    ...(item.direction === 'IMPORT'
      ? {
          templateFileCode: 'orders-import-702',
          importHandlerCode: handler.handlerCode,
          importCommitMode: 'ATOMIC',
          importExecutionMode: 'REQUIRE_CONFIRMATION'
        }
      : { queryVersionId: record(catalog, (query) => query.queryCode === 'sales_region_query').queryVersionId })
  }));
  const sample = templateVersions[1];
  files.add(String(sample.templateFileCode), 'orders_import-v1.xlsx', () =>
    sealWorkbook(
      workbook([
        {
          title: 'Sheet1',
          rows: [
            ['订单号', '数量'],
            ['demo', 4]
          ]
        }
      ]),
      'orders_import',
      sample
    )
  );
  function bindSource(item: Entry, version: Version, credentialId: unknown) {
    if (
      version.credentialMode === 'CONFIG_REF' &&
      version.databaseType === 'POSTGRESQL' &&
      version.configRef === current &&
      credentialId == null &&
      version.connectionConfig &&
      !Object.keys(version.connectionConfig).length
    )
      return;
    if (version.credentialMode !== 'MANAGED' || version.configRef || !credentialId) {
      throw new MockFailure(
        '外部数据库连接需要选择同一归属的用户名密码凭据',
        409,
        'DATA_SOURCE_MANAGED_CREDENTIAL_REQUIRED'
      );
    }
    const scope = item.metadataScope === 'APP' ? 'app' : 'tenant';
    const { id, currentVersion, policyGeneration } = credentials.requireScoped(
      scope,
      credentialId,
      'USERNAME_PASSWORD'
    );
    // Fixed material versions stay on the owning revision and are never returned as connection fields.
    sources.store(item).bindings.set(version.versionId, { id, currentVersion, policyGeneration });
    if (scope === 'app') capture(version.versionId);
  }

  function configured(item: Entry, version: Version) {
    if (version.credentialMode === 'CONFIG_REF')
      return version.configRef === current && version.databaseType === 'POSTGRESQL';
    const link = sources.store(item).bindings.get(version.versionId);
    if (!link) return false;
    try {
      const credential = credentials.requireScoped(
        item.metadataScope === 'APP' ? 'app' : 'tenant',
        link.id,
        'USERNAME_PASSWORD'
      );
      return credential.currentVersion === link.currentVersion && credential.policyGeneration === link.policyGeneration;
    } catch (error) {
      if (error instanceof MockFailure) return false;
      throw error;
    }
  }

  function capture(versionId: string) {
    const configRevisionId = String(1001 + captures.length);
    captures.unshift({ versionId, configRevisionId });
    return configRevisionId;
  }

  function exportQuery(versionId: unknown) {
    const version = record(queryVersions, (q) => q.versionId === versionId);
    const query = record(queries, (q) => q.id === version.resourceId);
    const source = record(sources.items, (s) => s.id === version.dataSourceId);
    const bound = record(
      sources.versions,
      (s) => s.resourceId === source.id && s.versionId === version.dataSourceVersionId
    );
    if (
      !query.enabled ||
      version.dataScope !== 'TENANT' ||
      (query.metadataScope === 'APP' && source.metadataScope !== 'APP') ||
      query.currentPublishedVersionId !== version.versionId ||
      version.status !== 'PUBLISHED' ||
      !source.enabled ||
      !['PUBLISHED', 'ARCHIVED'].includes(bound.status) ||
      !configured(source, bound) ||
      (source.metadataScope === 'APP' && !grants.has(source.id))
    )
      throw new MockFailure('请核对导出查询版本和数据源授权', 409);
    return version;
  }
  const jobs = createExchangeJobs(files, templates, templateVersions, exportQuery, isDevelopmentTenant(tenantId));

  async function attachWorkbook(item: Entry, version: Version, fileCode: string) {
    const expected = version.contentDigest;
    const source = await files.templateSource(fileCode, version.versionId);
    const code = String(item.templateCode);
    const sealed = await sealWorkbook(source, code, version);
    if (version.status !== 'DRAFT' || version.contentDigest !== expected)
      throw new MockFailure('版本已变更，请刷新后再操作', 409);
    const sealedCode = 'sealed-' + crypto.randomUUID();
    files.add(sealedCode, code + '-v' + version.versionNo + '.xlsx', async () => sealed, version.versionId);
    version.templateFileCode = sealedCode;
    version.contentDigest = revision();
    item.updatedAt = now();
    return { ...version, valid: true, validationStatus: 'VALID' };
  }
  const { captures } = app;
  // Seeded published queries are pinned to the newest revision present at startup.
  const queryConfigurations = new Map(
    queryVersions.map((query) => [
      query.versionId,
      captures.find((c) => c.versionId === query.dataSourceVersionId)?.configRevisionId
    ])
  );
  const groups = [
    sources,
    { name: 'queries', versionsPath: 'query-versions', code: 'queryCode', items: queries, versions: queryVersions },
    {
      name: 'templates',
      versionsPath: 'template-versions',
      code: 'templateCode',
      items: templates,
      versions: templateVersions
    }
  ];
  function storeFor(group: (typeof groups)[number], item: Entry) {
    return group === sources ? sources.store(item) : group;
  }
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
      sources.items
        .filter(
          (row) =>
            row.enabled &&
            row.metadataScope === 'APP' &&
            grants.has(row.id) &&
            sources.versions.some(
              (version) => version.versionId === row.currentPublishedVersionId && configured(row, version)
            )
        )
        .map((row) => row.currentPublishedVersionId)
    );
    const currentQueries = new Set(
      queries.filter((row) => row.enabled && row.metadataScope === 'APP').map((row) => row.currentPublishedVersionId)
    );
    return catalog.filter(
      (entry) => currentQueries.has(entry.queryVersionId) && available.has(entry.dataSourceVersionId)
    );
  }
  // Match the native exchange version providers. Compare configuration, without row IDs or workflow status.
  async function configuration(kind: string, version: Version): Promise<Fields> {
    const { source } = version;
    if (kind === 'DATA_SOURCE') {
      const { databaseType, credentialMode, configRef, tenantIsolationMode } = version;
      return {
        source,
        databaseType,
        credentialMode,
        configRef,
        tenantIsolationMode,
        connectionConfigJson: version.connectionConfig,
        resourcePolicyJson: version.resourcePolicy
      };
    }
    if (kind === 'QUERY') {
      const { sql, dataScope, dataSourceId, dataSourceVersionId, maxRows, queryTimeoutSeconds, securityScopeContract } =
        version;
      const target = record(sources.versions, (row) => row.versionId === dataSourceVersionId);
      return {
        source,
        sql,
        dataScope,
        dataSourceId,
        dataSourceVersionId,
        dataSourceVersionDigest: target.contentDigest,
        parameterSchemaJson: version.parameterSchema,
        outputSchemaJson: version.outputSchema,
        maxRows,
        queryTimeoutSeconds,
        securityScopeContract,
        securityScopeContractDigest: securityScopeContract ? await contentDigest(securityScopeContract) : null
      };
    }
    const {
      processingMode,
      templateFileCode,
      queryVersionId,
      importHandlerCode,
      importCommitMode,
      importExecutionMode,
      maxRows,
      timeoutSeconds
    } = version;
    return {
      source,
      processingMode,
      templateFileCode,
      queryVersionId,
      importHandlerCode,
      importCommitMode,
      importExecutionMode,
      definitionJson: version.definition,
      maxRows,
      timeoutSeconds
    };
  }

  async function versionHistory(request: DemoRequest, kind: string, resourceId: string) {
    const group = groups[['DATA_SOURCE', 'QUERY', 'TEMPLATE'].indexOf(kind)];
    const item = record(group.items, (row) => row.id === resourceId);
    const scope = item.metadataScope;
    if (
      (scope !== 'APP' && scope !== 'TENANT') ||
      (scope === 'TENANT' && item.tenantId !== tenantId) ||
      (request.params.has('metadataScope') && request.params.get('metadataScope') !== scope)
    ) {
      throw new MockFailure('版本资源身份不匹配', 404);
    }
    const revisions = await Promise.all(
      group.versions
        .filter((v) => v.resourceId === item.id)
        .map(async (v) => ({
          id: v.versionId,
          revisionNo: Number(v.versionNo),
          versionNo: v.versionId + ':' + v.contentDigest,
          native: true,
          status: v.status,
          effective: isEffectiveVersion(item, v.versionId, v.status),
          snapshot: await configuration(kind, v)
        }))
    );
    return historyResult(request, () => revisions, {
      scope,
      appId: app.appId,
      tenantId: scope === 'TENANT' ? tenantId : undefined
    });
  }

  function handle(request: DemoRequest) {
    const { path, method, params, body } = request;
    if (path === '/bi/published-query-catalog' && method === 'GET') return publishedQueries();
    const history = path.match(/^\/metadata-changes\/EXCHANGE_(DATA_SOURCE|QUERY|TEMPLATE)\/(\d+)\/versions/);
    if (history) return versionHistory(request, history[1], history[2]);
    if (!path.startsWith('/data-exchange/')) return;
    const [, , resource, id, action] = path.split('/');
    if (resource.endsWith('jobs')) return jobs(request);
    if (resource === 'import-handlers') return [handler];
    if (resource === 'query-output-schema' && id === 'infer') return inferColumns(String(body.sql));
    if (resource === 'data-source-config-refs')
      return [{ databaseType: 'POSTGRESQL', label: '当前系统数据库', configRef: current, current: true }];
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
        if (body.metadataScope !== 'APP' && body.metadataScope !== 'TENANT') throw new MockFailure('请选择资源归属');
        if (items.some((row) => row[code] === body[code] && row.metadataScope === body.metadataScope))
          throw new MockFailure('编码已存在，请更换后重试');
        const item: Entry = {
          ...common,
          ...body,
          id: app.nextId(),
          createdAt: now(),
          updatedAt: now(),
          tenantId: body.metadataScope === 'TENANT' ? tenantId : null
        };
        storeFor(group, item).items.unshift(item);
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
      if (action === 'grants' && group === sources) {
        if (!item.enabled || !item.currentPublishedVersionId || item.metadataScope !== 'APP')
          throw new MockFailure('只能授权已启用并发布的 App 数据源');
        grants.add(item.id);
        return null;
      }
      if (action !== 'versions') return;
      if (pending && items !== queries) throw new MockFailure('已有待处理版本，请先处理后再创建');
      if (group === sources) requireSourcePolicy(body);
      const { credentialId, ...definition } = body;
      const version: Version = {
        ...definition,
        versionId: app.nextId(),
        versionNo: history.length + 1,
        resourceId: id,
        source: 'ONLINE',
        resourceType: group === sources ? 'DATA_SOURCE' : items === queries ? 'QUERY' : 'TEMPLATE',
        status: 'DRAFT',
        contentDigest: revision(),
        credentialsConfigured: true
      };
      if (group === sources) bindSource(item, version, credentialId);
      if (items === queries) {
        const target = record(sources.versions, (row) => row.versionId === body.dataSourceVersionId);
        const owner = record(sources.items, (row) => row.id === target.resourceId);
        if (item.metadataScope === 'APP' && owner.metadataScope !== 'APP') {
          throw new MockFailure('App 共享查询只能使用 App 数据源');
        }
        if (!owner.enabled || target.status !== 'PUBLISHED') throw new MockFailure('请选择已发布并启用的数据源');
        version.dataSourceId = target.resourceId;
        const inherited =
          item.currentPublishedVersionId && queryConfigurations.get(String(item.currentPublishedVersionId));
        const binding = body.configRevisionId ?? inherited;
        if (binding != null) {
          if (
            item.metadataScope !== 'APP' ||
            !captures.some((c) => c.configRevisionId === binding && c.versionId === target.versionId)
          ) {
            throw new MockFailure('更换数据源版本后请重新固定当前配置', 409, 'QUERY_CONFIGURATION_REVISION_REQUIRED');
          }
          queryConfigurations.set(version.versionId, String(binding));
        }
      }
      storeFor(group, item).versions.unshift(version);
      return version;
    }
    const version = record(versions, (row) => row.versionId === id);
    const item = record(items, (row) => row.id === version.resourceId);
    if (method === 'GET' && !action)
      return group === sources ? { ...version, credentialsConfigured: configured(item, version) } : version;
    if (action === 'selection' && method === 'GET' && items === queries) {
      exportQuery(id);
      return { versionId: id, queryId: item.id, metadataScope: item.metadataScope, dataScope: version.dataScope };
    }
    if (action === 'configuration-revisions' && group === sources && method === 'POST') {
      if (
        !item.enabled ||
        item.metadataScope !== 'APP' ||
        item.currentPublishedVersionId !== id ||
        version.status !== 'PUBLISHED'
      )
        throw new MockFailure('仅能固定已启用的平台数据源当前发布版本', 409, 'DATA_SOURCE_CONFIG_REVISION_INVALID');
      if (!configured(item, version)) throw new MockFailure('数据源凭据不可用，请重新配置', 409);
      const revisionId =
        version.credentialMode === 'MANAGED'
          ? record(captures, (row) => row.versionId === id).configRevisionId
          : capture(id);
      return { revisionId };
    }
    if (action === 'test' && group === sources && method === 'POST') {
      return configured(item, version)
        ? { versionId: id, status: 'SUCCEEDED', message: '演示连接测试通过' }
        : { versionId: id, status: 'FAILED', message: '连接测试失败，请检查数据源配置或服务端网络' };
    }
    if (method === 'PUT' && items === templates) {
      if (version.status !== 'DRAFT' || version.contentDigest !== body.expectedContentDigest)
        throw new MockFailure('版本已变更，请刷新后再操作', 409);
      if (action === 'workbook') {
        if (version.processingMode === 'DIRECT_WRITE') throw new MockFailure('直接输出模式无需模板工作簿');
        return attachWorkbook(item, version, String(body.fileCode));
      }
      if (action) return;
      if (JSON.stringify(version.definition) !== JSON.stringify(body.definition)) {
        version.definition = body.definition;
        version.contentDigest = revision();
      }
      item.updatedAt = now();
      return null;
    }
    if (method !== 'POST') return;
    if (items === templates && (action === 'validate' || action === 'submit')) {
      if (version.status !== 'DRAFT') throw new MockFailure('仅可校验和提交草稿版本');
      if (version.processingMode !== 'DIRECT_WRITE') {
        if (!version.templateFileCode) throw new MockFailure('请先上传并封存工作簿');
        if (action === 'validate') return attachWorkbook(item, version, String(version.templateFileCode));
        workbookLayout(version);
      }
    }
    if (action === 'validate') return { ...version, valid: true, validationStatus: 'VALID' };
    if (action === 'submit' && version.status === 'DRAFT') version.status = 'PENDING_REVIEW';
    else if (action === 'approve' && version.status === 'PENDING_REVIEW') {
      const previous = versions.find((row) => row.versionId === item.currentPublishedVersionId);
      if (previous) previous.status = 'ARCHIVED';
      version.status = 'PUBLISHED';
      item.currentPublishedVersionId = id;
      if (items === queries) {
        publishQuery(item, version);
      }
    } else if (action === 'reject' && version.status === 'PENDING_REVIEW') version.status = 'REJECTED';
    else if (action === 'archive') {
      version.status = 'ARCHIVED';
      if (item.currentPublishedVersionId === id) item.currentPublishedVersionId = null;
    } else throw new MockFailure('当前版本状态已更新，请刷新后重试');
    if (group === sources) {
      item.pendingReviewVersionId = version.status === 'PENDING_REVIEW' ? id : null;
      item.pendingReviewStatus = item.pendingReviewVersionId ? version.status : null;
    }
    item.updatedAt = now();
    return version;
  }

  function releaseGroup(resourceType: string) {
    return record(
      groups,
      (item) =>
        item.name ===
        (resourceType === 'EXCHANGE_DATA_SOURCE'
          ? 'data-sources'
          : resourceType === 'EXCHANGE_QUERY_VERSION'
            ? 'queries'
            : 'templates')
    );
  }

  function releasePublication(resourceType: string, code: string, scope: string, sourceId: string, binding?: Fields) {
    const group = releaseGroup(resourceType);
    const item = record(group.items, (row) => row.metadataScope === scope && row[group.code] === code);
    const source = record(group.versions, (row) => row.resourceId === item.id && row.versionId === sourceId);
    const prior = group.versions.find((row) => row.versionId === item.currentPublishedVersionId);
    const enabled = item.enabled;
    const query = group.items === queries;
    const revisionId = binding && String(binding.configRevisionId);
    if (query && !captures.some((c) => c.configRevisionId === revisionId && c.versionId === binding?.versionId)) {
      throw new MockFailure('发布依赖的数据源配置修订已失效', 409);
    }
    if (
      enabled &&
      prior &&
      prior.contentDigest === source.contentDigest &&
      (!query ||
        (prior.dataSourceVersionId === binding?.versionId && queryConfigurations.get(prior.versionId) === revisionId))
    )
      return;
    const targetSource = query ? record(sources.versions, (v) => v.versionId === binding?.versionId) : undefined;
    return () => {
      const published: Version = {
        ...structuredClone(source),
        versionId: app.nextId(),
        versionNo: group.versions.filter((row) => row.resourceId === item.id).length + 1,
        status: 'PUBLISHED',
        ...(targetSource && { dataSourceId: targetSource.resourceId, dataSourceVersionId: targetSource.versionId })
      };
      if (prior) prior.status = 'ARCHIVED';
      storeFor(group, item).versions.unshift(published);
      Object.assign(item, { currentPublishedVersionId: published.versionId, enabled: true, updatedAt: now() });
      if (query) {
        queryConfigurations.set(published.versionId, revisionId);
        publishQuery(item, published);
      }
      return {
        versionId: published.versionId,
        restore() {
          published.status = 'ARCHIVED';
          if (prior) prior.status = 'PUBLISHED';
          Object.assign(item, { currentPublishedVersionId: prior?.versionId ?? null, enabled, updatedAt: now() });
        }
      };
    };
  }

  function releaseSources(resourceType: string, scope: string) {
    const group = releaseGroup(resourceType);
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
    const sourceId = record(sources.versions, (v) => v.versionId === sourceVersion).resourceId;
    return String(record(sources.items, (s) => s.id === sourceId).dataSourceCode);
  }
  function bindingCandidates(sourceCode: string) {
    const source = sources.items.find((s) => s.dataSourceCode === sourceCode && s.metadataScope === 'APP' && s.enabled);
    return captures
      .filter(
        (c) =>
          source &&
          source.currentPublishedVersionId === c.versionId &&
          sources.versions.some((version) => version.versionId === c.versionId && configured(source, version))
      )
      .map(({ versionId, configRevisionId }) => ({
        value: { kind: 'EXCHANGE_DATA_SOURCE', versionId, configRevisionId },
        label: sourceCode + ' · 配置修订 ' + configRevisionId,
        targetConfigRevision: configRevisionId
      }));
  }
  return { handle, catalog, publishedQueries, releaseSources, releasePublication, sourceForRelease, bindingCandidates };
}
