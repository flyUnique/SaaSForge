import { isInternalId } from '../utils/internalId';
import { requestJson } from './httpClient';

import { parseArtifactRef, type ArtifactRef } from './metadataReleaseApi';
import { parseMetadataOwner, parseNativeMetadataRevision, metadataOwnerIdentity, type MetadataOwner, type NativeMetadataRevision } from './metadataOwnerContract';

export type ApplicationResourceKey = { resourceType: string; resourceCode: string; owner: MetadataOwner };
export type ApplicationRuntimeField = 'ENABLED' | 'DEFAULT_NAVIGATION' | 'ACTIVE_INITIALIZATION_TEMPLATE' | 'AGENT_ALIASES' | 'CACHE_MODE'
  | 'CACHE_LOCAL_TTL_MILLIS' | 'CACHE_REDIS_TTL_MILLIS' | 'CACHE_NEGATIVE_TTL_MILLIS';
export type ApplicationRuntimeValue =
  | { kind: 'BOOLEAN'; value: boolean }
  | { kind: 'TEXT' | 'MILLISECONDS'; value: string }
  | { kind: 'ABSENT' | 'UNCHANGED' | 'UNAVAILABLE' };
export type ApplicationRuntimeImpact = {
  status: 'KNOWN' | 'NOT_APPLICABLE' | 'UNAVAILABLE';
  effects: Array<{ field: ApplicationRuntimeField; before: ApplicationRuntimeValue; proposed: ApplicationRuntimeValue }>;
};
export type ApplicationHead =
  | { kind: 'ABSENT'; key: ApplicationResourceKey }
  | { kind: 'EXISTING'; key: ApplicationResourceKey; resourceId: string; rowRevision: NativeMetadataRevision; stateJson: string; stateDigest: string }
  | { kind: 'SCOPED_ABSENT'; key: ApplicationResourceKey; scopeRevision: NativeMetadataRevision & { kind: 'STATE_DIGEST' }; stateJson: string; stateDigest: string }
  | { kind: 'NAMESPACE'; key: ApplicationResourceKey; revision: NativeMetadataRevision & { kind: 'STATE_DIGEST' }; stateJson: string; stateDigest: string };
export type ApplicationItem = ApplicationResourceKey & {
  installedVersionId?: string; action: 'PUBLISH' | 'PUBLISH_PINNED' | 'REPLACE' | 'REUSE' | 'REUSE_PINNED' | 'BLOCKED'; expectedHead: ApplicationHead;
  semanticDigest: string; dependenciesDigest: string; bindingDigest?: string; findings: ApplicationFinding[]; runtimeImpact: ApplicationRuntimeImpact;
};
export type ApplicationFinding = { code: string; resourceKey?: string; fieldPath: string };
export type ApplicationNativeVersion = {
  source: ArtifactRef; key: ApplicationResourceKey; resourceId: string; versionId?: string; revision: NativeMetadataRevision;
  contentDigest: string; dependenciesDigest: string; bindingDigest?: string;
};
export type ApplicationAppliedItem = { plan: ApplicationItem; before: ApplicationHead; after: ApplicationHead; nativeVersion: ApplicationNativeVersion };
export type ApplicationRevertItem = {
  applied: ApplicationAppliedItem; expectedCurrent: ApplicationHead; restoreTarget: ApplicationHead;
  restoredDependencies: Array<{ key: ApplicationResourceKey; resourceId: string; versionId?: string; revision: NativeMetadataRevision; contentDigest: string; requiresCurrent: boolean }>;
  withdrawsCurrent: boolean; restorationDigest: string; findings: ApplicationFinding[]; runtimeImpact: ApplicationRuntimeImpact;
};
export type ApplicationRouteVersion = { identity: MetadataOwner & { resourceType: string; resourceKey: string }; versionNo: string };
export type ApplicationPreviewView = {
  schemaVersion: 2; previewId: string; installationId: string; operation: 'APPLY' | 'REVERT'; revertsApplicationId?: string;
  digest: string; expiresAt: string; items: ApplicationItem[]; reverts: ApplicationRevertItem[]; routeVersions: ApplicationRouteVersion[];
};
export type ApplicationReceiptView = {
  applicationId: string; installationId: string; operation: 'APPLY' | 'REVERT'; revertsApplicationId?: string;
  requestDigest: string; appliedAt: string; appliedBy: string; reason: string; items: ApplicationAppliedItem[];
};
export type ApplicationHistoryEntry = {
  schemaVersion: 2; applicationId: string; installationId: string; operation: 'APPLY' | 'REVERT'; revertsApplicationId?: string;
  appliedAt: string; appliedBy: string; reason: string; current: ApplicationReceiptView;
};
export type ApplicationConfirmInput = { previewId: string; digest: string; idempotencyKey: string; reason: string; confirmedReplacements: ApplicationResourceKey[] };
export type ApplicationHistoryPage = { items: ApplicationHistoryEntry[]; total: string; pageNo: number; pageSize: number };
export function applicationResourceIdentity(key: ApplicationResourceKey): string {
  return JSON.stringify([key.resourceType, metadataOwnerIdentity(key.owner), key.resourceCode]);
}
const root = '/metadata-releases';

export async function previewMetadataApplication(installationId: string): Promise<ApplicationPreviewView> {
  const value = parsePreview(await requestJson<unknown>(`${root}/installations/${id(installationId)}/application-previews`, post({})));
  if (value.installationId !== installationId || value.operation !== 'APPLY') invalid();
  return value;
}
export async function applyMetadataApplication(installationId: string, input: ApplicationConfirmInput): Promise<ApplicationReceiptView> {
  const value = parseReceipt(await requestJson<unknown>(`${root}/installations/${id(installationId)}/applications`, post(command(input))));
  if (value.installationId !== installationId || value.operation !== 'APPLY') invalid();
  return value;
}
export async function listMetadataApplications(installationId: string, pageNo = 1, pageSize = 10, idempotencyKey?: string): Promise<ApplicationHistoryPage> {
  const query = new URLSearchParams({ pageNo: String(integer(pageNo, 1, 2147483647)), pageSize: String(integer(pageSize, 1, 100)) });
  if (idempotencyKey != null) query.set('idempotencyKey', text(idempotencyKey, 128));
  const raw = record(await requestJson<unknown>(`${root}/installations/${id(installationId)}/applications?${query.toString()}`));
  const items = array(raw.items).map(parseHistory);
  if (items.some((item) => item.installationId !== installationId)) invalid();
  return { items, total: decimal(raw.total), pageNo: integer(raw.pageNo, 1, 2147483647), pageSize: integer(raw.pageSize, 1, 100) };
}
export async function previewMetadataApplicationRevert(applicationId: string): Promise<ApplicationPreviewView> {
  const value = parsePreview(await requestJson<unknown>(`${root}/applications/${id(applicationId)}/revert-previews`, post({})));
  if (value.revertsApplicationId !== applicationId || value.operation !== 'REVERT') invalid();
  return value;
}
export async function revertMetadataApplication(applicationId: string, input: ApplicationConfirmInput): Promise<ApplicationReceiptView> {
  const value = parseReceipt(await requestJson<unknown>(`${root}/applications/${id(applicationId)}/reverts`, post(command(input))));
  if (value.revertsApplicationId !== applicationId || value.operation !== 'REVERT') invalid();
  return value;
}
function command(input: ApplicationConfirmInput): ApplicationConfirmInput {
  return { previewId: id(input.previewId), digest: digest(input.digest), idempotencyKey: text(input.idempotencyKey, 128),
    reason: text(input.reason, 1000), confirmedReplacements: array(input.confirmedReplacements).map(resourceKey) };
}
function parsePreview(value: unknown): ApplicationPreviewView {
  const raw = record(value);
  if (raw.schemaVersion !== 2) invalid();
  const context = operation(raw);
  const items = array(raw.items).map(item);
  const reverts = array(raw.reverts).map(revertItem);
  if (context.operation === 'APPLY' ? reverts.length !== 0 : items.length !== 0) invalid();
  return { schemaVersion: 2, previewId: id(raw.previewId), installationId: id(raw.installationId), ...context, digest: digest(raw.digest),
    expiresAt: timestamp(raw.expiresAt), items, reverts, routeVersions: array(raw.routeVersions).map((value) => {
      const row = closedRecord(value, ['identity', 'versionNo']);
      const identity = closedRecord(row.identity, ['scope', 'appId', 'tenantId', 'resourceType', 'resourceKey']);
      const owner = parseMetadataOwner({ scope: identity.scope, appId: identity.appId, tenantId: identity.tenantId });
      return { identity: { ...owner, resourceType: text(identity.resourceType, 100), resourceKey: text(identity.resourceKey, 200) }, versionNo: decimal(row.versionNo) };
    }) };
}
function parseReceipt(value: unknown): ApplicationReceiptView {
  const raw = record(value);
  return { applicationId: id(raw.applicationId), installationId: id(raw.installationId), ...operation(raw),
    requestDigest: digest(raw.requestDigest), appliedAt: timestamp(raw.appliedAt), appliedBy: id(raw.appliedBy), reason: text(raw.reason),
    items: array(raw.items).map(appliedItem) };
}
function parseHistory(value: unknown): ApplicationHistoryEntry {
  const raw = record(value);
  if (raw.schemaVersion !== 2 || 'executable' in raw || 'historicalSnapshot' in raw) invalid();
  const entry = { schemaVersion: 2 as const, applicationId: id(raw.applicationId), installationId: id(raw.installationId), ...operation(raw),
    appliedAt: timestamp(raw.appliedAt), appliedBy: id(raw.appliedBy), reason: text(raw.reason), current: parseReceipt(raw.current) };
  if ((entry.current.applicationId !== entry.applicationId || entry.current.installationId !== entry.installationId
      || entry.current.operation !== entry.operation || entry.current.revertsApplicationId !== entry.revertsApplicationId
      || entry.current.appliedAt !== entry.appliedAt || entry.current.appliedBy !== entry.appliedBy || entry.current.reason !== entry.reason)) invalid();
  return entry;
}
function operation(raw: Record<string, unknown>) {
  const operation = choice(raw.operation, ['APPLY', 'REVERT'] as const);
  const revertsApplicationId = optional(raw.revertsApplicationId, id);
  if ((operation === 'REVERT') !== Boolean(revertsApplicationId)) invalid();
  return { operation, revertsApplicationId };
}
function resourceKey(value: unknown): ApplicationResourceKey {
  const raw = record(value);
  const resourceType = text(raw.resourceType, 128);
  if (!/^[A-Z][A-Z0-9_]{0,127}$/.test(resourceType)) invalid();
  return { resourceType, resourceCode: text(raw.resourceCode, 256), owner: parseMetadataOwner(raw.owner) };
}
function sameKey(left: ApplicationResourceKey, right: ApplicationResourceKey) {
  if (applicationResourceIdentity(left) !== applicationResourceIdentity(right)) invalid();
}
function findings(value: unknown): ApplicationFinding[] {
  return array(value).map((value) => {
    const issue = record(value); return { code: text(issue.code), resourceKey: optional(issue.resourceKey, text), fieldPath: text(issue.fieldPath) };
  });
}
function item(value: unknown): ApplicationItem {
  const raw = record(value); const key = resourceKey(raw); const expectedHead = head(raw.expectedHead); sameKey(key, expectedHead.key);
  return { ...key, installedVersionId: optional(raw.installedVersionId, id),
    action: choice(raw.action, ['PUBLISH', 'PUBLISH_PINNED', 'REPLACE', 'REUSE', 'REUSE_PINNED', 'BLOCKED'] as const),
    expectedHead, semanticDigest: digest(raw.semanticDigest), dependenciesDigest: digest(raw.dependenciesDigest),
    bindingDigest: optional(raw.bindingDigest, digest), findings: findings(raw.findings), runtimeImpact: runtimeImpact(raw.runtimeImpact) };
}
function runtimeImpact(value: unknown): ApplicationRuntimeImpact {
  const raw = closedRecord(value, ['status', 'effects']);
  const status = choice(raw.status, ['KNOWN', 'NOT_APPLICABLE', 'UNAVAILABLE'] as const);
  const effects = array(raw.effects).map((value) => {
    const effect = closedRecord(value, ['field', 'before', 'proposed']);
    const field = choice(effect.field, ['ENABLED', 'DEFAULT_NAVIGATION', 'ACTIVE_INITIALIZATION_TEMPLATE', 'AGENT_ALIASES', 'CACHE_MODE',
      'CACHE_LOCAL_TTL_MILLIS', 'CACHE_REDIS_TTL_MILLIS', 'CACHE_NEGATIVE_TTL_MILLIS'] as const);
    const before = runtimeValue(effect.before); const proposed = runtimeValue(effect.proposed);
    if (field === 'AGENT_ALIASES') {
      if (before.kind !== 'UNAVAILABLE' || proposed.kind !== 'UNCHANGED') invalid();
    } else {
      const expected = field === 'ENABLED' || field === 'DEFAULT_NAVIGATION' ? 'BOOLEAN'
        : field === 'CACHE_MODE' || field === 'ACTIVE_INITIALIZATION_TEMPLATE' ? 'TEXT' : 'MILLISECONDS';
      if ([before, proposed].some((item) => item.kind !== expected && item.kind !== 'ABSENT' && item.kind !== 'UNAVAILABLE')) invalid();
      if (field === 'ACTIVE_INITIALIZATION_TEMPLATE' && [before, proposed].some((item) => item.kind === 'TEXT' && item.value.length > 120)) invalid();
    }
    return { field, before, proposed };
  });
  if ((status === 'KNOWN') !== (effects.length > 0) || new Set(effects.map((effect) => effect.field)).size !== effects.length) invalid();
  return { status, effects };
}
function runtimeValue(value: unknown): ApplicationRuntimeValue {
  const raw = record(value);
  const kind = choice(raw.kind, ['BOOLEAN', 'TEXT', 'MILLISECONDS', 'ABSENT', 'UNCHANGED', 'UNAVAILABLE'] as const);
  closedRecord(raw, kind === 'ABSENT' || kind === 'UNCHANGED' || kind === 'UNAVAILABLE' ? ['kind'] : ['kind', 'value']);
  if (kind === 'BOOLEAN') return { kind, value: bool(raw.value) };
  if (kind === 'MILLISECONDS') return { kind, value: decimal(raw.value) };
  if (kind === 'TEXT') {
    if (typeof raw.value !== 'string' || !raw.value.trim() || raw.value.length > 128) invalid();
    return { kind, value: raw.value };
  }
  return { kind };
}
function head(value: unknown): ApplicationHead {
  const raw = record(value); const key = resourceKey(raw.key);
  const kind = choice(raw.kind, ['ABSENT', 'EXISTING', 'SCOPED_ABSENT', 'NAMESPACE'] as const);
  if (kind === 'ABSENT') return { kind, key };
  const stateJson = state(raw.stateJson); const stateDigest = digest(raw.stateDigest);
  if (kind === 'EXISTING') return { kind, key, resourceId: id(raw.resourceId), rowRevision: parseNativeMetadataRevision(raw.rowRevision), stateJson, stateDigest };
  const revision = parseNativeMetadataRevision(kind === 'NAMESPACE' ? raw.revision : raw.scopeRevision);
  if (revision.kind !== 'STATE_DIGEST') invalid();
  const scopedRevision = { kind: 'STATE_DIGEST' as const, value: revision.value };
  return kind === 'NAMESPACE' ? { kind, key, revision: scopedRevision, stateJson, stateDigest } : { kind, key, scopeRevision: scopedRevision, stateJson, stateDigest };
}
function nativeVersion(value: unknown): ApplicationNativeVersion {
  const raw = record(value); const key = resourceKey(raw.key); const source = parseArtifactRef(raw.source);
  if (source.key.resourceType !== key.resourceType || source.key.resourceCode !== key.resourceCode || source.key.metadataScope !== key.owner.scope) invalid();
  return { source, key, resourceId: id(raw.resourceId), versionId: optional(raw.versionId, id), revision: parseNativeMetadataRevision(raw.revision),
    contentDigest: digest(raw.contentDigest), dependenciesDigest: digest(raw.dependenciesDigest), bindingDigest: optional(raw.bindingDigest, digest) };
}
function appliedItem(value: unknown): ApplicationAppliedItem {
  const raw = record(value); const plan = item(raw.plan); const before = head(raw.before); const after = head(raw.after); const version = nativeVersion(raw.nativeVersion);
  [before.key, after.key, version.key].forEach((key) => sameKey(plan, key));
  return { plan, before, after, nativeVersion: version };
}
function revertItem(value: unknown): ApplicationRevertItem {
  const raw = record(value); const applied = appliedItem(raw.applied); const expectedCurrent = head(raw.expectedCurrent); const restoreTarget = head(raw.restoreTarget);
  [expectedCurrent.key, restoreTarget.key].forEach((key) => sameKey(applied.plan, key));
  return { applied, expectedCurrent, restoreTarget, withdrawsCurrent: bool(raw.withdrawsCurrent), restorationDigest: digest(raw.restorationDigest), findings: findings(raw.findings),
    runtimeImpact: runtimeImpact(raw.runtimeImpact),
    restoredDependencies: array(raw.restoredDependencies).map((value) => {
      const dependency = record(value); return { key: resourceKey(dependency.key), resourceId: id(dependency.resourceId), versionId: optional(dependency.versionId, id),
        revision: parseNativeMetadataRevision(dependency.revision), contentDigest: digest(dependency.contentDigest), requiresCurrent: bool(dependency.requiresCurrent) };
    }) };
}
function bool(value: unknown): boolean { if (typeof value !== 'boolean') invalid(); return value; }
function state(value: unknown, maximumBytes = 65536): string {
  if (typeof value !== 'string' || new TextEncoder().encode(value).length > maximumBytes) invalid();
  try { record(JSON.parse(value)); } catch { invalid(); }
  return value;
}
function post(body: unknown): RequestInit { return { method: 'POST', body: JSON.stringify(body) }; }
function optional<T>(value: unknown, parse: (value: unknown) => T): T | undefined { return value == null ? undefined : parse(value); }
function record(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) invalid(); return value as Record<string, unknown>;
}
function closedRecord(value: unknown, fields: string[]): Record<string, unknown> {
  const raw = record(value);
  if (Object.keys(raw).length !== fields.length || fields.some((field) => !Object.prototype.hasOwnProperty.call(raw, field))) invalid();
  return raw;
}
function array(value: unknown): unknown[] { if (!Array.isArray(value) || value.length > 1000) invalid(); return value; }
function text(value: unknown, max = 2000): string { if (typeof value !== 'string' || !value.trim() || value.length > max) invalid(); return value.trim(); }
function id(value: unknown): string { const result = decimal(value); if (result === '0') invalid(); return result; }
function decimal(value: unknown): string {
  if (value !== '0' && !isInternalId(value)) invalid(); return value;
}
function digest(value: unknown): string { if (typeof value !== 'string' || !/^[a-f0-9]{64}$/.test(value)) invalid(); return value; }
function timestamp(value: unknown): string { const result = text(value); if (!Number.isFinite(Date.parse(result))) invalid(); return result; }
function choice<T extends string>(value: unknown, options: readonly T[]): T { if (typeof value !== 'string' || !options.includes(value as T)) invalid(); return value as T; }
function integer(value: unknown, min: number, max: number): number { if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < min || value > max) invalid(); return value; }
function invalid(): never { throw new Error('正式应用响应或请求无效'); }
