import { catalog as initial, outputColumns } from './biFixtures';
import type { Fields } from './runtime';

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
  return { sources, queries };
}
