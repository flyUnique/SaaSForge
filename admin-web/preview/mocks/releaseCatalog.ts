import type { createBiDemo } from './bi';
import type { createReportsDemo } from './reports';
import type { createExchange } from './exchange';
import type {
  ArtifactRef,
  ReleaseRootInput
} from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import { releaseResourceLabel } from '../../../packages/platform-console/src/features/metadata-release/releaseResourceAdapters';
import type { TenantContext } from '../../src/shared/api/authTypes';
import { contentDigest, keywordMatches, MockFailure, pageOf, record, type DemoRequest } from './runtime';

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
  MESSAGE_EVENT_RULE: 'task-completed',
  WORKFLOW_TEMPLATE: 'request-review',
  FILE_PARSE_PROFILE: 'demo-batch-document',
  DOCUMENT_TEMPLATE: 'SERVICE_DOC',
  CONTRACT_TEMPLATE: 'SERVICE',
  IAM_INITIALIZATION_TEMPLATE: 'standard',
  AI_PROMPT: 'document-summary',
  AGENT_RELEASE: 'document-reviewer',
  AGENT_SKILL_RELEASE: 'document-guide',
  AGENT_CAPABILITY: 'document.lookup',
  AGENT_POLICY: 'platform',
  SANDBOX_TEMPLATE: 'base',
  SANDBOX_PROFILE: 'standard',
  SANDBOX_PROVIDER_ROUTE: 'local'
};
const types = [
  'REPORT_VERSION',
  ...Object.keys(biTypes),
  'EXCHANGE_DATA_SOURCE',
  'EXCHANGE_QUERY_VERSION',
  'EXCHANGE_TEMPLATE',
  ...Object.keys(templates)
];
function descriptor(resourceType: string) {
  const shared = /^(AGENT_|WORKFLOW_|EXCHANGE_|MESSAGE_|AI_)/.test(resourceType);
  const native = resourceType === 'REPORT_VERSION' || resourceType.startsWith('EXCHANGE_');
  return {
    resourceType,
    localResourceType: resourceType,
    scopes: resourceType === 'CACHE_POLICY' ? ['APP', 'GLOBAL'] : shared ? ['APP', 'TENANT'] : ['APP'],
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
  activeTenants: () => string[]
) {
  function sources(type: string, scope: string) {
    const kind = biTypes[type as keyof typeof biTypes];
    if (kind) return bi.releaseSources(kind);
    if (type === 'REPORT_VERSION') return reports.releaseSources();
    if (type.startsWith('EXCHANGE_')) return exchange.releaseSources(type, scope);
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
    if (path === '/metadata-releases/resource-types') return types.map(descriptor);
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
    async function reference({ originDomain, localVersionId, ...key }: ReleaseRootInput): Promise<ArtifactRef> {
      const list = sources(key.resourceType, key.metadataScope);
      const version = list.find((r) => r.code === key.resourceCode)?.versions.find((v) => v.id === localVersionId);
      if (!version) throw new MockFailure('版本已变化，请重新选择已发布版本');
      return {
        key,
        version: localVersionId,
        originDomain,
        portableDigest: await digest({ key, originDomain, localVersionId })
      };
    }
    const refs = await Promise.all(roots.map(reference));
    const first = exchange.catalog[0];
    const query = refs.some((r) => r.key.resourceType === 'REPORT_VERSION' || r.key.resourceType.startsWith('BI_'))
      ? await reference({
          resourceType: 'EXCHANGE_QUERY_VERSION',
          resourceCode: first.queryCode,
          metadataScope: 'APP',
          appCode: 'demo',
          originDomain: 'data-exchange',
          localVersionId: first.queryVersionId
        })
      : null;
    const artifacts = await Promise.all(
      (query ? [...refs, query] : refs).map(async (ref) => {
        const source = exchange.sourceForRelease(ref.key.resourceType, ref.version);
        const sourceResourceCode = source && (importedSource ?? source);
        const contractJson = JSON.stringify({ sourceResourceCode });
        const environmentRequirements = sourceResourceCode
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
          payloadJson: JSON.stringify({ code: ref.key.resourceCode, version: ref.version }),
          dependencies: query && ref !== query ? [query] : [],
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
  function local({ key }: ArtifactRef) {
    const source = sources(key.resourceType, key.metadataScope).find((item) => item.code === key.resourceCode);
    return source && 'head' in source ? { id: source.id, state: JSON.stringify(source.head) } : undefined;
  }
  function currentReport(code: string) {
    return reports.releaseSources().find((item) => item.code === code);
  }
  return { handle, build, local, bindingCandidates: exchange.bindingCandidates, currentReport, activeTenants };
}
export type ReleaseBundle = Awaited<ReturnType<ReturnType<typeof createReleaseCatalog>['build']>>;
