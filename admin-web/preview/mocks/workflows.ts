import { designer, digests, validation } from './workflowDesigner';
import { demoWorkflow, expenseWorkflow, type Template } from './workflowFixtures';
import { historyResult } from './history';
import type { TenantContext } from '../../src/shared/api/authTypes';
import type { WorkflowToolSamples } from './workflowToolSamples';
import { createWorkflowRuns } from './workflowRuns';
import { contentDigest, keywordMatches, MockFailure, pageOf, record, type DemoRequest } from './runtime';
import type { WorkflowTemplateDraftInput } from '../../../packages/platform-console/src/entities/workflow/types';

const now = () => new Date().toISOString();
async function view(item: Template) {
  return { ...item, ...(await digests(item)) };
}
function publish(item: Template) {
  if (item.status !== 'DRAFT') throw new MockFailure('只能发布草稿');
  const { errors } = validation(item);
  if (errors.length) throw new MockFailure(errors[0].message);
  Object.assign(item, {
    status: 'PUBLISHED',
    updatedAt: now(),
    publishedAt: now(),
    revision: String(Number(item.revision) + 1)
  });
}
// Mirror the execution graph the mock runtime actually runs. Designer coordinates
// do not form part of the released graph.
async function compiledPayload(item: Template) {
  if (item.status === 'DRAFT') return {};
  const { nodes, graphDefinition } = item;
  const graph = {
    startNodeKey: nodes.find((node) => node.nodeType === 'START')?.nodeKey,
    endNodeKeys: nodes
      .filter((node) => node.nodeType === 'END')
      .map((node) => node.nodeKey)
      .sort(),
    edges: graphDefinition.edges.map(({ edgeKey, sourceNodeKey, sourcePort, targetNodeKey }) => ({
      edgeKey,
      sourceNodeKey,
      sourcePort,
      targetNodeKey
    }))
  };
  const { authoringDigest } = await digests(item);
  const raw = {
    graph: { ...graph, graphDigest: await contentDigest(graph) },
    conditions: Object.fromEntries(
      nodes.filter((node) => node.nodeType === 'CONDITION').map((node) => [node.nodeKey, node.config.condition])
    ),
    edgeInputMappings: Object.fromEntries(graphDefinition.edges.map((edge) => [edge.edgeKey, edge.inputMapping])),
    release: { authoringDigest }
  };
  return { ...raw, schemaVersion: 1, release: { authoringDigest, contentHash: await contentDigest(raw) } };
}

export function createWorkflows(tenantId: string, tenant: () => TenantContext, tools: WorkflowToolSamples) {
  const templates = [
    demoWorkflow('request-review', '申请审批', '7101', 'APP', true),
    demoWorkflow('quick-check', '信息核对', '7102', 'APP', false),
    demoWorkflow('team-request', '团队申请', '7103', 'TENANT', true),
    expenseWorkflow()
  ];
  let seq = 7104;
  const runs = createWorkflowRuns(tenantId, templates, tenant);
  function archive(item: Template) {
    if (item.status !== 'PUBLISHED') throw new MockFailure('只能归档已发布的工作流模板', 409);
    if (runs.hasActive(item.id))
      throw new MockFailure('该版本仍有运行中的工作流，暂时无法归档', 409, 'WORKFLOW_TEMPLATE_IN_USE');
    item.status = 'ARCHIVED';
    item.updatedAt = now();
    item.revision = String(Number(item.revision) + 1);
  }

  async function history(request: DemoRequest, versions: Template[], scope: 'APP' | 'TENANT') {
    const payloads = await Promise.all(versions.map(compiledPayload));
    return historyResult(
      request,
      () => {
        const effective = versions.find((version) => version.status === 'PUBLISHED');
        return versions.map((item, index) => {
          const draft = item.status === 'DRAFT';
          const published = item.status === 'PUBLISHED';
          return {
            id: item.id,
            revisionNo: item.version,
            status: item.status,
            versionNo: item.id + ':' + item.revision,
            native: true,
            changedAt: published ? item.publishedAt : item.updatedAt,
            changedBy: published ? '1001' : null,
            snapshot: {
              flowName: item.flowName,
              flowMode: item.flowMode,
              serviceScope: null,
              nodes: item.nodes,
              templateConfig: {},
              graphDefinition: item.graphDefinition,
              compiledPayload: payloads[index],
              description: null
            },
            effective: item === effective,
            actions: [
              { action: 'PUBLISH', label: '发布', available: draft, reason: draft ? undefined : '仅草稿可发布' },
              {
                action: 'RETIRE',
                label: '归档',
                available: published,
                reason: published ? undefined : '仅已发布版本可归档'
              }
            ],
            apply: (action: string) => (action === 'RETIRE' ? archive(item) : publish(item))
          };
        });
      },
      scope === 'APP' ? { scope, appId: '10' } : { scope, tenantId, appId: '10' }
    );
  }
  return (request: DemoRequest) => {
    const { method, path, params, body } = request;
    if (path.startsWith('/workflows/runs')) return runs.handle(request);
    if (path.startsWith('/workflows/designer/')) return designer(request, templates, tools);
    const isHistory = path.startsWith('/metadata-changes/WORKFLOW_TEMPLATE/');
    if (!isHistory && !path.startsWith('/workflow/templates')) return;
    const scope = params.get('metadataScope') ?? body.metadataScope;
    const [, , , code, resource, version, action] = path.split('/');
    const flowCode = code && decodeURIComponent(code);
    const scoped = templates.filter((row) => row.metadataScope === scope);
    const versions = scoped.filter((row) => row.flowCode === flowCode);
    if (isHistory) {
      if (scope !== 'APP' && scope !== 'TENANT') throw new MockFailure('请选择模板范围');
      return history(request, versions, scope);
    }
    if (!code) {
      const latest = scoped.filter((item, i) => i === scoped.findIndex((row) => row.flowCode === item.flowCode));
      return pageOf(
        latest
          .filter(
            (row) =>
              keywordMatches(params, [row.flowCode, row.flowName]) &&
              (!params.get('status') || params.get('status') === row.status)
          )
          .map((row) => ({
            ...row,
            latestVersion: row.version,
            latestStatus: row.status,
            publishedVersion: scoped.find((item) => item.flowCode === row.flowCode && item.status === 'PUBLISHED')
              ?.version
          })),
        params
      );
    }
    const draft = body as WorkflowTemplateDraftInput;
    if (code === 'validate' && method === 'POST') return validation(draft);
    if (resource === 'drafts' && method === 'POST') {
      const item: Template = {
        ...draft,
        id: String(++seq),
        flowCode,
        version: (versions[0]?.version ?? 0) + 1,
        revision: '1',
        updatedAt: now(),
        status: 'DRAFT'
      };
      templates.unshift(item);
      return view(item);
    }
    if (resource !== 'versions') return;
    if (!version) return versions;
    const item = record(versions, (row) => row.version === Number(version));
    if (method === 'GET') return view(item);
    if (action === 'archive' && method === 'POST') {
      archive(item);
      return view(item);
    }
    if (action === 'publish' || method === 'PUT')
      return digests(item).then((current) => {
        if (
          item.status !== 'DRAFT' ||
          draft.expectedAuthoringDigest !== current.authoringDigest ||
          draft.expectedRevisionDigest !== current.revisionDigest
        )
          throw new MockFailure('草稿已变更，请重新加载', 409);
        if (action === 'publish') publish(item);
        else
          Object.assign(item, {
            flowName: draft.flowName,
            nodes: draft.nodes,
            graphDefinition: draft.graphDefinition,
            revision: String(Number(item.revision) + 1),
            updatedAt: now()
          });
        return view(item);
      });
  };
}
