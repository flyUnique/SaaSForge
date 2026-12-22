import { PlatformConsoleLayout } from '@saasforge/platform-console';

import saasforgeMark from '../../assets/brand/saasforge-mark.svg';
import { resolveBusinessConsoleLandingPath } from '../../features/auth/tenantSwitchLanding';
import { useAuth } from '../../features/auth/AuthProvider';
import { passwordChangeErrorMessage } from '../../features/auth/passwordChangeErrorMessage';
import { RequireConsoleRoute } from '../../features/permissions/RequireConsoleRoute';
import { changeOwnPassword } from '../../shared/api/authApi';

export function PlatformLayout({ preloadPage }: { preloadPage?: (path: string) => void }) {
  const auth = useAuth();
  const businessHomePath = resolveBusinessConsoleLandingPath(
    auth.permissionsSet,
    auth.rolesSet,
    auth.me?.tenant.tenantType
  );

  return (
    <RequireConsoleRoute>
      <PlatformConsoleLayout
        auth={auth}
        businessHomePath={businessHomePath}
        preloadPage={preloadPage}
        brand={{
          logoSrc: saasforgeMark,
          name: 'SaaSForge',
          subtitle: '控制台'
        }}
        changeOwnPassword={changeOwnPassword}
        passwordChangeErrorMessage={passwordChangeErrorMessage}
      />
    </RequireConsoleRoute>
  );
}
