import { createPath, useLocation } from 'react-router-dom';

import { useAuth } from './AuthProvider';
import { readReturnPath } from './navigationReturnPath';
import { ACCOUNT_SECURITY_PATH, resolveConsoleExitPath } from './tenantSwitchLanding';

export function useConsoleExit() {
  const location = useLocation();
  const { isInitializing, isSwitchingTenant, me } = useAuth();
  const path = resolveConsoleExitPath(me, readReturnPath(location.state) ?? createPath(location));
  const label = path === '/login' ? '前往登录' : path === ACCOUNT_SECURITY_PATH ? '前往账号安全' : '返回可访问页面';
  return { path, label, pending: isInitializing || isSwitchingTenant };
}
