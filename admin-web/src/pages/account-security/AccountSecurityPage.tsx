import { AccountSecurityView } from '@saasforge/platform-console/account-security';
import { useAuth } from '../../features/auth/AuthProvider';

export function AccountSecurityPage() {
  return <AccountSecurityView auth={useAuth()} />;
}
