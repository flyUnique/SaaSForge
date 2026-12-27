import { catalog as initial, outputColumns } from './biFixtures';
import { record, type Fields } from './runtime';
import type { TemplateFile } from './files';
import { isDevelopmentTenant } from './tenants';
import { sealWorkbook } from './exchangeWorkbook';
import { workbook } from './workbook';

export type Entry = Fields & { id: string; enabled: boolean };
export type Version = Fields & { resourceId: string; versionId: string; status: string; contentDigest: string };
export const now = () => new Date().toISOString();
export const revision = () => 'revision-' + crypto.randomUUID();
export const current = 'saasforge.data-exchange.sources.current';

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

function seedQueries(catalog: typeof initial): Store {
  const common = { metadataScope: 'APP', enabled: true, createdAt: now(), updatedAt: now() };
  const published = { versionNo: 1, status: 'PUBLISHED', source: 'ONLINE' };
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
  return { items: queries, versions: queryVersions };
}

export const handler = { handlerCode: 'orders', supportedCommitModes: ['ATOMIC', 'PARTIAL'] };

type TemplateStore = Store & { workbooks: Map<string, TemplateFile> };

function seedTemplates(catalog: typeof initial, tenantId?: string): TemplateStore {
  const common = { metadataScope: 'APP', enabled: true, createdAt: now(), updatedAt: now() };
  const published = { versionNo: 1, status: 'PUBLISHED', source: 'ONLINE' };
  const templates: Entry[] = tenantId
    ? []
    : [
        { ...common, id: '1', templateCode: 'sales_export', direction: 'EXPORT', currentPublishedVersionId: '701' },
        { ...common, id: '2', templateCode: 'orders_import', direction: 'IMPORT', currentPublishedVersionId: '702' }
      ];
  if (tenantId && isDevelopmentTenant(tenantId)) {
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

  // A different author submitted the next revision. Version 1 remains available for exports.
  const review = templates.find((row) => row.templateCode === 'sales_2026_08');
  if (review) {
    const currentVersion = record(templateVersions, (row) => row.versionId === review.currentPublishedVersionId);
    templateVersions.unshift({
      ...currentVersion,
      versionId: '730',
      versionNo: 2,
      status: 'PENDING_REVIEW',
      contentDigest: revision(),
      maxRows: 750
    });
  }

  const workbooks = new Map<string, TemplateFile>();
  if (!tenantId) {
    const sample = templateVersions[1];
    let content: Promise<Blob> | undefined;
    workbooks.set(sample.versionId, {
      name: 'orders_import-v1.xlsx',
      create: () =>
        (content ??= sealWorkbook(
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
        ))
    });
  }
  return { items: templates, versions: templateVersions, workbooks };
}

export function createExchangeApplication(appId: string) {
  let sequence = 1000;
  const catalog = initial.slice();
  const queries = seedQueries(catalog);
  const captures = Array.from({ length: 21 }, (_, index) => ({
    versionId: '601',
    configRevisionId: String(1021 - index)
  }));
  const queryConfigurations = new Map(
    queries.versions.map((query) => [
      query.versionId,
      captures.find((c) => c.versionId === query.dataSourceVersionId)?.configRevisionId
    ])
  );
  return {
    appId,
    nextId: () => String(++sequence),
    sources: seedSource(),
    templates: seedTemplates(catalog),
    // All interactive sessions share one account, including after a tenant switch.
    submittedInDemo: new WeakSet<Version>(),
    captures,
    catalog,
    queries,
    queryConfigurations
  };
}

function resourceGroup<T extends Store>(name: string, versionsPath: string, code: string, app: T, tenant: T) {
  return {
    name,
    versionsPath,
    code,
    get items() {
      return [...app.items, ...tenant.items];
    },
    get versions() {
      return [...app.versions, ...tenant.versions];
    },
    store(item: Entry) {
      return item.metadataScope === 'APP' ? app : tenant;
    }
  };
}

// Build a live view per tenant. App resources can change while another tenant's console is already open.
export function exchangeDefinitions(tenantId: string, app: ReturnType<typeof createExchangeApplication>) {
  const sources = resourceGroup(
    'data-sources',
    'data-source-versions',
    'dataSourceCode',
    app.sources,
    seedSource(tenantId)
  );
  const queries = resourceGroup<Store>('queries', 'query-versions', 'queryCode', app.queries, {
    items: [],
    versions: []
  });
  const templates = resourceGroup(
    'templates',
    'template-versions',
    'templateCode',
    app.templates,
    seedTemplates(app.catalog, tenantId)
  );
  return { sources, queries, templates };
}
