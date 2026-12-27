import type { ResolveVersion } from './releaseCatalog';
import type { createFilesDemo } from './files';
import { historyResult, isEffectiveVersion, publicationActions } from './history';
import { nextOccurrence } from './scheduling';
import type {
  ReportDefinitionPayload,
  ReportDefinitionSummary,
  ReportVersionDetail
} from '../../../packages/platform-console/src/entities/reporting/definitionTypes';
import type { ReportScalar } from '../../../packages/platform-console/src/entities/reporting/formulaTypes';
import type { ReportSnapshotShareView } from '../../../packages/platform-console/src/entities/reporting/shareTypes';
import type {
  ReportExportView,
  ReportSnapshotListItem
} from '../../../packages/platform-console/src/entities/reporting/snapshotTypes';
import type { ReportScheduleView } from '../../../packages/platform-console/src/entities/reporting/scheduleTypes';
import type {
  ReportExecutionView,
  ReportExecutionListItem
} from '../../../packages/platform-console/src/entities/reporting/executionTypes';
import type { createBiDemo } from './bi';
import renderers from '../../../packages/platform-console/src/features/reporting/renderer/reportRendererCapabilities.json';
import {
  MockFailure,
  advance,
  keywordMatches,
  matchesFields,
  nextRevision,
  pageOf,
  record,
  withinRange,
  type DemoRequest,
  type Fields
} from './runtime';
import {
  reportRouteManaged,
  resolveReportRoute,
  type ReportRouteIdentity,
  type ReportRouteState
} from './reportRouteSelection';
import { validationError } from './reportFormula';
import { catalog as initialQueries } from './biFixtures';
import { sampleWorkbook, previewWorkbook } from './reportWorkbook';
import { createShareSession, readShare } from './sharing';

// The two built-in operation_summary contracts use different editing controls.
const rendererCatalog = renderers.map((renderer) => {
  const structured = renderer.contractVersion === 'v2';
  return {
    ...renderer,
    displayName: 'Operation summary',
    description: 'Presents report scalar and table slots as an operation summary.',
    defaultConfig: structured
      ? { density: 'COMFORTABLE', showSlotTitles: true, emptyText: '暂无数据', tablePageSize: 20 }
      : {},
    configSchema: structured
      ? {
          type: 'object',
          additionalProperties: false,
          required: ['density', 'showSlotTitles', 'emptyText', 'tablePageSize'],
          properties: {
            title: { type: 'string' },
            density: { type: 'string', enum: ['COMPACT', 'COMFORTABLE'] },
            showSlotTitles: { type: 'boolean' },
            emptyText: { type: 'string' },
            tablePageSize: { type: 'integer' }
          }
        }
      : {}
  };
});

const now = () => new Date().toISOString();
type Report = ReportDefinitionSummary;
type Version = ReportVersionDetail;
type Execution = ReportExecutionView & ReportExecutionListItem & { traceId: string };
type Snapshot = ReportSnapshotListItem & { result: ReturnType<typeof previewWorkbook> };

type RuntimeFixtures = {
  executions: Execution[];
  snapshots: Snapshot[];
  schedules: ReportScheduleView[];
};

export function createReportsApplication(appId: string) {
  let sequence = 1000;
  return {
    appId,
    next: () => String(++sequence),
    reports: [] as Report[],
    versions: [] as Version[],
    sealed: new Map<string, Version>(),
    routes: new Map<string, ReportRouteState>(),
    pinnedQueries: new Map<string, string>(),
    plans: new Set<string>(),
    cache: { hits: 7, misses: 2, puts: 2, invalidations: 0 },
    samples: undefined as RuntimeFixtures | undefined
  };
}

export function createReportsDemo(
  { appId, reportDatasets: datasets }: Pick<ReturnType<typeof createBiDemo>, 'appId' | 'reportDatasets'>,
  files: ReturnType<typeof createFilesDemo>,
  app: ReturnType<typeof createReportsApplication>,
  tenantId: string
) {
  if (app.appId !== appId) throw new MockFailure('报表与数据集不属于同一应用', 403);
  const { reports, versions, sealed, routes, next, pinnedQueries, plans, cache } = app;
  function calculate(version: Version, parameters: Record<string, ReportScalar> = {}, validating = false) {
    const { definition } = version;
    // Publication checks current, enabled dependencies. Executions use the versions pinned at publication.
    const ids = definition.datasets.map((item) => item.datasetVersionId);
    const sources = ids.length ? datasets(validating ? undefined : ids) : [];
    return previewWorkbook(definition, parameters, sources, validating);
  }

  function compile(version: Version) {
    const { definitionContentDigest } = version;
    const { diagnostics, dependencies } = calculate(version, {}, true);
    const issues = diagnostics.filter(validationError);
    return {
      successful: issues.length === 0,
      definitionContentDigest,
      compiledPlanDigest: 'compiled-' + definitionContentDigest,
      dependencies,
      issues,
      validatedAt: now()
    };
  }

  function requireCurrentValidation(version: Version) {
    const saved = version.validation;
    if (!saved?.successful || saved.definitionContentDigest !== version.definitionContentDigest)
      throw new MockFailure('请先通过报表校验', 422, 'REPORT_VALIDATION_FAILURE');
    const fresh = compile(version);
    if (
      !fresh.successful ||
      fresh.compiledPlanDigest !== saved.compiledPlanDigest ||
      JSON.stringify(fresh.dependencies) !== JSON.stringify(saved.dependencies)
    )
      throw new MockFailure('报表依赖已变更，请重新校验', 422, 'REPORT_VALIDATION_FAILURE');
  }

  const { executions, snapshots, schedules }: RuntimeFixtures = app.samples
    ? structuredClone(app.samples)
    : { executions: [], snapshots: [], schedules: [] };
  const shares: ReportSnapshotShareView[] = [];
  const exports: ReportExportView[] = [];
  const sharing = createShareSession('demo-report-');
  const submitted = new Map<string, Execution>();
  const running = new Map<string, () => void>();
  function cacheStats() {
    const { hits, misses, puts, invalidations } = cache;
    return {
      hits: String(hits),
      misses: String(misses),
      puts: String(puts),
      invalidations: String(invalidations),
      degraded: '0',
      estimatedSize: String(plans.size),
      hitRate: hits / (hits + misses)
    };
  }
  function cachePlan(versionId: string) {
    plans.add(versionId);
    cache.puts++;
  }
  function invalidatePlan(versionId: string) {
    plans.delete(versionId);
    cache.invalidations++;
  }
  const owner = { requesterId: '1001', displayName: '常飞', username: 'admin' };
  const versionOf = (reportId: string, id?: string | null) =>
    record(versions, (v) => v.id === id && v.reportDefinitionId === reportId);
  function reportRoute(identity: ReportRouteIdentity, environment: string) {
    if (identity.appId !== appId || identity.scope !== 'APP' || identity.resourceType !== 'REPORT_VERSION')
      throw new MockFailure('报表路由不属于当前应用', 403);
    const existing = routes.get(identity.resourceKey);
    if (existing) return existing;
    const state: ReportRouteState = {
      identity,
      environment,
      history: [],
      active: null,
      paused: false,
      preparations: new Map()
    };
    routes.set(identity.resourceKey, state);
    return state;
  }
  function nextReportRevision(reportId: string) {
    return 1 + [...versions, ...sealed.values()].filter((v) => v.reportDefinitionId === reportId).length;
  }
  function sealReport(code: string, sourceId: string, id: string) {
    const report = record(reports, (item) => item.code === code);
    const source = versionOf(report.id, sourceId);
    const prior = sealed.get(id);
    if (prior) {
      if (prior.reportDefinitionId !== report.id || prior.definitionContentDigest !== source.definitionContentDigest)
        throw new MockFailure('安装版本与已封存的报表不一致', 409);
      return;
    }
    if (!source.validation?.successful) throw new MockFailure('安装版本没有有效的校验记录');
    // A sealed candidate can back a snapshot, but is never a local publication or a new draft.
    sealed.set(id, {
      ...structuredClone(source),
      id,
      status: 'SEALED',
      revisionNo: nextReportRevision(report.id),
      versionNo: '0',
      createdAt: now(),
      updatedAt: now(),
      publishedAt: null
    });
  }
  function resultVersion(reportId: string, id: string) {
    const installed = sealed.get(id);
    return installed?.reportDefinitionId === reportId ? installed : versionOf(reportId, id);
  }
  function routed<T>(report: Report, run: (selected: Version, managed: boolean) => T): T | Promise<T> {
    const route = routes.get(report.code);
    const unavailable = () => new MockFailure('当前租户没有可用的报表版本', 409, 'REPORT_RELEASE_UNAVAILABLE');
    if (!route || !reportRouteManaged(route)) {
      if (!report.enabled || !report.currentPublishedVersionId) throw unavailable();
      return run(versionOf(report.id, report.currentPublishedVersionId), false);
    }
    return resolveReportRoute(route, tenantId).then(
      ({ reference }) => {
        const selected =
          reference.origin === 'PREPARED'
            ? sealed.get(reference.version)
            : versions.find(
                (v) => v.id === reference.version && report.enabled && ['PUBLISHED', 'ARCHIVED'].includes(v.status)
              );
        if (!selected || selected.reportDefinitionId !== report.id) throw unavailable();
        return run(selected, true);
      },
      () => {
        throw unavailable();
      }
    );
  }
  function mark(item: Version, status: Version['status']) {
    item.status = status;
    item.versionNo = nextRevision(item.versionNo);
    item.updatedAt = now();
    if (status === 'PUBLISHED') cachePlan(item.id);
    else invalidatePlan(item.id);
  }
  function statusOf(item: { reportDefinitionId: string; reportVersionId: string }) {
    const source = resultVersion(item.reportDefinitionId, item.reportVersionId);
    return { reportRevisionNo: source.revisionNo, reportVersionStatus: source.status };
  }

  function version(report: Report, definition: ReportDefinitionPayload, id = next(), published = false) {
    const versionNo = published ? '1' : '0';
    const item: Version = {
      id,
      reportDefinitionId: report.id,
      revisionNo: nextReportRevision(report.id),
      status: published ? 'PUBLISHED' : 'DRAFT',
      versionNo,
      createdAt: now(),
      updatedAt: now(),
      validation: null,
      definition: structuredClone(definition),
      definitionContentDigest: 'demo-' + id + '-' + versionNo,
      publishedAt: published ? now() : null
    };
    versions.unshift(item);
    if (published) {
      item.validation = compile(item);
      cachePlan(item.id);
      report.currentPublishedVersionId = id;
    } else report.currentDraftVersionId = id;
    return item;
  }
  function create(name: string, code: string, id = next(), description?: string) {
    name = name.trim();
    code = code.trim();
    if (!name || !code) throw new MockFailure('请输入报表名称和编码', 400, 'REPORT_INVALID_REQUEST');
    if (reports.some((item) => item.code === code))
      throw new MockFailure('报表编码已存在', 409, 'REPORT_STATE_CONFLICT');
    const report: Report = {
      id,
      name,
      code,
      description,
      enabled: true,
      versionNo: '0',
      currentDraftVersionId: null,
      currentPublishedVersionId: null,
      createdAt: now(),
      updatedAt: now()
    };
    reports.unshift(report);
    return report;
  }
  function execute(
    report: Report,
    source: Version,
    triggerType: Execution['triggerType'],
    parameters: Record<string, ReportScalar> = {},
    status: Execution['status'] = 'SUCCEEDED',
    id = next(),
    snapshotId = next()
  ) {
    if (!report.enabled && source.status !== 'SEALED') throw new MockFailure('该报表已归档');
    const instant = now();
    const ref = {
      reportDefinitionId: report.id,
      reportVersionId: source.id,
      reportCode: report.code,
      reportName: report.name
    };
    const execution: Execution = {
      id,
      ...ref,
      asyncJobId: next(),
      triggerType,
      status,
      submittedAt: instant,
      startedAt: status === 'QUEUED' ? null : instant,
      finishedAt: status === 'RUNNING' || status === 'QUEUED' ? null : instant,
      snapshotId: null,
      snapshotAvailable: false,
      requestedBy: owner.requesterId,
      requesterUsername: owner.username,
      requesterDisplayName: owner.displayName,
      traceId: 'report-trace-' + id,
      versionNo: '1',
      ...(status === 'FAILED' ? { errorCode: 'REPORT_BI_TIMEOUT', errorMessage: '查询超过演示时限' } : {})
    };
    executions.unshift(execution);
    function finish() {
      execution.finishedAt = now();
      try {
        if (plans.has(source.id)) cache.hits++;
        else {
          cache.misses++;
          cachePlan(source.id);
        }
        const result = calculate(source, parameters);
        if (result.diagnostics.length)
          throw new MockFailure(result.diagnostics[0].message, 400, result.diagnostics[0].code);
        snapshots.unshift({
          id: snapshotId,
          ...ref,
          executionId: id,
          shared: false,
          createdAt: execution.finishedAt,
          exports: [],
          result
        });
        Object.assign(execution, { status: 'SUCCEEDED', snapshotId, snapshotAvailable: true });
      } catch (error) {
        if (!(error instanceof MockFailure)) throw error;
        Object.assign(execution, {
          status: 'FAILED',
          errorCode: error.code ?? 'REPORT_EXECUTION_FAILED',
          errorMessage: error.message
        });
      }
    }
    if (status === 'SUCCEEDED') finish();
    // Advance on reads, including list refreshes after leaving the viewer. No timer survives the mock session.
    if (status === 'QUEUED')
      running.set(id, () => {
        const elapsed = Date.now() - Date.parse(instant);
        if (elapsed >= 1000 && execution.status === 'QUEUED') {
          execution.status = 'RUNNING';
          execution.startedAt = now();
          execution.versionNo = '2';
        }
        if (elapsed >= 2700) {
          running.delete(id);
          finish();
          execution.versionNo = '3';
        }
      });
    return execution;
  }
  function viewer(snapshot: Snapshot) {
    const { id, executionId, reportDefinitionId, reportVersionId, createdAt, result } = snapshot;
    const version = resultVersion(reportDefinitionId, reportVersionId);
    const { presentation, title, workbook, resultSlots, zoneId, locale } = version.definition;
    if (!version.validation?.successful) throw new MockFailure('快照缺少发布时的校验记录');
    return {
      id,
      executionId,
      reportDefinitionId,
      reportVersionId,
      createdAt,
      ...result,
      presentation,
      workbookProjection: { title, workbook, resultSlots },
      manifest: {
        schemaVersion: 1,
        executionId,
        reportDefinitionId,
        reportVersionId,
        definitionContentDigest: version.definitionContentDigest,
        compiledPlanDigest: version.validation.compiledPlanDigest,
        compilerVersion: '1.0',
        executedAt: createdAt,
        zoneId,
        locale,
        datasetExecutionStamps: result.datasetExecutionStamps,
        slotSchemas: Object.fromEntries(
          Object.values(result.slotResults).flatMap((slot) =>
            slot.type === 'TABLE' && 'columns' in slot.value
              ? [[slot.slotKey, slot.value.columns.map((col) => col.columnKey)]]
              : []
          )
        ),
        repeatRegionRowCounts: Object.fromEntries(
          Object.entries(result.regionResults).map(([key, value]) => [key, String(value.rows.length)])
        ),
        encodedPayloadBytes: String(new Blob([JSON.stringify(result)]).size)
      }
    };
  }
  function schedule(report: Report, body: Fields, previous?: ReportScheduleView) {
    const enabled = Boolean(body.enabled);
    const updatedAt = now();
    const follow = body.selectionMode === 'FOLLOW';
    if (follow && body.reportVersionId != null) throw new MockFailure('跟随当前路由策略不能指定固定版本');
    const retained =
      !follow &&
      previous?.selectionMode === 'FIXED' &&
      previous.routeBindingId &&
      (body.reportVersionId == null || previous.reportVersionId === body.reportVersionId);
    if (follow) return save(null);
    if (retained && previous.reportVersionId) {
      const pinned = resultVersion(report.id, previous.reportVersionId);
      if (['PUBLISHED', 'ARCHIVED', 'SEALED'].includes(pinned.status)) return save(pinned.id);
    } else if (body.reportVersionId == null) {
      // An empty fixed choice resolves once, at save time. FOLLOW resolves on every trigger.
      return routed(report, (selected) => save(selected.id));
    } else {
      const selected = versionOf(report.id, String(body.reportVersionId));
      if (selected.status === 'PUBLISHED') return save(selected.id);
    }
    throw new MockFailure('请选择该报表的已发布版本');

    function save(fixedVersion: string | null) {
      const item: ReportScheduleView = {
        id: previous?.id ?? next(),
        reportDefinitionId: report.id,
        reportCode: report.code,
        reportVersionId: fixedVersion,
        scheduledTaskScheduleId: previous?.scheduledTaskScheduleId ?? next(),
        selectionMode: follow ? 'FOLLOW' : 'FIXED',
        routeBindingId: follow ? null : retained ? previous.routeBindingId : next(),
        scheduleName: String(body.scheduleName),
        cronExpression: String(body.cronExpression),
        timezone: String(body.timezone),
        parameters: (body.parameters ?? {}) as Record<string, ReportScalar>,
        notificationPolicy: (body.notificationPolicy ?? {}) as Fields,
        sharePolicy: (body.sharePolicy ?? {}) as Fields,
        status: enabled ? 'ENABLED' : 'DISABLED',
        lastExecutionId: previous?.lastExecutionId ?? null,
        lastSnapshotId: previous?.lastSnapshotId ?? null,
        lastTriggerAt: previous?.lastTriggerAt ?? null,
        nextTriggerAt: enabled ? nextOccurrence(String(body.cronExpression), String(body.timezone)) : null,
        createdAt: previous?.createdAt ?? updatedAt,
        updatedAt,
        versionNo: nextRevision(previous?.versionNo ?? '0')
      };
      if (previous) Object.assign(previous, item);
      else schedules.unshift(item);
      return item;
    }
  }
  if (!app.samples) {
    const weekly = create('风险周报', 'risk-weekly', '2');
    const previous = version(weekly, sampleWorkbook(weekly.name), '2', true);
    weekly.versionNo = '1';
    execute(weekly, previous, 'SCHEDULED', {}, 'FAILED');
    const daily = create('经营日报', 'ops-daily', '1');
    const initial = version(daily, sampleWorkbook(daily.name), '1', true);
    // The two sample workbooks also carry an exchange query in their release package.
    pinnedQueries.set(
      previous.id,
      record(initialQueries, (row) => row.queryCode === 'risk_daily_query').queryVersionId
    );
    pinnedQueries.set(
      initial.id,
      record(initialQueries, (row) => row.queryCode === 'sales_daily_query').queryVersionId
    );
    const pending = version(daily, initial.definition, '3');
    daily.versionNo = '2';
    pending.definition.title = '经营日报（地区汇总）';
    execute(daily, initial, 'MANUAL', {}, 'RUNNING');
    execute(daily, initial, 'MANUAL', {}, 'SUCCEEDED', '1', '1');
    schedule(daily, {
      scheduleName: '每日经营日报',
      cronExpression: '0 0 9 * * *',
      timezone: 'Asia/Shanghai',
      enabled: true
    });
    // Snapshot only static examples, before a session can run anything or change its schedule.
    app.samples = structuredClone({ executions, snapshots, schedules });
  }

  function operations(path: string, body: Fields) {
    const failures = executions
      .filter((item) => item.status === 'FAILED')
      .map((item) => ({ ...item, ...statusOf(item), executionId: item.id }));
    const payloadBytes = String(new Blob([JSON.stringify(snapshots)]).size);
    switch (path) {
      case 'overview':
        return {
          activeExecutions: String(executions.filter((item) => item.status === 'RUNNING').length),
          activeExports: '0',
          recentFailures: String(failures.length),
          cache: cacheStats(),
          failures,
          storage: [
            {
              storageType: 'INLINE',
              snapshotCount: String(snapshots.length),
              payloadBytes,
              maxPayloadBytes: payloadBytes
            }
          ]
        };
      case 'quotas':
        return [
          {
            operation: 'EXECUTION',
            scope: 'TENANT',
            limit: '4',
            current: String(executions.filter((item) => item.status === 'RUNNING').length),
            allowed: true
          }
        ];
      case 'trends':
        return {
          buckets: [
            {
              bucketStart: now(),
              executions: String(executions.length),
              failedExecutions: String(failures.length),
              exports: String(exports.length),
              snapshots: String(snapshots.length),
              snapshotBytes: payloadBytes
            }
          ]
        };
      case 'cache/invalidate':
        if (body.reportVersionId == null) {
          plans.clear();
          cache.invalidations++;
        } else {
          if (typeof body.reportVersionId !== 'string' || !/^[1-9]\d*$/.test(body.reportVersionId))
            throw new MockFailure('报表版本无效', 400, 'REPORT_INVALID_REQUEST');
          invalidatePlan(body.reportVersionId);
        }
        return cacheStats();
      default:
        return undefined;
    }
  }

  function definitions({ path, method, params, body, headers }: DemoRequest) {
    const [, , key, action, sub, operation] = path.split('/');
    if (key === 'catalog') {
      if (action === 'renderers') return rendererCatalog;
      if (action !== 'datasets') return undefined;
      if (operation === 'binding') {
        const source = versionOf(String(params.get('reportId')), params.get('reportVersionId'));
        if (!source.definition.datasets.some((binding) => binding.datasetVersionId === sub))
          throw new MockFailure('当前报表版本没有该绑定', 404);
        return record(datasets([sub]), (row) => row.catalog.datasetVersionId === sub).catalog;
      }
      const current = datasets().map((row) => row.catalog);
      return sub
        ? record(current, (row) => row.datasetVersionId === sub)
        : pageOf(
            current.filter((row) => keywordMatches(params, [row.datasetName, row.datasetCode])),
            params
          );
    }
    if (key === 'operations') return operations(path.slice('/reports/operations/'.length), body);
    if (!key) {
      if (method === 'GET')
        return pageOf(
          reports.filter(
            (row) => keywordMatches(params, [row.code, row.name]) && matchesFields(params, row, ['enabled'])
          ),
          params
        );
      if (method !== 'POST') return undefined;
      const report = create(String(body.name ?? ''), String(body.code ?? ''), next(), body.description as string);
      version(report, body.definition as ReportDefinitionPayload);
      return report;
    }
    if (key === 'by-code') {
      const report = record(reports, (row) => row.code === decodeURIComponent(action));
      if (sub === 'runtime-definition') return routed(report, (version, managed) => ({ version, managed }));
      if (sub !== 'published') return undefined;
      if (!report.enabled) throw new MockFailure('当前报表没有可查看的发布版本', 404, 'REPORT_NOT_FOUND');
      return versionOf(report.id, report.currentPublishedVersionId);
    }
    if (action === 'executions' && method === 'POST') {
      const report = record(reports, (row) => row.code === decodeURIComponent(key));
      const requestId = headers.get('Idempotency-Key');
      const submittedKey = report.id + '/' + requestId;
      if (requestId && submitted.has(submittedKey)) return submitted.get(submittedKey);
      return routed(report, (selected) => {
        if (requestId && submitted.has(submittedKey)) return submitted.get(submittedKey);
        const result = execute(report, selected, 'MANUAL', body.parameters as Record<string, ReportScalar>, 'QUEUED');
        if (requestId) submitted.set(submittedKey, result);
        return result;
      });
    }
    const report = record(reports, (row) => row.id === key);
    if (!action && method === 'GET') return report;
    if (action === 'versions' && method === 'GET')
      return sub
        ? versionOf(key, sub)
        : pageOf(
            versions.filter((v) => v.reportDefinitionId === key),
            params
          );
    if (action === 'schedules') {
      if (!sub && method === 'POST') return schedule(report, body);
      const item = record(schedules, (row) => row.id === sub && row.reportDefinitionId === key);
      if (method === 'PUT') return schedule(report, body, item);
      if (method !== 'POST') return undefined;
      if (operation === 'enable' || operation === 'disable')
        return schedule(report, { ...item, enabled: operation === 'enable' }, item);
      if (operation === 'trigger') {
        const trigger = (selected: Version) => {
          const result = execute(report, selected, 'SCHEDULED', item.parameters);
          Object.assign(item, {
            lastTriggerAt: now(),
            lastExecutionId: result.id,
            lastSnapshotId: result.snapshotId,
            versionNo: nextRevision(item.versionNo)
          });
          return result;
        };
        return item.reportVersionId ? trigger(resultVersion(key, item.reportVersionId)) : routed(report, trigger);
      }
      return undefined;
    }
    if (!report.enabled && method !== 'GET' && action !== 'enable')
      throw new MockFailure('报表已归档，请先启用', 409, 'REPORT_STATE_CONFLICT');
    if (method === 'POST' && (action === 'enable' || action === 'archive' || action === 'drafts')) {
      const versionNo = advance(report.versionNo, body.expectedDefinitionVersionNo);
      if (action === 'drafts') {
        if (report.currentDraftVersionId) throw new MockFailure('已存在编辑中的草稿', 409);
        const source = versionOf(key, String(body.sourceVersionId ?? report.currentPublishedVersionId));
        if (source.status !== 'PUBLISHED' && source.status !== 'ARCHIVED')
          throw new MockFailure('请选择已发布或历史归档版本', 409, 'REPORT_STATE_CONFLICT');
        const draft = version(report, source.definition);
        Object.assign(report, { versionNo, updatedAt: now() });
        return draft;
      }
      if (action === 'enable' && report.currentPublishedVersionId) {
        const current = versionOf(key, report.currentPublishedVersionId);
        if (current.status !== 'PUBLISHED') throw new MockFailure('报表发布版本已变更', 409, 'REPORT_STATE_CONFLICT');
        requireCurrentValidation(current);
      }
      if (action === 'archive' && report.currentPublishedVersionId) invalidatePlan(report.currentPublishedVersionId);
      Object.assign(report, {
        enabled: action === 'enable',
        archivedAt: action === 'archive' ? now() : null,
        versionNo,
        updatedAt: now()
      });
      return report;
    }
    if (action === 'preview' && method === 'POST') {
      const target = versionOf(key, String(body.reportVersionId ?? report.currentDraftVersionId));
      advance(target.versionNo, body.expectedVersionNo ?? body.expectedDraftVersionNo, 'REPORT_OPTIMISTIC_LOCK');
      try {
        return calculate(target, body.parameters as Record<string, ReportScalar>);
      } catch (error) {
        if (error instanceof MockFailure && error.code === 'REPORT_DATASET_ROW_LIMIT')
          throw new MockFailure(error.message, 400, 'REPORT_LIMIT_EXCEEDED');
        throw error;
      }
    }
    if (!['draft', 'publish', 'validate'].includes(action)) return undefined;
    const draft = versionOf(key, report.currentDraftVersionId);
    if (method === 'GET' && action === 'draft') return draft;
    if (body.draftVersionId && draft.id !== body.draftVersionId) throw new MockFailure('草稿已变更，请重新加载', 409);
    const versionNo = advance(draft.versionNo, body.expectedVersionNo ?? body.expectedDraftVersionNo);
    if (method === 'PUT' && action === 'draft') {
      Object.assign(draft, {
        definition: body.definition,
        versionNo,
        updatedAt: now(),
        validation: null,
        definitionContentDigest: 'demo-' + draft.id + '-' + versionNo
      });
      invalidatePlan(draft.id);
      report.updatedAt = now();
      return draft;
    }
    if (method === 'POST' && action === 'validate') {
      Object.assign(draft, { validation: compile(draft), versionNo, updatedAt: now() });
      if (draft.validation?.successful) cachePlan(draft.id);
      else invalidatePlan(draft.id);
      return draft;
    }
    if (method === 'POST' && action === 'publish') {
      const route = routes.get(report.code);
      if (route && reportRouteManaged(route))
        throw new MockFailure('REPORT_MANAGED_RELEASE_REQUIRED', 409, 'REPORT_STATE_CONFLICT');
      requireCurrentValidation(draft);
      if (report.currentPublishedVersionId) {
        const prior = versionOf(report.id, report.currentPublishedVersionId);
        if (prior.status !== 'PUBLISHED') throw new MockFailure('报表发布版本已变更，请刷新后重试', 409);
        mark(prior, 'ARCHIVED');
      }
      mark(draft, 'PUBLISHED');
      draft.publishedAt = draft.updatedAt;
      Object.assign(report, {
        currentPublishedVersionId: draft.id,
        currentDraftVersionId: null,
        updatedAt: now(),
        versionNo: nextRevision(report.versionNo)
      });
      return draft;
    }
    return undefined;
  }

  function handle(request: DemoRequest) {
    const { method, path, params, body } = request;
    const [, kind, id, action, sub, command] = path.split('/');
    if (kind.startsWith('report')) running.forEach((tick) => tick());
    if (kind === 'metadata-changes' && id === 'REPORT') {
      const report = record(reports, (row) => row.code === decodeURIComponent(action));
      return historyResult(request, () =>
        versions
          .filter((row) => row.reportDefinitionId === report.id)
          .map((row) => ({
            id: row.id,
            revisionNo: row.revisionNo,
            versionNo: `${row.id}:${row.versionNo}:${row.definitionContentDigest}`,
            native: true,
            changedAt: row.updatedAt,
            status: row.status,
            effective: isEffectiveVersion(report, row.id, row.status),
            snapshot: row.definition,
            actions: publicationActions(report.enabled && row.status === 'DRAFT', Boolean(row.validation?.successful)),
            apply: () =>
              definitions({
                ...request,
                path: '/reports/' + report.id + '/publish',
                body: { expectedDraftVersionNo: row.versionNo }
              })
          }))
      );
    }
    if (kind === 'reports') return definitions(request);
    if (kind === 'report-executions') {
      if (!id)
        return pageOf(
          executions.filter(
            (item) =>
              matchesFields(params, item, ['reportDefinitionId', 'triggerType', 'status', 'traceId']) &&
              (!params.get('requesterId') || params.get('requesterId') === item.requestedBy) &&
              withinRange(params, item.submittedAt)
          ),
          params
        );
      if (id === 'requesters') return keywordMatches(params, [owner.username, owner.displayName]) ? [owner] : [];
      const item = record(executions, (row) => row.id === id);
      if (method === 'GET' && !action) return item;
      if (method === 'POST' && action === 'cancel') {
        if (item.status === 'CANCELLED') return item;
        if (item.status !== 'RUNNING' && item.status !== 'QUEUED') throw new MockFailure('执行已结束', 409);
        running.delete(item.id);
        Object.assign(item, { status: 'CANCELLED', finishedAt: now(), versionNo: nextRevision(item.versionNo) });
        return item;
      }
    }
    if (kind === 'report-schedules')
      return pageOf(
        schedules.filter((row) => matchesFields(params, row, ['reportDefinitionId'])),
        params
      );
    if (kind === 'report-shares') {
      if (id === 'prototype-token') return viewer(record(snapshots, (row) => row.id === '1'));
      if (!/^demo-report-[0-9a-f-]{36}$/.test(id)) throw new MockFailure('分享链接不可用', 410);
      return readShare(id, { action, sub, page: params.toString() });
    }
    if (kind !== 'report-snapshots') return undefined;
    if (!id)
      return pageOf(
        snapshots
          .filter(
            (item) =>
              matchesFields(params, item, ['reportDefinitionId', 'reportVersionId', 'shared']) &&
              (!params.get('exportStatus') ||
                item.exports.some((value) => value.status === params.get('exportStatus'))) &&
              withinRange(params, item.createdAt)
          )
          .map((item) => ({ ...item, ...statusOf(item) })),
        params
      );
    const item = record(snapshots, (row) => row.id === id);
    if (method === 'GET' && (!action || action === 'viewer')) return viewer(item);
    if (action === 'slots' || action === 'regions') return pageRows(item, action, sub, params);
    if (action === 'shares') {
      if (method === 'GET')
        return pageOf(
          shares.filter((share) => share.snapshotId === id),
          params
        );
      if (command === 'revoke') {
        const share = record(shares, (entry) => entry.id === sub && entry.snapshotId === id);
        share.versionNo = advance(share.versionNo, body.expectedVersionNo);
        share.status = 'REVOKED';
        item.shared = shares.some((entry) => entry.snapshotId === id && entry.status === 'ACTIVE');
        return share;
      }
      if (method !== 'POST' || sub) return undefined;
      const createdAt = Date.now();
      const day = 86_400_000;
      const expiresAt = body.expiresAt == null ? createdAt + 7 * day : Date.parse(String(body.expiresAt));
      if (!(expiresAt > createdAt && expiresAt <= createdAt + 30 * day))
        throw new MockFailure('分享有效期须在 30 天以内');
      const shareId = next();
      const share: ReportSnapshotShareView = {
        id: shareId,
        snapshotId: id,
        shareCode: 'demo-' + shareId,
        status: 'ACTIVE',
        allowedViewType: body.allowedViewType === 'CUSTOM' ? 'CUSTOM' : 'WORKBOOK',
        allowExport: false,
        versionNo: '1',
        expiresAt: new Date(expiresAt).toISOString()
      };
      const token = sharing.publish(share.id, (query) => {
        if (share.status !== 'ACTIVE' || Date.parse(share.expiresAt) <= Date.now())
          throw new MockFailure('分享已失效', 410);
        if (query?.action === 'slots' || query?.action === 'regions')
          return pageRows(item, query.action, String(query.sub), new URLSearchParams(String(query.page)));
        return viewer(item);
      });
      item.shared = true;
      shares.unshift(share);
      return { ...share, token };
    }
    if (action === 'exports') {
      if (method === 'GET') return record(exports, (row) => row.id === sub && row.snapshotId === id);
      const exportId = next();
      const value: ReportExportView = {
        id: exportId,
        snapshotId: id,
        format: body.format as ReportExportView['format'],
        status: 'SUCCEEDED',
        fileCode: 'report-demo-' + exportId,
        asyncJobId: next(),
        createdAt: now(),
        finishedAt: now()
      };
      const version = resultVersion(item.reportDefinitionId, item.reportVersionId);
      files.add(value.fileCode!, item.reportCode + '-' + item.id + '.' + value.format.toLowerCase(), async () => {
        const { exportReport } = await import('./reportExport');
        return exportReport(value.format, version.definition, viewer(item));
      });
      item.exports.unshift(value);
      exports.unshift(value);
      return value;
    }
    return undefined;
  }
  function pageRows(item: Snapshot, action: string, key: string, params: URLSearchParams) {
    const slot = item.result.slotResults[decodeURIComponent(key)];
    const data =
      action === 'regions'
        ? item.result.regionResults[decodeURIComponent(key)]
        : slot?.type === 'TABLE'
          ? slot.value
          : null;
    return pageOf<unknown>(data?.rows ?? [], params);
  }
  function releaseDependencies(code: string, versionId: string) {
    const report = record(reports, (row) => row.code === code);
    const links = versionOf(report.id, versionId).definition.datasets.map((dataset) => ({
      resourceType: 'BI_DATASET_VERSION',
      version: dataset.datasetVersionId
    }));
    const query = pinnedQueries.get(versionId);
    if (query) links.push({ resourceType: 'EXCHANGE_QUERY_VERSION', version: query });
    return links;
  }

  // Publish from the immutable source version. An in-progress local draft belongs to its editor.
  function reportPublication(code: string, sourceId: string, reuseDependencies: boolean) {
    const report = record(reports, (item) => item.code === code);
    const source = versionOf(report.id, sourceId);
    const prior = report.currentPublishedVersionId ? versionOf(report.id, report.currentPublishedVersionId) : undefined;
    if (reuseDependencies && report.enabled && prior?.definitionContentDigest === source.definitionContentDigest)
      return;
    const previous = {
      enabled: report.enabled,
      archivedAt: report.archivedAt,
      currentPublishedVersionId: report.currentPublishedVersionId
    };
    function touch() {
      report.versionNo = nextRevision(report.versionNo);
      report.updatedAt = now();
    }
    return (resolve: ResolveVersion) => {
      const definition = structuredClone(source.definition);
      for (const dataset of definition.datasets) {
        dataset.datasetVersionId = resolve('BI_DATASET_VERSION', dataset.datasetVersionId);
      }
      const query = pinnedQueries.get(sourceId);
      const target = query && resolve('EXCHANGE_QUERY_VERSION', query);
      const published = version(report, definition, next(), true);
      if (target) pinnedQueries.set(published.id, target);
      if (prior) mark(prior, 'ARCHIVED');
      report.enabled = true;
      report.archivedAt = null;
      touch();
      return {
        versionId: published.id,
        restore() {
          mark(published, 'WITHDRAWN');
          if (prior) mark(prior, 'PUBLISHED');
          Object.assign(report, previous);
          touch();
        }
      };
    };
  }
  function releaseSources() {
    return reports.map(({ id, code, name, enabled, currentPublishedVersionId }) => ({
      id,
      code,
      label: name,
      head: { enabled, currentPublishedVersionId },
      versions: versions
        .filter((v) => v.reportDefinitionId === id && v.status === 'PUBLISHED')
        .map((v) => ({ id: v.id, label: name + ' · v' + v.revisionNo, revision: String(v.revisionNo) }))
    }));
  }
  return {
    handle,
    releaseSources,
    releaseDependencies,
    reportPublication,
    reportRoute,
    reserveReportVersion: next,
    sealReport,
    close: sharing.close
  };
}
