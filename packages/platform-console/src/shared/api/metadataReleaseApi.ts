import { id as wireId, long as wireCount } from './wire';
import { parseRouteIdentity, parseRouteReference } from './metadataRoutingApi';
import type { RouteIdentity, RouteVersionReference } from '../../entities/metadata-change/routingTypes';
import type { AsyncJobStatus } from '../../entities/async-job/types';
import { parseEnvironmentBindingValue, type EnvironmentBindingValue } from './metadataBindingContract';
import { requestJson } from './httpClient';
import { getAuthSessionVersion } from './authSessionStorage';

export type ApiId = string;
export type InstallationState = 'RECEIVED' | 'PREFLIGHTING' | 'BINDING_REQUIRED'
  | 'READY_TO_INSTALL' | 'INSTALLING' | 'CHECK_REQUIRED' | 'APPROVAL_REQUIRED' | 'PREVIEW_REQUIRED' | 'READY' | 'BLOCKED' | 'FAILED';

export type ArtifactKey = {
  resourceType: string;
  metadataScope: 'APP' | 'TENANT' | 'GLOBAL';
  tenantCode?: string;
  appCode?: string;
  resourceCode: string;
};

export type ReleaseResourceType = {
  resourceType: string;
  localResourceType: string;
  scopes: Array<'APP' | 'TENANT' | 'GLOBAL'>;
  portableSchemaVersion: number;
  contractVersion: string;
  preparationMode: 'PORTABLE_MATERIAL' | 'NATIVE_CANDIDATE';
  rollbackMode: 'NATIVE_GUARDED' | 'NOT_SUPPORTED';
};

export type ReleaseRootInput = ArtifactKey & {
  localVersionId: ApiId;
  originDomain: string;
};

export type ReleaseSourceResource = {
  id: ApiId; code: string; label: string; metadataScope: ArtifactKey['metadataScope']; tenantCode?: string;
};
export type ReleaseSourceVersion = { id: ApiId; label: string; lifecycle: string | null; exportable: boolean };

function parseSourceResource(value: unknown): ReleaseSourceResource {
  const item = record(value);
  const metadataScope = item.metadataScope;
  if (metadataScope !== 'APP' && metadataScope !== 'TENANT' && metadataScope !== 'GLOBAL') invalid();
  const tenantCode = item.tenantCode == null ? undefined : requiredText(stringValue(item.tenantCode));
  if ((metadataScope === 'TENANT') !== Boolean(tenantCode)) invalid();
  return { id: apiId(item.id), code: requiredText(stringValue(item.code)), label: requiredText(stringValue(item.label)), metadataScope, ...(tenantCode ? { tenantCode } : {}) };
}
function parseSourceVersion(value: unknown): ReleaseSourceVersion {
  const item = record(value);
  return { id: apiId(item.id), label: requiredText(stringValue(item.label)), lifecycle: item.lifecycle == null ? null : stringValue(item.lifecycle),
    exportable: booleanValue(item.exportable) };
}
export async function listReleaseResources(resourceType: string, scope: ArtifactKey['metadataScope'], pageNo: number, keyword?: string, signal?: AbortSignal): Promise<ReleaseListPage<ReleaseSourceResource>> {
  const raw = await requestJson<unknown>(`/metadata-releases/resources${pageQuery(pageNo, 20)}&resourceType=${encodeURIComponent(requiredText(resourceType))}&metadataScope=${scope}${keyword ? `&keyword=${encodeURIComponent(keyword)}` : ''}`, { signal });
  const page = parseListPage(raw, parseSourceResource);
  if (page.items.some((item) => item.metadataScope !== scope)) invalid();
  return page;
}
export async function listReleaseSourceVersions(type: string, resource: ReleaseSourceResource, pageNo: number, signal?: AbortSignal): Promise<ReleaseListPage<ReleaseSourceVersion>> {
  return parseListPage(await requestJson<unknown>(`/metadata-releases/resources/${encodeURIComponent(type)}/${encodeURIComponent(resource.code)}/versions${pageQuery(pageNo, 20)}&metadataScope=${resource.metadataScope}`, { signal }), parseSourceVersion);
}
export async function getReleaseSourceVersion(type: string, resource: ReleaseSourceResource, versionId: ApiId, signal?: AbortSignal): Promise<ReleaseSourceVersion> {
  const version = parseSourceVersion(await requestJson<unknown>(`/metadata-releases/resources/${encodeURIComponent(type)}/${encodeURIComponent(resource.code)}/versions/${pathId(versionId)}?metadataScope=${resource.metadataScope}`, { signal }));
  if (version.id !== versionId) invalid();
  return version;
}

export type ArtifactRef = {
  key: ArtifactKey;
  originDomain: string;
  version: string;
  portableDigest: string;
};

export type PortableArtifact = {
  ref: ArtifactRef;
  schemaVersion: number;
  payloadJson: string;
  dependencies: ArtifactRef[];
  environmentRequirements: Array<{
    logicalKey: string;
    kind: string;
    contractJson: string;
    contractDigest: string;
  }>;
  capabilities: Array<{
    kind: string;
    code: string;
    contractVersion: string;
    contractDigest: string;
  }>;
};

export type ReleaseBundleView = {
  bundleId: ApiId;
  bundle: {
    schemaVersion: number;
    originBundleKey: string;
    roots: ArtifactRef[];
    artifacts: PortableArtifact[];
    bundleDigest: string;
  };
};

export type ReleaseBundleHistoryItem = {
  bundleId: ApiId;
  roots: ArtifactRef[];
  bundleDigest: string;
  artifactCount: number;
  createdAt: string;
  pushCount: string;
  receivedCount: string;
};

export type ReleaseBundleHistoryPage = {
  items: ReleaseBundleHistoryItem[];
  nextBeforeId: ApiId | null;
};

export type ReleaseListPage<T> = {
  items: T[];
  total: number;
  pageNo: number;
  pageSize: number;
  totalPages: number;
  hasNext: boolean;
};

export type PromotionReceipt = {
  targetEnvironmentId: string;
  installationId: ApiId;
  state: InstallationState;
};

export type ReleaseTargetView = {
  targetId: ApiId;
  targetCode: string;
  targetEnvironmentId: string;
  targetAppCode: string;
  serviceBaseUrl: string;
  status: string;
  versionNo: string;
  credential?: { credentialId: ApiId; name: string; materialVersion: string };
};

export type CreateReleaseTargetInput = {
  targetCode: string;
  targetEnvironmentId: string;
  serviceBaseUrl: string;
  credentialId: ApiId;
};

const publicationStatuses = ['NOT_INSTALLED', 'INSTALLED', 'PENDING_APPLICATION', 'PENDING_ACTIVATION',
  'ROUTE_ACTIVE', 'PAUSED', 'STABLE_BASELINE', 'ROLLED_BACK',
  'SUPERSEDED', 'FORMAL_APPLIED', 'FORMAL_REVERTED'] as const;
export type PublicationStatus = typeof publicationStatuses[number];
export type ReleaseRootView = { resourceType: ArtifactKey['resourceType']; resourceCode: string; originDomain: string; version: string };

export type InstallationView = {
  installationId: ApiId;
  bundleId: ApiId;
  state: InstallationState;
  planRevision: string;
  planDigest?: string;
  bindingSetDigest: string;
  contentDigest: string;
  versionNo: string;
  roots?: ReleaseRootView[];
  publicationStatus?: PublicationStatus;
  pendingPublicationRevision?: boolean;
};

export type EnvironmentDependencyView = { logicalKey: string; kind: string; sourceResourceCode?: string };

export type ActivationContextView = { installation: InstallationView; releaseCompleted: boolean; roots: ReleaseRootView[];
  environmentRequirements: EnvironmentDependencyView[]; routes: Array<{identity:RouteIdentity;candidate:RouteVersionReference|null}> };

export type ValidationIssue = { code: string; resourceKey: string; fieldPath: string };
export type PreflightView = {
  state: InstallationState;
  planRevision: string;
  planDigest: string;
  validationReport: { issues: ValidationIssue[]; evidenceDigest: string };
};

export type EnvironmentBindingInput = {
  logicalKey: string;
  value: EnvironmentBindingValue;
  expectedRevision: string;
};

export type EnvironmentBindingView = {
  installationId: ApiId;
  newVariant: boolean;
  bindingId: ApiId;
  revision: string;
  logicalKey: string;
  value: EnvironmentBindingValue;
  targetConfigRevision: string;
  targetEvidenceDigest: string;
  bindingDigest: string;
};
export type EnvironmentBindingCandidate = { value: EnvironmentBindingValue; label: string; targetConfigRevision: string };
export type EnvironmentBindingCandidatePage = { items: EnvironmentBindingCandidate[]; nextOffset: number | null };

export type InstallJobView = { jobId: ApiId; installationId: ApiId; status: AsyncJobStatus };

export async function listReleaseResourceTypes(signal?: AbortSignal): Promise<ReleaseResourceType[]> {
  const raw = await requestJson<unknown>('/metadata-releases/resource-types', { signal });
  const seen = new Set<string>();
  return array(raw).map((value) => {
    const item = record(value);
    const resourceType = stringValue(item.resourceType);
    const localResourceType = stringValue(item.localResourceType);
    const contractVersion = stringValue(item.contractVersion);
    if (!resourceType.trim() || !localResourceType.trim() || !contractVersion.trim() || seen.has(resourceType)) invalid();
    seen.add(resourceType);
    const scopes = array(item.scopes);
    if (!scopes.length || scopes.some((scope) => !['APP', 'TENANT', 'GLOBAL'].includes(String(scope)))
      || new Set(scopes).size !== scopes.length) invalid();
    if (!Number.isSafeInteger(item.portableSchemaVersion) || Number(item.portableSchemaVersion) < 1) invalid();
    if (item.preparationMode !== 'PORTABLE_MATERIAL' && item.preparationMode !== 'NATIVE_CANDIDATE') invalid();
    if (item.rollbackMode !== 'NATIVE_GUARDED' && item.rollbackMode !== 'NOT_SUPPORTED') invalid();
    return { resourceType, localResourceType, contractVersion, scopes: scopes as ReleaseResourceType['scopes'],
      portableSchemaVersion: item.portableSchemaVersion as number,
      preparationMode: item.preparationMode, rollbackMode: item.rollbackMode };
  });
}

export async function createReportBundle(input: {
  reportCode: string;
  reportVersionId: ApiId;
  appCode: string;
  originDomain: string;
}): Promise<ReleaseBundleView> {
  return createReleaseBundle([{
      resourceType: 'REPORT_VERSION',
      metadataScope: 'APP',
      appCode: requiredText(input.appCode),
      resourceCode: requiredText(input.reportCode),
      localVersionId: apiId(input.reportVersionId),
      originDomain: requiredText(input.originDomain)
  }]);
}

export async function createReleaseBundle(roots: ReleaseRootInput[]): Promise<ReleaseBundleView> {
  if (roots.length === 0) invalid();
  if (roots.length > 1000) invalid();
  const normalizedRoots = roots.map((root) => ({
    ...parseArtifactKey(root), localVersionId: apiId(root.localVersionId), originDomain: requiredText(root.originDomain)
  }));
  return parseBundleView(await requestJson<unknown>(
    '/metadata-releases/bundles', json('POST', { roots: normalizedRoots })
  ));
}

export async function getReleaseBundle(bundleId: ApiId, signal?: AbortSignal): Promise<ReleaseBundleView> {
  return parseBundleView(await requestJson<unknown>(`/metadata-releases/bundles/${pathId(bundleId)}`, { signal }));
}

export async function listReleaseBundles(beforeId?: ApiId): Promise<ReleaseBundleHistoryPage> {
  const query = beforeId ? `?limit=20&beforeId=${pathId(beforeId)}` : '?limit=20';
  const raw = record(await requestJson<unknown>(`/metadata-releases/bundles${query}`));
  return {
    items: array(raw.items).map((item) => {
      const row = record(item);
      return {
        bundleId: apiId(row.bundleId), roots: array(row.roots).map(parseArtifactRef),
        bundleDigest: digest(row.bundleDigest), artifactCount: nonNegativeInteger(rawNumber(row.artifactCount)),
        createdAt: stringValue(row.createdAt), pushCount: decimalCount(row.pushCount),
        receivedCount: decimalCount(row.receivedCount)
      };
    }),
    nextBeforeId: raw.nextBeforeId == null ? null : apiId(raw.nextBeforeId)
  };
}

export async function listReleaseTargets(pageNo = 1, pageSize = 20, signal?: AbortSignal): Promise<ReleaseListPage<ReleaseTargetView>> {
  const raw = await requestJson<unknown>(`/metadata-releases/targets${pageQuery(pageNo, pageSize)}`, { signal });
  return parseListPage(raw, parseTarget);
}

export async function createReleaseTarget(input: CreateReleaseTargetInput): Promise<ReleaseTargetView> {
  return parseTarget(await requestJson<unknown>(
    '/metadata-releases/targets', json('POST', input)
  ));
}

export async function replaceReleaseTargetCredential(targetId: ApiId, expectedVersion: string, credentialId: ApiId): Promise<ReleaseTargetView> {
  return parseTarget(await requestJson<unknown>(
    `/metadata-releases/targets/${pathId(targetId)}/credential`, json('PUT', { credentialId, expectedVersion })
  ));
}

export async function listInstallations(pageNo = 1, pageSize = 20): Promise<ReleaseListPage<InstallationView>> {
  const raw = await requestJson<unknown>(`/metadata-releases/installations${pageQuery(pageNo, pageSize)}`);
  return parseListPage(raw, parseInstallation);
}

function pageQuery(pageNo: number, pageSize: number) {
  integerRange(pageNo, 1, Number.MAX_SAFE_INTEGER);
  integerRange(pageSize, 1, 100);
  return `?pageNo=${pageNo}&pageSize=${pageSize}`;
}

function parseListPage<T>(value: unknown, parseItem: (value: unknown) => T): ReleaseListPage<T> {
  const raw = record(value);
  const count = (input: unknown) => {
    const parsed = Number(decimalCount(input));
    return nonNegativeInteger(parsed);
  };
  return {
    items: array(raw.items).map(parseItem), total: count(raw.total),
    pageNo: positiveInteger(rawNumber(raw.pageNo)),
    pageSize: positiveInteger(rawNumber(raw.pageSize)),
    totalPages: count(raw.totalPages), hasNext: booleanValue(raw.hasNext)
  };
}

export async function getInstallation(installationId: ApiId, signal?: AbortSignal): Promise<InstallationView> {
  const installation = parseInstallation(await requestJson<unknown>(
    `/metadata-releases/installations/${pathId(installationId)}`, { signal }
  ));
  if (installation.installationId !== installationId) invalid();
  return installation;
}

export async function getActivationContext(installationId: ApiId, signal?: AbortSignal): Promise<ActivationContextView> {
  const context = parseActivationContext(await requestJson<unknown>(
    `/metadata-releases/installations/${pathId(installationId)}/activation-context`, { signal }
  ));
  if (context.installation.installationId !== installationId) invalid();
  return context;
}

export async function pushReportBundle(
  bundleId: ApiId,
  targetId: ApiId,
  idempotencyKey: string
): Promise<PromotionReceipt> {
  return pushReleaseBundle(bundleId, targetId, idempotencyKey);
}

export async function pushReleaseBundle(
  bundleId: ApiId,
  targetId: ApiId,
  idempotencyKey: string
): Promise<PromotionReceipt> {
  return parseReceipt(await requestJson<unknown>(
    `/metadata-releases/bundles/${pathId(bundleId)}/push`,
    json('POST', { targetId: apiId(targetId) }, { 'Idempotency-Key': requiredText(idempotencyKey) })
  ));
}

export async function preflightInstallation(installationId: ApiId): Promise<PreflightView> {
  return parsePreflight(await requestJson<unknown>(
    `/metadata-releases/installations/${pathId(installationId)}/preflight`, json('POST', {})
  ));
}

export async function listEnvironmentBindings(
  installationId: ApiId
): Promise<EnvironmentBindingView[]> {
  return array(await requestJson<unknown>(
    `/metadata-releases/installations/${pathId(installationId)}/bindings`
  )).map(parseBinding);
}

export async function listEnvironmentBindingCandidates(installationId: ApiId, logicalKey: string,
  offset = 0, limit = 20, search = ''): Promise<EnvironmentBindingCandidatePage> {
  const query = new URLSearchParams({ logicalKey: requiredText(logicalKey), offset: String(nonNegativeInteger(offset)),
    limit: String(integerRange(limit, 1, 100)), search: search.trim() });
  if (search.length > 256) invalid();
  const raw = record(await requestJson<unknown>(`/metadata-releases/installations/${pathId(installationId)}/binding-candidates?${query.toString()}`));
  const items = array(raw.items).map((value) => {
    const candidate = record(value); return { value: parseEnvironmentBindingValue(candidate.value), label: stringValue(candidate.label),
      targetConfigRevision: stringValue(candidate.targetConfigRevision) };
  });
  const nextOffset = raw.nextOffset == null ? null : integerRange(rawNumber(raw.nextOffset), 1, 2147483647);
  if (items.length > limit || nextOffset != null && nextOffset <= offset) invalid();
  return { items, nextOffset };
}

export async function saveEnvironmentBinding(
  installationId: ApiId,
  input: EnvironmentBindingInput
): Promise<EnvironmentBindingView> {
  const submitted = {
    logicalKey: requiredText(input.logicalKey),
    value: parseEnvironmentBindingValue(input.value),
    expectedRevision: bindingRevision(input.expectedRevision)
  };
  const binding = parseBinding(await requestJson<unknown>(
    `/metadata-releases/installations/${pathId(installationId)}/bindings`,
    json('POST', submitted)
  ));
  if (binding.logicalKey !== submitted.logicalKey || JSON.stringify(binding.value) !== JSON.stringify(submitted.value)
      || binding.installationId !== installationId && !binding.newVariant) invalid();
  return binding;
}

export async function installRelease(
  installationId: ApiId,
  expectedPlanRevision: string,
  idempotencyKey = `metadata-install:${installationId}:${expectedPlanRevision}:${getAuthSessionVersion() ?? 'anonymous'}`
): Promise<InstallJobView> {
  return parseInstallJob(await requestJson<unknown>(
    `/metadata-releases/installations/${pathId(installationId)}/install`,
    json('POST', { planRevision: positiveLong(expectedPlanRevision), idempotencyKey: requiredText(idempotencyKey) })
  ));
}

function parseBundleView(value: unknown): ReleaseBundleView {
  const raw = record(value);
  const bundle = record(raw.bundle);
  return {
    bundleId: apiId(raw.bundleId),
    bundle: {
      schemaVersion: positiveInteger(rawNumber(bundle.schemaVersion)),
      originBundleKey: stringValue(bundle.originBundleKey),
      roots: array(bundle.roots).map(parseArtifactRef),
      artifacts: array(bundle.artifacts).map(parsePortableArtifact),
      bundleDigest: digest(bundle.bundleDigest)
    }
  };
}

function parsePortableArtifact(value: unknown): PortableArtifact {
  const raw = record(value);
  return {
    ref: parseArtifactRef(raw.ref),
    schemaVersion: positiveInteger(rawNumber(raw.schemaVersion)),
    payloadJson: stringValue(raw.payloadJson),
    dependencies: array(raw.dependencies).map(parseArtifactRef),
    environmentRequirements: array(raw.environmentRequirements).map((item) => {
      const requirement = record(item);
      return {
        logicalKey: stringValue(requirement.logicalKey), kind: stringValue(requirement.kind),
        contractJson: stringValue(requirement.contractJson), contractDigest: digest(requirement.contractDigest)
      };
    }),
    capabilities: array(raw.capabilities).map((item) => {
      const capability = record(item);
      return {
        kind: stringValue(capability.kind), code: stringValue(capability.code),
        contractVersion: stringValue(capability.contractVersion), contractDigest: digest(capability.contractDigest)
      };
    })
  };
}

function parseArtifactKey(value: unknown): ArtifactKey {
  const key = record(value);
  const scope = enumValue(key.metadataScope, ['APP', 'TENANT', 'GLOBAL']);
  const type = parseResourceType(key.resourceType);
  const appCode = optionalString(key.appCode);
  const tenantCode = optionalString(key.tenantCode);
  if (scope === 'GLOBAL' ? appCode != null : !appCode) invalid();
  if (scope === 'TENANT' ? !tenantCode : tenantCode != null) invalid();
  return { resourceType: type, metadataScope: scope, appCode, tenantCode, resourceCode: stringValue(key.resourceCode) };
}
export function parseArtifactRef(value: unknown): ArtifactRef {
  const raw = record(value);
  return { key: parseArtifactKey(raw.key), originDomain: stringValue(raw.originDomain),
    version: stringValue(raw.version), portableDigest: digest(raw.portableDigest) };
}

function parseReceipt(value: unknown): PromotionReceipt {
  const raw = record(value);
  return {
    targetEnvironmentId: stringValue(raw.targetEnvironmentId), installationId: apiId(raw.installationId),
    state: enumValue(raw.state, installationStates)
  };
}

function parseTarget(value: unknown): ReleaseTargetView {
  const raw = record(value);
  const credential = raw.credential == null ? undefined : record(raw.credential);
  return {
    targetId: apiId(raw.targetId), targetCode: stringValue(raw.targetCode),
    targetEnvironmentId: stringValue(raw.targetEnvironmentId), targetAppCode: stringValue(raw.targetAppCode),
    serviceBaseUrl: stringValue(raw.serviceBaseUrl), status: stringValue(raw.status),
    versionNo: bindingRevision(raw.versionNo),
    ...(credential ? { credential: { credentialId: apiId(credential.credentialId), name: stringValue(credential.name),
      materialVersion: bindingRevision(credential.materialVersion) } } : {})
  };
}

function parseInstallation(value: unknown): InstallationView {
  const raw = record(value);
  return {
    installationId: apiId(raw.installationId), bundleId: apiId(raw.bundleId),
    state: enumValue(raw.state, installationStates),
    planRevision: nonNegativeLong(raw.planRevision),
    planDigest: optionalDigest(raw.planDigest), bindingSetDigest: digest(raw.bindingSetDigest),
    contentDigest: digest(raw.contentDigest), versionNo: bindingRevision(raw.versionNo),
    roots: raw.roots == null ? undefined : array(raw.roots).map(parseReleaseRoot),
    publicationStatus: raw.publicationStatus == null ? undefined : enumValue(raw.publicationStatus, publicationStatuses),
    pendingPublicationRevision: raw.pendingPublicationRevision == null ? false : booleanValue(raw.pendingPublicationRevision)
  };
}

function parseReleaseRoot(value: unknown): ReleaseRootView {
  const root = record(value);
  return {
    resourceType: parseResourceType(root.resourceType),
    resourceCode: stringValue(root.resourceCode), originDomain: stringValue(root.originDomain), version: stringValue(root.version)
  };
}

function parseResourceType(value: unknown): string {
  const type = stringValue(value);
  if (!/^[A-Z][A-Z0-9_]{0,127}$/.test(type)) invalid();
  return type;
}

function parseActivationContext(value: unknown): ActivationContextView {
  const raw=record(value);return {installation:parseInstallation(raw.installation),releaseCompleted:booleanValue(raw.releaseCompleted),roots:array(raw.roots).map(parseReleaseRoot),
    environmentRequirements: array(raw.environmentRequirements).map(value => {
      const requirement = record(value);
      const sourceResourceCode = optionalString(requirement.sourceResourceCode);
      return {
        logicalKey: stringValue(requirement.logicalKey),
        kind: stringValue(requirement.kind),
        ...(sourceResourceCode ? { sourceResourceCode } : {})
      };
    }),
    routes:array(raw.routes).map(v=>{const r=record(v);return {identity:parseRouteIdentity(r.identity),candidate:r.candidate===null?null:parseRouteReference(r.candidate)};})};
}

function parsePreflight(value: unknown): PreflightView {
  const raw = record(value);
  const report = record(raw.validationReport);
  return {
    state: enumValue(raw.state, installationStates),
    planRevision: positiveLong(raw.planRevision),
    planDigest: digest(raw.planDigest),
    validationReport: {
      issues: array(report.issues).map((item) => {
        const issue = record(item);
        return { code: stringValue(issue.code), resourceKey: stringValue(issue.resourceKey), fieldPath: stringValue(issue.fieldPath) };
      }),
      evidenceDigest: digest(report.evidenceDigest)
    }
  };
}

function parseBinding(value: unknown): EnvironmentBindingView {
  const raw = record(value);
  if (typeof raw.newVariant !== 'boolean') invalid();
  return {
    installationId: apiId(raw.installationId), newVariant: raw.newVariant,
    bindingId: apiId(raw.bindingId), revision: bindingRevision(raw.revision), logicalKey: stringValue(raw.logicalKey),
    value: parseEnvironmentBindingValue(raw.value), targetConfigRevision: stringValue(raw.targetConfigRevision),
    targetEvidenceDigest: digest(raw.targetEvidenceDigest), bindingDigest: digest(raw.bindingDigest)
  };
}
function bindingRevision(value:unknown):string {return wireCount(value); }

function parseInstallJob(value: unknown): InstallJobView {
  const raw = record(value);
  return { jobId: apiId(raw.jobId), installationId: apiId(raw.installationId), status: enumValue(raw.status, installJobStatuses) };
}

const installJobStatuses: readonly AsyncJobStatus[] = [
  'PENDING', 'RUNNING', 'WAITING_RETRY', 'WAITING_INPUT', 'WAITING_CALLBACK',
  'SUCCEEDED', 'FAILED', 'CANCELLED', 'TIMEOUT'
];

const installationStates: readonly InstallationState[] = [
  'RECEIVED', 'PREFLIGHTING', 'BINDING_REQUIRED', 'READY_TO_INSTALL', 'INSTALLING', 'CHECK_REQUIRED', 'APPROVAL_REQUIRED', 'PREVIEW_REQUIRED', 'READY', 'BLOCKED', 'FAILED'
];

function json(method: string, body: unknown, headers?: Record<string, string>): RequestInit {
  return { method, body: JSON.stringify(body), headers };
}

function pathId(value: unknown) {
  return encodeURIComponent(apiId(value));
}

function apiId(value: unknown): ApiId {
  return wireId(value);
}

function decimalCount(value: unknown): string {
  return wireCount(value);
}

function digest(value: unknown) {
  if (typeof value !== 'string' || !/^[a-f0-9]{64}$/i.test(value)) invalid();
  return value as string;
}

function optionalDigest(value: unknown) {
  return value == null ? undefined : digest(value);
}

function stringValue(value: unknown) {
  if (typeof value !== 'string' || !value.trim()) invalid();
  return value as string;
}

function requiredText(value: string) {
  const parsed = stringValue(value);
  if (parsed !== parsed.trim()) invalid();
  return parsed;
}

function optionalString(value: unknown) {
  return value == null ? undefined : stringValue(value);
}

function booleanValue(value: unknown) {
  if (typeof value !== 'boolean') invalid();
  return value as boolean;
}

function rawNumber(value: unknown) {
  if (typeof value !== 'number' || !Number.isSafeInteger(value)) invalid();
  return value as number;
}

function nonNegativeLong(value: unknown): string { return wireCount(value); }
function positiveLong(value: unknown): string { return wireId(value); }

function positiveInteger(value: number) {
  return integerRange(value, 1, Number.MAX_SAFE_INTEGER);
}

function nonNegativeInteger(value: number) {
  return integerRange(value, 0, Number.MAX_SAFE_INTEGER);
}

function integerRange(value: number, minimum: number, maximum: number) {
  if (!Number.isSafeInteger(value) || value < minimum || value > maximum) invalid();
  return value;
}

function record(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) invalid();
  return value as Record<string, unknown>;
}

function array(value: unknown): unknown[] {
  if (!Array.isArray(value)) invalid();
  return value as unknown[];
}

function enumValue<T extends string>(value: unknown, values: readonly T[]): T {
  if (typeof value !== 'string' || !values.includes(value as T)) invalid();
  return value as T;
}

function invalid(): never {
  throw new Error('Invalid metadata release response');
}
