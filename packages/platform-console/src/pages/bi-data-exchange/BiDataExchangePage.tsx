import { useAuth } from '../../features/auth/AuthProvider';
import { ExchangeWorkbench } from '../../features/bi/data-exchange/ExchangeWorkbench';
import { ExchangeWorkspaceNavigation } from '../../features/bi/data-exchange/ExchangeWorkspaceNavigation';

export function BiDataExchangePage() {
  const auth = useAuth();
  return <ExchangeWorkspaceNavigation><ExchangeWorkbench key={`${auth.sessionVersion}:${auth.me?.app.appId}:${auth.me?.tenant.tenantId}`} /></ExchangeWorkspaceNavigation>;
}
