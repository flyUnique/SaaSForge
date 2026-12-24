import { historyResult, publicationActions } from './history';
import { createShareSession, loadSharedPreview } from './sharing';
import { catalog, datasetResult, datasets, querySnapshot, sales } from './biFixtures';
import { MockFailure, pageOf, type DemoRequest, type Fields } from './runtime';

type Kind = 'dataset' | 'dimension' | 'metric' | 'chart' | 'dashboard';
type Summary = Fields & {
  code: string;
  name: string;
  enabled: boolean;
  versionNo: string;
  currentPublishedVersionId?: string;
};
type Version = Fields & {
  versionId: string;
  revisionNo: number;
  versionNo: string;
  status: 'DRAFT' | 'PUBLISHED' | 'ARCHIVED' | 'WITHDRAWN';
  validation?: { valid: boolean; contentDigest: string; issues: string[]; validatedAt: string };
};

function bump(item: { versionNo: string }) {
  item.versionNo = String(Number(item.versionNo) + 1);
}

function check(item: { versionNo: string }, expected: unknown) {
  if (expected != null && item.versionNo !== expected) throw new MockFailure('版本已变化，请重新加载后再操作', 409);
}

function requireRecord<T>(value: T | undefined): T {
  if (!value) throw new MockFailure('找不到对应的演示资源或版本', 404);
  return value;
}

function rows(value: unknown): Fields[] {
  return Array.isArray(value) ? value : [];
}

function without(fields: Fields, keys: string[]): Fields {
  return Object.fromEntries(Object.entries(fields).filter(([key]) => !keys.includes(key)));
}

function definition(entries: typeof catalog, kind: Kind, body: Fields, datasetVersionId?: string): Fields {
  const { code, description } = body;
  const fields = without(body, ['code', 'name', 'description', 'expectedVersionNo']);
  switch (kind) {
    case 'dataset':
      return {
        ...fields,
        ...querySnapshot(body.queryVersionId, entries),
        bindings: rows(body.bindings).map((item) => ({
          name: item.parameterName,
          type: item.bindingType,
          required: item.required,
          viewerFilterKey: item.viewerFilterKey,
          value: ((item.fixedValue ?? item.defaultValue) as Fields)?.value ?? null
        }))
      };
    case 'dimension': {
      const { allowedFilterOperators, ...dimension } = fields;
      return { ...dimension, filterOperators: allowedFilterOperators, datasetVersionId };
    }
    case 'metric':
      return { ...fields, datasetVersionId };
    case 'chart': {
      const ordered = (item: Fields, orderNo: number) => ({ ...item, orderNo });
      return { ...fields, dimensions: rows(body.dimensions).map(ordered), metrics: rows(body.metrics).map(ordered) };
    }
    case 'dashboard': {
      const { layout, versionDescription, ...dashboard } = fields;
      const { columns, rowHeight, gap } = layout as Fields;
      return {
        rendererType: 'GRID',
        rendererConfig: {},
        ...dashboard,
        description: code ? versionDescription : description,
        gridColumns: columns,
        rowHeight,
        gridGap: gap,
        filters: rows(body.filters).map((filter) => ({
          ...filter,
          defaultValue: (filter.defaultValue as Fields)?.value
        }))
      };
    }
  }
}

function seed() {
  const resources: Record<Kind, Summary[]> = { dataset: [], dimension: [], metric: [], chart: [], dashboard: [] };
  const versions: Record<Kind, Version[]> = { dataset: [], dimension: [], metric: [], chart: [], dashboard: [] };
  function add(kind: Kind, code: string, name: string, fields: Fields, published = true) {
    const id = String(resources[kind].length + 1);
    const identity = { [kind + 'Id']: id };
    resources[kind].push({
      ...identity,
      code,
      name,
      enabled: published && id !== '5',
      versionNo: '1',
      currentPublishedVersionId: published ? id : undefined,
      ...(kind === 'metric' || kind === 'dimension' ? { datasetId: fields.datasetId } : {}),
      ...(kind === 'dashboard' ? { displayOrder: Number(id), isDefault: id === '1' } : {})
    });
    versions[kind].push({
      ...identity,
      ...fields,
      versionId: id,
      revisionNo: 1,
      status: published ? 'PUBLISHED' : 'DRAFT',
      versionNo: '1'
    });
  }
  datasets.forEach(([code, name], i) =>
    add(
      'dataset',
      code,
      name,
      {
        ...querySnapshot(catalog[i].queryVersionId),
        maxRows: 500,
        queryTimeoutSeconds: 15,
        cacheTtlSeconds: 60,
        bindings: i === 1 ? [{ name: 'region', type: 'FIXED', value: '华东', required: true }] : []
      },
      i !== 3
    )
  );
  const source = { datasetId: '1', datasetVersionId: '1' };
  add('dimension', 'region', '销售地区', {
    ...source,
    sourceColumn: 'region',
    valueType: 'STRING',
    semanticType: 'CATEGORY',
    filterOperators: ['EQ', 'IN']
  });
  add('dimension', 'day', '交易日期', {
    ...source,
    sourceColumn: 'day',
    valueType: 'DATE',
    semanticType: 'TIME',
    timeGranularities: ['DAY', 'WEEK', 'MONTH'],
    filterOperators: ['EQ', 'BETWEEN']
  });
  add('metric', 'amount', '销售额', {
    ...source,
    sourceColumn: 'amount',
    aggregation: 'SUM',
    resultType: 'DECIMAL',
    emptyValuePolicy: 'ZERO',
    currencyOrUnit: '元'
  });
  add('metric', 'quantity', '订单量', {
    ...source,
    sourceColumn: 'quantity',
    aggregation: 'SUM',
    resultType: 'INTEGER',
    emptyValuePolicy: 'ZERO',
    currencyOrUnit: '单'
  });
  const chart = {
    datasetVersionId: '1',
    style: {},
    dimensions: [{ dimensionVersionId: '1', role: 'CATEGORY', orderNo: 0 }],
    metrics: [{ metricVersionId: '1', role: 'VALUE', orderNo: 0 }]
  };
  add('chart', 'regional_sales', '地区销售额', { ...chart, chartType: 'BAR' });
  add('chart', 'order_mix', '各地区订单占比', {
    ...chart,
    chartType: 'DONUT',
    metrics: [{ metricVersionId: '2', role: 'VALUE', orderNo: 0 }]
  });
  add('chart', 'sales_trend', '每日销售趋势', {
    ...chart,
    chartType: 'LINE',
    dimensions: [{ dimensionVersionId: '2', role: 'CATEGORY', orderNo: 0, timeGranularity: 'DAY' }]
  });
  const widgets = ['1', '2', '3'].map((chartVersionId, i) => ({
    chartVersionId,
    widgetKey: 'chart_' + chartVersionId,
    x: i === 1 ? 6 : 0,
    y: i === 2 ? 6 : 0,
    w: i === 2 ? 12 : 6,
    h: 6,
    minW: 2,
    minH: 2,
    visible: true
  }));
  const grid = {
    rendererType: 'GRID',
    rendererConfig: {},
    gridColumns: 12,
    rowHeight: 44,
    gridGap: 12,
    filters: [],
    filterBindings: []
  };
  add('dashboard', 'sales', '销售看板', {
    ...grid,
    title: '销售经营分析',
    widgets,
    filters: [{ filterKey: 'region', label: '销售地区', valueType: 'STRING', operator: 'EQ', required: false }],
    filterBindings: widgets.map(({ widgetKey, chartVersionId }) => ({
      filterKey: 'region',
      widgetKey,
      chartVersionId,
      dimensionVersionId: '1'
    }))
  });
  add('dashboard', 'orders', '订单看板', { ...grid, title: '订单分析', widgets: [widgets[1]] });
  const current = versions.dataset[0];
  versions.dataset.unshift({ ...current, versionId: '90', status: 'ARCHIVED', maxRows: 100, cacheTtlSeconds: 120 });
  current.revisionNo = 2;
  return { resources, versions };
}

export function createBiDemo(entries = catalog) {
  const { resources, versions } = seed();
  const shares = createShareSession();
  let sequence = 100;
  const resource = (kind: Kind, id: unknown) => requireRecord(resources[kind].find((row) => row[kind + 'Id'] === id));
  const version = (kind: Kind, id: unknown) => requireRecord(versions[kind].find((row) => row.versionId === id));

  function list(kind: Kind, params: URLSearchParams) {
    const keyword = params.get('keyword')?.toLowerCase();
    const enabled = params.get('enabled');
    const dataset = params.get('datasetId');
    const status = params.get('versionStatus');
    const key = kind + 'Id';
    return pageOf(
      resources[kind].filter(
        (item) =>
          (!keyword || [item.code, item.name].some((value) => value.toLowerCase().includes(keyword))) &&
          (!enabled || String(item.enabled) === enabled) &&
          (!dataset || dataset === item.datasetId) &&
          (!status || versions[kind].some((row) => row[key] === item[key] && row.status === status))
      ),
      params
    );
  }

  function draftFields(kind: Kind, body: Fields, summary: Summary) {
    if (kind !== 'metric' && kind !== 'dimension') return definition(entries, kind, body);
    const dataset = resource('dataset', summary.datasetId);
    if (!dataset.currentPublishedVersionId) throw new MockFailure('数据集尚未发布');
    return { ...definition(entries, kind, body, dataset.currentPublishedVersionId), datasetId: summary.datasetId };
  }

  function create(kind: Kind, body: Fields) {
    const code = String(body.code || '').trim();
    const name = String(body.name || '').trim();
    if (!name || !code) throw new MockFailure('请填写编码和名称');
    const semantic = kind === 'metric' || kind === 'dimension';
    if (resources[kind].some((row) => row.code === code && (!semantic || row.datasetId === body.datasetId))) {
      throw new MockFailure('编码已存在，请更换编码后重试');
    }
    const id = String(++sequence);
    const identity = { [kind + 'Id']: id };
    const summary: Summary = {
      ...identity,
      code,
      name,
      description: body.description,
      versionNo: '1',
      enabled: false,
      ...(kind === 'metric' || kind === 'dimension' ? { datasetId: body.datasetId } : {}),
      ...(kind === 'dashboard' ? { displayOrder: resources.dashboard.length + 1, isDefault: false } : {})
    };
    const draft: Version = {
      ...identity,
      ...draftFields(kind, body, summary),
      status: 'DRAFT',
      versionId: id,
      versionNo: '1',
      revisionNo: 1
    };
    resources[kind].unshift(summary);
    versions[kind].push(draft);
    return draft;
  }

  function edit(kind: Kind, id: string) {
    const history = versions[kind].filter((row) => row[kind + 'Id'] === id);
    const existing = history.find((row) => row.status === 'DRAFT');
    if (existing) return existing;
    const base = requireRecord(history.find((row) => row.status === 'PUBLISHED') ?? history.at(-1));
    const draft: Version = {
      ...structuredClone(base),
      versionId: String(++sequence),
      versionNo: '1',
      revisionNo: history.length + 1,
      status: 'DRAFT',
      validation: undefined
    };
    versions[kind].push(draft);
    return draft;
  }

  function modify(kind: Kind, id: string, action: string, { method, body }: DemoRequest) {
    const summary = resource(kind, id);
    check(summary, body.expectedVersionNo);
    if (method === 'GET' && !action) return summary;
    if (method === 'POST' && action === 'drafts') return edit(kind, id);
    if (method === 'PUT' && !action) {
      if (!String(body.name ?? '').trim()) throw new MockFailure('名称不能为空');
      summary.name = String(body.name);
      summary.description = body.description;
    } else if (method === 'PUT' && kind === 'dashboard' && action === 'navigation') {
      if (body.isDefault)
        resources.dashboard
          .filter((row) => row !== summary && row.isDefault)
          .forEach((row) => {
            row.isDefault = false;
            bump(row);
          });
      summary.displayOrder = body.displayOrder;
      summary.isDefault = body.isDefault;
    } else if (method === 'POST' && (action === 'enable' || action === 'disable')) {
      if (action === 'enable' && !summary.currentPublishedVersionId) throw new MockFailure('请先发布版本');
      summary.enabled = action === 'enable';
    } else return undefined;
    bump(summary);
    return null;
  }

  function changeVersion(kind: Kind, id: string, action: string, { body, method, params }: DemoRequest) {
    const current = version(kind, id);
    if (method === 'GET' && !action) return current;
    check(current, body.expectedVersionNo ?? params.get('expectedVersionNo'));
    const summary = resource(kind, current[kind + 'Id']);
    if (method === 'POST' && action === 'preview') {
      if (kind === 'dataset') return datasetResult(current, body);
      if (kind === 'chart') return chartResult(current, body.result as Fields);
      if (kind === 'dashboard')
        return { definition: current, validation: current.validation ?? validate(kind, current) };
    }
    if (current.status !== 'DRAFT') throw new MockFailure('此版本只读，请先创建草稿');
    if (method === 'PUT' && !action) {
      const next = draftFields(kind, body, summary);
      const updated: Version = {
        ...next,
        [kind + 'Id']: summary[kind + 'Id'],
        versionId: id,
        revisionNo: current.revisionNo,
        status: 'DRAFT',
        versionNo: String(Number(current.versionNo) + 1)
      };
      versions[kind][versions[kind].indexOf(current)] = updated;
      return updated;
    }
    if (method === 'DELETE' && !action) {
      current.status = 'WITHDRAWN';
      bump(current);
      return null;
    }
    if (method === 'POST' && action === 'validate') {
      current.validation = validate(kind, current);
      return current.validation;
    }
    if (method === 'POST' && action === 'publish') {
      check(summary, body['expected' + kind[0].toUpperCase() + kind.slice(1) + 'VersionNo']);
      if (!current.validation?.valid) throw new MockFailure('请先通过校验');
      if (summary.currentPublishedVersionId) version(kind, summary.currentPublishedVersionId).status = 'ARCHIVED';
      current.status = 'PUBLISHED';
      summary.currentPublishedVersionId = id;
      bump(summary);
      bump(current);
      return current;
    }
    return undefined;
  }

  function validate(kind: Kind, draft: Version) {
    const issues = [];
    if (kind === 'chart' && !rows(draft.metrics).length) issues.push('请选择指标');
    if (kind === 'dashboard' && !rows(draft.widgets).length) issues.push('请至少添加一个组件');
    return {
      valid: !issues.length,
      issues,
      contentDigest: 'demo-' + draft.versionId + '-' + draft.versionNo,
      validatedAt: new Date().toISOString()
    };
  }

  function chartResult(chart: Version, result?: Fields) {
    const records = result
      ? rows(result.rows).map((row) =>
          Object.fromEntries(Object.entries(row.values as Fields).map(([key, item]) => [key, (item as Fields).value]))
        )
      : sales;
    const dimension = rows(chart.dimensions)[0];
    const category = dimension ? String(version('dimension', dimension.dimensionVersionId).sourceColumn) : 'region';
    const metrics = rows(chart.metrics).map((binding) => {
      const metric = version('metric', binding.metricVersionId);
      const item = resource('metric', metric.metricId);
      return { key: item.code, name: item.name, column: String(metric.sourceColumn || 'quantity') };
    });
    const cells = records.slice(0, Number(chart.topN) || records.length) as Fields[];
    const series = metrics.map(({ key, name, column }) => ({
      key,
      name,
      values: cells.map((row) => Number(row[column]) || 0)
    }));
    return {
      categories: cells.map((row) => String(row[category])),
      series,
      metrics: Object.fromEntries(series.map((item) => [item.key, item.values.reduce((sum, value) => sum + value, 0)])),
      columns: [
        { key: category, label: category === 'day' ? '交易日期' : '地区', scalarType: 'STRING', role: 'DIMENSION' },
        ...metrics.map(({ key, name }) => ({ key, label: name, scalarType: 'DECIMAL', role: 'METRIC' }))
      ],
      rows: cells.map((row, i) => ({
        [category]: { type: 'STRING', value: String(row[category]) },
        ...Object.fromEntries(series.map((item) => [item.key, { type: 'DECIMAL', value: item.values[i] }]))
      }))
    };
  }

  function dashboardDefinition(item: Summary) {
    const current = version('dashboard', item.currentPublishedVersionId);
    const {
      dashboardId,
      versionId,
      revisionNo,
      title,
      gridColumns,
      rowHeight,
      gridGap,
      rendererType,
      rendererKey,
      rendererConfig,
      widgets,
      filterBindings
    } = current;
    const chartsByWidgetKey = Object.fromEntries(
      rows(widgets).map((widget) => {
        const chart = version('chart', widget.chartVersionId);
        const chartInfo = resource('chart', chart.chartId);
        return [
          String(widget.widgetKey),
          {
            chartId: chart.chartId,
            chartVersionId: chart.versionId,
            chartCode: chartInfo.code,
            chartName: chartInfo.name,
            chartType: chart.chartType,
            style: chart.style ?? {}
          }
        ];
      })
    );
    return {
      dashboardId,
      dashboardVersionId: versionId,
      dashboardName: item.name,
      dashboardCode: item.code,
      revisionNo,
      title,
      gridColumns,
      rowHeight,
      gridGap,
      isDefault: item.isDefault,
      displayOrder: item.displayOrder,
      rendererSpec: { rendererType, rendererKey, rendererConfigPayload: JSON.stringify(rendererConfig) },
      widgets,
      filterBindings,
      chartsByWidgetKey,
      filters: rows(current.filters).map((filter) => ({
        ...filter,
        defaultValue: filter.defaultValue == null ? undefined : { type: filter.valueType, value: filter.defaultValue }
      }))
    };
  }

  function publishedDashboard(
    code: string,
    action: string,
    { method, body }: Pick<DemoRequest, 'method' | 'body'>
  ): unknown {
    const published = resources.dashboard.filter((row) => row.currentPublishedVersionId && row.enabled);
    if (!code && method === 'GET') return published.map(dashboardDefinition);
    const item = requireRecord(published.find((row) => row.code === code || row.dashboardId === code));
    const definition = dashboardDefinition(item);
    if (method === 'GET' && action === 'published') return definition;
    if (method !== 'POST') return undefined;
    if (body.expectedRevision && body.expectedRevision !== definition.revisionNo)
      throw new MockFailure('请先刷新看板', 409);
    if (action === 'share-links') {
      return {
        shareLinkId: String(++sequence),
        shareToken: shares.publish(code, (query) =>
          query
            ? publishedDashboard(code, 'query', {
                method: 'POST',
                body: { ...query, expectedRevision: definition.revisionNo }
              })
            : definition
        ),
        scenario: 'DASHBOARD',
        resourceType: 'BI_DASHBOARD',
        resourceCode: item.code,
        resourceVersionId: definition.dashboardVersionId,
        resourceRevision: definition.revisionNo
      };
    }
    if (action !== 'query') return undefined;
    const now = new Date().toISOString();
    const keys = Array.isArray(body.widgetKeys) ? body.widgetKeys : [];
    const filters = body.filters as Record<string, Fields>;
    const widgets = rows(definition.widgets)
      .filter((widget) => !keys.length || keys.includes(widget.widgetKey))
      .map((widget) => {
        const selected = rows(definition.filterBindings).find((binding) => binding.widgetKey === widget.widgetKey);
        const region = selected && filters?.[String(selected.filterKey)]?.value;
        const result = datasetResult(
          { bindings: [], maxRows: sales.length },
          { viewerFilterValues: { region: { value: region } } }
        );
        const data = chartResult(version('chart', widget.chartVersionId), result);
        return {
          widgetKey: widget.widgetKey,
          status: data.rows.length ? 'SUCCESS' : 'EMPTY',
          data,
          cacheHit: false,
          refreshedAt: now
        };
      });
    return {
      dashboardVersionId: definition.dashboardVersionId,
      revisionNo: definition.revisionNo,
      widgets,
      requestedAt: now,
      completedAt: now,
      traceId: 'demo-dashboard-' + definition.dashboardVersionId
    };
  }

  function history(request: DemoRequest, kind: Kind, id: string) {
    const summary = resource(kind, id);
    const revisions = versions[kind].filter((item) => item[kind + 'Id'] === id);
    const snapshot = (item: Version): Fields => {
      const content = without(item, ['versionId', 'revisionNo', 'versionNo', 'status', 'validation', kind + 'Id']);
      if (kind === 'dataset') {
        const { queryVersionId, bindings, ...fields } = content;
        const query = entries.find((entry) => entry.queryVersionId === queryVersionId);
        return {
          ...fields,
          exchangeQueryId: query?.queryId,
          exchangeQueryVersionId: queryVersionId,
          exchangeDataSourceId: query?.dataSourceId,
          parameterBindings: bindings
        };
      }
      if (kind === 'chart') {
        const { dimensions, metrics, ...fields } = content;
        return { ...fields, dimensionBindings: dimensions, metricBindings: metrics };
      }
      return content;
    };
    return historyResult(request, () =>
      revisions.map((item) => ({
        id: item.versionId,
        revisionNo: item.revisionNo,
        versionNo: item.versionNo,
        status: item.status,
        effective: item.versionId === summary.currentPublishedVersionId,
        snapshot: snapshot(item),
        actions: publicationActions(item.status === 'DRAFT', Boolean(item.validation?.valid)),
        apply: () => changeVersion(kind, item.versionId, 'publish', request)
      }))
    );
  }

  function handle(request: DemoRequest) {
    const { path, method, params, body } = request;
    if (path === '/bi/dashboards/published') return publishedDashboard('', 'published', request);
    const view = path.match(/^\/bi\/dashboards\/([^/]+)\/(published|query|share-links)$/);
    if (view) return publishedDashboard(decodeURIComponent(view[1]), view[2], request);
    const shared = path.match(/^\/public\/share-links\/prototype-share-token\/bi-dashboard(\/query)?$/);
    if (shared) return publishedDashboard('sales', shared[1] ? 'query' : 'published', request);
    if (path.startsWith('/public/share-links/')) return loadSharedPreview(request);
    const metadata = path.match(
      /^\/metadata-changes\/BI_(DATASET|DIMENSION|METRIC|CHART|DASHBOARD)\/(\d+)\/versions(?:\/(compare|\d+)(?:\/(publication))?)?$/
    );
    if (metadata) return history(request, metadata[1].toLowerCase() as Kind, metadata[2]);
    const match = path.match(
      /^\/bi\/(?:published-)?(dataset|dimension|metric|chart|dashboard)(-versions|s)(?:\/(\d+)(?:\/([a-z-]+))?)?$/
    );
    if (!match) return undefined;
    const kind = match[1] as Kind;
    const [, , endpoint, id, action = ''] = match;
    if (endpoint === '-versions') return changeVersion(kind, id, action, request);
    if (id) return modify(kind, id, action, request);
    if (method === 'GET') return list(kind, params);
    if (method === 'POST') return create(kind, body);
    return undefined;
  }

  function reportDatasets() {
    return resources.dataset.flatMap((row) => {
      if (!row.enabled || !row.currentPublishedVersionId) return [];
      const data = version('dataset', row.currentPublishedVersionId);
      const fields = JSON.parse(String(data.outputSchemaSnapshot)) as { name: string; type: string }[];
      return [
        {
          datasetId: String(row.datasetId),
          datasetCode: row.code,
          datasetName: row.name,
          datasetVersionId: data.versionId,
          revisionNo: data.revisionNo,
          maximumRows: Number(data.maxRows),
          contentDigest: 'dataset-' + data.versionId,
          inputParameters: [],
          outputFields: fields.map(({ name, type }) => ({ fieldKey: name, valueType: type }))
        }
      ];
    });
  }

  function releaseSources(kind: Kind) {
    return resources[kind].map((row) => ({
      id: String(row[kind + 'Id']),
      code: row.code,
      label: row.name,
      head: { enabled: row.enabled, currentPublishedVersionId: row.currentPublishedVersionId },
      versions: versions[kind]
        .filter((v) => v[kind + 'Id'] === row[kind + 'Id'] && v.status === 'PUBLISHED')
        .map((v) => ({ id: v.versionId, label: row.name + ' · v' + v.revisionNo }))
    }));
  }
  return { handle, releaseSources, reportDatasets, close: shares.close };
}
