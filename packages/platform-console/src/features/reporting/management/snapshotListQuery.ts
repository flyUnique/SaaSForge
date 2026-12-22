import { internalId } from '../../../shared/api/strictValues';
import { parseIsoInstant } from '../../../shared/utils/dateTime';
import type { ReportListQuery } from '../../../entities/reporting/definitionTypes';
import { DEFAULT_PAGE_QUERY, MAX_PAGE_SIZE } from '../../../shared/api/pageTypes';
import type { ReportExecutionListQuery, ReportScheduleListQuery, ReportSnapshotListQuery } from '../../../shared/api/reportingApi';

import { executionStatuses, exportStatusLabels, triggerLabels } from './reportPresentation';

export const reportsListPath = '/platform/reports';

const filterKeys = ['reportDefinitionId', 'reportVersionId', 'shared', 'exportStatus', 'createdFrom', 'createdTo'] as const;
const exportStatuses = Object.keys(exportStatusLabels);

function positiveNumber(value: string | null, fallback: number, maximum = Number.MAX_SAFE_INTEGER) {
  if (!value || !/^[1-9]\d*$/.test(value)) return fallback;
  const number = Number(value);
  return Number.isSafeInteger(number) && number > 0 && number <= maximum ? number : fallback;
}

function readId(value: string | null) {
  if (!value) return undefined;
  try { return internalId(value); } catch { return undefined; }
}

function readDate(value: string | null) {
  return value && parseIsoInstant(value) ? value : undefined;
}

export function readSnapshotListQuery(params: URLSearchParams): ReportSnapshotListQuery {
  const shared = params.get('snapshotShared');
  const reportDefinitionId = readId(params.get('snapshotReportDefinitionId'));
  return {
    ...pagination(params, 'snapshot'),
    reportDefinitionId,
    reportVersionId: reportDefinitionId ? readId(params.get('snapshotReportVersionId')) : undefined,
    shared: shared === 'true' ? true : shared === 'false' ? false : undefined,
    exportStatus: exportStatuses.find((status) => status === params.get('snapshotExportStatus')),
    createdFrom: readDate(params.get('snapshotCreatedFrom')),
    createdTo: readDate(params.get('snapshotCreatedTo'))
  };
}

export function writeSnapshotListQuery(params: URLSearchParams, query: ReportSnapshotListQuery) {
  writeQuery(params, 'snapshot', query, filterKeys);
}

function pagination(params: URLSearchParams, prefix: string) {
  return {
    pageNo: positiveNumber(params.get(prefix + 'PageNo'), DEFAULT_PAGE_QUERY.pageNo),
    pageSize: positiveNumber(params.get(prefix + 'PageSize'), DEFAULT_PAGE_QUERY.pageSize, MAX_PAGE_SIZE)
  };
}

export function readResourceQuery(params: URLSearchParams): ReportListQuery {
  const enabled = params.get('resourceEnabled');
  return {
    ...pagination(params, 'resource'),
    keyword: params.get('resourceKeyword')?.trim() || undefined,
    enabled: enabled === 'true' ? true : enabled === 'false' ? false : undefined
  };
}

export function readExecutionQuery(params: URLSearchParams): ReportExecutionListQuery {
  return {
    ...pagination(params, 'execution'),
    reportDefinitionId: readId(params.get('executionReportDefinitionId')),
    requesterId: readId(params.get('executionRequesterId')),
    status: Object.keys(executionStatuses).find(status => status === params.get('executionStatus')),
    triggerType: Object.keys(triggerLabels).find(trigger => trigger === params.get('executionTriggerType')),
    traceId: params.get('executionTraceId')?.trim() || undefined,
    createdFrom: readDate(params.get('executionCreatedFrom')),
    createdTo: readDate(params.get('executionCreatedTo'))
  };
}

export function readScheduleQuery(params: URLSearchParams): ReportScheduleListQuery {
  return {
    ...pagination(params, 'schedule'),
    reportDefinitionId: readId(params.get('scheduleReportDefinitionId'))
  };
}

export function writeResourceQuery(params: URLSearchParams, query: ReportListQuery) {
  writeQuery(params, 'resource', query, ['keyword', 'enabled']);
}

export function writeExecutionQuery(params: URLSearchParams, query: ReportExecutionListQuery) {
  writeQuery(params, 'execution', query,
    ['reportDefinitionId', 'requesterId', 'status', 'triggerType', 'traceId', 'createdFrom', 'createdTo']);
}

export function writeScheduleQuery(params: URLSearchParams, query: ReportScheduleListQuery) {
  writeQuery(params, 'schedule', query, ['reportDefinitionId']);
}

function writeQuery<Q extends { pageNo: number; pageSize: number }>(
  params: URLSearchParams, prefix: string, query: Q, fields: readonly (keyof Q & string)[]
) {
  for (const key of [...fields, 'pageNo', 'pageSize'] as const) {
    const name = prefix + key[0].toUpperCase() + key.slice(1);
    const value = query[key];
    if (value === undefined || value === '' || (key === 'pageNo' && value === DEFAULT_PAGE_QUERY.pageNo)
      || (key === 'pageSize' && value === DEFAULT_PAGE_QUERY.pageSize)) {
      params.delete(name);
    } else {
      params.set(name, String(value));
    }
  }
}
