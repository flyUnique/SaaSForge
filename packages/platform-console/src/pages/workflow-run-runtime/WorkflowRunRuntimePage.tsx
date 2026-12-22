import { useLocation, useParams } from 'react-router-dom';

import { WorkflowRuntimeWorkbench } from '../../features/workflow-runtime/WorkflowRuntimeWorkbench';

export function WorkflowRunRuntimePage() {
  const { runId } = useParams<{ runId: string }>();
  const location = useLocation();
  const returnTo: unknown = (location.state as { returnTo?: unknown } | null)?.returnTo;
  const returnPath = typeof returnTo === 'string' && /^\/platform\/workflow-runs(?:\?[^#]*)?$/.test(returnTo)
    ? returnTo : '/platform/workflow-runs';
  return <WorkflowRuntimeWorkbench key={runId} runId={runId} returnPath={returnPath} />;
}
