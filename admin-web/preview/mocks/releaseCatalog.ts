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
import { contentDigest, keywordMatches, MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';

export type ResolveVersion = (resourceType: string, sourceVersion: string) => string;
type ReleaseSource = {
  id: string;
  code: string;
  label: string;
  head?: { enabled: boolean; currentPublishedVersionId?: unknown };
  versions: { id: string; label: string; revision?: string }[];
};
const biTypes = {
  BI_DATASET_VERSION: 'dataset',
  BI_DIMENSION: 'dimension',
  BI_METRIC_VERSION: 'metric',
  BI_CHART: 'chart',
  BI_DASHBOARD: 'dashboard'
} as const;
const templates: Record<string, string> = {
  CACHE_POLICY: 'workflow-template',
  MESSAGE_TEMPLATE: 'task-notice',
  MESSAGE_EVENT_RULE: 'task-completion',
  WORKFLOW_TEMPLATE: 'request-review',
  FILE_PARSE_PROFILE: 'demo-batch-document',
  DOCUMENT_TEMPLATE: 'SERVICE_DOC',
  CONTRACT_TEMPLATE: 'SERVICE',
  IAM_INITIALIZATION_TEMPLATE: 'standard',
  AI_PROMPT: 'document-summary',
  AGENT_RELEASE: 'document-reviewer',
  AGENT_SKILL_RELEASE: 'review-checklist',
  AGENT_CAPABILITY: 'document.lookup',
  AGENT_POLICY: 'RUNTIME'
};
const types = [
  'REPORT_VERSION',
  ...Object.keys(biTypes),
  'EXCHANGE_DATA_SOURCE',
  'EXCHANGE_QUERY_VERSION',
  'EXCHANGE_TEMPLATE',
  ...Object.keys(templates),
  ...Object.keys(sandboxKinds)
];
function descriptor(resourceType: string) {
  const shared = /^(AGENT_|WORKFLOW_|EXCHANGE_|MESSAGE_|AI_)/.test(resourceType);
  const native = resourceType === 'REPORT_VERSION' || resourceType.startsWith('EXCHANGE_');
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

export const digest = async (value: unknown) => (await contentDigest(value)).slice(7);
export function createReleaseCatalog(
  tenant: () => TenantContext,
  reports: ReturnType<typeof createReportsDemo>,
  bi: ReturnType<typeof createBiDemo>,
  exchange: ReturnType<typeof createExchange>,
  activeTenants: () => string[],
  sandbox?: ReturnType<typeof createSandboxReleases>
) {
  function sources(type: string, scope: string): ReleaseSource[] {
    const kind = biTypes[type as keyof typeof biTypes];
    if (kind) return bi.releaseSources(kind);
    if (type === 'REPORT_VERSION') return reports.releaseSources();
    if (type.startsWith('EXCHANGE_')) return exchange.releaseSources(type, scope);
    if (sandboxKind(type)) return sandbox?.sources(type, scope, releaseResourceLabel(type)) ?? [];
    const code = templates[type];
    return code
      ? [
          {
            id: String(100 + types.indexOf(type)),
            code,
            label: releaseResourceLabel(type) + ' · ' + code,
            versions: [{ id: '1', label: code + ' · v1' }]
          }
        ]
      : [];
  }
  function handle({ path, params }: DemoRequest) {
    if (path === '/metadata-releases/resource-types')
      return types.filter((type) => sandbox || !sandboxKind(type)).map(descriptor);
    const [, , , resourceType, code, , versionId] = path.split('/');
    const type = resourceType ?? String(params.get('resourceType')),
      metadataScope = String(params.get('metadataScope'));
    const list = sources(type, metadataScope);
    if (!code)
      return pageOf(
        list
          .filter((item) => item.versions.length && keywordMatches(params, [item.label, item.code]))
          .map((item) => ({
            id: item.id,
            label: item.label,
            code: item.code,
            metadataScope,
            tenantCode: metadataScope === 'TENANT' ? tenant().tenantCode : undefined
          })),
        params
      );
    const versions = record(list, (row) => row.code === decodeURIComponent(code)).versions.map((v) => ({
      ...v,
      lifecycle: 'PUBLISHED',
      exportable: true
    }));
    return versionId ? record(versions, (row) => row.id === versionId) : pageOf(versions, params);
  }
  async function build(roots: ReleaseRootInput[], bundleId: string, importedSource?: string) {
    const fixed = new Map<string, ReturnType<NonNullable<typeof sandbox>['exportVersion']>>();
    async function reference(
      { originDomain, localVersionId, ...key }: ReleaseRootInput,
      dependency = false
    ): Promise<ArtifactRef> {
      if (key.metadataScope === 'TENANT' && (!key.tenantCode || key.tenantCode !== tenant().tenantCode))
        throw new MockFailure('请选择当前租户的资源');
      if (!dependency) {
        const list = sources(key.resourceType, key.metadataScope);
        const version = list.find((r) => r.code === key.resourceCode)?.versions.find((v) => v.id === localVersionId);
        if (!version) throw new MockFailure('版本已变化，请重新选择已发布版本');
      }
      if (sandbox && sandboxKind(key.resourceType)) {
        const snapshot = sandbox.exportVersion(key.resourceType, key.metadataScope, key.resourceCode, localVersionId);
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
        const contractJson = snapshot?.contractJson ?? JSON.stringify({ sourceResourceCode });
        const environmentRequirements = snapshot?.contractJson
          ? [
              {
                kind: 'SANDBOX_ROUTE',
                logicalKey:
                  'sandbox.route.configuration.' +
                  (await digest({ source: ref.key, origin: ref.originDomain, version: ref.version })),
                contractJson,
                contractDigest: await digest(contractJson)
              }
            ]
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
          capabilities: []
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
  function local(ref: ArtifactRef) {
    const { key } = ref;
    if (sandboxKind(key.resourceType)) return sandbox?.local(ref);
    const source = sources(key.resourceType, key.metadataScope).find((item) => item.code === key.resourceCode);
    if (!source?.head) return;
    const versionId = source.head.currentPublishedVersionId;
    return {
      id: source.id,
      versionId: typeof versionId === 'string' ? versionId : undefined,
      state: JSON.stringify(source.head)
    };
  }

  function publication(ref: ArtifactRef, reuseDependencies: boolean, binding: Fields | undefined, inputJson: string) {
    const { key, version } = ref;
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
    bindingCandidates(requirement: { kind: string; contractJson: string; sourceResourceCode?: string }) {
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
