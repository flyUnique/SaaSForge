import { designer, digests, validation } from './workflowDesigner';
import { demoWorkflow, expenseWorkflow, type Template } from './workflowFixtures';
import { historyResult, publicationActions } from './history';
import type { TenantContext } from '../../src/shared/api/authTypes';
import type { WorkflowToolSamples } from './workflowToolSamples';
import { createWorkflowRuns } from './workflowRuns';
import { keywordMatches, MockFailure, pageOf, record, type DemoRequest } from './runtime';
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
export function createWorkflows(tenantId: string, tenant: () => TenantContext, tools: WorkflowToolSamples) {
  const templates = [
    demoWorkflow('request-review', '申请审批', '7101', 'APP', true),
    demoWorkflow('quick-check', '信息核对', '7102', 'APP', false),
    demoWorkflow('team-request', '团队申请', '7103', 'TENANT', true),
    expenseWorkflow()
  ];
  let seq = 7104;
  const runs = createWorkflowRuns(tenantId, templates, tenant);
  return (request: DemoRequest) => {
    const { method, path, params, body } = request;
    if (path.startsWith('/workflows/runs')) return runs.handle(request);
    if (path.startsWith('/workflows/designer/')) return designer(request, templates, tools);
    const history = path.startsWith('/metadata-changes/WORKFLOW_TEMPLATE/');
    if (!history && !path.startsWith('/workflow/templates')) return;
    const scope = params.get('metadataScope') ?? body.metadataScope;
    const [, , , code, resource, version, action] = path.split('/');
    const flowCode = code && decodeURIComponent(code);
    const scoped = templates.filter((row) => row.metadataScope === scope);
    const versions = scoped.filter((row) => row.flowCode === flowCode);
    if (history)
      return historyResult(
        request,
        () =>
          versions.map((item) => ({
            id: item.id,
            revisionNo: item.version,
            status: item.status,
            versionNo: item.revision,
            snapshot: item,
            effective: item === versions.find((v) => v.status === 'PUBLISHED'),
            actions: publicationActions(item.status === 'DRAFT', validation(item).valid),
            apply: () => publish(item)
          })),
        scope === 'APP' ? { scope, appId: '10' } : { scope: 'TENANT', tenantId, appId: '10' }
      );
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
      if (item.status !== 'PUBLISHED') throw new MockFailure('只能归档已发布的工作流模板', 409);
      if (runs.hasActive(item.id))
        throw new MockFailure('该版本仍有运行中的工作流，暂时无法归档', 409, 'WORKFLOW_TEMPLATE_IN_USE');
      item.status = 'ARCHIVED';
      item.updatedAt = now();
      item.revision = String(Number(item.revision) + 1);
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
