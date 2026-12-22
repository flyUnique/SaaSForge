import { useMemo } from 'react';
import type { WorkflowTemplateScope, WorkflowTemplateSummary } from '../../entities/workflow/types';
import { listWorkflowTemplates } from '../../shared/api/workflowTemplateApi';
import { usePagedOptions } from '../../shared/hooks/usePagedOptions';

const loadScope = (metadataScope: WorkflowTemplateScope) => (pageNo: number, signal: AbortSignal) =>
  listWorkflowTemplates({ metadataScope, pageNo, pageSize: 100 }, signal);
const loadApp = loadScope('APP');
const loadTenant = loadScope('TENANT');
const byCode = (template: WorkflowTemplateSummary) => template.flowCode;

export function useWorkflowTemplateOptions(enabled: boolean) {
  const app = usePagedOptions(enabled ? loadApp : undefined, byCode);
  const tenant = usePagedOptions(enabled ? loadTenant : undefined, byCode);

  // Resolve collisions after merging pages, regardless of which scope finishes first.
  const names = useMemo(() => {
    const visible = new Map(app.items.map(item => [item.flowCode, item.flowName]));
    for (const item of tenant.items) {
      if (item.publishedVersion || !visible.has(item.flowCode)) visible.set(item.flowCode, item.flowName);
    }
    return visible;
  }, [app.items, tenant.items]);

  const loading = app.loading || tenant.loading;
  const retry = app.retry || tenant.retry ? () => {
    app.retry?.();
    tenant.retry?.();
  } : undefined;
  const loadMore = !retry && (app.loadMore || tenant.loadMore) ? () => {
    app.loadMore?.();
    tenant.loadMore?.();
  } : undefined;
  return { names, loading, retry, loadMore };
}
