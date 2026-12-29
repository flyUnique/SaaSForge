import type { AppContext, TenantContext } from '../../src/shared/api/authTypes';
import { demoWorkflow, expenseWorkflow, type Template } from './workflowFixtures';
import { createWorkflowRuns } from './workflowRuns';

export type WorkflowRuntimeContext = {
  app: AppContext;
  tenant: () => TenantContext;
  templates: () => Template[];
};

export function createWorkflowApplication(app: AppContext) {
  let sequence = 7104;
  const next = () => String(++sequence);
  const review = demoWorkflow('request-review', '申请审批', '7101', 'APP', true);
  const shared = [review, demoWorkflow('quick-check', '信息核对', '7102', 'APP', false), expenseWorkflow()];

  function createTenant(tenant: () => TenantContext) {
    const team = demoWorkflow('team-request', '团队申请', next(), 'TENANT', true);
    const owned = [team];
    const templates = () => [...shared, ...owned];
    // Historical runs retain their original versions even if another tenant already published a new one.
    const runs = createWorkflowRuns({ app, tenant, templates }, { review, team });
    return { owned, templates, runs };
  }

  const tenants = new Map<string, ReturnType<typeof createTenant>>();
  function forTenant(tenant: () => TenantContext) {
    const { tenantId } = tenant();
    const catalog = tenants.get(tenantId) ?? createTenant(tenant);
    tenants.set(tenantId, catalog);
    return {
      ...catalog,
      appId: app.appId,
      tenantId,
      shared,
      next,
      hasActive(template: Template) {
        if (template.metadataScope === 'TENANT') return catalog.runs.hasActive(template.id);
        for (const other of tenants.values()) if (other.runs.hasActive(template.id)) return true;
        return false;
      }
    };
  }
  return { forTenant };
}

export type WorkflowCatalog = ReturnType<ReturnType<typeof createWorkflowApplication>['forTenant']>;
