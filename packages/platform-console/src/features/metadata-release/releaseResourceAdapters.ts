import { getReleaseSourceVersion, listReleaseResources, listReleaseSourceVersions } from '../../shared/api/metadataReleaseApi';
import type { ArtifactKey, ReleaseSourceResource } from '../../shared/api/metadataReleaseApi';
import type { PageResult } from '../../shared/api/pageTypes';

import { documentResourceLabel } from '../document-template/documentCode';
import { documentReleaseSource } from './documentTemplateRelease';

export type ReleaseResourceOption = ReleaseSourceResource & { appId?: string; displayCode?: string };
export type ReleaseVersionOption = { id: string; label: string };
export type ReleaseResourceAdapter = {
  resourceType: string;
  label: string;
  originDomain: string;
  loadResources(pageNo: number, keyword?: string, signal?: AbortSignal): Promise<PageResult<ReleaseResourceOption>>;
  loadVersions(resource: ReleaseResourceOption, pageNo: number, signal?: AbortSignal): Promise<PageResult<ReleaseVersionOption>>;
  loadExactVersion(resource: ReleaseResourceOption, versionId: string, signal?: AbortSignal): Promise<ReleaseVersionOption | undefined>;
};

const releaseResourceLabels: Readonly<Record<string, string>> = Object.freeze({
  REPORT_VERSION: '报表', BI_DATASET_VERSION: '数据集', BI_DIMENSION: '维度', BI_METRIC_VERSION: '指标',
  BI_CHART: '图表', BI_DASHBOARD: '仪表盘', EXCHANGE_DATA_SOURCE: '数据源', EXCHANGE_QUERY_VERSION: '平台 Query',
  EXCHANGE_TEMPLATE: '交换模板', CACHE_POLICY: '缓存策略', MESSAGE_EVENT_RULE: '消息事件规则', MESSAGE_TEMPLATE: '消息模板',
  WORKFLOW_TEMPLATE: '工作流模板', FILE_PARSE_PROFILE: '文件解析配置', DOCUMENT_TEMPLATE: '文档模板',
  CONTRACT_TEMPLATE: '合同模板', IAM_INITIALIZATION_TEMPLATE: 'IAM 初始化模板', AI_PROMPT: 'AI 提示词',
  AGENT_RELEASE: 'Agent 发布版本', AGENT_SKILL_RELEASE: 'Agent 技能版本', AGENT_CAPABILITY: 'Agent 能力',
  AGENT_POLICY: 'Agent 治理策略', SANDBOX_TEMPLATE: '沙箱模板', SANDBOX_PROFILE: '沙箱配置', SANDBOX_PROVIDER_ROUTE: '沙箱供应商路由'
});


export function releaseResourceAdapter(resourceType: string, scope: ArtifactKey['metadataScope']): ReleaseResourceAdapter {
  const originDomain = resourceType === 'REPORT_VERSION' ? 'reporting' : resourceType.startsWith('BI_') ? 'bi'
    : resourceType.startsWith('EXCHANGE_') ? 'data-exchange' : 'metadata';
  const source = { resourceType, label: releaseResourceLabel(resourceType), originDomain };
  if (resourceType === 'DOCUMENT_TEMPLATE' && scope === 'APP') return { ...source, ...documentReleaseSource };
  return {
    ...source,
    loadResources: (pageNo, keyword, signal) => listReleaseResources(resourceType, scope, pageNo, keyword, signal),
    async loadVersions(resource, pageNo, signal) {
      const page = await listReleaseSourceVersions(resourceType, resource, pageNo, signal);
      return { ...page, items: page.items.filter((item) => item.exportable).map(({ id, label }) => ({ id, label })) };
    },
    async loadExactVersion(resource, versionId, signal) {
      const version = await getReleaseSourceVersion(resourceType, resource, versionId, signal);
      return version.exportable ? { id: version.id, label: version.label } : undefined;
    }
  };
}

const managementPaths: Readonly<Record<string, string>> = {
  REPORT_VERSION: '/platform/reports', BI_DATASET_VERSION: '/platform/bi/datasets',
  BI_DIMENSION: '/platform/bi/semantics', BI_METRIC_VERSION: '/platform/bi/semantics?tab=metrics',
  BI_CHART: '/platform/bi/charts', BI_DASHBOARD: '/platform/bi/dashboards',
  EXCHANGE_DATA_SOURCE: '/platform/bi/data-exchange?tab=data-sources',
  EXCHANGE_QUERY_VERSION: '/platform/bi/data-exchange',
  EXCHANGE_TEMPLATE: '/platform/bi/data-exchange?tab=templates',
  CACHE_POLICY: '/platform/cache-policies',
  MESSAGE_EVENT_RULE: '/platform/messages?tab=rules', MESSAGE_TEMPLATE: '/platform/messages?tab=templates',
  WORKFLOW_TEMPLATE: '/platform/workflow-templates', FILE_PARSE_PROFILE: '/platform/file-parsing/profiles', DOCUMENT_TEMPLATE: '/platform/document-templates',
  CONTRACT_TEMPLATE: '/platform/contracts', IAM_INITIALIZATION_TEMPLATE: '/platform/tenant-app-initialization', AI_PROMPT: '/platform/ai/use-cases',
  AGENT_RELEASE: '/platform/agents', AGENT_SKILL_RELEASE: '/platform/agents?tab=skills-mcp',
  AGENT_CAPABILITY: '/platform/agents?tab=capabilities', AGENT_POLICY: '/platform/agents?tab=policies-usage',
  SANDBOX_TEMPLATE: '/platform/sandbox-configs', SANDBOX_PROFILE: '/platform/sandbox-configs?tab=profiles',
  SANDBOX_PROVIDER_ROUTE: '/platform/sandbox-configs?tab=providerRoutes'
};

export function releaseResourceManagementPath(type: string, scope?: ArtifactKey['metadataScope']): string | undefined {
  const path = managementPaths[type];
  if (type === 'CACHE_POLICY' && scope === 'GLOBAL') return path + '?metadataScope=GLOBAL';
  if (scope !== 'APP' && scope !== 'TENANT') return path;
  if (type === 'WORKFLOW_TEMPLATE') return path + '?metadataScope=' + scope;
  if (type === 'MESSAGE_TEMPLATE' || type === 'MESSAGE_EVENT_RULE' || type === 'AGENT_CAPABILITY') {
    return path + '&metadataScope=' + scope;
  }
  return path;
}

export function releaseResourceLabel(resourceType: string): string {
  return releaseResourceLabels[resourceType] ?? resourceType;
}

export function releaseDisplayCode({ resourceType, resourceCode }: Pick<ArtifactKey, 'resourceType' | 'resourceCode'>) {
  return resourceType === 'DOCUMENT_TEMPLATE' ? documentResourceLabel(resourceCode) : resourceCode;
}

export function releaseRootSummary(root: {
  resourceType: string;
  resourceCode: string;
  version: string;
}): string {
  return `${releaseDisplayCode(root)} · ${releaseResourceLabel(root.resourceType)} · ${root.version}`;
}
