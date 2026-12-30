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

  // Sealed candidates reserve their version number but are hidden from the editor and start menus.
  const reserved = new Map<string, number>();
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
    const latest = (scope: Template['metadataScope'], code: string) => {
      const key = JSON.stringify([scope, scope === 'APP' ? null : tenantId, code]);
      const visible = (scope === 'APP' ? shared : catalog.owned).find((item) => item.flowCode === code)?.version ?? 0;
      return { key, version: Math.max(visible, reserved.get(key) ?? 0) };
    };
    return {
      latestVersion: (scope: Template['metadataScope'], code: string) => latest(scope, code).version,
      reserveVersion(scope: Template['metadataScope'], code: string) {
        const { key, version } = latest(scope, code);
        reserved.set(key, version + 1);
        return version + 1;
      },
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
