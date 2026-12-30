import type { createBiDemo } from './bi';
import type { createReportsDemo } from './reports';
import { sandboxKind, sandboxKinds, type createSandboxReleases } from './sandboxReleases';
import type { createExchange } from './exchange';
import type {
  ArtifactRef,
  ReleaseRootInput
} from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import { releaseResourceLabel } from '../../../packages/platform-console/src/features/metadata-release/releaseResourceAdapters';
import type { TenantContext } from '../../src/shared/api/authTypes';
import { keywordMatches, MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';
import {
  digest,
  releasePorts,
  requirementsFor,
  tenantCandidates,
  type ReleasePort,
  type ReleaseSource,
  type ReleaseSnapshot,
  type Requirement
} from './portableResources';
export { digest, type ResolveVersion } from './portableResources';

const biTypes = {
  BI_DATASET_VERSION: 'dataset',
  BI_DIMENSION: 'dimension',
  BI_METRIC_VERSION: 'metric',
  BI_CHART: 'chart',
  BI_DASHBOARD: 'dashboard'
} as const;
const templates: Record<string, string> = {
  FILE_PARSE_PROFILE: 'demo-batch-document',
  DOCUMENT_TEMPLATE: 'SERVICE_DOC',
  CONTRACT_TEMPLATE: 'SERVICE',
  IAM_INITIALIZATION_TEMPLATE: 'standard'
};
const types = [
  'REPORT_VERSION',
  ...Object.keys(biTypes),
  'EXCHANGE_DATA_SOURCE',
  'EXCHANGE_QUERY_VERSION',
  'EXCHANGE_TEMPLATE',
  'CACHE_POLICY',
  'MESSAGE_TEMPLATE',
  'MESSAGE_EVENT_RULE',
  'WORKFLOW_TEMPLATE',
  'FILE_PARSE_PROFILE',
  'DOCUMENT_TEMPLATE',
  'CONTRACT_TEMPLATE',
  'IAM_INITIALIZATION_TEMPLATE',
  'AI_PROMPT',
  'AGENT_RELEASE',
  'AGENT_SKILL_RELEASE',
  'AGENT_CAPABILITY',
  'AGENT_POLICY',
  ...Object.keys(sandboxKinds)
];
const canExport = (status: string) =>
  ['PUBLISHED', 'ARCHIVED', 'ACTIVE', 'RETIRED', 'ENABLED', 'DISABLED'].includes(status);
function descriptor(resourceType: string) {
  const shared = /^(AGENT_|WORKFLOW_|EXCHANGE_|MESSAGE_|AI_)/.test(resourceType);
  const native =
    resourceType === 'REPORT_VERSION' || resourceType === 'WORKFLOW_TEMPLATE' || resourceType.startsWith('EXCHANGE_');
  return {
    resourceType,
    localResourceType: resourceType,
    scopes:
      resourceType === 'CACHE_POLICY' || sandboxKind(resourceType)
        ? ['APP', 'GLOBAL']
        : shared
          ? ['APP', 'TENANT']
          : ['APP'],
    portableSchemaVersion: 1,
    contractVersion: '1',
    preparationMode: native ? 'NATIVE_CANDIDATE' : 'PORTABLE_MATERIAL',
    rollbackMode: 'NATIVE_GUARDED'
  };
}

export function createReleaseCatalog(
  tenant: () => TenantContext,
  reports: ReturnType<typeof createReportsDemo>,
  bi: ReturnType<typeof createBiDemo>,
  exchange: ReturnType<typeof createExchange>,
  activeTenants: () => string[],
  sandbox?: ReturnType<typeof createSandboxReleases>,
  resources: ReleasePort[] = []
) {
  const ports = releasePorts(resources);
  function sources(type: string, scope: string): ReleaseSource[] {
    const kind = biTypes[type as keyof typeof biTypes];
    if (kind) return bi.releaseSources(kind);
    if (type === 'REPORT_VERSION') return reports.releaseSources();
    if (type.startsWith('EXCHANGE_')) return exchange.releaseSources(type, scope);
    if (sandboxKind(type)) return sandbox?.sources(type, scope) ?? [];
    const port = ports.get(type);
    if (port) return port.sources(type, scope, releaseResourceLabel(type));
    const code = templates[type];
    return code
      ? [
          {
            id: String(100 + types.indexOf(type)),
            code,
            label: releaseResourceLabel(type) + ' · ' + code,
            versions: [{ id: '1', revision: '1', lifecycle: 'PUBLISHED' }]
          }
        ]
      : [];
  }
  function handle({ path, params }: DemoRequest) {
    if (path === '/metadata-releases/resource-types')
      return types
        .filter((type) => {
          if (sandboxKind(type)) return sandbox;
          return (
            type === 'REPORT_VERSION' ||
            type.startsWith('BI_') ||
            type.startsWith('EXCHANGE_') ||
            templates[type] ||
            ports.has(type)
          );
        })
        .map(descriptor)
        .map((entry) => {
          const canRead = ports.get(entry.resourceType)?.canRead;
          return canRead ? { ...entry, scopes: entry.scopes.filter(canRead) } : entry;
        })
        .filter((entry) => entry.scopes.length > 0);
    const [, , , resourceType, code, , versionId] = path.split('/');
    const type = resourceType ?? String(params.get('resourceType')),
      metadataScope = String(params.get('metadataScope'));
    const list = sources(type, metadataScope).sort((a, b) => (a.code < b.code ? -1 : a.code > b.code ? 1 : 0));
    if (!code)
      return pageOf(
        list
          .filter((item) => keywordMatches(params, [item.label, item.code]))
          .map((item) => ({
            id: item.id,
            label: item.label,
            code: item.code,
            metadataScope,
            tenantCode: metadataScope === 'TENANT' ? tenant().tenantCode : undefined
          })),
        params
      );
    const versions = record(list, (row) => row.code === decodeURIComponent(code))
      .versions.slice()
      .sort((a, b) => Number(b.revision) - Number(a.revision))
      .map(({ id, lifecycle, revision }) => ({
        id,
        label: '修订 ' + revision + ' · ' + id,
        lifecycle,
        exportable: canExport(lifecycle)
      }));
    return versionId ? record(versions, (row) => row.id === versionId) : pageOf(versions, params);
  }
  async function build(roots: ReleaseRootInput[], bundleId: string, importedSource?: string) {
    const fixed = new Map<string, ReleaseSnapshot>();
    async function reference(
      { originDomain, localVersionId, ...key }: ReleaseRootInput,
      dependency = false
    ): Promise<ArtifactRef> {
      if (key.metadataScope === 'TENANT' && (!key.tenantCode || key.tenantCode !== tenant().tenantCode))
        throw new MockFailure('请选择当前租户的资源');
      if (!dependency) {
        const list = sources(key.resourceType, key.metadataScope);
        const version = list.find((r) => r.code === key.resourceCode)?.versions.find((v) => v.id === localVersionId);
        if (!version || !canExport(version.lifecycle)) throw new MockFailure('版本已变化，请重新选择已发布版本');
      }
      const port = ports.get(key.resourceType);
      const snapshot = port
        ? await port.exportVersion({ ...key, originDomain, localVersionId })
        : sandboxKind(key.resourceType)
          ? sandbox?.exportVersion(key.resourceType, key.metadataScope, key.resourceCode, localVersionId)
          : undefined;
      if (snapshot) {
        const portableDigest = await digest({ key, originDomain, ...snapshot });
        fixed.set(portableDigest, snapshot);
        return { key, version: snapshot.version, originDomain, portableDigest };
      }
      return {
        key,
        version: localVersionId,
        originDomain,
        portableDigest: await digest({ key, originDomain, localVersionId })
      };
    }
    const refs = await Promise.all(roots.map((root) => reference(root)));
    const graph = new Map(refs.map((ref) => [ref.portableDigest, ref]));
    const edges = new Map<string, ArtifactRef[]>();
    // Root order is retained for installation candidates. A shared dependency is bundled just once.
    for (const parent of graph.values()) {
      const { resourceType, resourceCode } = parent.key;
      const kind = biTypes[resourceType as keyof typeof biTypes];
      const links = kind
        ? bi.releaseNode(kind, parent.version).links
        : resourceType === 'REPORT_VERSION'
          ? reports.releaseDependencies(resourceCode, parent.version)
          : [];
      const dependencies = new Map<string, ArtifactRef>();
      for (const child of fixed.get(parent.portableDigest)?.dependencies ?? []) {
        const ref = await reference(child, true);
        graph.set(ref.portableDigest, ref);
        dependencies.set(ref.portableDigest, ref);
      }
      for (const link of links) {
        const type = biTypes[link.resourceType as keyof typeof biTypes];
        const code = type
          ? bi.releaseNode(type, link.version).code
          : record(exchange.catalog, (item) => item.queryVersionId === link.version).queryCode;
        const ref = await reference(
          {
            resourceType: link.resourceType,
            resourceCode: code,
            metadataScope: 'APP',
            appCode: parent.key.appCode,
            localVersionId: link.version,
            originDomain: type ? 'bi' : 'data-exchange'
          },
          true
        );
        graph.set(ref.portableDigest, ref);
        dependencies.set(ref.portableDigest, ref);
      }
      edges.set(parent.portableDigest, [...dependencies.values()]);
    }
    const artifacts = await Promise.all(
      [...graph.values()].map(async (ref) => {
        const snapshot = fixed.get(ref.portableDigest);
        const source = exchange.sourceForRelease(ref.key.resourceType, ref.version);
        const sourceResourceCode = source && (importedSource ?? source);
        const contractJson = JSON.stringify({ sourceResourceCode });
        const environmentRequirements: Requirement[] = snapshot
          ? await requirementsFor(ref, snapshot)
          : sourceResourceCode
            ? [
                {
                  kind: 'EXCHANGE_DATA_SOURCE',
                  logicalKey: 'source.' + sourceResourceCode,
                  contractJson,
                  sourceResourceCode,
                  contractDigest: await digest(contractJson)
                }
              ]
            : [];
        return {
          ref,
          schemaVersion: 1,
          payloadJson:
            snapshot?.payloadJson ??
            (ref.key.resourceType.startsWith('EXCHANGE_')
              ? exchange.release.content(ref)
              : JSON.stringify({ code: ref.key.resourceCode, version: ref.version })),
          dependencies: edges.get(ref.portableDigest) ?? [],
          environmentRequirements,
          capabilities: snapshot?.capabilities ?? []
        };
      })
    );
    const bundleDigest = await digest(artifacts);
    const bundle = { roots: refs, artifacts, schemaVersion: 1, originBundleKey: 'demo-' + bundleId, bundleDigest };
    return {
      bundle,
      bundleId,
      roots: refs,
      bundleDigest,
      createdAt: new Date().toISOString(),
      artifactCount: artifacts.length,
      pushCount: '0',
      receivedCount: '0'
    };
  }
  function local(ref: ArtifactRef, bindings?: Fields[]) {
    const { key } = ref;
    if (sandboxKind(key.resourceType)) return sandbox?.local(ref);
    const port = ports.get(key.resourceType);
    if (port) return port.local(ref, bindings);
    const source = sources(key.resourceType, key.metadataScope).find((item) => item.code === key.resourceCode);
    if (!source?.head) return;
    const versionId = source.head.currentPublishedVersionId;
    return {
      id: source.id,
      versionId: typeof versionId === 'string' ? versionId : undefined,
      state: JSON.stringify(source.head)
    };
  }

  function publication(
    ref: ArtifactRef,
    reuseDependencies: boolean,
    bindings: Fields[],
    inputJson: string,
    candidateId: string
  ) {
    const { key, version } = ref;
    const port = ports.get(key.resourceType);
    if (port) return port.publication(ref, inputJson, bindings, reuseDependencies, candidateId);
    const [binding] = bindings;
    if (sandboxKind(key.resourceType)) return sandbox?.publication(ref, inputJson, binding);
    const { resourceType, resourceCode, metadataScope } = key;
    if (resourceType === 'REPORT_VERSION') return reports.reportPublication(resourceCode, version, reuseDependencies);
    const kind = biTypes[resourceType as keyof typeof biTypes];
    if (kind) return bi.releasePublication(kind, resourceCode, version, reuseDependencies);
    if (resourceType.startsWith('EXCHANGE_'))
      return exchange.releasePublication(resourceType, resourceCode, metadataScope, version, binding);
  }
  function currentReport(code: string) {
    return reports.releaseSources().find((item) => item.code === code);
  }
  return {
    handle,
    build,
    local,
    publication,
    sealCandidate(ref: ArtifactRef, inputJson: string) {
      return ports.get(ref.key.resourceType)?.sealCandidate?.(ref, inputJson);
    },
    bindingCandidates(requirement: Requirement) {
      if (requirement.kind === 'TENANT') return tenantCandidates(tenant(), requirement);
      for (const resource of resources) {
        const candidates = resource.bindingCandidates?.(requirement);
        if (candidates) return candidates;
      }
      if (requirement.kind === 'SANDBOX_ROUTE') return sandbox?.bindingCandidates(requirement.contractJson) ?? [];
      return requirement.sourceResourceCode ? exchange.bindingCandidates(requirement.sourceResourceCode) : [];
    },
    exchangeReview: exchange.release.review,
    currentReport,
    appId: bi.appId,
    reportRoute: reports.reportRoute,
    reserveReportVersion: reports.reserveReportVersion,
    sealReport: reports.sealReport,
    activeTenants
  };
}
export type ReleaseBundle = Awaited<ReturnType<ReturnType<typeof createReleaseCatalog>['build']>>;
