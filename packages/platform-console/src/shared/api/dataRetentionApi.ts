import { internalId as id } from './strictValues';
import { requestJson } from './httpClient';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageQuery } from './pageTypes';
import { MAX_PAGE_SIZE } from './pageTypes';
import { parseIsoDurationNanoseconds } from '../utils/isoDuration';

export type RetentionStage = {
  targetCode: string;
  order: number;
  action: 'DELETE';
  defaultAge: string;
  minimumAge: string;
  recordDeadline: boolean;
};
export type RetentionTarget = {
  targetCode: string;
  resourceScope: 'APP' | 'TENANT' | 'PLATFORM';
  holdsSupported:boolean;
  stages: RetentionStage[];
};
export type RetentionHold = {
  id: string;
  appId: string;
  tenantId: string;
  targetCode: string;
  resourceId?: string;
  reason: string;
  status: 'ACTIVE' | 'RELEASED';
  holdUntil?: string;
  createdBy: string;
  createdAt: string;
  releasedBy?: string;
  releasedAt?: string;
  versionNo: string;
};
export type CreateRetentionHold = {
  tenantId: string;
  targetCode: string;
  resourceId?: string;
  reason: string;
  holdUntil?: string;
};
export type RetentionHoldQuery = PageQuery & { tenantId: string; targetCode?: string; status?: RetentionHold['status'] };

export async function listRetentionTargets(query: PageQuery) {
  return parsePageResult(await requestJson<unknown>(`/data-retention/targets?${toPageQuerySearchParams(query)}`), parseTarget);
}
/** A reference selector needs the full registered catalog, independently of the visible table page. */
export async function listRetentionTargetCatalog(): Promise<RetentionTarget[]> {
  const targets: RetentionTarget[] = [];
  const codes = new Set<string>();
  for (let pageNo = 1; ; pageNo += 1) {
    const page = await listRetentionTargets({ pageNo, pageSize: MAX_PAGE_SIZE });
    if (page.pageNo !== pageNo || page.pageSize !== MAX_PAGE_SIZE || (page.hasNext && !page.items.length)) throw new Error('Invalid retention catalog page');
    for (const target of page.items) {
      if (codes.has(target.targetCode)) throw new Error('Repeated retention catalog target');
      codes.add(target.targetCode); targets.push(target);
    }
    if (targets.length > page.total || (page.hasNext && pageNo >= page.totalPages)) throw new Error('Invalid retention catalog total');
    if (!page.hasNext) {
      if (targets.length !== page.total) throw new Error('Incomplete retention catalog');
      return targets;
    }
  }
}
export async function listRetentionHolds(query: RetentionHoldQuery) {
  const params = toPageQuerySearchParams(query);
  params.set('tenantId', id(query.tenantId));
  if (query.targetCode?.trim()) params.set('targetCode', query.targetCode.trim());
  if (query.status) params.set('status', choice(query.status, ['ACTIVE', 'RELEASED']));
  return parsePageResult(await requestJson<unknown>(`/data-retention/holds?${params}`), parseHold);
}
export async function createRetentionHold(payload: CreateRetentionHold) {
  const reason = text(payload.reason).trim();
  if (reason.length > 500) throw new Error('保留原因不能超过 500 字');
  const body: CreateRetentionHold = { tenantId: id(payload.tenantId), targetCode: text(payload.targetCode), reason };
  if (payload.resourceId) body.resourceId = id(payload.resourceId);
  if (payload.holdUntil) body.holdUntil = date(payload.holdUntil);
  return parseHold(await requestJson<unknown>('/data-retention/holds', { method: 'POST', body: JSON.stringify(body) }));
}
export async function releaseRetentionHold(holdId: string) {
  return parseHold(await requestJson<unknown>(`/data-retention/holds/${encodeURIComponent(id(holdId))}/release`, { method: 'POST' }));
}
export async function startRetentionRun(payload: { dryRun: boolean; targetCodes: string[] }) {
  if (typeof payload.dryRun !== 'boolean' || !Array.isArray(payload.targetCodes) || !payload.targetCodes.length) throw new Error('必须显式选择保留目标');
  const body = { dryRun: payload.dryRun, targetCodes: [...new Set(payload.targetCodes.map(text))] };
  const raw = object(await requestJson<unknown>('/data-retention/runs', { method: 'POST', body: JSON.stringify(body) }));
  return { jobId: id(raw.jobId) };
}
function parseTarget(value: unknown): RetentionTarget {
  const raw = object(value);
  if (!Array.isArray(raw.stages) || raw.stages.length === 0) throw new Error('Invalid retention stages');
  const stages = raw.stages.map(parseStage);
  if (new Set(stages.map(stage => stage.targetCode)).size !== stages.length) throw new Error('Duplicate retention stage');
  if(typeof raw.holdsSupported!=='boolean')throw Error('Invalid hold capability');
  return { targetCode:text(raw.targetCode),resourceScope:choice(raw.resourceScope,['APP','TENANT','PLATFORM']),holdsSupported:raw.holdsSupported,stages };
}
function parseStage(value: unknown): RetentionStage {
  const raw = object(value);
  if (typeof raw.order !== 'number' || !Number.isSafeInteger(raw.order) || typeof raw.recordDeadline !== 'boolean') throw new Error('Invalid retention stage');
  return { targetCode: text(raw.targetCode), order: raw.order, action: choice(raw.action, ['DELETE']), defaultAge: duration(raw.defaultAge), minimumAge: duration(raw.minimumAge), recordDeadline: raw.recordDeadline };
}
function parseHold(value: unknown): RetentionHold {
  const raw = object(value);
  return {
    id: id(raw.id), appId: id(raw.appId), tenantId: id(raw.tenantId), targetCode: text(raw.targetCode),
    resourceId: optional(raw.resourceId, id), reason: text(raw.reason), status: choice(raw.status, ['ACTIVE', 'RELEASED']),
    holdUntil: optional(raw.holdUntil, date), createdBy: id(raw.createdBy), createdAt: date(raw.createdAt),
    releasedBy: optional(raw.releasedBy, id), releasedAt: optional(raw.releasedAt, date), versionNo: decimal(raw.versionNo)
  };
}
function object(value: unknown) {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw new Error('Invalid retention response');
  return value as Record<string, unknown>;
}
function text(value: unknown) {
  if (typeof value !== 'string' || !value.trim()) throw new Error('Invalid retention text');
  return value;
}
function decimal(value: unknown) {
  if (typeof value !== 'string' || !/^(0|[1-9]\d*)$/.test(value)) throw new Error('Invalid retention ID');
  return value;
}

function date(value: unknown) {
  const result = text(value);
  if (!Number.isFinite(Date.parse(result))) throw new Error('Invalid retention date');
  return result;
}
function duration(value: unknown) {
  const result = text(value);
  if (parseIsoDurationNanoseconds(result) === undefined) throw new Error('Invalid retention duration');
  return result;
}
function choice<T extends string>(value: unknown, choices: T[]): T {
  if (typeof value !== 'string' || !choices.includes(value as T)) throw new Error('Invalid retention enum');
  return value as T;
}
function optional<T>(value: unknown, parser: (value: unknown) => T) { return value == null ? undefined : parser(value); }
