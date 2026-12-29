import type {
  BiDatasetQueryResult,
  DatasetParameterBinding
} from '../../../packages/platform-console/src/entities/bi/catalogTypes';
import type {
  BiChartVersion,
  BiDimensionVersion,
  BiMetricVersion
} from '../../../packages/platform-console/src/entities/bi/visualizationTypes';
import type { BiDashboardWidget } from '../../../packages/platform-console/src/entities/bi/dashboardTypes';
import ianaZoneIds from '../../../backend/saasforge-modules/bi/src/main/resources/io/saasforge/bi/domain/semantic/iana-zone-ids-2024a.txt?raw';
import { reportDataset } from './reportDataset';
import { chartIssues, semanticIssues, shapeChart } from './biChart';
import { historyResult, isEffectiveVersion, publicationActions } from './history';
import { createShareSession, loadSharedPreview } from './sharing';
import type { ResolveVersion } from './releaseCatalog';
import type { createExchange } from './exchange';
import { catalog, datasetIssues, datasetResult, datasets, querySnapshot, type BiIssue } from './biFixtures';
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
  validation?: { valid: boolean; contentDigest: string; issues: BiIssue[]; validatedAt: string };
};

// ISO_V1 uses the same frozen catalog as BiAnalysisTimeZone, independent of the browser's ICU version.
const analysisZones = new Set(ianaZoneIds.trim().split(/\s+/));

function requireDimensionTime(fields: Fields) {
  const time = fields.semanticType === 'TIME';
  const granularities = Array.isArray(fields.timeGranularities) && fields.timeGranularities.length > 0;
  if (time && fields.valueType !== 'DATE' && fields.valueType !== 'DATETIME') {
    throw new MockFailure('时间维度的值类型必须是 DATE 或 DATETIME');
  }
  if (time !== granularities) throw new MockFailure('时间维度需要时间粒度，分类维度不能指定时间粒度');
  if (time && fields.valueType === 'DATETIME') {
    if (typeof fields.analysisTimeZone !== 'string' || !analysisZones.has(fields.analysisTimeZone)) {
      throw new MockFailure('请输入有效的 IANA 时区，例如 Asia/Shanghai 或 UTC');
    }
  } else if (fields.analysisTimeZone != null) {
    throw new MockFailure('日历日期和分类维度不支持分析时区');
  }
}

function check(item: { versionNo: string }, expected: unknown) {
  if (expected != null && item.versionNo !== expected) throw new MockFailure('版本已变化，请重新加载后再操作', 409);
}

function requireRecord<T>(value: T | undefined): T {
  if (!value) throw new MockFailure('找不到对应的演示资源或版本', 404);
  return value;
}

function requireMetadata(body: Fields) {
  const name = String(body.name ?? '').trim();
  if (!name || name.length > 120) throw new MockFailure('名称需填写 1 到 120 个字符');
  if (String(body.description ?? '').length > 500) throw new MockFailure('描述不能超过 500 个字符');
  return name;
}

function requireLayout(widgets: BiDashboardWidget[]) {
  if (widgets.length > 50) throw new MockFailure('看板最多支持 50 个组件');
  const keys = new Set<string>();
  for (const [i, widget] of widgets.entries()) {
    const { widgetKey, titleOverride, x, y, w, h } = widget;
    if (!widgetKey.trim() || widgetKey.trim() !== widgetKey || widgetKey.length > 64 || keys.has(widgetKey))
      throw new MockFailure('Widget key 不能为空或重复，长度上限为 64 个字符');
    keys.add(widgetKey);
    if (titleOverride && titleOverride.length > 120) throw new MockFailure('Widget 标题不能超过 120 个字符');
    if (x < 0 || y < 0 || x + w > 12 || w < (widget.minW ?? 1) || h < (widget.minH ?? 1))
      throw new MockFailure('组件尺寸超出画布或小于限制');
    if (
      widgets
        .slice(0, i)
        .some((other) => x < other.x + other.w && other.x < x + w && y < other.y + other.h && other.y < y + h)
    )
      throw new MockFailure('看板组件不能重叠，请调整布局');
  }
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
        ...querySnapshot(body.queryVersionId, entries, body),
        bindings: rows(body.bindings).map((item) => ({
          name: item.parameterName,
          type: item.bindingType,
          required: item.required,
          viewerFilterKey: item.viewerFilterKey,
          value: ((item.fixedValue ?? item.defaultValue) as Fields)?.value ?? null
        }))
      };
    case 'dimension': {
      requireDimensionTime(fields);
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
        bindings:
          code === 'RISK_DAILY'
            ? [{ name: 'region', type: 'FIXED', value: '华东', required: true }]
            : ['ORDER_SUMMARY', 'SALES_REGION'].includes(code)
              ? [
                  {
                    name: 'region',
                    type: 'VIEWER_FILTER',
                    viewerFilterKey: 'region',
                    value: null,
                    required: code === 'ORDER_SUMMARY'
                  }
                ]
              : []
      },
      i !== 3
    )
  );
  function sourceFor(code: string) {
    const dataset = requireRecord(resources.dataset.find((item) => item.code === code));
    return { datasetId: dataset.datasetId, datasetVersionId: dataset.currentPublishedVersionId };
  }
  const source = sourceFor('SALES_DAILY');
  add('dimension', 'REGION', '销售地区', {
    ...source,
    sourceColumn: 'region',
    valueType: 'STRING',
    semanticType: 'CATEGORY',
    filterOperators: ['EQ', 'IN']
  });
  add('dimension', 'DAY', '交易日期', {
    ...source,
    sourceColumn: 'day',
    valueType: 'DATE',
    semanticType: 'TIME',
    timeGranularities: ['DAY', 'WEEK', 'MONTH'],
    filterOperators: ['EQ', 'BETWEEN']
  });
  add('metric', 'AMOUNT', '销售额', {
    ...source,
    sourceColumn: 'amount',
    aggregation: 'SUM',
    resultType: 'DECIMAL',
    emptyValuePolicy: 'ZERO',
    currencyOrUnit: '元'
  });
  add('metric', 'QUANTITY', '订单量', {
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
  add('chart', 'REGIONAL_SALES', '地区销售额', { ...chart, chartType: 'BAR' });
  add('chart', 'ORDER_MIX', '各地区订单占比', {
    ...chart,
    chartType: 'DONUT',
    metrics: [{ metricVersionId: '2', role: 'VALUE', orderNo: 0 }]
  });

  add('metric', 'REGIONAL_ORDERS', '地区订单量', {
    ...sourceFor('ORDER_SUMMARY'),
    sourceColumn: 'quantity',
    aggregation: 'SUM',
    resultType: 'INTEGER',
    emptyValuePolicy: 'ZERO',
    currencyOrUnit: '单'
  });
  const regional = sourceFor('SALES_REGION');
  add('dimension', 'SALES_DATE', '销售日期', {
    ...regional,
    sourceColumn: 'day',
    valueType: 'DATE',
    semanticType: 'TIME',
    timeGranularities: ['DAY'],
    filterOperators: ['EQ', 'BETWEEN']
  });
  add('metric', 'REGIONAL_REVENUE', '地区销售额', {
    ...regional,
    sourceColumn: 'amount',
    aggregation: 'SUM',
    resultType: 'DECIMAL',
    emptyValuePolicy: 'ZERO',
    currencyOrUnit: '元'
  });
  add('chart', 'SALES_TREND', '每日销售趋势', {
    datasetVersionId: regional.datasetVersionId,
    style: {},
    chartType: 'LINE',
    dimensions: [{ dimensionVersionId: '3', role: 'CATEGORY', orderNo: 0, timeGranularity: 'DAY' }],
    metrics: [{ metricVersionId: '4', role: 'VALUE', orderNo: 0 }]
  });
  add('chart', 'REGIONAL_ORDERS', '地区订单量', {
    datasetVersionId: sourceFor('ORDER_SUMMARY').datasetVersionId,
    chartType: 'KPI',
    style: { legend: false },
    dimensions: [],
    metrics: [{ metricVersionId: '3', role: 'VALUE', orderNo: 0 }]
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
  add('dashboard', 'SALES', '销售看板', {
    ...grid,
    title: '销售经营分析',
    widgets,
    filters: [{ filterKey: 'region', label: '销售地区', valueType: 'STRING', operator: 'EQ', required: false }],
    filterBindings: widgets.map(({ widgetKey, chartVersionId }) => ({
      filterKey: 'region',
      widgetKey,
      chartVersionId,
      ...(chartVersionId === '3' ? { queryParameterName: 'region' } : { dimensionVersionId: '1' })
    }))
  });
  add('dashboard', 'ORDERS', '订单看板', {
    ...grid,
    title: '订单分析',
    widgets: [{ ...widgets[0], widgetKey: 'orders', chartVersionId: '4' }, widgets[1]],
    filters: [{ filterKey: 'region', label: '订单地区', valueType: 'STRING', operator: 'EQ', required: true }],
    filterBindings: [{ filterKey: 'region', widgetKey: 'orders', chartVersionId: '4', queryParameterName: 'region' }]
  });
  const current = versions.dataset[0];
  versions.dataset.unshift({ ...current, versionId: '90', status: 'ARCHIVED', maxRows: 100, cacheTtlSeconds: 120 });
  current.revisionNo = 2;
  return { resources, versions };
}

export function createBiApplication(appId: string) {
  let sequence = 100;
  return {
    appId,
    ...seed(),
    nextId: () => String(++sequence),
    seededAt: new Date().toISOString(),
    changeTimes: new WeakMap<Version | Summary, string>()
  };
}

export function createBiDemo(
  {
    appId,
    catalog: entries,
    publishedQueries,
    requirePinnedQuery
  }: Pick<ReturnType<typeof createExchange>, 'appId' | 'catalog' | 'publishedQueries' | 'requirePinnedQuery'>,
  app: ReturnType<typeof createBiApplication>
) {
  if (app.appId !== appId) throw new MockFailure('数据集和查询不属于同一应用', 403);
  // Definitions and revisions are App metadata. Each tenant retains its own query access and share session.
  const { resources, versions, nextId, seededAt, changeTimes } = app;
  function requireValidDataset(dataset: Version) {
    const issue = datasetIssues(dataset, publishedQueries())[0];
    if (issue) throw new MockFailure(issue.message, 400, issue.code);
  }
  function recordChange<T extends Version | Summary>(item: T) {
    changeTimes.set(item, new Date().toISOString());
    return item;
  }
  function bump(item: Version | Summary) {
    item.versionNo = String(Number(item.versionNo) + 1);
    recordChange(item);
  }
  const shares = createShareSession();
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
    if (kind !== 'metric' && kind !== 'dimension') {
      const draft = definition(publishedQueries(), kind, body);
      if (kind === 'chart') chartSources(draft as BiChartVersion, 'current');
      if (kind === 'dashboard') requireDashboardSources(draft);
      return draft;
    }
    const dataset = resource('dataset', summary.datasetId);
    if (!dataset.enabled || !dataset.currentPublishedVersionId) throw new MockFailure('数据集未启用或尚未发布');
    return {
      ...definition(publishedQueries(), kind, body, dataset.currentPublishedVersionId),
      datasetId: summary.datasetId
    };
  }

  function create(kind: Kind, body: Fields) {
    const code = String(body.code || '').trim();
    const name = requireMetadata(body);
    if (!/^[A-Z][A-Z0-9_]{0,63}$/.test(code))
      throw new MockFailure('编码须以大写字母开头，只能包含大写字母、数字和下划线，最长 64 个字符');
    const semantic = kind === 'metric' || kind === 'dimension';
    if (resources[kind].some((row) => row.code === code && (!semantic || row.datasetId === body.datasetId))) {
      throw new MockFailure('编码已存在，请更换编码后重试');
    }
    const id = nextId();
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
    versions[kind].push(recordChange(draft));
    return draft;
  }

  function edit(kind: Kind, id: string) {
    const history = versions[kind].filter((row) => row[kind + 'Id'] === id);
    const existing = history.find((row) => row.status === 'DRAFT');
    if (existing) return existing;
    const base = requireRecord(history.find((row) => row.status === 'PUBLISHED') ?? history.at(-1));
    const draft: Version = {
      ...structuredClone(base),
      versionId: nextId(),
      versionNo: '1',
      revisionNo: history.length + 1,
      status: 'DRAFT',
      validation: undefined
    };
    versions[kind].push(recordChange(draft));
    return draft;
  }

  function modify(kind: Kind, id: string, action: string, { method, body }: DemoRequest) {
    const summary = resource(kind, id);
    check(summary, body.expectedVersionNo);
    if (method === 'GET' && !action) return summary;
    if (method === 'POST' && action === 'drafts') return edit(kind, id);
    if (method === 'PUT' && !action) {
      summary.name = requireMetadata(body);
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
      if (kind === 'dataset') {
        if (current.status === 'DRAFT') requireValidDataset(current);
        else if (['PUBLISHED', 'ARCHIVED'].includes(current.status)) requirePinnedQuery(current.queryVersionId);
        else throw new MockFailure('数据集版本不可用', 409, 'BI_DEPENDENCY_UNAVAILABLE');
        return datasetResult(current, body);
      }
      if (kind === 'chart') {
        const chart = current as BiChartVersion;
        const { dimensions, metrics } = chartSources(chart, 'current');
        const problem = chartIssues(chart)[0];
        if (problem) throw new MockFailure(problem.message, 400, problem.code);
        return shapeChart(chart, body.result as BiDatasetQueryResult, dimensions, metrics);
      }
      if (kind === 'dashboard') return { definition: current, validation: validate(kind, current) };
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
      versions[kind][versions[kind].indexOf(current)] = recordChange(updated);
      return updated;
    }
    if (method === 'DELETE' && !action) {
      current.status = 'WITHDRAWN';
      bump(current);
      return null;
    }
    if (method === 'POST' && action === 'validate') {
      current.validation = validate(kind, current);
      bump(current);
      return current.validation;
    }
    if (method === 'POST' && action === 'publish') {
      check(summary, body['expected' + kind[0].toUpperCase() + kind.slice(1) + 'VersionNo']);
      if (!current.validation?.valid) throw new MockFailure('请先通过校验');
      const issue = validate(kind, current).issues[0];
      if (issue) throw new MockFailure(issue.message, 400, issue.code);
      if (summary.currentPublishedVersionId) {
        const previous = version(kind, summary.currentPublishedVersionId);
        previous.status = 'ARCHIVED';
        bump(previous);
      }
      current.status = 'PUBLISHED';
      summary.currentPublishedVersionId = id;
      bump(summary);
      bump(current);
      return current;
    }
    return undefined;
  }

  function validate(kind: Kind, draft: Version) {
    let issues: BiIssue[] = [];
    if (kind === 'dataset') issues = datasetIssues(draft, publishedQueries());
    if (kind === 'dimension' || kind === 'metric') {
      const dataset = resource('dataset', draft.datasetId);
      if (!dataset.enabled || dataset.currentPublishedVersionId !== draft.datasetVersionId)
        throw new MockFailure('数据集版本已变化，请重新加载后再操作', 409, 'BI_SEMANTIC_DATASET_CHANGED');
      issues = semanticIssues(kind, draft, version('dataset', draft.datasetVersionId));
    }
    if (kind === 'chart') {
      chartSources(draft as BiChartVersion, 'current');
      issues = chartIssues(draft as BiChartVersion);
    }
    if (kind === 'dashboard') requireDashboardSources(draft);
    return {
      valid: !issues.length,
      issues,
      contentDigest: 'demo-' + draft.versionId + '-' + draft.versionNo,
      validatedAt: new Date().toISOString()
    };
  }

  // A new draft references current dependencies. A published viewer keeps its pinned revisions.
  function chartSources(chart: BiChartVersion, selection: 'current' | 'pinned') {
    function source(kind: 'dataset' | 'dimension' | 'metric', id: string): Version & { code: string; name: string } {
      const def = version(kind, id);
      const stable = resource(kind, def[kind + 'Id']);
      if (selection === 'pinned') {
        if (!stable.enabled || (def.status !== 'PUBLISHED' && def.status !== 'ARCHIVED')) {
          throw new MockFailure('看板依赖已不可用', 409, 'BI_DEPENDENCY_UNAVAILABLE');
        }
      } else if (
        !stable.enabled ||
        stable.currentPublishedVersionId !== id ||
        (kind !== 'dataset' && def.datasetVersionId !== chart.datasetVersionId)
      ) {
        throw new MockFailure(
          '数据集、维度或指标的发布版本已变更',
          409,
          kind === 'dataset' ? 'BI_CHART_DATASET_CHANGED' : 'BI_CHART_DEPENDENCY_CHANGED'
        );
      }
      return { ...def, code: stable.code, name: stable.name };
    }
    return {
      dataset: source('dataset', chart.datasetVersionId),
      dimensions: chart.dimensions.map(
        (item) => source('dimension', item.dimensionVersionId) as BiDimensionVersion & { code: string; name: string }
      ),
      metrics: chart.metrics.map(
        (item) => source('metric', item.metricVersionId) as BiMetricVersion & { code: string; name: string }
      )
    };
  }

  function pinnedChart(chartVersionId: unknown) {
    const chart = version('chart', chartVersionId) as BiChartVersion;
    if (!resource('chart', chart.chartId).enabled || (chart.status !== 'PUBLISHED' && chart.status !== 'ARCHIVED')) {
      throw new MockFailure('看板依赖已不可用', 409, 'BI_DEPENDENCY_UNAVAILABLE');
    }
    const sources = chartSources(chart, 'pinned');
    requirePinnedQuery(sources.dataset.queryVersionId);
    return { chart, ...sources };
  }

  function requireDashboardSources(draft: Fields) {
    requireLayout(draft.widgets as BiDashboardWidget[]);
    for (const widget of rows(draft.widgets)) {
      const chart = version('chart', widget.chartVersionId) as BiChartVersion;
      const stable = resource('chart', chart.chartId);
      if (!stable.enabled || stable.currentPublishedVersionId !== chart.versionId)
        throw new MockFailure('图表版本已变更，请重新选择已发布图表', 409, 'BI_DASHBOARD_DEPENDENCY_CHANGED');
      const { dataset, dimensions } = chartSources(chart, 'current');
      for (const binding of rows(draft.filterBindings).filter((b) => b.widgetKey === widget.widgetKey)) {
        const valid = binding.dimensionVersionId
          ? dimensions.some((d) => d.versionId === binding.dimensionVersionId)
          : (dataset.bindings as DatasetParameterBinding[]).some(
              (p) =>
                p.name === binding.queryParameterName &&
                p.type === 'VIEWER_FILTER' &&
                p.viewerFilterKey === binding.filterKey
            );
        if (!valid || binding.chartVersionId !== chart.versionId)
          throw new MockFailure('筛选器与图表不兼容，请重新选择图表', 400, 'BI_DASHBOARD_BINDING_INVALID');
      }
    }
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
    if (!code && method === 'GET')
      return published
        .map(dashboardDefinition)
        .sort(
          (a, b) =>
            Number(b.isDefault) - Number(a.isDefault) ||
            Number(a.displayOrder) - Number(b.displayOrder) ||
            a.dashboardName.localeCompare(b.dashboardName)
        );
    const item = requireRecord(published.find((row) => row.code === code));
    const definition = dashboardDefinition(item);
    if (method === 'GET' && action === 'published') return definition;
    if (method !== 'POST') return undefined;
    if (body.expectedRevision && body.expectedRevision !== definition.revisionNo)
      throw new MockFailure('请先刷新看板', 409);
    if (action === 'share-links') {
      // A public grant covers all declared widgets, even those waiting for a required filter.
      const requireDependencies = () => {
        for (const widget of rows(definition.widgets)) pinnedChart(widget.chartVersionId);
      };
      requireDependencies();
      const shareLinkId = nextId();
      const expiresAt = Date.now() + 7 * 86400000;
      return {
        shareLinkId,
        expiresAt: new Date(expiresAt).toISOString(),
        shareToken: shares.publish(shareLinkId, (query) => {
          if (
            Date.now() >= expiresAt ||
            !item.enabled ||
            item.currentPublishedVersionId !== definition.dashboardVersionId
          ) {
            throw new MockFailure('看板分享已失效', 404);
          }
          requireDependencies();
          return query
            ? publishedDashboard(code, 'query', {
                method: 'POST',
                body: { ...query, expectedRevision: definition.revisionNo }
              })
            : dashboardDefinition(item);
        }),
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
      .filter((widget) => (keys.length ? keys.includes(widget.widgetKey) : widget.visible !== false))
      .map((widget) => {
        const base = { widgetKey: widget.widgetKey, cacheHit: false, refreshedAt: now };
        try {
          const { chart, dataset, dimensions, metrics } = pinnedChart(widget.chartVersionId);
          const viewerFilterValues: Fields = {};
          const constraints = new Map<string, unknown>();
          for (const binding of rows(definition.filterBindings).filter((b) => b.widgetKey === widget.widgetKey)) {
            const filter = requireRecord(rows(definition.filters).find((f) => f.filterKey === binding.filterKey));
            const parameter = (dataset.bindings as DatasetParameterBinding[]).find(
              (b) => b.name === binding.queryParameterName
            );
            const target =
              filters?.[String(binding.filterKey)]?.value ??
              parameter?.value ??
              (filter.defaultValue as Fields | undefined)?.value;
            if (target == null || target === '') {
              if (filter.required || parameter?.required)
                return { ...base, status: 'WAITING_INPUT', errorCode: 'BI_REQUIRED_INPUT_MISSING' };
              continue;
            }
            if (binding.queryParameterName) {
              viewerFilterValues[String(filter.filterKey)] = { type: filter.valueType, value: target };
            } else {
              const column = version('dimension', binding.dimensionVersionId).sourceColumn;
              constraints.set(String(column), target);
            }
          }
          const result = datasetResult(dataset, { viewerFilterValues });
          for (const [column, target] of constraints)
            result.rows = result.rows.filter((row) => String(row.values[column]?.value) === String(target));
          const data = shapeChart(chart, result, dimensions, metrics);
          const hasData = data.rows.length || data.categories.length || Object.keys(data.metrics).length;
          return { ...base, status: hasData ? 'SUCCESS' : 'EMPTY', data };
        } catch (error) {
          if (!(error instanceof MockFailure)) throw error;
          return { ...base, status: 'ERROR', errorCode: error.code ?? 'BI_SCHEMA_CHANGED', message: error.message };
        }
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
    const historyRows = () =>
      revisions.map((item) => ({
        id: item.versionId,
        revisionNo: item.revisionNo,
        versionNo: item.versionNo,
        status: item.status,
        native: true,
        changedAt: changeTimes.get(item) ?? seededAt,
        effective: isEffectiveVersion(summary, item.versionId, item.status),
        snapshot: snapshot(item),
        actions: publicationActions(item.status === 'DRAFT', Boolean(item.validation?.valid)),
        apply: () => changeVersion(kind, item.versionId, 'publish', request)
      }));
    return historyResult(request, historyRows, { scope: 'APP', appId });
  }

  function handle(request: DemoRequest) {
    const { path, method, params, body } = request;
    if (path === '/bi/dashboards/published') return publishedDashboard('', 'published', request);
    const view = path.match(/^\/bi\/dashboards\/([^/]+)\/(published|query|share-links)$/);
    if (view) return publishedDashboard(decodeURIComponent(view[1]), view[2], request);
    const shared = path.match(/^\/public\/share-links\/prototype-share-token\/bi-dashboard(\/query)?$/);
    if (shared) return publishedDashboard('SALES', shared[1] ? 'query' : 'published', request);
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

  function reportDatasets(pinned?: string[]) {
    return versions.dataset.flatMap((data) => {
      if (!['PUBLISHED', 'ARCHIVED'].includes(data.status)) return [];
      const row = resource('dataset', data.datasetId);
      if (pinned ? !pinned.includes(data.versionId) : !row.enabled || row.currentPublishedVersionId !== data.versionId)
        return [];
      return [reportDataset(row, data, () => requirePinnedQuery(data.queryVersionId))];
    });
  }

  // Use the same reference paths when freezing the bundle and when remapping the published copy.
  function references(kind: Kind, source: Version, resolve: ResolveVersion): Fields {
    if (kind === 'dataset') return { queryVersionId: resolve('EXCHANGE_QUERY_VERSION', String(source.queryVersionId)) };
    const dimension = (item: Fields) => ({
      ...item,
      dimensionVersionId: resolve('BI_DIMENSION', String(item.dimensionVersionId))
    });
    const chart = (item: Fields) => ({ ...item, chartVersionId: resolve('BI_CHART', String(item.chartVersionId)) });
    if (kind === 'dashboard')
      return {
        widgets: rows(source.widgets).map(chart),
        filterBindings: rows(source.filterBindings).map((binding) =>
          chart(binding.dimensionVersionId ? dimension(binding) : binding)
        )
      };
    const datasetVersionId = resolve('BI_DATASET_VERSION', String(source.datasetVersionId));
    if (kind !== 'chart') return { datasetVersionId };
    return {
      datasetVersionId,
      dimensions: rows(source.dimensions).map(dimension),
      metrics: rows(source.metrics).map((metric) => ({
        ...metric,
        metricVersionId: resolve('BI_METRIC_VERSION', String(metric.metricVersionId))
      }))
    };
  }

  function releaseNode(kind: Kind, versionId: string) {
    const source = version(kind, versionId);
    const item = resource(kind, source[kind + 'Id']);
    if (!['PUBLISHED', 'ARCHIVED'].includes(source.status)) throw new MockFailure('看板依赖版本已不可用', 409);
    const links: { resourceType: string; version: string }[] = [];
    references(kind, source, (resourceType, version) => {
      links.push({ resourceType, version });
      return version;
    });
    return { code: item.code, links };
  }

  function releasePublication(kind: Kind, code: string, sourceId: string, reuseDependencies: boolean) {
    const item = requireRecord(resources[kind].find((row) => row.code === code));
    const source = version(kind, sourceId);
    const key = kind + 'Id';
    if (source[key] !== item[key]) throw new MockFailure('版本不属于当前资源', 409);
    const prior = item.currentPublishedVersionId ? version(kind, item.currentPublishedVersionId) : undefined;
    if (reuseDependencies && item.enabled && source === prior) return;
    const enabled = item.enabled;
    return (resolve: ResolveVersion) => {
      const published: Version = {
        ...structuredClone(source),
        ...references(kind, source, resolve),
        versionId: nextId(),
        revisionNo:
          1 + Math.max(...versions[kind].filter((row) => row[key] === item[key]).map((row) => row.revisionNo)),
        versionNo: '1',
        status: 'PUBLISHED'
      };
      if (prior) {
        prior.status = 'ARCHIVED';
        bump(prior);
      }
      versions[kind].push(recordChange(published));
      item.currentPublishedVersionId = published.versionId;
      item.enabled = true;
      bump(item);
      return {
        versionId: published.versionId,
        restore() {
          published.status = 'WITHDRAWN';
          bump(published);
          if (prior) {
            prior.status = 'PUBLISHED';
            bump(prior);
          }
          item.currentPublishedVersionId = prior?.versionId;
          item.enabled = enabled;
          bump(item);
        }
      };
    };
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
  return { appId, handle, releaseSources, releaseNode, releasePublication, reportDatasets, close: shares.close };
}
